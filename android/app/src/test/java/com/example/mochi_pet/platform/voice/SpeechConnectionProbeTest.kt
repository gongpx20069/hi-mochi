package com.example.mochi_pet.platform.voice

import com.example.mochi_pet.core.agent.llm.ProviderHttpException
import com.example.mochi_pet.core.settings.SpeechRuntimeConfig
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.*
import okhttp3.OkHttpClient
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.Assert.*
import org.junit.Test

class SpeechConnectionProbeTest {
    @Test fun `Azure checks voice catalog without sending audio and reports only partial verification`() = runBlocking {
        MockWebServer().use { server ->
            server.start()
            server.enqueue(MockResponse().setBody("""[{"ShortName":"en-US-JennyNeural","Locale":"en-US"}]"""))
            val result = probe(server).check(SpeechRuntimeConfig.Azure("https://eastus.stt.speech.microsoft.com", "fixture-secret"))
            val request = server.takeRequest(1, TimeUnit.SECONDS)!!
            assertEquals("GET", request.method)
            assertEquals("/cognitiveservices/voices/list", request.path)
            assertEquals(0L, request.body.size)
            assertTrue(result.contains("are not tested"))
        }
    }

    @Test fun `speech exposes status code and safe provider message without credentials`() = runBlocking {
        MockWebServer().use { server ->
            server.start()
            server.enqueue(MockResponse().setResponseCode(401).setBody(
                """{"error":{"code":"AuthenticationFailure","message":"Invalid fixture-secret; https://example.test?token=fixture"}}"""))
            val error = assertThrows(ProviderHttpException::class.java) {
                runBlocking { probe(server).check(SpeechRuntimeConfig.Azure("https://eastus.stt.speech.microsoft.com", "fixture-secret")) }
            }
            assertEquals(401, error.statusCode)
            assertEquals("AuthenticationFailure", error.errorCode)
            assertFalse(error.message!!.contains("fixture-secret"))
            assertFalse(error.message!!.contains("example.test"))
        }
    }

    @Test fun `iFlytek signed handshake sends no frames and never claims AppID or speech is verified`() = runBlocking {
        MockWebServer().use { server ->
            server.start()
            var frames = 0
            server.enqueue(MockResponse().withWebSocketUpgrade(object : WebSocketListener() {
                override fun onMessage(webSocket: WebSocket, text: String) { frames++ }
            }))
            val result = withTimeout(5_000) {
                probe(server).check(SpeechRuntimeConfig.IFlytek("fixture-app", "fixture-key", "fixture-secret"))
            }
            assertTrue(result.contains("AppID, service entitlement, recognition and synthesis are not tested"))
            assertEquals(0, frames)
        }
    }

    @Test fun `cancelled authentication releases its network request`() = runBlocking {
        MockWebServer().use { server ->
            server.start()
            server.enqueue(MockResponse().setBody("[]").setBodyDelay(2, TimeUnit.SECONDS))
            val call = async {
                probe(server).check(SpeechRuntimeConfig.Azure("https://eastus.stt.speech.microsoft.com", "fixture-secret"))
            }
            withContext(Dispatchers.IO) { assertNotNull(server.takeRequest(2, TimeUnit.SECONDS)) }
            call.cancelAndJoin()
            assertTrue(call.isCancelled)
        }
    }

    @Test fun `malformed catalog is a protocol failure not a missing network response`() {
        MockWebServer().use { server ->
            server.start()
            server.enqueue(MockResponse().setBody("not a voice catalog"))
            assertThrows(com.example.mochi_pet.core.agent.llm.ProviderProtocolException::class.java) {
                runBlocking { probe(server).check(SpeechRuntimeConfig.Azure("https://eastus.stt.speech.microsoft.com", "fixture")) }
            }
        }
    }

    private fun probe(server: MockWebServer) = SpeechConnectionProbe(OkHttpClient.Builder()
        .followRedirects(false)
        .addInterceptor { chain ->
            chain.proceed(chain.request().newBuilder().url(server.url(chain.request().url.encodedPath)).build())
        }.build())
}
