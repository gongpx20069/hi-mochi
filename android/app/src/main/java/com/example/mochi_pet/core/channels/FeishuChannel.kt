package com.example.mochi_pet.core.channels

import java.io.ByteArrayOutputStream
import java.util.UUID
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.MultipartBody
import okhttp3.Request
import okio.source
import okio.ByteString.Companion.toByteString

/**
 * Official wire schema and handshake: larksuite/oapi-sdk-go/ws/{pbbp2.pb.go,client_transport.go,
 * client_message.go,model.go}. Owner identity is the user's app-scoped open_id.
 */
class FeishuChannel private constructor(
    client: OkHttpClient,
    private val apiBase: HttpUrl,
    private val fixtureBase: HttpUrl?,
) : ChannelTransport {
    constructor(client: OkHttpClient = OkHttpClient()) :
        this(client, "https://open.feishu.cn/".toHttpUrl(), null)
    internal constructor(client: OkHttpClient, fixtureBase: HttpUrl) :
        this(client, fixtureBase, fixtureBase) { requireFixtureOrigin(fixtureBase) }

    private val http = ChannelHttp(client)

    override suspend fun receive(
        connection: ChannelConnection,
        credentials: ChannelCredentials,
        onMessage: suspend (ChannelInbound) -> Unit,
        onConnected: suspend () -> Unit,
    ): Unit = coroutineScope {
        validateBinding(connection, credentials, ChannelKind.FEISHU)
        val response = http.json(apiBase.resolve("callback/ws/endpoint")!!, buildJsonObject {
            put("AppID", credentials.appId); put("AppSecret", credentials.secret)
        })
        checkCode(response)
        val data = response.obj("data")
        val endpoint = socketUrl(data.required("URL"), "feishu.cn", fixtureBase)
        val service = endpoint.queryParameter("service_id")?.toLongOrNull()
            ?: throw ChannelTransportException("Feishu endpoint has no service ID")
        val pingSeconds = AtomicInteger((data.obj("ClientConfig").number("PingInterval") ?: 120).coerceIn(1, 300))
        val lastPong = AtomicLong(System.nanoTime())
        val socket = ChannelSocket(http.client, endpoint)
        val fragments = FeishuFragments()
        try {
            socket.awaitOpen()
            onConnected()
            val heartbeat = launch {
                while (true) {
                    socket.send(FeishuFrame(service = service, method = 0,
                        headers = mapOf("type" to "ping")).encode().toByteString())
                    delay(pingSeconds.get() * 1000L)
                    if (System.nanoTime() - lastPong.get() > pingSeconds.get() * 3_000_000_000L) {
                        throw ChannelTransportException("Feishu heartbeat timed out")
                    }
                }
            }
            try {
                for (received in socket.frames) {
                    if (received !is SocketFrame.Binary) throw ChannelTransportException("Unexpected Feishu text frame")
                    val frame = FeishuFrame.decode(received.bytes.toByteArray())
                    if (frame.method == 0L) {
                        if (frame.headers["type"] == "pong") {
                            lastPong.set(System.nanoTime())
                            if (frame.payload.isNotEmpty()) {
                                parseObject(frame.payload.decodeToString()).number("PingInterval")?.let {
                                    pingSeconds.set(it.coerceIn(1, 300))
                                }
                            }
                        }
                        continue
                    }
                    if (frame.method != 1L || frame.headers["type"] != "event") continue
                    require(frame.encoding.isEmpty() || frame.encoding == "json") { "Unsupported Feishu encoding" }
                    val payload = fragments.accept(frame) ?: continue
                    val event = parseObject(payload.decodeToString())
                    decodeWithAttachments(connection, credentials, event)?.let { onMessage(it) }
                    socket.send(frame.copy(payload = """{"code":200,"headers":{},"data":null}""".toByteArray())
                        .encode().toByteString())
                }
                throw ChannelTransportException("Feishu channel ended")
            } finally {
                heartbeat.cancel()
            }
        } finally {
            socket.close()
        }
    }

    internal fun decodeInbound(connection: ChannelConnection, envelope: JsonObject): ChannelInbound? {
        if (envelope.obj("header").string("event_type") != "im.message.receive_v1") return null
        val appId = envelope.obj("header").string("app_id")
        if (appId.isNotEmpty() && appId != connection.accountId) return null
        val event = envelope.obj("event")
        val sender = event.obj("sender")
        val message = event.obj("message")
        if (sender.string("sender_type") != "user" ||
            sender.obj("sender_id").string("open_id") != connection.ownerId ||
            message.string("chat_type") != "p2p" || message.string("message_type") != "text") return null
        val text = inboundText(parseObject(message.required("content")).string("text"))
        if (text.isBlank()) return null
        return ChannelInbound(
            connection.id, message.required("message_id"), message.required("chat_id"),
            connection.ownerId, text,
        )
    }

    internal fun decodeWithAttachments(
        connection: ChannelConnection,
        credentials: ChannelCredentials,
        envelope: JsonObject,
    ): ChannelInbound? {
        decodeInbound(connection, envelope)?.let { return it }
        val header = envelope.obj("header")
        if (header.string("event_type") != "im.message.receive_v1" ||
            header.string("app_id").let { it.isNotEmpty() && it != connection.accountId }) return null
        val event = envelope.obj("event")
        val sender = event.obj("sender")
        val message = event.obj("message")
        if (sender.string("sender_type") != "user" ||
            sender.obj("sender_id").string("open_id") != connection.ownerId ||
            message.string("chat_type") != "p2p") return null
        val content = parseObject(message.required("content"))
        val references = mutableListOf<Triple<String, String, Boolean>>()
        val texts = mutableListOf<String>()
        var unsupported = false
        when (message.string("message_type")) {
            "image" -> references += Triple(content.required("image_key"), "image.jpg", true)
            "file" -> references += Triple(content.required("file_key"), content.required("file_name"), false)
            "post" -> {
                val post = if (content["content"] != null) content else
                    content.values.filterIsInstance<JsonObject>().firstOrNull() ?: JsonObject(emptyMap())
                post.string("title").takeIf { it.isNotBlank() }?.let(texts::add)
                (post["content"] as? JsonArray).orEmpty().filterIsInstance<JsonArray>().flatten()
                    .filterIsInstance<JsonObject>().forEach { item ->
                        when (item.string("tag")) {
                            "text" -> texts += item.string("text")
                            "img" -> references += Triple(item.required("image_key"), "image.jpg", true)
                            else -> unsupported = true
                        }
                    }
            }
            else -> unsupported = true
        }
        unsupported = unsupported || references.count { it.third } > 1 || references.count { !it.third } > 1
        val attachments = if (unsupported) emptyList() else references.map { (key, name, image) ->
            ChannelAttachment(name, image) { output ->
                val auth = authenticate(credentials)
                val url = apiBase.newBuilder().addPathSegments("open-apis/im/v1/messages")
                    .addPathSegment(message.required("message_id")).addPathSegment("resources")
                    .addPathSegment(key).addQueryParameter("type", if (image) "image" else "file").build()
                http.transfer(Request.Builder().url(url).header("Authorization", "Bearer $auth").build(), output,
                    if (image) 10 * 1024 * 1024 else com.example.mochi_pet.core.files.MAX_FILE_BYTES)
            }
        }
        return ChannelInbound(connection.id, message.required("message_id"), message.required("chat_id"),
            connection.ownerId, inboundText(texts.joinToString("\n")).ifBlank { "[Attachment]" },
            attachments = attachments,
            attachmentError = if (unsupported) "UNSUPPORTED_ATTACHMENT: at most one image and one file are supported." else null)
    }

    private suspend fun authenticate(credentials: ChannelCredentials): String {
        val auth = http.json(apiBase.resolve("open-apis/auth/v3/tenant_access_token/internal")!!, buildJsonObject {
            put("app_id", credentials.appId); put("app_secret", credentials.secret)
        })
        checkCode(auth)
        return auth.required("tenant_access_token")
    }

    override suspend fun sendFile(
        connection: ChannelConnection,
        credentials: ChannelCredentials,
        message: ChannelInbound,
        file: ChannelFile,
        beforeDispatch: suspend () -> Unit,
    ) {
        validateBinding(connection, credentials, ChannelKind.FEISHU)
        validateReply(connection, message, "[File]")
        val image = file.mime.startsWith("image/")
        require(file.file.length() in 1..(if (image) 10 * 1024 * 1024 else com.example.mochi_pet.core.files.MAX_FILE_BYTES))
        val auth = mapOf("Authorization" to "Bearer ${authenticate(credentials)}")
        val body = MultipartBody.Builder().setType(MultipartBody.FORM).apply {
            if (image) addFormDataPart("image_type", "message") else {
                addFormDataPart("file_type", "stream"); addFormDataPart("file_name", file.name)
            }
            addFormDataPart(if (image) "image" else "file", file.name,
                oneShotBody(file.mime.toMediaType(), file.file.length()) { sink ->
                    file.file.inputStream().use { input -> sink.writeAll(input.source()) }
                })
        }.build()
        val uploaded = http.upload(apiBase.resolve("open-apis/im/v1/${if (image) "images" else "files"}")!!, body, auth)
        checkCode(uploaded)
        val keyName = if (image) "image_key" else "file_key"
        val url = apiBase.newBuilder().addPathSegments("open-apis/im/v1/messages")
            .addPathSegment(message.messageId).addPathSegment("reply").build()
        val response = http.json(url, buildJsonObject {
            put("msg_type", if (image) "image" else "file")
            put("content", buildJsonObject { put(keyName, uploaded.obj("data").required(keyName)) }.toString())
            put("uuid", UUID.nameUUIDFromBytes("${connection.id}:${message.messageId}:${file.version}".toByteArray()).toString())
        }, auth, beforeDispatch)
        checkCode(response)
    }

    override suspend fun send(
        connection: ChannelConnection,
        credentials: ChannelCredentials,
        message: ChannelInbound,
        text: String,
        part: Int,
        beforeDispatch: suspend () -> Unit,
    ) {
        validateBinding(connection, credentials, ChannelKind.FEISHU)
        validateReply(connection, message, text)
        val auth = http.json(apiBase.resolve("open-apis/auth/v3/tenant_access_token/internal")!!, buildJsonObject {
            put("app_id", credentials.appId); put("app_secret", credentials.secret)
        })
        checkCode(auth)
        val url = apiBase.newBuilder().addPathSegments("open-apis/im/v1/messages")
            .addPathSegment(message.messageId).addPathSegment("reply").build()
        val result = http.json(url, buildJsonObject {
            put("msg_type", "text")
            put("content", buildJsonObject { put("text", text) }.toString())
            put("uuid", UUID.nameUUIDFromBytes(
                "${connection.id}\u0000${message.messageId}\u0000$part\u0000$text".toByteArray(),
            ).toString())
        }, mapOf("Authorization" to "Bearer ${auth.required("tenant_access_token")}"), beforeDispatch)
        checkCode(result)
    }

    private fun checkCode(result: JsonObject) {
        if (result.number("code") != 0) throw ChannelTransportException(
            "Feishu rejected the request", result.number("code"),
        )
    }
}

