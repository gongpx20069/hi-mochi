package com.example.mochi_pet.platform.voice

import com.example.mochi_pet.core.settings.SpeechRuntimeConfig
import java.io.File
import java.util.Base64
import java.util.Locale
import java.util.UUID
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import okio.Buffer
import org.junit.Assert.*
import org.junit.Test

class DoubaoSpeechTest {
    private val config = SpeechRuntimeConfig.Doubao("fixture-key")

    @Test fun `Flash recognition uploads WAV with new authentication and retries only transient failures`() = runBlocking {
        MockWebServer().use { server ->
            server.start()
            val transcriber = DoubaoSpeechTranscriber(config.apiKey, client(server))
            val file = File("build", "doubao-${UUID.randomUUID()}.pcm")
            val pcm = byteArrayOf(1, 2, 3, 4)
            file.writeBytes(pcm)
            try {
                server.enqueue(MockResponse().setHeader("X-Api-Status-Code", "20000000")
                    .setBody("""{"result":{"text":" hello "}}"""))
                assertEquals("hello", transcriber.transcribe(file, Locale.US))
                val request = server.takeRequest()
                request.checkAuth("volc.bigasr.auc_turbo")
                assertEquals("/api/v3/auc/bigmodel/recognize/flash", request.path)
                assertEquals("-1", request.getHeader("X-Api-Sequence"))
                val body = Json.parseToJsonElement(request.body.readUtf8()).jsonObject
                val audio = body.getValue("audio").jsonObject
                assertEquals("en-US", audio.getValue("language").jsonPrimitive.content)
                val wav = Base64.getDecoder().decode(audio.getValue("data").jsonPrimitive.content)
                assertEquals("RIFF", String(wav, 0, 4))
                assertArrayEquals(pcm, wav.copyOfRange(44, wav.size))

                server.enqueue(MockResponse().setHeader("X-Api-Status-Code", "20000000")
                    .setBody("""{"result":{"text":" "}}"""))
                val noMatch = assertThrows(SpeechTranscriptionException::class.java) {
                    runBlocking { transcriber.transcribe(file, Locale.US) }
                }
                assertTrue(noMatch.noMatch)
                assertFalse(noMatch.retryable)

                for ((code, retry) in listOf(55000031 to true, 45000001 to false, 20000000 to false)) {
                    server.enqueue(MockResponse().setHeader("X-Api-Status-Code", code).setBody("private message"))
                    val error = assertThrows(SpeechTranscriptionException::class.java) {
                        runBlocking { transcriber.transcribe(file, Locale.CHINA) }
                    }
                    assertEquals(retry, error.retryable)
                    assertFalse(error.noMatch)
                    assertFalse(error.message!!.contains("private"))
                }
            } finally {
                file.delete()
            }
        }
    }

    @Test fun `synthesis consumes bounded SSE audio and metadata through the terminal event`() = runBlocking {
        MockWebServer().use { server ->
            server.start()
            val synthesizer = CloudSpeechSynthesizer(client(server))
            server.enqueue(MockResponse().setChunkedBody(
                """event: 352
                    |data: {"code":0,"data":"AQI="}
                    |
                    |event: 351
                    |data: {"code":0,"data":null,"sentence":{}}
                    |
                    |event: 352
                    |data: {"code":0,"data":"AwQ="}
                    |
                    |event: 152
                    |data: {"code":20000000,"data":null}
                """.trimMargin(), 5))
            assertArrayEquals(byteArrayOf(1, 2, 3, 4),
                synthesizer.synthesize(config.copy(voice = "custom_voice"), "hi", Locale.US))
            val request = server.takeRequest()
            request.checkAuth("seed-tts-2.0")
            assertEquals("/api/v3/tts/unidirectional/sse", request.path)
            val params = Json.parseToJsonElement(request.body.readUtf8()).jsonObject.getValue("req_params").jsonObject
            assertEquals("custom_voice", params.getValue("speaker").jsonPrimitive.content)
            val audio = params.getValue("audio_params").jsonObject
            assertEquals("pcm", audio.getValue("format").jsonPrimitive.content)
            assertEquals("16000", audio.getValue("sample_rate").jsonPrimitive.content)
        }
    }

    @Test fun `invalid frames and early close never play partial speech or leak provider text`() {
        for ((data, reason) in listOf(
            """{"code":0,"data":"AQI="}""" to SynthesisAudioFailure.EARLY_CLOSE,
            """{"code":0,"data":"?"}""" to SynthesisAudioFailure.INVALID_BASE64,
            "private message" to SynthesisAudioFailure.INVALID_JSON,
        )) {
            val error = assertThrows(SpeechSynthesisException::class.java) {
                readDoubaoAudio(Buffer().writeUtf8("data: $data\n"))
            }
            assertEquals(reason, error.audioFailure)
            assertFalse(error.message!!.contains("private"))
        }
        val error = assertThrows(SpeechSynthesisException::class.java) {
            readDoubaoAudio(Buffer().writeUtf8("data: {\"code\":45000000,\"message\":\"private\"}\n"))
        }
        assertEquals(SynthesisFailure.REJECTED, error.failure)
        assertFalse(error.safeDiagnostic().contains("private"))
    }

    @Test fun `cancellation releases the in flight synthesis call`() = runBlocking {
        MockWebServer().use { server ->
            server.start()
            server.enqueue(MockResponse().setBody("data: {}\n").setBodyDelay(2, TimeUnit.SECONDS))
            val client = client(server)
            val call = async { CloudSpeechSynthesizer(client).synthesize(config, "hello", Locale.US) }
            withContext(Dispatchers.IO) { assertNotNull(server.takeRequest(2, TimeUnit.SECONDS)) }
            val networkCall = client.dispatcher.runningCalls().single()
            call.cancelAndJoin()
            assertTrue(networkCall.isCanceled())
        }
    }

    private fun client(server: MockWebServer) = OkHttpClient.Builder()
        .addInterceptor { chain ->
            val request = chain.request()
            require(request.url.isHttps && request.url.host == "openspeech.bytedance.com")
            chain.proceed(request.newBuilder().url(server.url(request.url.encodedPath)).build())
        }.build()

    private fun RecordedRequest.checkAuth(resource: String) {
        assertEquals("fixture-key", getHeader("X-Api-Key"))
        assertEquals(resource, getHeader("X-Api-Resource-Id"))
        assertNotNull(UUID.fromString(getHeader("X-Api-Request-Id")))
        assertNull(getHeader("X-Api-App-Key"))
        assertNull(getHeader("X-Api-App-Id"))
        assertNull(getHeader("X-Api-Access-Key"))
        assertFalse(body.clone().readUtf8().contains("fixture-key"))
    }
}
