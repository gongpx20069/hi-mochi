package com.example.mochi_pet.core.channels

import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.MultipartBody
import okhttp3.Request
import okio.source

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
                            decodeWithAttachments(connection, credentials, parseObject(envelope.required("data")))?.let {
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

    internal fun decodeWithAttachments(
        connection: ChannelConnection,
        credentials: ChannelCredentials,
        data: JsonObject,
    ): ChannelInbound? {
        decodeInbound(connection, data)?.let { return it }
        if (data.string("conversationType") != "1" || data.string("senderStaffId") != connection.ownerId ||
            data.string("senderId") == data.string("chatbotUserId") || data.string("robotCode") != connection.accountId) return null
        val content = data.obj("content")
        val references = mutableListOf<Triple<String, String, Boolean>>()
        val texts = mutableListOf<String>()
        var unsupported = false
        when (data.string("msgtype")) {
            "picture" -> references += Triple(content.required("downloadCode"), "image.jpg", true)
            "file" -> references += Triple(content.required("downloadCode"), content.required("fileName"), false)
            "richText" -> (content["richText"] as? JsonArray).orEmpty().filterIsInstance<JsonObject>().forEach {
                when {
                    it.string("type") == "picture" -> references += Triple(it.required("downloadCode"), "image.jpg", true)
                    it["text"] != null -> texts += it.string("text")
                    else -> unsupported = true
                }
            }
            else -> unsupported = true
        }
        unsupported = unsupported || references.count { it.third } > 1 || references.count { !it.third } > 1
        val webhook = data.required("sessionWebhook")
        webhookUrl(webhook)
        val attachments = if (unsupported) emptyList() else references.map { (code, name, image) ->
            ChannelAttachment(name, image) { output ->
                val token = authenticate(credentials)
                val result = http.json(apiBase.resolve("v1.0/robot/messageFiles/download")!!, buildJsonObject {
                    put("downloadCode", code); put("robotCode", connection.accountId)
                }, mapOf("x-acs-dingtalk-access-token" to token))
                val url = checkedMediaUrl(result.required("downloadUrl"),
                    setOf("dingtalk.com", "alicdn.com", "aliyuncs.com"), fixtureBase)
                http.transfer(Request.Builder().url(url).build(), output)
            }
        }
        return ChannelInbound(connection.id, data.required("msgId"), data.required("conversationId"), connection.ownerId,
            inboundText(texts.joinToString("\n")).ifBlank { "[Attachment]" }, webhook, attachments,
            if (unsupported) "UNSUPPORTED_ATTACHMENT: at most one image and one file are supported." else null)
    }

    private suspend fun authenticate(credentials: ChannelCredentials): String =
        http.json(apiBase.resolve("v1.0/oauth2/accessToken")!!, buildJsonObject {
            put("appKey", credentials.appId); put("appSecret", credentials.secret)
        }).required("accessToken")

    override suspend fun sendFile(
        connection: ChannelConnection,
        credentials: ChannelCredentials,
        message: ChannelInbound,
        file: ChannelFile,
        deliveryId: String,
        beforeDispatch: suspend () -> Unit,
    ) {
        validateBinding(connection, credentials, ChannelKind.DINGTALK)
        validateReply(connection, message, "[File]")
        val image = file.mime in setOf("image/jpeg", "image/png")
        val extension = file.name.substringAfterLast('.', "").lowercase()
        if (!image && extension !in setOf("pdf", "docx", "xlsx")) {
            throw ChannelTransportException("UNSUPPORTED_FORMAT: DingTalk file messages support PDF, DOCX and XLSX, not HTML or text.")
        }
        require(file.file.length() in 1..com.example.mochi_pet.core.files.MAX_FILE_BYTES.toLong())
        val token = authenticate(credentials)
        val url = (fixtureBase ?: "https://oapi.dingtalk.com/".toHttpUrl()).newBuilder()
            .addPathSegments("media/upload").addQueryParameter("access_token", token)
            .addQueryParameter("type", if (image) "image" else "file").build()
        val body = MultipartBody.Builder().setType(MultipartBody.FORM)
            .addFormDataPart("media", file.name, oneShotBody(file.mime.toMediaType(), file.file.length()) { sink ->
                file.file.inputStream().use { sink.writeAll(it.source()) }
            }).build()
        val uploaded = http.upload(url, body)
        if (uploaded.number("errcode") != 0) throw ChannelTransportException("DingTalk rejected the attachment upload")
        val mediaId = uploaded.required("media_id")
        val response = http.json(apiBase.resolve("v1.0/robot/oToMessages/batchSend")!!, buildJsonObject {
            put("robotCode", connection.accountId)
            put("userIds", buildJsonArray { add(kotlinx.serialization.json.JsonPrimitive(connection.ownerId)) })
            put("msgKey", if (image) "sampleImageMsg" else "sampleFile")
            put("msgParam", buildJsonObject {
                if (image) put("photoURL", mediaId) else {
                    put("mediaId", mediaId); put("fileName", file.name); put("fileType", extension)
                }
            }.toString())
        }, mapOf("x-acs-dingtalk-access-token" to token), beforeDispatch)
        if (response.string("processQueryKey").isBlank() ||
            (response["invalidStaffIdList"] as? JsonArray).orEmpty().isNotEmpty()) {
            throw ChannelTransportException("DingTalk did not acknowledge the attachment")
        }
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
