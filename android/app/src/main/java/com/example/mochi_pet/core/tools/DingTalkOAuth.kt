package com.example.mochi_pet.core.tools

import com.example.mochi_pet.core.mcp.McpAuthenticationException
import java.io.IOException
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.*
import okhttp3.*
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.RequestBody.Companion.toRequestBody

private const val DWS_AUTH_ORIGIN = "https://mcp.dingtalk.com"
private const val DWS_LOGIN_ORIGIN = "https://login.dingtalk.com"
const val DINGTALK_RECONNECT = "DingTalk authorization is unavailable or expired. Sign in again in Tools."
const val DINGTALK_ORG_ACCESS = "Your organization has not authorized this DingTalk Workspace access. Ask its administrator to enable CLI access."
const val DINGTALK_USER_ACCESS = "Your organization has not enabled CLI data access for this account. Ask its administrator to check the allowed users."
const val DINGTALK_CHANNEL_ACCESS = "Your organization restricts CLI access channels. This connection has not been approved; contact its administrator."
const val DINGTALK_ENTERPRISE_ACCESS = "DingTalk enterprise security verification failed. Contact your organization administrator."
const val DINGTALK_ACCESS_CHECK_FAILED = "DingTalk access permissions could not be verified. Try again later; repeated sign-in may not resolve this."
const val DINGTALK_SERVICE_UNAVAILABLE = "DingTalk authorization service is temporarily unavailable. Try again later."
const val DINGTALK_RATE_LIMITED = "DingTalk authorization requests are too frequent. Wait before trying again."
const val DINGTALK_REQUEST_FAILED = "DingTalk authorization request failed. If it persists, check account and organization access permissions."

class DingTalkTokens(
    val clientId: String,
    val accessToken: String,
    val refreshToken: String,
    val expiresIn: Long,
    val identity: String?,
)

open class DingTalkOAuthClient(client: OkHttpClient = OkHttpClient()) {
    private val client = client.newBuilder().callTimeout(25, TimeUnit.SECONDS)
        .followRedirects(false).followSslRedirects(false).retryOnConnectionFailure(false).build()

    open suspend fun authorize(openAuthorization: suspend (String) -> Unit): DingTalkTokens {
        try {
            return withTimeout(10 * 60_000L) {
                val metadata = request("$DWS_AUTH_ORIGIN/cli/clientId")
                checkResponse(metadata)
                val clientId = metadata.text("result").also(::requireCredential)
                val device = request("$DWS_LOGIN_ORIGIN/oauth2/device/code.json",
                    FormBody.Builder().add("client_id", clientId).add("scope", "openid corpid").build())
                checkResponse(device)
                val grant = device["result"] as? JsonObject ?: invalid()
                val code = grant.text("deviceCode").also(::requireCredential)
                val url = grant.text("verificationUriComplete").toHttpUrlOrNull()
                if (url == null || url.scheme != "https" || url.host != "login.dingtalk.com" ||
                    url.port != 443 || url.username.isNotEmpty() || url.password.isNotEmpty()
                ) invalid()
                val lifetime = grant.long("expiresIn")
                if (lifetime !in 1..3600) invalid()
                var interval = grant.long("interval").coerceIn(2, 30)
                val flowId = grant.text("flowId")
                if (flowId.isNotEmpty()) requireCredential(flowId)
                openAuthorization(url.toString())
                val authCode = withTimeout(lifetime.coerceAtMost(600) * 1000) {
                    var authorized: String? = null
                    while (authorized == null) {
                        delay(interval * 1000)
                        if (flowId.isNotEmpty()) {
                            val pollUrl = "$DWS_AUTH_ORIGIN/cli/oauth/device/poll".toHttpUrlOrNull()!!.newBuilder()
                                .addQueryParameter("flowId", flowId).build()
                            val response = request(pollUrl.toString())
                            val data = (response["data"] as? JsonObject)?.takeIf { it.text("status").isNotEmpty() }
                                ?: response["result"] as? JsonObject ?: invalid()
                            when (data.text("status")) {
                                "APPROVED" -> { checkResponse(response); authorized = data.text("authCode").also(::requireCredential) }
                                "PENDING" -> checkResponse(response)
                                "REJECTED", "EXPIRED" -> invalid()
                                else -> invalid()
                            }
                        } else {
                            val response = request("$DWS_LOGIN_ORIGIN/oauth2/device/token.json",
                                FormBody.Builder().add("client_id", clientId).add("device_code", code)
                                    .add("grant_type", "urn:ietf:params:oauth:grant-type:device_code").build())
                            checkResponse(response)
                            val result = response["result"] as? JsonObject ?: invalid()
                            when (result.text("error")) {
                                "" -> authorized = result.text("authCode").also(::requireCredential)
                                "authorization_pending" -> Unit
                                "slow_down" -> interval = (interval + 5).coerceAtMost(30)
                                else -> invalid()
                            }
                        }
                    }
                    authorized
                }
                val tokens = exchange(clientId, mapOf("authCode" to authCode, "grantType" to "authorization_code"))
                checkAccess(tokens.accessToken)
                tokens
            }
        } catch (_: TimeoutCancellationException) {
            currentCoroutineContext().ensureActive()
            throw McpAuthenticationException("DingTalk sign-in timed out. Start sign-in again in Tools.")
        }
    }

