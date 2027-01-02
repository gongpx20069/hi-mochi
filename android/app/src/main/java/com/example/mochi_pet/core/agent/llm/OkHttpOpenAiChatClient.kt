package com.example.mochi_pet.core.agent.llm

import java.io.IOException
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import okhttp3.Call
import okhttp3.Callback
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response

class OkHttpOpenAiChatClient(
    private val baseClient: OkHttpClient = OkHttpClient(),
) : OpenAiChatClient {
    private val json = Json {
        encodeDefaults = true
        explicitNulls = false
        ignoreUnknownKeys = true
    }

    override suspend fun complete(
        config: OpenAiProviderConfig,
        request: OpenAiChatRequest,
    ): OpenAiChatResponse {
        val compatibleRequest = request.withProviderMessageRoles(config)
        val body = if (config.apiProtocol == ApiProtocol.RESPONSES) {
            ResponsesAdapter.encode(json, config, compatibleRequest)
        } else {
            val payload = compatibleRequest.copy(
                model = if (config.providerType == ProviderType.AZURE_OPENAI) {
                    null
                } else {
                    config.model.trim()
                },
            )
            val name = config.outputLimitField().wireName
            if (request.outputTokenLimit == null || name == null) {
                json.encodeToString(OpenAiChatRequest.serializer(), payload)
            } else {
                JsonObject(json.encodeToJsonElement(OpenAiChatRequest.serializer(), payload).jsonObject +
                    (name to JsonPrimitive(request.outputTokenLimit))).toString()
            }
        }
        val requestBuilder = Request.Builder()
            .url(if (config.apiProtocol == ApiProtocol.RESPONSES) responsesUrl(config) else chatCompletionsUrl(config))
            .header("Accept", "application/json")
            .post(body.toRequestBody(JSON_MEDIA_TYPE))
        when (config.providerType) {
            ProviderType.AZURE_OPENAI ->
                requestBuilder.header("api-key", config.apiKey)
            ProviderType.OPENAI,
            ProviderType.CUSTOM,
            -> requestBuilder.header(
                "Authorization",
                "Bearer ${config.apiKey}",
            )
        }
        val client = baseClient.newBuilder()
            .connectTimeout(config.timeoutSeconds, TimeUnit.SECONDS)
            .readTimeout(config.timeoutSeconds, TimeUnit.SECONDS)
            .writeTimeout(config.timeoutSeconds, TimeUnit.SECONDS)
            .callTimeout(config.timeoutSeconds, TimeUnit.SECONDS)
            .build()
        val httpRequest = requestBuilder.build()
        val response = try {
            client.newCall(httpRequest).await(config.maxResponseBytes)
        } catch (error: IOException) {
            throw ProviderNetworkException(
                "Provider network request failed",
                error,
            )
        }
        val responseText = response.text
        if (response.code !in 200..299) {
            val providerError = try {
                json.decodeFromString(OpenAiChatResponse.serializer(), responseText).error
            } catch (_: SerializationException) { null }
            if (response.code == 400 || response.code == 413 || response.code == 422) {
                providerError?.contextLimit(response.code, listOf(config.apiKey))?.let { throw it }
            }
            val message = com.example.mochi_pet.core.diagnostics.safeProviderMessage(
                providerError?.message, listOf(config.apiKey),
            ) ?: "Provider request failed with HTTP ${response.code}"
            val reason = if (
                (response.code == 401 || response.code == 403) &&
                httpRequest.url.host == "api-inference.modelscope.cn" &&
                message.trim().equals("Please bind your Alibaba Cloud account before use.", ignoreCase = true)
            ) ProviderHttpErrorReason.MODELSCOPE_ACCOUNT_BINDING_REQUIRED else null
            throw ProviderHttpException(
                statusCode = response.code,
                message = message,
                reason = reason,
                errorCode = com.example.mochi_pet.core.diagnostics.safeProviderCode(providerError?.code, listOf(config.apiKey)),
            )
        }
        val parsed = try {
            if (config.apiProtocol == ApiProtocol.RESPONSES) ResponsesAdapter.decode(json, responseText, listOf(config.apiKey), response.code)
            else json.decodeFromString(
                OpenAiChatResponse.serializer(),
                responseText,
            )
        } catch (error: SerializationException) {
            throw ProviderProtocolException(
                "Provider returned invalid ${if (config.apiProtocol == ApiProtocol.RESPONSES) "Responses" else "chat completion"} JSON",
                ProviderProtocolReason.INVALID_JSON,
                error,
                httpStatus = response.code,
            )
        } catch (error: ProviderProtocolException) {
            throw ProviderProtocolException(error.message ?: "Provider protocol error", error.reason, error,
                httpStatus = response.code, providerCode = error.providerCode)
        }
        if (parsed.error != null) {
            parsed.error.contextLimit(response.code, listOf(config.apiKey))?.let { throw it }
            throw ProviderProtocolException(
                com.example.mochi_pet.core.diagnostics.safeProviderMessage(parsed.error.message, listOf(config.apiKey))
                    ?: "Provider returned an error payload",
                ProviderProtocolReason.ERROR_PAYLOAD,
                httpStatus = response.code,
                providerCode = com.example.mochi_pet.core.diagnostics.safeProviderCode(parsed.error.code, listOf(config.apiKey)),
            )
        }
        if (parsed.choices.isEmpty()) {
            throw ProviderProtocolException(
                "Provider response did not contain any choices",
                ProviderProtocolReason.EMPTY_OUTPUT,
                httpStatus = response.code,
            )
        }
        return parsed
    }

    private fun responsesUrl(config: OpenAiProviderConfig): HttpUrl {
        val parsed = config.endpoint.trim().trimEnd('/').toHttpUrlOrNull()
            ?: throw ProviderConfigurationException("Provider endpoint must be an absolute HTTP(S) URL")
        if (parsed.username.isNotEmpty() || parsed.password.isNotEmpty() || parsed.fragment != null) {
            throw ProviderConfigurationException("Provider endpoint must not contain embedded credentials or fragments")
        }
        val path = parsed.encodedPath.trimEnd('/')
        if (config.providerType == ProviderType.AZURE_OPENAI) {
            return parsed.newBuilder().encodedPath("${azureBasePath(parsed)}/openai/v1/responses").query(null).build()
        }
        return if (path.endsWith("/responses")) parsed else parsed.newBuilder()
            .encodedPath(path.removeSuffix("/chat/completions") + "/responses").build()
    }

    private fun azureBasePath(url: HttpUrl): String =
        url.encodedPath.trimEnd('/').substringBefore("/openai/deployments/")
            .removeSuffix("/responses").removeSuffix("/chat/completions").removeSuffix("/openai/v1")

    private fun chatCompletionsUrl(config: OpenAiProviderConfig): HttpUrl {
        val parsed = config.endpoint.trim().trimEnd('/').toHttpUrlOrNull()
            ?: throw ProviderConfigurationException(
                "Provider endpoint must be an absolute HTTP(S) URL",
            )
        if (parsed.scheme !in setOf("http", "https")) {
            throw ProviderConfigurationException(
                "Provider endpoint must use HTTP or HTTPS",
            )
        }
        if (parsed.username.isNotEmpty() || parsed.password.isNotEmpty()) {
            throw ProviderConfigurationException(
                "Provider endpoint must not contain embedded credentials",
            )
        }
        return when (config.providerType) {
            ProviderType.AZURE_OPENAI -> parsed.newBuilder()
                .encodedPath(
                    azureBasePath(parsed).ifEmpty { "/" },
                )
                .query(null)
                .addPathSegments("openai/deployments")
                .addPathSegment(config.model.trim())
                .addPathSegments("chat/completions")
                .addQueryParameter("api-version", config.apiVersion.trim())
                .build()
            ProviderType.OPENAI,
            ProviderType.CUSTOM,
            -> if (
                parsed.encodedPath.trimEnd('/').endsWith("/chat/completions")
            ) {
                parsed
            } else {
                parsed.newBuilder()
                    .encodedPath(parsed.encodedPath.trimEnd('/').removeSuffix("/responses") + "/chat/completions")
                    .build()
            }
        }
    }

    private fun Response.readBoundedBody(maxBytes: Long): String {
        val responseBody = body
            ?: throw ProviderProtocolException("Provider response body was empty")
        if (responseBody.contentLength() > maxBytes) {
            throw ProviderResponseTooLargeException(
                "Provider response exceeded $maxBytes bytes",
            )
        }
        val source = responseBody.source()
        source.request(maxBytes + 1)
        if (source.buffer.size > maxBytes) {
            throw ProviderResponseTooLargeException(
                "Provider response exceeded $maxBytes bytes",
            )
        }
        return source.readUtf8()
    }

    private class BufferedResponse(val code: Int, val text: String)

    private suspend fun Call.await(maxBytes: Long): BufferedResponse =
        suspendCancellableCoroutine { continuation ->
            continuation.invokeOnCancellation { cancel() }
            enqueue(
                object : Callback {
                    override fun onFailure(
                        call: Call,
                        e: IOException,
                    ) {
                        if (!continuation.isCancelled) {
                            continuation.resumeWithException(e)
                        }
                    }

                    override fun onResponse(
                        call: Call,
                        response: Response,
                    ) {
                        try {
                            response.use {
                                continuation.resume(BufferedResponse(it.code, it.readBoundedBody(maxBytes)))
                            }
                        } catch (error: IOException) {
                            continuation.resumeWithException(error)
                        } catch (error: OpenAiProviderException) {
                            continuation.resumeWithException(error)
                        }
                    }
                },
            )
        }

    private companion object {
        val JSON_MEDIA_TYPE = "application/json; charset=utf-8".toMediaType()
    }
}
