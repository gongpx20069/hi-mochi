package com.example.mochi_pet.platform.voice

import com.example.mochi_pet.core.settings.SpeechRuntimeConfig
import com.example.mochi_pet.core.voice.DOUBAO_DEFAULT_VOICE
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.util.Base64
import java.util.Locale
import java.util.UUID
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject
import okhttp3.Call
import okhttp3.Callback
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import okio.BufferedSource

private const val SUCCESS = 20_000_000
private val json = Json { ignoreUnknownKeys = true }

private fun doubaoRequest(path: String, resource: String, apiKey: String, body: JsonObject) =
    Request.Builder()
        .url("https://openspeech.bytedance.com/api/v3/$path")
        .header("X-Api-Key", apiKey)
        .header("X-Api-Request-Id", UUID.randomUUID().toString())
        .header("X-Api-Resource-Id", resource)
        .post(body.toString().toRequestBody("application/json".toMediaType()))

// Keep cancellation attached until the body (including the final SSE event) is consumed.
private suspend fun <T> Call.readDoubaoResponse(read: (Response) -> T): T =
    suspendCancellableCoroutine { continuation ->
        continuation.invokeOnCancellation { cancel() }
        enqueue(object : Callback {
            override fun onFailure(call: Call, e: IOException) {
                if (continuation.isActive) continuation.resumeWithException(e)
            }

            override fun onResponse(call: Call, response: Response) {
                try {
                    val value = response.use(read)
                    if (continuation.isActive) continuation.resume(value)
                } catch (error: IOException) {
                    onFailure(call, error)
                }
            }
        })
    }

@Serializable
private data class FlashResponse(val result: Transcript) {
    @Serializable
    data class Transcript(val text: String)
}

internal class DoubaoSpeechTranscriber(
    private val apiKey: String,
    private val client: OkHttpClient = OkHttpClient.Builder()
        .callTimeout(75, TimeUnit.SECONDS)
        .readTimeout(75, TimeUnit.SECONDS)
        .followRedirects(false)
        .followSslRedirects(false)
        .retryOnConnectionFailure(false)
        .build(),
) : CloudSpeechTranscriber {
    override suspend fun transcribe(pcmFile: File, locale: Locale): String = try {
        val body = buildJsonObject {
            putJsonObject("audio") {
                put("data", Base64.getEncoder().encodeToString(pcm16Wav(pcmFile)))
                put("language", speechLanguageTag(locale))
            }
            putJsonObject("request") { put("model_name", "bigmodel") }
        }
        val request = doubaoRequest("auc/bigmodel/recognize/flash", "volc.bigasr.auc_turbo", apiKey, body)
            .header("X-Api-Sequence", "-1").build()
        client.newCall(request).readDoubaoResponse { response ->
            val status = response.header("X-Api-Status-Code")?.toIntOrNull()
            if (!response.isSuccessful || status != SUCCESS) {
                throw SpeechTranscriptionException(
                    "Doubao recognition failed. Check the API key and Flash recognition access.",
                    retryable = if (response.isSuccessful) status != null && status in 55_000_000..55_999_999
                        else response.code in listOf(408, 429) || response.code >= 500,
                )
            }
            val source = response.body.source()
            if (source.request(262_145)) invalidTranscript()
            val transcript = try {
                json.decodeFromString<FlashResponse>(source.readUtf8()).result.text.trim()
            } catch (_: SerializationException) {
                invalidTranscript()
            }
            if (transcript.isEmpty()) throw SpeechTranscriptionException(
                "Doubao returned an empty transcript.", retryable = false, noMatch = true,
            )
            if (transcript.length > MAX_TRANSCRIPT_CHARS) invalidTranscript()
            transcript
        }
    } catch (error: SpeechTranscriptionException) {
        throw error
    } catch (_: IOException) {
        throw SpeechTranscriptionException("Cannot connect to Doubao Speech.", retryable = true)
    }

    private fun invalidTranscript(): Nothing =
        throw SpeechTranscriptionException("Doubao returned an invalid or empty transcript.", retryable = false)
}

internal suspend fun synthesizeDoubao(
    client: OkHttpClient,
    config: SpeechRuntimeConfig.Doubao,
    text: String,
): ByteArray {
    val body = buildJsonObject {
        putJsonObject("req_params") {
            put("text", text)
            put("speaker", config.voice.ifBlank { DOUBAO_DEFAULT_VOICE })
            putJsonObject("audio_params") {
                put("format", "pcm")
                put("sample_rate", SYNTHESIS_SAMPLE_RATE)
            }
        }
    }
    val request = doubaoRequest("tts/unidirectional/sse", "seed-tts-2.0", config.apiKey, body)
        .header("Accept", "text/event-stream").build()
    return try {
        client.newCall(request).readDoubaoResponse { response ->
            if (!response.isSuccessful) {
                throw SpeechSynthesisException(synthesisHttpFailure(response.code), httpStatus = response.code)
            }
            readDoubaoAudio(response.body.source())
        }
    } catch (error: SpeechSynthesisException) {
        throw error
    } catch (_: IOException) {
        throw SpeechSynthesisException(SynthesisFailure.NETWORK)
    }
}

@Serializable
private data class DoubaoFrame(val code: Int, val data: String? = null)

internal fun readDoubaoAudio(source: BufferedSource): ByteArray {
    fun invalid(reason: SynthesisAudioFailure): Nothing =
        throw SpeechSynthesisException(SynthesisFailure.INVALID_AUDIO, audioFailure = reason)

    val pcm = ByteArrayOutputStream()
    var remaining = MAX_SYNTHESIS_AUDIO_BYTES * 2L
    while (!source.exhausted()) {
        val newline = source.indexOf('\n'.code.toByte(), 0, remaining)
        if (newline == -1L && source.buffer.size >= remaining) invalid(SynthesisAudioFailure.SIZE_LIMIT)
        remaining -= if (newline < 0) source.buffer.size else newline + 1
        val line = source.readUtf8Line() ?: break
        if (!line.startsWith("data:")) continue
        val frame = try {
            json.decodeFromString<DoubaoFrame>(line.removePrefix("data:"))
        } catch (_: SerializationException) {
            invalid(SynthesisAudioFailure.INVALID_JSON)
        }
        when (frame.code) {
            SUCCESS -> return pcm.toByteArray()
            0 -> {
                val encoded = frame.data ?: continue
                val bytes = try {
                    Base64.getDecoder().decode(encoded)
                } catch (_: IllegalArgumentException) {
                    invalid(SynthesisAudioFailure.INVALID_BASE64)
                }
                if (pcm.size() + bytes.size > MAX_SYNTHESIS_AUDIO_BYTES) invalid(SynthesisAudioFailure.SIZE_LIMIT)
                pcm.write(bytes)
            }
            else -> throw SpeechSynthesisException(SynthesisFailure.REJECTED, providerCode = frame.code)
        }
    }
    invalid(SynthesisAudioFailure.EARLY_CLOSE)
}
