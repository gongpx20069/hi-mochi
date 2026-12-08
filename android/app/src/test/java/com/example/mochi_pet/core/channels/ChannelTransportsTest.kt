package com.example.mochi_pet.core.channels

import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import okhttp3.OkHttpClient
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.SocketPolicy
import okio.ByteString
import okio.ByteString.Companion.toByteString
import org.junit.Assert.*
import org.junit.Test

class ChannelTransportsTest {
    private val client = OkHttpClient()
    private val credentials = ChannelCredentials("fixture-account", "fixture-secret", "fixture-token")

    @Test fun `Feishu binary multipart event is acknowledged only after durable admission`() = runBlocking {
        MockWebServer().use { server ->
            val accepted = CompletableDeferred<ChannelInbound>()
            val commit = CompletableDeferred<Unit>()
            val ack = CompletableDeferred<FeishuFrame>()
            val payload = feishuEvent().toString().toByteArray()
            val first = FeishuFrame(seq = 9, log = 10, service = 12, method = 1,
                headers = mapOf("type" to "event", "message_id" to "event-1", "sum" to "2", "seq" to "0"),
                payload = payload.copyOfRange(0, 20))
            server.enqueue(MockResponse().setBody(buildJsonObject {
                put("code", 0)
                put("data", buildJsonObject { put("URL", "${server.url("/stream")}?service_id=12") })
            }.toString()))
            server.enqueue(MockResponse().withWebSocketUpgrade(object : WebSocketListener() {
                override fun onOpen(webSocket: WebSocket, response: Response) {
                    webSocket.send(first.encode().toByteString())
                    webSocket.send(first.copy(headers = first.headers + ("seq" to "1"),
                        payload = payload.copyOfRange(20, payload.size)).encode().toByteString())
                }
                override fun onMessage(webSocket: WebSocket, bytes: ByteString) {
                    val frame = FeishuFrame.decode(bytes.toByteArray())
                    if (frame.method == 1L) ack.complete(frame)
                }
            }))
            val receiver = async(Dispatchers.Default) {
                FeishuChannel(client, server.url("/")).receive(connection(ChannelKind.FEISHU), credentials, {
                    accepted.complete(it); commit.await()
                })
            }
            try {
                assertEquals("hello owner", withTimeout(5000) { accepted.await() }.text)
                assertFalse(ack.isCompleted)
                commit.complete(Unit)
                val response = withTimeout(5000) { ack.await() }
                assertEquals(200, parseObject(response.payload.decodeToString()).number("code"))
                assertEquals(9L, response.seq)
                val bootstrap = server.takeRequest(2, TimeUnit.SECONDS)!!
                assertEquals("/callback/ws/endpoint", bootstrap.path)
                assertEquals("fixture-account", parseObject(bootstrap.body.readUtf8()).string("AppID"))
            } finally { receiver.cancelAndJoin() }
        }
    }

    @Test fun `DingTalk system ping and robot callback use official JSON acknowledgements`() = runBlocking {
        MockWebServer().use { server ->
            val accepted = CompletableDeferred<ChannelInbound>()
            val commit = CompletableDeferred<Unit>()
            val pong = CompletableDeferred<JsonObject>()
            val ack = CompletableDeferred<JsonObject>()
            val ready = CompletableDeferred<Unit>()
            server.enqueue(MockResponse().setBody(buildJsonObject {
                put("endpoint", server.url("/stream").toString()); put("ticket", "fixture-ticket")
            }.toString()))
            server.enqueue(MockResponse().withWebSocketUpgrade(object : WebSocketListener() {
                override fun onOpen(webSocket: WebSocket, response: Response) {
                    webSocket.send("""{"type":"SYSTEM","headers":{"topic":"ping","messageId":"ping-1"},"data":"{}"}""")
                    webSocket.send(dingEnvelope(dingEvent(server.url("/reply").toString())).toString())
                }
                override fun onMessage(webSocket: WebSocket, text: String) {
                    val value = parseObject(text)
                    if (value.obj("headers").string("messageId") == "ping-1") pong.complete(value) else ack.complete(value)
                }
            }))
            val receiver = async(Dispatchers.Default) {
                DingTalkChannel(client, server.url("/")).receive(connection(ChannelKind.DINGTALK), credentials,
                    { accepted.complete(it); commit.await() }, { ready.complete(Unit) })
            }
            try {
                withTimeout(5000) { ready.await(); accepted.await(); pong.await() }
                assertFalse(ack.isCompleted)
                commit.complete(Unit)
                assertEquals(200, withTimeout(5000) { ack.await() }.number("code"))
                val bootstrap = server.takeRequest(2, TimeUnit.SECONDS)!!
                assertEquals("/v1.0/gateway/connections/open", bootstrap.path)
                assertEquals("fixture-secret", parseObject(bootstrap.body.readUtf8()).string("clientSecret"))
                assertEquals("fixture-ticket", server.takeRequest(2, TimeUnit.SECONDS)!!.requestUrl!!.queryParameter("ticket"))
            } finally { receiver.cancelAndJoin() }
        }
    }