internal class FeishuFragments {
    private data class Parts(val created: Long, val chunks: Array<ByteArray?>)
    private val pending = mutableMapOf<String, Parts>()

    fun accept(frame: FeishuFrame): ByteArray? {
        if (pending.values.any { System.nanoTime() - it.created > 30_000_000_000L }) {
            throw ChannelTransportException("Feishu multipart message expired before admission")
        }
        val count = frame.headers["sum"]?.toIntOrNull() ?: 1
        val index = frame.headers["seq"]?.toIntOrNull() ?: 0
        require(count in 1..64 && index in 0 until count) { "Invalid Feishu multipart frame" }
        if (count == 1) return frame.payload
        val id = frame.headers["message_id"].orEmpty()
        require(id.isNotBlank()) { "Missing Feishu multipart ID" }
        val parts = pending[id] ?: Parts(System.nanoTime(), arrayOfNulls(count)).also {
            if (pending.size >= 16) throw ChannelTransportException("Feishu multipart backlog is full")
            pending[id] = it
        }
        require(parts.chunks.size == count) { "Inconsistent Feishu multipart frame" }
        val previous = parts.chunks[index]
        require(previous == null || previous.contentEquals(frame.payload)) { "Conflicting Feishu multipart frame" }
        parts.chunks[index] = frame.payload
        if (pending.values.sumOf { value -> value.chunks.sumOf { it?.size ?: 0 } } > MAX_CHANNEL_BODY) {
            throw ChannelTransportException("Feishu multipart message is too large")
        }
        if (parts.chunks.any { it == null }) return null
        pending.remove(id)
        return ByteArrayOutputStream().apply { parts.chunks.forEach { write(checkNotNull(it)) } }.toByteArray()
    }
}

