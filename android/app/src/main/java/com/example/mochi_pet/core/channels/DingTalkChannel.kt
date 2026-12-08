package com.example.mochi_pet.core.channels

import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient

/**
 * Official protocol: open-dingtalk/dingtalk-stream-sdk-python (stream.py, frames.py, chatbot.py).
 * Owner IDs are senderStaffId, not display names. Session webhooks remain encrypted reply context.
 */
class DingTalkChannel private constructor(
    client: OkHttpClient,
    private val apiBase: HttpUrl,
    private val fixtureBase: HttpUrl?,
) : ChannelTransport {
    constructor(client: OkHttpClient = OkHttpClient()) :
        this(client, "https://api.dingtalk.com/".toHttpUrl(), null)
    internal constructor(client: OkHttpClient, fixtureBase: HttpUrl) :
        this(client, fixtureBase, fixtureBase) { requireFixtureOrigin(fixtureBase) }

    private val http = ChannelHttp(client)

    override suspend fun receive(
        connection: ChannelConnection,
        credentials: ChannelCredentials,
        onMessage: suspend (ChannelInbound) -> Unit,
        onConnected: suspend () -> Unit,
    ) {
        validateBinding(connection, credentials, ChannelKind.DINGTALK)
        val response = http.json(apiBase.resolve("v1.0/gateway/connections/open")!!, buildJsonObject {
            put("clientId", credentials.appId)
            put("clientSecret", credentials.secret)
            put("subscriptions", buildJsonArray {
                add(buildJsonObject { put("type", "CALLBACK"); put("topic", TOPIC) })
            })
            put("ua", "Mochi/1.0")
        })
        val endpoint = socketUrl(response.required("endpoint"), "dingtalk.com", fixtureBase)
            .newBuilder().addQueryParameter("ticket", response.required("ticket")).build()
        val socket = ChannelSocket(http.client, endpoint)
        try {
            socket.awaitOpen()
            onConnected()
            for (frame in socket.frames) {
                if (frame !is SocketFrame.Text) throw ChannelTransportException("Unexpected DingTalk binary frame")
                val envelope = parseObject(frame.text)
                val headers = envelope.obj("headers")
                val id = headers.required("messageId")
                when (envelope.string("type")) {
                    "SYSTEM" -> {
                        socket.send(ack(id, envelope.string("data")).toString())
                        if (headers.string("topic") == "disconnect") {
                            throw ChannelTransportException("DingTalk requested reconnection")
                        }
                    }
                    "CALLBACK" -> {
                        if (headers.string("topic") == TOPIC) {
                            decodeInbound(connection, parseObject(envelope.required("data")))?.let {
                                onMessage(it)
                            }
                        }
                        // A failed durable callback escapes before this ACK.
                        socket.send(ack(id, """{"response":"OK"}""").toString())
                    }
                    else -> throw ChannelTransportException("Unexpected DingTalk frame type")
                }
            }
            throw ChannelTransportException("DingTalk channel ended")
        } finally {
            socket.close()
        }
    }

    internal fun decodeInbound(connection: ChannelConnection, data: JsonObject): ChannelInbound? {
        if (data.string("conversationType") != "1" || data.string("msgtype") != "text" ||
            data.string("senderStaffId") != connection.ownerId ||
            data.string("senderId") == data.string("chatbotUserId") ||
            data.string("robotCode") != connection.accountId) return null
        val text = inboundText(data.obj("text").string("content"))
        if (text.isBlank()) return null
        val webhook = data.required("sessionWebhook")
        webhookUrl(webhook)
        return ChannelInbound(
            connection.id, data.required("msgId"), data.required("conversationId"),
            connection.ownerId, text, webhook,
        )
    }

    override suspend fun send(
        connection: ChannelConnection,
        credentials: ChannelCredentials,
        message: ChannelInbound,
        text: String,
        part: Int,
        beforeDispatch: suspend () -> Unit,
    ) {
        validateBinding(connection, credentials, ChannelKind.DINGTALK)
        validateReply(connection, message, text)
        val result = http.json(webhookUrl(message.replyContext), buildJsonObject {
            put("msgtype", "text")
            put("text", buildJsonObject { put("content", text) })
        }, beforeDispatch = beforeDispatch)
        if (result.number("errcode") != 0) {
            throw ChannelTransportException("DingTalk rejected the reply", result.number("errcode"))
        }
    }

    private fun webhookUrl(value: String): HttpUrl {
        val url = try { value.toHttpUrl() } catch (_: IllegalArgumentException) {
            throw ChannelTransportException("DingTalk reply context is invalid or missing")
        }
        val fixture = fixtureBase != null && url.host == fixtureBase.host && url.port == fixtureBase.port
        require(fixture || (url.scheme == "https" && url.host == "oapi.dingtalk.com" && url.port == 443 &&
            url.encodedPath == "/robot/sendBySession" && !url.queryParameter("session").isNullOrBlank())) {
            "Untrusted DingTalk reply origin"
        }
        require(url.username.isEmpty() && url.password.isEmpty() && url.fragment == null) {
            "Invalid DingTalk reply context"
        }
        return url
    }

    private fun ack(id: String, data: String) = buildJsonObject {
        put("code", 200)
        put("message", "OK")
        put("headers", buildJsonObject { put("messageId", id); put("contentType", "application/json") })
        put("data", data)
    }

    private companion object { const val TOPIC = "/v1.0/im/bot/messages/get" }
}
