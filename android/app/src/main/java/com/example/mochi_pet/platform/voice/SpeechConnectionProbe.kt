package com.example.mochi_pet.platform.voice

import com.example.mochi_pet.core.agent.llm.*
import com.example.mochi_pet.core.diagnostics.safeProviderMessage
import com.example.mochi_pet.core.settings.SpeechRuntimeConfig
import java.io.IOException
import java.time.Clock
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.*
import okhttp3.*

internal class SpeechConnectionProbe(
    private val client: OkHttpClient = OkHttpClient.Builder().callTimeout(12, TimeUnit.SECONDS)
        .connectTimeout(10, TimeUnit.SECONDS).readTimeout(12, TimeUnit.SECONDS)
        .followRedirects(false).followSslRedirects(false).build(),
) {
    suspend fun check(config: SpeechRuntimeConfig): String = when (config) {
        is SpeechRuntimeConfig.System -> "System speech must be checked on the device."
        is SpeechRuntimeConfig.Azure -> azure(config)
        is SpeechRuntimeConfig.Doubao ->
            "Doubao key loaded locally. Authentication and speech were not tested. Try microphone input or a voice preview."
        is SpeechRuntimeConfig.IFlytek -> iFlytek(config)
    }

    private suspend fun azure(config: SpeechRuntimeConfig.Azure): String = suspendCancellableCoroutine { continuation ->
        val synthesis = azureSynthesisUrl(config.endpoint)
        val url = synthesis.newBuilder().encodedPath(synthesis.encodedPath.removeSuffix("/v1") + "/voices/list").build()
        val call = client.newCall(Request.Builder().url(url).header("Ocp-Apim-Subscription-Key", config.apiKey).build())
        continuation.invokeOnCancellation { call.cancel() }
        call.enqueue(object : Callback {
            override fun onFailure(call: Call, e: IOException) {
                if (continuation.isActive) continuation.resumeWithException(ProviderNetworkException("Speech network request failed", e))
            }
            override fun onResponse(call: Call, response: Response) {
                try {
                    response.use {
                        if (!it.isSuccessful) throw failure(it, listOf(config.apiKey))
                        val source = it.body.source()
                        if (source.request(2_097_153)) throw ProviderResponseTooLargeException("Speech voice catalog is too large")
                        val text = source.readUtf8()
                        try { parseAzureVoices(text) } catch (_: IOException) {
                            throw ProviderProtocolException("Speech voice catalog was invalid")
                        }
                    }
                    if (continuation.isActive) continuation.resume(
                        "Azure voice catalog authentication succeeded. Speech recognition, synthesis, playback and their quotas are not tested.")
                } catch (error: IOException) {
                    if (continuation.isActive) continuation.resumeWithException(ProviderNetworkException("Speech response could not be read", error))
                } catch (error: OpenAiProviderException) {
                    if (continuation.isActive) continuation.resumeWithException(error)
                }
            }
        })
    }

    private suspend fun iFlytek(config: SpeechRuntimeConfig.IFlytek): String = suspendCancellableCoroutine { continuation ->
        val finished = java.util.concurrent.atomic.AtomicBoolean()
        val socket = client.newWebSocket(
            Request.Builder().url(iFlytekSignedUrl(config.apiKey, config.apiSecret, Clock.systemUTC())).build(),
            object : WebSocketListener() {
                override fun onOpen(webSocket: WebSocket, response: Response) {
                    if (!finished.compareAndSet(false, true)) { webSocket.cancel(); return }
                    webSocket.cancel()
                    if (continuation.isActive) continuation.resume(
                        "iFlytek signed connection succeeded. AppID, service entitlement, recognition and synthesis are not tested; no audio was sent.")
                }
                override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                    if (!finished.compareAndSet(false, true) || !continuation.isActive) { response?.close(); return }
                    val error = try {
                        response?.use { failure(it, listOf(config.appId, config.apiKey, config.apiSecret)) }
                            ?: ProviderNetworkException("Speech network request failed", t)
                    } catch (error: IOException) {
                        ProviderNetworkException("Speech response could not be read", error)
                    }
                    if (continuation.isActive) continuation.resumeWithException(error)
                }
            },
        )
        continuation.invokeOnCancellation { socket.cancel() }
    }

    private fun failure(response: Response, secrets: List<String>): ProviderHttpException {
        val source = response.body.source()
        source.request(8193)
        val text = source.readUtf8(minOf(source.buffer.size, 8192))
        val payload = try { Json.parseToJsonElement(text) as? JsonObject } catch (_: SerializationException) { null }
        val error = payload?.get("error") as? JsonObject ?: payload
        val message = (error?.get("message") as? JsonPrimitive)?.contentOrNull
        val code = com.example.mochi_pet.core.diagnostics.safeProviderCode(
            (error?.get("code") as? JsonPrimitive)?.contentOrNull, secrets)
        return ProviderHttpException(response.code,
            safeProviderMessage(message, secrets) ?: "Speech provider returned HTTP ${response.code}",
            errorCode = code)
    }
}