/** Minimal bounded protobuf codec for the published pbbp2 Frame; unknown wire fields are skipped. */
internal data class FeishuFrame(
    val seq: Long = 0,
    val log: Long = 0,
    val service: Long = 0,
    val method: Long = 0,
    val headers: Map<String, String> = emptyMap(),
    val encoding: String = "",
    val type: String = "",
    val payload: ByteArray = byteArrayOf(),
    val logNew: String = "",
) {
    fun encode(): ByteArray = ProtoWriter().apply {
        number(1, seq); number(2, log); number(3, service); number(4, method)
        headers.forEach { (key, value) ->
            bytes(5, ProtoWriter().apply { bytes(1, key.toByteArray()); bytes(2, value.toByteArray()) }.result())
        }
        if (encoding.isNotEmpty()) bytes(6, encoding.toByteArray())
        if (type.isNotEmpty()) bytes(7, type.toByteArray())
        bytes(8, payload)
        if (logNew.isNotEmpty()) bytes(9, logNew.toByteArray())
    }.result()

    companion object {
        fun decode(bytes: ByteArray): FeishuFrame {
            require(bytes.size <= MAX_CHANNEL_BODY) { "Feishu frame is too large" }
            val reader = ProtoReader(bytes)
            val fields = mutableMapOf<Int, Long>()
            val values = mutableMapOf<Int, ByteArray>()
            val headers = linkedMapOf<String, String>()
            while (reader.hasNext()) {
                val tag = reader.varint().toInt()
                val field = tag ushr 3
                require(field > 0) { "Invalid protobuf tag" }
                when (field) {
                    in 1..4 -> { require(tag and 7 == 0); fields[field] = reader.varint() }
                    in 5..9 -> {
                        require(tag and 7 == 2)
                        val value = reader.bytes()
                        if (field == 5) {
                            require(headers.size < 64) { "Too many Feishu headers" }
                            val header = ProtoReader(value)
                            var key: String? = null
                            var text: String? = null
                            while (header.hasNext()) {
                                val h = header.varint().toInt()
                                when (h) {
                                    10 -> key = header.bytes().decodeToString()
                                    18 -> text = header.bytes().decodeToString()
                                    else -> header.skip(h and 7)
                                }
                            }
                            headers[requireNotNull(key)] = requireNotNull(text)
                        } else values[field] = value
                    }
                    else -> reader.skip(tag and 7)
                }
            }
            require((1..4).all { fields.containsKey(it) }) { "Incomplete Feishu protobuf frame" }
            return FeishuFrame(
                fields.getValue(1), fields.getValue(2), fields.getValue(3), fields.getValue(4), headers,
                values[6]?.decodeToString().orEmpty(), values[7]?.decodeToString().orEmpty(),
                values[8] ?: byteArrayOf(), values[9]?.decodeToString().orEmpty(),
            )
        }
    }
}

