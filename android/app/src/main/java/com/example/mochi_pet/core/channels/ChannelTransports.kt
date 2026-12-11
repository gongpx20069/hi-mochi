package com.example.mochi_pet.core.channels

import java.io.IOException
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonObject
import okhttp3.Call
import okhttp3.Callback
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import okio.ByteString
import okio.BufferedSink

interface ChannelTransport {
    /** deliveryId is the persisted receipt identity, not the route or content identity. */
    suspend fun sendFile(
        connection: ChannelConnection,
        credentials: ChannelCredentials,
        message: ChannelInbound,
        file: ChannelFile,
        deliveryId: String,
        beforeDispatch: suspend () -> Unit,
    ) { throw ChannelTransportException("UNSUPPORTED_DELIVERY") }

    /** Return only by cancellation or failure; callback completion means durable admission. */
    suspend fun receive(
        connection: ChannelConnection,
        credentials: ChannelCredentials,
        onMessage: suspend (ChannelInbound) -> Unit,
        onConnected: suspend () -> Unit = {},
    )
    /** Invoke beforeDispatch after preparation, immediately before enqueuing the reply request. */
    suspend fun send(
        connection: ChannelConnection,
        credentials: ChannelCredentials,
        message: ChannelInbound,
        text: String,
        part: Int = 0,
        beforeDispatch: suspend () -> Unit = {},
    )
}

class OfficialChannelTransports(
    client: OkHttpClient = OkHttpClient(),
) {
    private val feishu = FeishuChannel(client)
    private val dingTalk = DingTalkChannel(client)
    private val weChat = WeChatChannel(client)
    fun forKind(kind: ChannelKind): ChannelTransport = when (kind) {
        ChannelKind.FEISHU -> feishu
        ChannelKind.DINGTALK -> dingTalk
        ChannelKind.WECHAT -> weChat
    }
}

/** Messages are deliberately fixed strings: upstream errors can contain tokens or chat content. */
class ChannelTransportException(
    message: String,
    val status: Int? = null,
) : IOException(message)

internal const val MAX_CHANNEL_BODY = 1024 * 1024
internal const val MAX_CHANNEL_TEXT = 32 * 1024
internal const val MAX_REPLY_BYTES = 4096
internal const val WECHAT_ORIGIN = "https://ilinkai.weixin.qq.com/"
internal val channelJson = Json { ignoreUnknownKeys = true }

internal fun JsonObject.string(key: String): String =
    (this[key] as? JsonPrimitive)?.contentOrNull.orEmpty()
internal fun JsonObject.number(key: String): Int? = (this[key] as? JsonPrimitive)?.intOrNull
internal fun JsonObject.obj(key: String): JsonObject = this[key] as? JsonObject ?: JsonObject(emptyMap())
internal fun JsonObject.required(key: String): String = string(key).also {
    if (it.isBlank()) throw ChannelTransportException("Platform response is missing a required field")
}
internal fun parseObject(value: String): JsonObject = try {
    channelJson.parseToJsonElement(value).jsonObject
} catch (_: Exception) {
    throw ChannelTransportException("Platform returned invalid JSON")
}

internal fun officialWeChatOrigin(value: String): String {
    val url = try { value.ifBlank { WECHAT_ORIGIN }.toHttpUrl() } catch (_: IllegalArgumentException) {
        throw IllegalArgumentException("Invalid WeChat iLink origin")
    }
    require(url.scheme == "https" && url.host == "ilinkai.weixin.qq.com" && url.port == 443 &&
        url.username.isEmpty() && url.password.isEmpty() && url.encodedPath == "/" &&
        url.query == null && url.fragment == null) { "Only the verified official WeChat iLink origin is supported" }
    return WECHAT_ORIGIN
}

internal fun validateBinding(connection: ChannelConnection, credentials: ChannelCredentials, kind: ChannelKind) {
    require(connection.kind == kind && connection.accountId == credentials.appId &&
        connection.ownerId.isNotBlank()) { "Channel account binding does not match" }
}

internal fun validateReply(connection: ChannelConnection, message: ChannelInbound, text: String) {
    require(message.connectionId == connection.id && message.senderId == connection.ownerId &&
        message.conversationId.isNotBlank() && message.messageId.isNotBlank()) { "Reply owner does not match" }
    require(text.isNotEmpty() && text.toByteArray().size <= MAX_REPLY_BYTES) { "Reply must contain 1–4096 UTF-8 bytes" }
}

internal fun splitChannelReply(text: String): List<String> {
    require(text.isNotBlank() && text.length <= RoomConversationTaskStore.MAX_TEXT_CHARS) { "Invalid reply length" }
    val parts = mutableListOf<String>()
    var start = 0
    var offset = 0
    var bytes = 0
    while (offset < text.length) {
        val point = text.codePointAt(offset)
        val size = when {
            point <= 0x7f || point in 0xd800..0xdfff -> 1
            point <= 0x7ff -> 2
            point <= 0xffff -> 3
            else -> 4
        }
        if (bytes + size > MAX_REPLY_BYTES) {
            parts += text.substring(start, offset)
            start = offset
            bytes = 0
        }
        bytes += size
        offset += Character.charCount(point)
    }
    parts += text.substring(start)
    return parts
}

internal fun inboundText(text: String): String {
    if (text.toByteArray().size > MAX_CHANNEL_TEXT) throw ChannelTransportException("Incoming text is too large")
    return text
}

