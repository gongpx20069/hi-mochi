package com.example.mochi_workbuddy

import java.util.Base64
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.*
import okhttp3.*
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import org.junit.Assert.*
import org.junit.Test

class WorkBuddyChannelTest {
    @Test fun `subscribes before publish and accepts authenticated reply before HTTP acknowledgement without replay`() = runBlocking {
        val server = MockWebServer()
        val key = Base64.getEncoder().encodeToString(ByteArray(32) { (it + 1).toByte() })
        val credentials = buildJsonObject {
            put("keyVersion", "v1"); put("connectToken", "fixture"); put("publishToken", "fixture")
            put("cfWsUrl", "wss://www.workbuddy.cn/socket")
            put("apisixPublishUrl", "https://www.workbuddy.cn/publish")
            for (name in listOf("encryptionKeys", "signingKeys")) putJsonObject(name) {
                put("executor:pc", key); put("reply:#me", key)
            }
        }
        val codec = WorkBuddyEnvelope(credentials)
        var socket: WebSocket? = null
        var subscribed = ""
        val published = AtomicInteger()
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                if (request.path == "/socket") return MockResponse().withWebSocketUpgrade(object : WebSocketListener() {
                    override fun onOpen(webSocket: WebSocket, response: Response) { socket = webSocket }
                    override fun onMessage(webSocket: WebSocket, text: String) {
                        val frame = Json.parseToJsonElement(text).jsonObject
                        frame["subscribe"]?.jsonObject?.text("channel")?.let { subscribed = it }
                        webSocket.send(buildJsonObject { put("id", frame.getValue("id")) }.toString())
                    }
                })
                check(request.path == "/publish")
                published.incrementAndGet()
                val data = Json.parseToJsonElement(request.body.readUtf8()).jsonObject.getValue("data").jsonObject
                val payload = Json.parseToJsonElement(codec.decode(data, "executor:pc").decodeToString()).jsonObject
                check(subscribed == payload.text("replyChannel"))
                if (published.get() == 1) {
                    socket!!.send(buildJsonObject {
                        putJsonObject("push") {
                            put("channel", subscribed)
                            putJsonObject("pub") {
                                put("data", codec.encode(buildJsonObject {
                                    put("success", true); put("result", "from desktop")
                                }, subscribed, "pc"))
                            }
                        }
                    }.toString())
                    return MockResponse().setBody("{}")
                }
                return MockResponse().setResponseCode(503).setHeader("Retry-After", "0")
            }
        }
        val client = OkHttpClient.Builder().retryOnConnectionFailure(false).addInterceptor { chain ->
            chain.proceed(chain.request().newBuilder().url(server.url(chain.request().url.encodedPath)).build())
        }.build()
        val channel = WorkBuddyChannel(client, credentials, "me", "android", "pc")
        try {
            channel.connect()
            assertEquals(JsonPrimitive("from desktop"), channel.request("wb:conversations:list", buildJsonArray {}))
            assertTrue(runCatching {
                channel.request("wb:conversations:sendPrompt", buildJsonArray {})
            }.exceptionOrNull() is RemoteFailure)
            assertEquals(2, published.get())
        } finally {
            channel.close()
            server.shutdown()
            client.connectionPool.evictAll()
            client.dispatcher.executorService.shutdown()
        }
    }
}