    open suspend fun refresh(clientId: String, refreshToken: String, identity: String?): DingTalkTokens {
        val tokens = exchange(clientId, mapOf("refreshToken" to refreshToken, "grantType" to "refresh_token"))
        if (identity != null && tokens.identity != null && tokens.identity != identity) invalid()
        return tokens
    }

    private suspend fun exchange(clientId: String, fields: Map<String, String>): DingTalkTokens {
        val path = if ("authCode" in fields) "/oauth2/getToken" else "/oauth2/refreshToken"
        val body = buildJsonObject { put("clientId", clientId); fields.forEach { (key, value) -> put(key, value) } }
        val response = request(DWS_AUTH_ORIGIN + path, body.toString().toRequestBody("application/json".toMediaType()))
        if (response.text("errorCode").isNotEmpty() || response.text("errorMsg").isNotEmpty()) invalid()
        val access = response.text("accessToken").also(::requireCredential)
        val refresh = response.text("refreshToken").ifEmpty { fields["refreshToken"].orEmpty() }.also(::requireCredential)
        val lifetime = response.long("expiresIn")
        if (lifetime !in 1..31_536_000) invalid()
        val corpId = response.text("corpId")
        val userId = response.text("userId")
        val identity = if (corpId.isNotBlank() && userId.isNotBlank()) {
            requireCredential(corpId)
            requireCredential(userId)
            buildJsonArray { add(corpId); add(userId) }.toString()
        } else null
        return DingTalkTokens(clientId, access, refresh, lifetime, identity)
    }

    open suspend fun checkAccess(token: String) {
        val response = request("$DWS_AUTH_ORIGIN/cli/cliAuthEnabled", token = token)
        val result = response["result"] as? JsonObject
        val error = when {
            response.text("errorCode") == "CHANNEL_REQUIRED" -> DINGTALK_CHANNEL_ACCESS
            response.text("errorCode") == "ENTERPRISE_NOT_AUTHORIZED" -> DINGTALK_ENTERPRISE_ACCESS
            response.text("errorCode") == "NO_AUTH" -> DINGTALK_RECONNECT
            response["success"] != JsonPrimitive(true) || result == null -> DINGTALK_ACCESS_CHECK_FAILED
            result["cliAuthEnabled"] == JsonPrimitive(true) -> return
            result["cliAuthEnabled"] != JsonPrimitive(false) -> DINGTALK_ACCESS_CHECK_FAILED
            result.text("userScope") == "forbidden" -> DINGTALK_USER_ACCESS
            result.text("channelScope") == "specified" -> DINGTALK_CHANNEL_ACCESS
            result.text("userScope") == "specified" -> DINGTALK_USER_ACCESS
            else -> DINGTALK_ORG_ACCESS
        }
        throw McpAuthenticationException(error)
    }

    private suspend fun request(url: String, body: RequestBody? = null, token: String? = null): JsonObject {
        val request = Request.Builder().url(url).header("Accept", "application/json")
            .header("User-Agent", "Mochi-Android/1.0").apply {
                if (body != null) post(body)
                if (token != null) header("x-user-access-token", token)
            }.build()
        val raw = suspendCancellableCoroutine<String> { continuation ->
            val call = client.newCall(request)
            continuation.invokeOnCancellation { call.cancel() }
            call.enqueue(object : Callback {
                override fun onFailure(call: Call, e: IOException) {
                    continuation.resumeWithException(McpAuthenticationException("DingTalk authorization network request failed."))
                }
                override fun onResponse(call: Call, response: Response) {
                    try {
                        response.use {
                            if (!it.isSuccessful) throw McpAuthenticationException(when (it.code) {
                                401 -> DINGTALK_RECONNECT
                                429 -> DINGTALK_RATE_LIMITED
                                in 500..599 -> DINGTALK_SERVICE_UNAVAILABLE
                                else -> DINGTALK_REQUEST_FAILED
                            })
                            val source = it.body.source()
                            source.request(65_537)
                            if (source.buffer.size > 65_536) invalid()
                            continuation.resume(source.readUtf8())
                        }
                    } catch (_: IOException) {
                        continuation.resumeWithException(McpAuthenticationException("DingTalk authorization network request failed."))
                    } catch (error: McpAuthenticationException) {
                        continuation.resumeWithException(error)
                    }
                }
            })
        }
        return try {
            Json.parseToJsonElement(raw) as? JsonObject ?: invalid()
        } catch (_: SerializationException) { invalid() }
    }

    private fun checkResponse(value: JsonObject) {
        if (value["success"] != JsonPrimitive(true)) invalid()
    }
    private fun requireCredential(value: String) {
        if (value.isBlank() || value.length > 8192 || value.any(Char::isWhitespace)) invalid()
    }
    private fun JsonObject.text(name: String): String = (get(name) as? JsonPrimitive)?.contentOrNull.orEmpty()
    private fun JsonObject.long(name: String): Long = (get(name) as? JsonPrimitive)?.longOrNull ?: 0
    private fun invalid(): Nothing = throw McpAuthenticationException(DINGTALK_RECONNECT)
}