    @Test fun `failed durable DingTalk admission terminates without success ACK`() = runBlocking {
        MockWebServer().use { server ->
            val ack = CompletableDeferred<String>()
            server.enqueue(MockResponse().setBody("""{"endpoint":"${server.url("/stream")}","ticket":"fixture"}"""))
            server.enqueue(MockResponse().withWebSocketUpgrade(object : WebSocketListener() {
                override fun onOpen(webSocket: WebSocket, response: Response) {
                    webSocket.send(dingEnvelope(dingEvent(server.url("/reply").toString())).toString())
                }
                override fun onMessage(webSocket: WebSocket, text: String) { ack.complete(text) }
            }))
            val result = withTimeout(5000) {
                runCatching {
                    DingTalkChannel(client, server.url("/")).receive(connection(ChannelKind.DINGTALK), credentials,
                        { error("Fixture durable admission failure") })
                }
            }
            assertTrue(result.isFailure)
            assertFalse(ack.isCompleted)
        }
    }

    @Test fun `all transports reject groups non-owners and self or bot events`() {
        val feishu = FeishuChannel(client)
        val fs = connection(ChannelKind.FEISHU)
        assertNotNull(feishu.decodeInbound(fs, feishuEvent()))
        assertNull(feishu.decodeInbound(fs, feishuEvent(chatType = "group")))
        assertNull(feishu.decodeInbound(fs, feishuEvent(owner = "stranger")))
        assertNull(feishu.decodeInbound(fs, feishuEvent(senderType = "app")))
        val ding = DingTalkChannel(client)
        val dt = connection(ChannelKind.DINGTALK)
        val event = dingEvent("https://oapi.dingtalk.com/robot/sendBySession?session=fixture")
        assertNotNull(ding.decodeInbound(dt, event))
        assertNull(ding.decodeInbound(dt, event.changed("conversationType", "2")))
        assertNull(ding.decodeInbound(dt, event.changed("senderStaffId", "stranger")))
        assertNull(ding.decodeInbound(dt, event.changed("senderId", "fixture-bot")))
        val wechat = WeChatChannel(client)
        val wx = connection(ChannelKind.WECHAT)
        assertNotNull(wechat.decodeInbound(wx, weChatEvent()))
        assertNull(wechat.decodeInbound(wx, weChatEvent().changed("group_id", "group")))
        assertNull(wechat.decodeInbound(wx, weChatEvent().changed("from_user_id", "stranger")))
        assertNull(wechat.decodeInbound(wx, JsonObject(weChatEvent() + ("message_type" to JsonPrimitive(2)))))
    }

    @Test fun `Feishu authenticates then sends one reply to the exact original message`() = runBlocking {
        MockWebServer().use { server ->
            server.enqueue(MockResponse().setBody("""{"code":0,"tenant_access_token":"fixture-access"}"""))
            server.enqueue(MockResponse().setBody("""{"code":0,"data":{}}"""))
            FeishuChannel(client, server.url("/")).send(connection(ChannelKind.FEISHU), credentials, inbound(), "reply")
            assertEquals("/open-apis/auth/v3/tenant_access_token/internal", server.takeRequest().path)
            val sent = server.takeRequest()
            assertEquals("/open-apis/im/v1/messages/message-1/reply", sent.path)
            assertEquals("Bearer fixture-access", sent.getHeader("Authorization"))
            assertEquals("reply", parseObject(parseObject(sent.body.readUtf8()).string("content")).string("text"))
            assertEquals(2, server.requestCount)
        }
    }

    @Test fun `POSTs are not retried even on retry-after zero and never follow redirects`() = runBlocking {
        for (status in listOf(307, 408, 503)) {
            MockWebServer().use { server ->
                server.enqueue(MockResponse().setResponseCode(status)
                    .setHeader("Retry-After", "0").setHeader("Location", server.url("/leak")))
                server.enqueue(MockResponse().setBody("""{"errcode":0}"""))
                val result = runCatching {
                    DingTalkChannel(client, server.url("/")).send(connection(ChannelKind.DINGTALK), credentials,
                        inbound().copy(replyContext = server.url("/reply").toString()), "reply")
                }
                assertEquals(status, (result.exceptionOrNull() as ChannelTransportException).status)
                assertEquals(1, server.requestCount)
            }
        }
    }