private class ProtoWriter {
    private val output = ByteArrayOutputStream()
    private fun varint(value: Long) {
        var n = value
        while (n and -128L != 0L) { output.write((n.toInt() and 127) or 128); n = n ushr 7 }
        output.write(n.toInt())
    }
    fun number(field: Int, value: Long) { varint((field shl 3).toLong()); varint(value) }
    fun bytes(field: Int, value: ByteArray) {
        varint(((field shl 3) or 2).toLong()); varint(value.size.toLong()); output.write(value)
    }
    fun result(): ByteArray = output.toByteArray()
}

private class ProtoReader(private val data: ByteArray) {
    private var offset = 0
    fun hasNext() = offset < data.size
    fun varint(): Long {
        var result = 0L
        for (shift in 0..63 step 7) {
            require(offset < data.size) { "Truncated protobuf integer" }
            val byte = data[offset++].toInt() and 255
            require(shift < 63 || byte <= 1) { "Protobuf integer overflow" }
            result = result or ((byte and 127).toLong() shl shift)
            if (byte and 128 == 0) return result
        }
        error("Invalid protobuf integer")
    }
    fun bytes(): ByteArray {
        val length = varint()
        require(length in 0..(data.size - offset).toLong()) { "Truncated protobuf bytes" }
        return data.copyOfRange(offset, offset + length.toInt()).also { offset += length.toInt() }
    }
    fun skip(wire: Int) {
        when (wire) {
            0 -> varint()
            1 -> advance(8)
            2 -> bytes()
            5 -> advance(4)
            else -> error("Unsupported protobuf wire type")
        }
    }
    private fun advance(size: Int) {
        require(size <= data.size - offset) { "Truncated protobuf field" }
        offset += size
    }
}
