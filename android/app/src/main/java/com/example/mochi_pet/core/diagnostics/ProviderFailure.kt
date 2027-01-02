package com.example.mochi_pet.core.diagnostics

import com.example.mochi_pet.core.agent.llm.*
import java.io.InterruptedIOException
import java.net.UnknownHostException
import javax.net.ssl.SSLException
import kotlinx.coroutines.CancellationException

data class ProviderFailure(
    val code: String,
    val advice: String,
    val httpStatus: Int? = null,
    val message: String? = null,
    val serviceCode: String? = null,
)

fun providerFailure(error: Exception): ProviderFailure {
    val status = when (error) {
        is ProviderHttpException -> error.statusCode
        is ProviderProtocolException -> error.httpStatus
        is ProviderContextLimitException -> error.httpStatus
        else -> null
    }
    val code = when (error) {
        is ProviderHttpException -> error.errorCode
        is ProviderProtocolException -> error.providerCode
        is ProviderContextLimitException -> error.providerCode
        else -> null
    }
    val category = when {
        error is CancellationException -> "cancelled"
        error is ProviderContextLimitException -> "context_length_exceeded"
        error is ProviderHttpException && error.reason == ProviderHttpErrorReason.MODELSCOPE_ACCOUNT_BINDING_REQUIRED ->
            "account_binding_required"
        code in setOf("insufficient_quota", "quota_exceeded", "billing_hard_limit_reached") -> "insufficient_quota"
        status == 401 -> "authentication_failed"
        status == 403 -> "access_denied"
        status == 404 -> "not_found"
        status == 429 -> if (code == "rate_limit_exceeded") "rate_limited" else "request_limited"
        status != null && status >= 500 -> "provider_unavailable"
        error is ProviderNetworkException && error.cause is InterruptedIOException -> "timeout"
        error is ProviderNetworkException && error.cause is UnknownHostException -> "dns_failed"
        error is ProviderNetworkException && error.cause is SSLException -> "tls_failed"
        error is ProviderNetworkException -> "network_failed"
        error is ProviderProtocolException -> "invalid_response"
        error is ProviderResponseTooLargeException -> "response_too_large"
        error is ProviderConfigurationException -> "configuration_invalid"
        status != null -> "http_error"
        else -> "check_failed"
    }
    return ProviderFailure(category, providerFailureDescription(category), status, serviceCode = code)
}

fun providerFailureDescription(code: String): String =
    ProviderProtocolReason.entries.firstOrNull { it.code == code }?.description ?: when (code) {
        "cancelled" -> "The request was cancelled. Reported usage may be unavailable."
        "context_length_exceeded" -> "The provider rejected the input length. Check the detected model capacity and compaction records."
        "account_binding_required" -> "Bind an Alibaba Cloud account in ModelScope, then check this connection again."
        "insufficient_quota" -> "Check the project's remaining quota and the project associated with this API key. Repeated retries will not restore quota."
        "authentication_failed" -> "Verify the saved credentials belong to the same account or application. For signed speech requests, also check the device clock. HTTP 401 alone cannot identify the incorrect field."
        "access_denied" -> "Check this account's service permissions, model access and region restrictions."
        "not_found" -> "Verify the endpoint, API protocol and exact model or deployment name."
        "rate_limited", "request_limited" -> "Check the provider's error and quota dashboard. If this is a rate limit, wait before retrying; quota exhaustion needs account action."
        "provider_unavailable" -> "The provider returned a server error. Check its service status and retry later."
        "timeout", "network_failed" -> "Check network access, proxy and endpoint availability. No HTTP response was received; credentials and quota have not been verified."
        "dns_failed" -> "Check the endpoint hostname, DNS and network connection."
        "tls_failed" -> "Check the device clock and the endpoint certificate. Do not disable certificate validation."
        "invalid_response" -> "The response did not match the selected API protocol. Verify the endpoint, model and protocol."
        "response_too_large" -> "The provider response exceeded the configured size limit."
        "configuration_invalid" -> "Complete and save this provider's required configuration."
        "http_error" -> "Check the provider's error details and this connection's saved configuration."
        "check_failed" -> "The check could not finish. Verify saved settings and retry."
        else -> code
    }