    @Test fun `reply URL and owner fences reject before any network dispatch`() = runBlocking {
        MockWebServer().use { server ->
            val ding = DingTalkChannel(client, server.url("/"))
            assertTrue(runCatching {
                ding.send(connection(ChannelKind.DINGTALK), credentials,
                    inbound().copy(replyContext = "https://attacker.invalid/secret"), "reply")
            }.isFailure)
            assertTrue(runCatching {
                ding.send(connection(ChannelKind.DINGTALK), credentials,
                    inbound().copy(senderId = "stranger", replyContext = server.url("/reply").toString()), "reply")
            }.isFailure)
            assertTrue(runCatching {
                ding.send(connection(ChannelKind.DINGTALK), credentials, inbound(), "界".repeat(2000))
            }.isFailure)
            assertEquals(0, server.requestCount)
        }
    }

    @Test fun `WeChat polls with token preserves cursor on admission failure and sends context once`() = runBlocking {
        MockWebServer().use { server ->
            val transport = WeChatChannel(client, server.url("/"), true)
            val update = """{"ret":0,"msgs":[${weChatEvent()}],"get_updates_buf":"cursor-next"}"""
            server.enqueue(MockResponse().setBody(update))
            assertTrue(runCatching {
                transport.receive(connection(ChannelKind.WECHAT), credentials, { error("fixture admission failure") })
            }.isFailure)
            val poll = server.takeRequest()
            assertEquals("/ilink/bot/getupdates", poll.path)
            assertEquals("Bearer fixture-token", poll.getHeader("Authorization"))
            assertEquals("ilink_bot_token", poll.getHeader("AuthorizationType"))
            assertEquals("", parseObject(poll.body.readUtf8()).string("get_updates_buf"))
            server.enqueue(MockResponse().setBody(update))
            assertTrue(runCatching {
                transport.receive(connection(ChannelKind.WECHAT), credentials, { error("fixture admission failure") })
            }.isFailure)
            assertEquals("", parseObject(server.takeRequest().body.readUtf8()).string("get_updates_buf"))
            server.enqueue(MockResponse().setBody("""{"ret":0}"""))
            transport.send(connection(ChannelKind.WECHAT), credentials,
                inbound().copy(conversationId = "fixture-owner", replyContext = "fixture-context"), "reply")
            val sent = server.takeRequest()
            assertEquals("/ilink/bot/sendmessage", sent.path)
            val message = parseObject(sent.body.readUtf8()).obj("msg")
            assertEquals("fixture-owner", message.string("to_user_id"))
            assertEquals("fixture-context", message.string("context_token"))
        }
    }

    @Test fun `WeChat expired token never reports connected`() = runBlocking {
        MockWebServer().use { server ->
            var ready = false
            server.enqueue(MockResponse().setBody("""{"ret":-14,"errcode":-14}"""))
            val result = runCatching {
                WeChatChannel(client, server.url("/"), true).receive(connection(ChannelKind.WECHAT), credentials,
                    { fail("Unexpected admission") }, { ready = true })
            }

            assertEquals(-14, (result.exceptionOrNull() as ChannelTransportException).status)
            assertFalse(ready)
        }
    }

    @Test fun `cancelling WeChat long poll cancels the underlying HTTP call promptly`() = runBlocking {
        MockWebServer().use { server ->
            server.enqueue(MockResponse().setSocketPolicy(SocketPolicy.NO_RESPONSE))
            val receiver = async(Dispatchers.Default) {
                WeChatChannel(client, server.url("/"), true).receive(
                    connection(ChannelKind.WECHAT), credentials, { fail("Unexpected admission") },
                )
            }
            try {
                assertNotNull(server.takeRequest(5, TimeUnit.SECONDS))
                withTimeout(2000) {
                    receiver.cancelAndJoin()
                    while (client.dispatcher.runningCallsCount() != 0) delay(10)
                }
            } finally { receiver.cancelAndJoin() }
        }
    }

    @Test fun `oversized responses and upstream secret-bearing errors are not exposed`() = runBlocking {
        MockWebServer().use { server ->
            val transport = DingTalkChannel(client, server.url("/"))
            server.enqueue(MockResponse().setBody("x".repeat(MAX_CHANNEL_BODY + 1)))
            val message = inbound().copy(replyContext = server.url("/reply").toString())
            val oversized = runCatching {
                transport.send(connection(ChannelKind.DINGTALK), credentials, message, "reply")
            }.exceptionOrNull()
            assertEquals("Platform response is too large", oversized?.message)
            server.enqueue(MockResponse().setResponseCode(401).setBody("""{"error":"fixture-sensitive-token"}"""))
            val rejected = runCatching {
                transport.send(connection(ChannelKind.DINGTALK), credentials, message, "reply")
            }.exceptionOrNull()
            assertFalse(rejected.toString().contains("fixture-sensitive-token"))
            assertEquals(401, (rejected as ChannelTransportException).status)
        }
    }