internal class ChannelHttp(client: OkHttpClient) {
    val client = client.newBuilder().retryOnConnectionFailure(false)
        .followRedirects(false).followSslRedirects(false)
        .connectTimeout(15, TimeUnit.SECONDS).readTimeout(45, TimeUnit.SECONDS)
        .callTimeout(50, TimeUnit.SECONDS).pingInterval(30, TimeUnit.SECONDS).build()

    suspend fun json(
        url: HttpUrl,
        body: JsonObject? = null,
        headers: Map<String, String> = emptyMap(),
        beforeDispatch: suspend () -> Unit = {},
    ): JsonObject {
        val builder = Request.Builder().url(url).header("Accept", "application/json")
        headers.forEach { (key, value) -> builder.header(key, value) }
        body?.let {
            val bytes = it.toString().toByteArray()
            builder.post(object : RequestBody() {
                override fun contentType() = "application/json; charset=utf-8".toMediaType()
                override fun contentLength() = bytes.size.toLong()
                override fun isOneShot() = true
                override fun writeTo(sink: BufferedSink) { sink.write(bytes) }
            })
        }
        val call = client.newCall(builder.build())
        beforeDispatch()
        return suspendCancellableCoroutine { continuation ->
            continuation.invokeOnCancellation { call.cancel() }
            call.enqueue(object : Callback {
                override fun onFailure(call: Call, e: IOException) {
                    if (continuation.isActive) continuation.resumeWithException(
                        ChannelTransportException("Channel network request failed"),
                    )
                }
                override fun onResponse(call: Call, response: Response) {
                    try {
                        val result = response.use {
                            if (!it.isSuccessful) throw ChannelTransportException(
                                "Platform HTTP request failed (${it.code})", it.code,
                            )
                            val source = it.body.source()
                            if (source.request(MAX_CHANNEL_BODY.toLong() + 1)) {
                                throw ChannelTransportException("Platform response is too large")
                            }
                            parseObject(source.readUtf8())
                        }
                        if (continuation.isActive) continuation.resume(result)
                    } catch (failure: Exception) {
                        if (continuation.isActive) continuation.resumeWithException(
                            if (failure is ChannelTransportException) failure else
                                ChannelTransportException("Could not read platform response"),
                        )
                    }
                }
            })
        }
    }
}

internal sealed interface SocketFrame {
    data class Text(val text: String) : SocketFrame
    data class Binary(val bytes: ByteString) : SocketFrame
}

/** Bounded listener mailbox. Overflow closes without ACK, so the platform can redeliver. */
internal class ChannelSocket(client: OkHttpClient, url: HttpUrl) {
    private val opened = CompletableDeferred<Unit>()
    val frames = Channel<SocketFrame>(32)
    private val socket = client.newWebSocket(Request.Builder().url(url).build(), object : WebSocketListener() {
        override fun onOpen(webSocket: WebSocket, response: Response) { opened.complete(Unit) }
        override fun onMessage(webSocket: WebSocket, text: String) {
            if (text.toByteArray().size > MAX_CHANNEL_BODY) fail(webSocket, "WebSocket frame is too large")
            else offer(webSocket, SocketFrame.Text(text))
        }
        override fun onMessage(webSocket: WebSocket, bytes: ByteString) {
            if (bytes.size > MAX_CHANNEL_BODY) fail(webSocket, "WebSocket frame is too large")
            else offer(webSocket, SocketFrame.Binary(bytes))
        }
        override fun onClosing(webSocket: WebSocket, code: Int, reason: String) {
            fail(webSocket, "Platform closed the channel")
        }
        override fun onClosed(webSocket: WebSocket, code: Int, reason: String) {
            fail(webSocket, "Platform closed the channel")
        }
        override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
            fail(webSocket, "Channel WebSocket failed")
        }
        private fun offer(webSocket: WebSocket, frame: SocketFrame) {
            if (!frames.trySend(frame).isSuccess) fail(webSocket, "Channel admission backlog is full")
        }
        private fun fail(webSocket: WebSocket, message: String) {
            val error = ChannelTransportException(message)
            opened.completeExceptionally(error)
            frames.close(error)
            webSocket.cancel()
        }
    })

    suspend fun awaitOpen() = opened.await()
    fun send(text: String) {
        if (!socket.send(text)) throw ChannelTransportException("Channel acknowledgement failed")
    }
    fun send(bytes: ByteString) {
        if (!socket.send(bytes)) throw ChannelTransportException("Channel acknowledgement failed")
    }
    fun close() { socket.cancel(); frames.cancel() }
}

internal fun socketUrl(raw: String, domain: String, fixtureBase: HttpUrl?): HttpUrl {
    val url = try {
        raw.replaceFirst(Regex("^wss://"), "https://")
            .replaceFirst(Regex("^ws://"), "http://").toHttpUrl()
    } catch (_: IllegalArgumentException) {
        throw ChannelTransportException("Invalid platform WebSocket endpoint")
    }
    val fixture = fixtureBase != null && url.host == fixtureBase.host && url.port == fixtureBase.port
    require(fixture || (raw.startsWith("wss://") && url.port == 443 &&
        (url.host == domain || url.host.endsWith(".$domain")))) { "Untrusted platform WebSocket origin" }
    require(url.username.isEmpty() && url.password.isEmpty() && url.fragment == null) {
        "Invalid platform WebSocket endpoint"
    }
    return url
}

internal fun requireFixtureOrigin(url: HttpUrl) {
    require(url.host in setOf("localhost", "127.0.0.1", "::1")) { "Fixture endpoint must be loopback" }
}