fun safeProviderMessage(text: String?, secrets: List<String> = emptyList()): String? {
    if (text.isNullOrBlank()) return null
    var safe = text.take(4096)
    secrets.filter { it.isNotBlank() }.sortedByDescending { it.length }.forEach { safe = safe.replace(it, "[REDACTED]") }
    safe = safe.replace(Regex("(?i)(?:https?|wss?)://\\S+"), "[address hidden]")
        .replace(Regex("(?i)bearer\\s+\\S+"), "Bearer [hidden]")
        .replace(Regex("(?i)(?:authorization|api[-_ ]?key|api[-_ ]?secret|credential|token|password|signature|cookie|appid|account[-_ ]?id)\\s*[:=]\\s*(?:\"[^\"]*\"|'[^']*'|[^\\s,;}]+)"), "[credential hidden]")
        .replace(Regex("\\b[A-Za-z0-9_-]{32,}\\b"), "[identifier hidden]")
        .replace(Regex("[\\w.+-]+@[\\w.-]+\\.[A-Za-z]{2,}"), "[account hidden]")
        .filter { !it.isISOControl() || it == '\n' }
    return safe.take(500)
}

fun safeProviderCode(text: String?, secrets: List<String> = emptyList()): String? =
    text?.takeIf { it.matches(Regex("[A-Za-z0-9_.-]{1,80}")) && safeProviderMessage(it, secrets) == it }

private val TRACE_CREDENTIALS = Regex(
    """(?i)(["']?(?:authorization|(?:api|subscription|ocp-apim-subscription)[-_ ]?key|(?:api|client)[-_ ]?secret|secret|credential|(?:access|refresh)[-_ ]?token|token|password|signature|sig|cookie)["']?\s*[:=]\s*)(?:"(?:\\.|[^"])*"|'(?:\\.|[^'])*'|[^\s,;&}]+)""",
)
private val TRACE_AUTHORIZATION = Regex("(?i)\\b(?:bearer|basic)\\s+[^\\s\"']+")
private val TRACE_URL_CREDENTIALS = Regex("(?i)(https?://)[^/\\s@]+@")

fun safeProviderTrace(error: Throwable, secrets: List<String> = emptyList()): String {
    val limit = 16_384
    val output = StringBuilder()
    val visited = java.util.Collections.newSetFromMap(java.util.IdentityHashMap<Throwable, Boolean>())
    val keys = secrets.filter { it.isNotBlank() }.sortedByDescending { it.length }
    fun redact(text: String): String {
        var safe = text.take(limit + (keys.firstOrNull()?.length ?: 0))
        keys.forEach { safe = safe.replace(it, "[REDACTED]") }
        safe = safe.replace(TRACE_AUTHORIZATION, "[authorization hidden]")
        return safe.replace(TRACE_CREDENTIALS) { it.groupValues[1] + "[REDACTED]" }
            .replace(TRACE_URL_CREDENTIALS) { it.groupValues[1] + "[credentials hidden]@" }
            .filter { !it.isISOControl() || it == '\n' }
    }
    fun line(text: String) {
        if (output.length < limit) output.append(redact(text).take(limit - output.length)).append('\n')
    }
    fun append(cause: Throwable, prefix: String) {
        if (output.length >= limit) return
        if (visited.size >= 8 || !visited.add(cause)) {
            line("$prefix[additional or cyclic exceptions omitted]")
            return
        }
        line("$prefix${cause.javaClass.name}: ${redact(cause.message.orEmpty()).take(2048)}")
        cause.stackTrace.take(64).forEach { line("    at $it") }
        if (cause.stackTrace.size > 64) line("    ... additional frames omitted")
        cause.suppressed.take(4).forEach { append(it, "Suppressed: ") }
        if (cause.suppressed.size > 4) line("... additional suppressed exceptions omitted")
        cause.cause?.let { append(it, "Caused by: ") }
    }
    append(error, "")
    return if (output.length >= limit) output.take(limit - 20).toString() + "\n[trace truncated]" else output.toString()
}
