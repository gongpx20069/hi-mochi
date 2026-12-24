package com.example.mochi_workbuddy

import java.io.Closeable
import java.util.Base64
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.serialization.json.*
import okhttp3.*
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest

internal class WorkBuddyRelayFixture : Closeable {
    private val server = MockWebServer()
    val connections = AtomicInteger()
    val disconnections = AtomicInteger()
    val grants = AtomicInteger()
    val publishes = AtomicInteger()
    val publishedMethods = ConcurrentLinkedQueue<String>()
    private val subscriptions = AtomicInteger()
    @Volatile var ignoreSubscription = 0
    @Volatile var rejectSubscribe = false
    @Volatile var publishFailure: MockResponse? = null
    @Volatile var credentialsFailure: MockResponse? = null
    @Volatile var desktopSuccess = true
    @Volatile var deviceAllowed = true
    @Volatile var result: JsonElement = JsonArray(emptyList())
    val credentials = buildJsonObject {
        val key = Base64.getEncoder().encodeToString(ByteArray(32) { (it + 1).toByte() })
        put("keyVersion", "v1"); put("connectToken", "fixture"); put("publishToken", "fixture")
        put("cfWsUrl", "wss://www.workbuddy.cn/socket")
        put("apisixPublishUrl", "https://www.workbuddy.cn/publish")
        for (name in listOf("encryptionKeys", "signingKeys")) putJsonObject(name) {
            put("executor:pc", key); put("reply:#me", key)
        }
    }
    private val codec = WorkBuddyEnvelope(credentials)
    private val subscribers = java.util.concurrent.ConcurrentHashMap<String, WebSocket>()
    val client = OkHttpClient.Builder().retryOnConnectionFailure(false).addInterceptor { chain ->
        chain.proceed(chain.request().newBuilder().url(server.url(chain.request().url.encodedPath)).build())
    }.build()

    init {
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse = when (request.path) {
                "/console/as/conversation-sync/devices/online" -> MockResponse().setBody(
                    """{"data":{"devices":[{"deviceType":"local","deviceId":"pc","remoteViewFlag":${if (deviceAllowed) 1 else 0}}]}}""")
                "/edge-cloud/credentials" -> {
                    grants.incrementAndGet()
                    credentialsFailure ?: MockResponse().setBody(buildJsonObject { put("data", credentials) }.toString())
                }
                "/socket" -> MockResponse().withWebSocketUpgrade(object : WebSocketListener() {
                    override fun onOpen(webSocket: WebSocket, response: Response) {
                        connections.incrementAndGet()
                    }
                    override fun onMessage(webSocket: WebSocket, text: String) {
                        val frame = Json.parseToJsonElement(text).jsonObject
                        val subscription = frame["subscribe"]?.jsonObject?.text("channel")
                        if (subscription != null && subscriptions.incrementAndGet() == ignoreSubscription) return
                        if (subscription != null && !rejectSubscribe) subscribers[subscription] = webSocket
                        frame["unsubscribe"]?.jsonObject?.text("channel")?.let(subscribers::remove)
                        webSocket.send(buildJsonObject {
                            put("id", frame.getValue("id"))
                            if (subscription != null && rejectSubscribe) putJsonObject("error") { put("code", 103) }
                        }.toString())
                    }
                    override fun onClosed(webSocket: WebSocket, code: Int, reason: String) { disconnections.incrementAndGet() }
                    override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) { disconnections.incrementAndGet() }
                })
                "/publish" -> {
                    publishes.incrementAndGet()
                    publishFailure ?: run {
                        val data = Json.parseToJsonElement(request.body.readUtf8()).jsonObject.getValue("data").jsonObject
                        val payload = Json.parseToJsonElement(codec.decode(data, "executor:pc").decodeToString()).jsonObject
                        publishedMethods += requireNotNull(payload.text("type"))
                        val reply = requireNotNull(payload.text("replyChannel"))
                        checkNotNull(subscribers[reply]).send(buildJsonObject {
                            putJsonObject("push") {
                                put("channel", reply)
                                putJsonObject("pub") {
                                    put("data", codec.encode(buildJsonObject {
                                        put("success", desktopSuccess); put("result", result)
                                    }, reply, "pc"))
                                }
                            }
                        }.toString())
                        MockResponse().setBody("{}")
                    }
                }
                else -> MockResponse().setResponseCode(404)
            }
        }
    }

    override fun close() {
        server.shutdown()
        client.connectionPool.evictAll()
        client.dispatcher.executorService.shutdown()
    }
}
