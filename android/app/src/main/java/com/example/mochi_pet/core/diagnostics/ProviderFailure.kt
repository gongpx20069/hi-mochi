package com.example.mochi_pet.core.diagnostics

import com.example.mochi_pet.core.agent.llm.*
import java.net.SocketTimeoutException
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
    val status = (error as? ProviderHttpException)?.statusCode
    val code = (error as? ProviderHttpException)?.errorCode
    val (category, advice) = when {
        error is CancellationException -> "cancelled" to "The request was cancelled. Reported usage may be unavailable."
        error is ProviderHttpException && error.reason == ProviderHttpErrorReason.MODELSCOPE_ACCOUNT_BINDING_REQUIRED ->
            "account_binding_required" to "Bind an Alibaba Cloud account in ModelScope, then check this connection again."
        code in setOf("insufficient_quota", "quota_exceeded", "billing_hard_limit_reached") ->
            "insufficient_quota" to "Check the project's remaining quota and the project associated with this API key. Repeated retries will not restore quota."
        status == 401 -> "authentication_failed" to "Verify the saved credentials belong to the same account or application. For signed speech requests, also check the device clock. HTTP 401 alone cannot identify the incorrect field."
        status == 403 -> "access_denied" to "Check this account's service permissions, model access and region restrictions."
        status == 404 -> "not_found" to "Verify the endpoint, API protocol and exact model or deployment name."
        status == 429 -> (if (code == "rate_limit_exceeded") "rate_limited" else "request_limited") to
            "Check the provider's error and quota dashboard. If this is a rate limit, wait before retrying; quota exhaustion needs account action."
        status != null && status >= 500 -> "provider_unavailable" to "The provider returned a server error. Check its service status and retry later."
        error is ProviderContextLimitException -> "context_length_exceeded" to "The provider rejected the input length. Check the detected model capacity and compaction records."
        error is ProviderNetworkException && error.cause is SocketTimeoutException ->
            "timeout" to "Check network access, proxy and endpoint availability. No HTTP response was received; credentials and quota have not been verified."
        error is ProviderNetworkException && error.cause is UnknownHostException ->
            "dns_failed" to "Check the endpoint hostname, DNS and network connection."
        error is ProviderNetworkException && error.cause is SSLException ->
            "tls_failed" to "Check the device clock and the endpoint certificate. Do not disable certificate validation."
        error is ProviderNetworkException ->
            "network_failed" to "Check network access, proxy and endpoint availability. No HTTP response was received; credentials and quota have not been verified."
        error is ProviderProtocolException -> "invalid_response" to "The response did not match the selected API protocol. Verify the endpoint, model and protocol."
        error is ProviderResponseTooLargeException -> "response_too_large" to "The provider response exceeded the configured size limit."
        error is ProviderConfigurationException -> "configuration_invalid" to "Complete and save this provider's required configuration."
        status != null -> "http_error" to "Check the provider's error details and this connection's saved configuration."
        else -> "check_failed" to "The check could not finish. Verify saved settings and retry."
    }
    return ProviderFailure(category, advice, status, serviceCode = code)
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