    @Test fun `official WeChat QR confirmation binds server account owner and token without trusting redirects`() = runBlocking {
        MockWebServer().use { server ->
            val login = WeChatQrLogin(client, server.url("/"), true)
            server.enqueue(MockResponse().setBody("""{"qrcode":"fixture-qr","qrcode_img_content":"https://weixin.qq.com/x/fixture"}"""))
            val qr = login.requestQrCode()
            val request = server.takeRequest()
            assertEquals("POST", request.method)
            assertEquals("/ilink/bot/get_bot_qrcode?bot_type=3", request.path)
            server.enqueue(MockResponse().setBody("""{"status":"confirmed","bot_token":"fixture-token","ilink_bot_id":"fixture-account","ilink_user_id":"fixture-owner","baseurl":"https://ilinkai.weixin.qq.com"}"""))
            val confirmed = login.pollQrCode(qr) as WeChatQrStatus.Confirmed
            assertEquals("fixture-account", confirmed.credentials.appId)
            assertEquals("fixture-owner", confirmed.ownerId)
            assertEquals("fixture-token", confirmed.credentials.token)
            assertEquals("GET", server.takeRequest().method)
            server.enqueue(MockResponse().setBody("""{"status":"scaned_but_redirect","redirect_host":"attacker.invalid"}"""))
            assertTrue(runCatching { login.pollQrCode(qr) }.isFailure)
            assertEquals(3, server.requestCount)
        }
    }

    @Test fun `reply chunks respect UTF-8 bytes and preserve surrogate pairs and complete text`() {
        for (text in listOf("a".repeat(4096), "\u4e2d".repeat(2000),
            "a".repeat(4095) + "\uD83D\uDE00", "\uD83D\uDE00".repeat(10_000), "\u4e2d".repeat(20_000))) {
            val parts = splitChannelReply(text)
            assertEquals(text, parts.joinToString(""))
            assertTrue(parts.all { it.toByteArray().size in 1..4096 })
            assertTrue(parts.none { it.first().isLowSurrogate() || it.last().isHighSurrogate() })
        }
    }

    @Test fun `identical Feishu chunks have distinct stable delivery identifiers`() = runBlocking {
        MockWebServer().use { server ->
            val transport = FeishuChannel(client, server.url("/"))
            val ids = listOf(0, 1, 0).map { part ->
                server.enqueue(MockResponse().setBody("""{"code":0,"tenant_access_token":"fixture-token"}"""))
                server.enqueue(MockResponse().setBody("""{"code":0}"""))
                transport.send(connection(ChannelKind.FEISHU), credentials, inbound(), "same text", part)
                server.takeRequest()
                parseObject(server.takeRequest().body.readUtf8()).string("uuid")
            }
            assertFalse(ids[0] == ids[1])
            assertEquals(ids[0], ids[2])
        }
    }

    private fun connection(kind: ChannelKind) =
        ChannelConnection("connection", "Chosen name", kind, "fixture-account", "fixture-owner", true, 1)

    private fun inbound() =
        ChannelInbound("connection", "message-1", "chat-1", "fixture-owner", "hello owner")

    private fun feishuEvent(chatType: String = "p2p", owner: String = "fixture-owner", senderType: String = "user") =
        parseObject("""{"schema":"2.0","header":{"event_type":"im.message.receive_v1","app_id":"fixture-account"},"event":{"sender":{"sender_type":"$senderType","sender_id":{"open_id":"$owner"}},"message":{"message_id":"message-1","chat_id":"chat-1","chat_type":"$chatType","message_type":"text","content":"{\"text\":\"hello owner\"}"}}}""")

    private fun dingEvent(webhook: String) = buildJsonObject {
        put("conversationType", "1"); put("msgtype", "text"); put("msgId", "message-1")
        put("conversationId", "chat-1"); put("senderId", "fixture-sender"); put("senderStaffId", "fixture-owner")
        put("chatbotUserId", "fixture-bot"); put("robotCode", "fixture-account")
        put("sessionWebhook", webhook); put("text", buildJsonObject { put("content", "hello owner") })
    }

    private fun dingEnvelope(data: JsonObject) = buildJsonObject {
        put("specVersion", "1.0"); put("type", "CALLBACK")
        put("headers", buildJsonObject {
            put("messageId", "envelope-1"); put("topic", "/v1.0/im/bot/messages/get"); put("contentType", "application/json")
        })
        put("data", data.toString())
    }

    private fun weChatEvent() = parseObject(
        """{"message_id":18446744073709551614,"from_user_id":"fixture-owner","to_user_id":"fixture-account","message_type":1,"message_state":2,"context_token":"fixture-context","item_list":[{"type":1,"text_item":{"text":"hello owner"}}]}""",
    )

    private fun JsonObject.changed(key: String, value: String) = JsonObject(this + (key to JsonPrimitive(value)))
}
