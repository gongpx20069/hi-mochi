package com.example.mochi_pet.core.channels

import java.security.SecureRandom
import java.util.Base64
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.MediaType.Companion.toMediaType

/**
 * Direct official iLink API, based on Tencent/openclaw-weixin/src/api/{api.ts,types.ts}
 * and src/messaging/send.ts. No bridge, web-session scraping, or proxy.
 */
class WeChatChannel private constructor(
    client: OkHttpClient,
    private val fixtureBase: HttpUrl?,
) : ChannelTransport {
    constructor(client: OkHttpClient = OkHttpClient()) : this(client, null)
    internal constructor(client: OkHttpClient, fixtureBase: HttpUrl, fixture: Boolean) :
        this(client, fixtureBase) { require(fixture); requireFixtureOrigin(fixtureBase) }

    private val http = ChannelHttp(client)
    private data class Cursor(val revision: Long, val value: String)
    private val cursors = ConcurrentHashMap<String, Cursor>()

    override suspend fun receive(
        connection: ChannelConnection,
        credentials: ChannelCredentials,
        onMessage: suspend (ChannelInbound) -> Unit,
        onConnected: suspend () -> Unit,
    ) {
        validateBinding(connection, credentials, ChannelKind.WECHAT)
        require(credentials.token.isNotBlank()) { "WeChat requires an official iLink bot token" }
        val base = base(credentials)
        var cursor = cursors[connection.id]?.takeIf { it.revision == connection.revision }?.value.orEmpty()
        var connected = false
        while (true) {
            currentCoroutineContext().ensureActive()
            val response = http.json(base.resolve("ilink/bot/getupdates")!!, buildJsonObject {
                put("get_updates_buf", cursor); put("base_info", weChatBaseInfo())
            }, weChatHeaders(credentials.token))
            checkWeChatResult(response)
            if (response["msgs"] != null && response["msgs"] !is JsonArray ||
                response.keys.none { it in setOf("ret", "msgs", "get_updates_buf") }) {
                throw ChannelTransportException("Invalid WeChat update response")
            }
            if (!connected) { onConnected(); connected = true }
            val messages = response["msgs"] as? JsonArray ?: JsonArray(emptyList())
            if (messages.size > 1000) throw ChannelTransportException("WeChat update batch is too large")
            for (element in messages) {
                val message = element as? JsonObject
                    ?: throw ChannelTransportException("Invalid WeChat message")
                decodeWithAttachments(connection, message)?.let { onMessage(it) }
            }
            // The next cursor acknowledges this entire batch only after all callbacks commit.
            cursor = response.string("get_updates_buf").ifBlank { cursor }
            if (cursor.length > 64 * 1024) throw ChannelTransportException("WeChat cursor is too large")
            if (cursors.size >= 128 && !cursors.containsKey(connection.id)) {
                throw ChannelTransportException("Too many active WeChat cursors")
            }
            cursors[connection.id] = Cursor(connection.revision, cursor)
            // Also avoids busy loops when the service returns empty updates immediately.
            if (messages.isEmpty()) delay(250)
        }
    }

    internal fun decodeInbound(connection: ChannelConnection, message: JsonObject): ChannelInbound? {
        if (message.number("message_type") != 1 || message.string("group_id").isNotEmpty() ||
            message.string("from_user_id") != connection.ownerId ||
            message.string("from_user_id") == connection.accountId) return null
        val recipient = message.string("to_user_id")
        if (recipient.isNotEmpty() && recipient != connection.accountId) return null
        if (message.number("message_state") != 2 || message.string("delete_time_ms").let {
                it.isNotEmpty() && it != "0"
            }) return null
        val items = message["item_list"] as? JsonArray ?: return null
        // Mixed media and quoted/tool items are not interpreted as owner instructions.
        if (items.isEmpty() || items.any { (it as? JsonObject)?.number("type") != 1 }) return null
        val text = inboundText(items.joinToString("\n") { (it as JsonObject).obj("text_item").string("text") })
        if (text.isBlank()) return null
        return ChannelInbound(
            connection.id, message.required("message_id"), connection.ownerId,
            connection.ownerId, text, message.required("context_token"),
        )
    }

    internal fun decodeWithAttachments(connection: ChannelConnection, message: JsonObject): ChannelInbound? {
        decodeInbound(connection, message)?.let { return it }
        if (message.number("message_type") != 1 || message.number("message_state") != 2 ||
            message.string("group_id").isNotEmpty() || message.string("from_user_id") != connection.ownerId ||
            message.string("from_user_id") == connection.accountId ||
            message.string("to_user_id").let { it.isNotEmpty() && it != connection.accountId } ||
            message.string("delete_time_ms").let { it.isNotEmpty() && it != "0" }) return null
        val items = message["item_list"] as? JsonArray ?: return null
        if (items.isEmpty()) return null
        val text = inboundText(items.mapNotNull { it as? JsonObject }
            .filter { it.number("type") == 1 }.joinToString("\n") { it.obj("text_item").string("text") })
        val unsupported = items.any { (it as? JsonObject)?.number("type") !in setOf(1, 2, 4) } ||
            items.count { (it as? JsonObject)?.number("type") == 2 } > 1 ||
            items.count { (it as? JsonObject)?.number("type") == 4 } > 1
        val attachments = if (unsupported) emptyList() else items.mapNotNull { item ->
            val value = item as JsonObject
            val image = value.number("type") == 2
            if (!image && value.number("type") != 4) return@mapNotNull null
            val content = value.obj(if (image) "image_item" else "file_item")
            ChannelAttachment(if (image) "image.jpg" else content.required("file_name"), image) { output ->
                val media = content.obj("media")
                val key = weChatMediaKey(content.string("aeskey"), media.string("aes_key"))
                val rawUrl = media.string("full_url").ifBlank {
                    (fixtureBase ?: WECHAT_CDN.toHttpUrl()).newBuilder()
                        .addPathSegment("download")
                        .addQueryParameter("encrypted_query_param", media.required("encrypt_query_param")).build().toString()
                }
                val url = checkedMediaUrl(rawUrl, setOf("novac2c.cdn.weixin.qq.com"), fixtureBase)
                val cipher = weChatMediaCipher(javax.crypto.Cipher.DECRYPT_MODE, key)
                val decrypting = object : java.io.OutputStream() {
                    override fun write(value: Int) = write(byteArrayOf(value.toByte()), 0, 1)
                    override fun write(bytes: ByteArray, offset: Int, length: Int) {
                        cipher.update(bytes, offset, length)?.let(output::write)
                    }
                }
                http.transfer(okhttp3.Request.Builder().url(url).build(), decrypting,
                    com.example.mochi_pet.core.files.MAX_FILE_BYTES + 16)
                output.write(cipher.doFinal())
            }
        }
        return ChannelInbound(connection.id, message.required("message_id"), connection.ownerId,
            connection.ownerId, text.ifBlank { "[Attachment]" }, message.required("context_token"),
            attachments, if (unsupported) "UNSUPPORTED_ATTACHMENT: at most one image and one file are supported." else null)
    }

    override suspend fun sendFile(
        connection: ChannelConnection,
        credentials: ChannelCredentials,
        message: ChannelInbound,
        file: ChannelFile,
        deliveryId: String,
        beforeDispatch: suspend () -> Unit,
    ) {
        validateBinding(connection, credentials, ChannelKind.WECHAT)
        validateReply(connection, message, "[File]")
        require(credentials.token.isNotBlank() && message.conversationId == connection.ownerId &&
            message.replyContext.isNotBlank() && message.replyContext.length <= 64 * 1024)
        val size = file.file.length()
        require(size in 1..com.example.mochi_pet.core.files.MAX_FILE_BYTES.toLong())
        val key = ByteArray(16).also(weChatRandom::nextBytes)
        val keyHex = key.joinToString("") { "%02x".format(it) }
        val fileKey = UUID.randomUUID().toString().replace("-", "")
        val md5 = java.security.MessageDigest.getInstance("MD5")
        val version = java.security.MessageDigest.getInstance("SHA-256")
        file.file.inputStream().use { input ->
            val buffer = ByteArray(8192)
            while (true) {
                currentCoroutineContext().ensureActive()
                val count = input.read(buffer)
                if (count < 0) break
                md5.update(buffer, 0, count); version.update(buffer, 0, count)
            }
        }
        require(version.digest().joinToString("") { "%02x".format(it) } == file.version)
        val image = file.mime.startsWith("image/")
        val encryptedSize = (size / 16 + 1) * 16
        val upload = http.json(base(credentials).resolve("ilink/bot/getuploadurl")!!, buildJsonObject {
            put("base_info", weChatBaseInfo()); put("filekey", fileKey)
            put("media_type", if (image) 1 else 3); put("to_user_id", connection.ownerId)
            put("rawsize", size); put("rawfilemd5", md5.digest().joinToString("") { "%02x".format(it) })
            put("filesize", encryptedSize); put("no_need_thumb", true); put("aeskey", keyHex)
        }, weChatHeaders(credentials.token))
        checkWeChatResult(upload)
        val rawUrl = upload.string("upload_full_url").ifBlank {
            (fixtureBase ?: WECHAT_CDN.toHttpUrl()).newBuilder().addPathSegment("upload")
                .addQueryParameter("encrypted_query_param", upload.required("upload_param"))
                .addQueryParameter("filekey", fileKey).build().toString()
        }
        val url = checkedMediaUrl(rawUrl, setOf("novac2c.cdn.weixin.qq.com"), fixtureBase)
        val encrypted = oneShotBody("application/octet-stream".toMediaType(),
            encryptedSize) { sink ->
            val cipher = weChatMediaCipher(javax.crypto.Cipher.ENCRYPT_MODE, key)
            file.file.inputStream().use { input ->
                val buffer = ByteArray(8192)
                while (true) {
                    val count = input.read(buffer)
                    if (count < 0) break
                    cipher.update(buffer, 0, count)?.let { sink.write(it) }
                }
            }
            sink.write(cipher.doFinal())
        }
        val headers = http.transfer(okhttp3.Request.Builder().url(url).post(encrypted).build(),
            java.io.ByteArrayOutputStream(), MAX_CHANNEL_BODY)
        val download = headers["x-encrypted-param"]?.takeIf { it.isNotBlank() && it.length <= 65536 }
            ?: throw ChannelTransportException("WeChat upload was not acknowledged")
        val response = http.json(base(credentials).resolve("ilink/bot/sendmessage")!!, buildJsonObject {
            put("base_info", weChatBaseInfo())
            put("msg", buildJsonObject {
                put("from_user_id", ""); put("to_user_id", connection.ownerId)
                put("client_id", "mochi-${UUID.randomUUID()}"); put("message_type", 2); put("message_state", 2)
                put("context_token", message.replyContext)
                put("item_list", buildJsonArray {
                    add(buildJsonObject {
                        put("type", if (image) 2 else 4)
                        put(if (image) "image_item" else "file_item", buildJsonObject {
                            put("media", buildJsonObject {
                                put("encrypt_query_param", download)
                                put("aes_key", Base64.getEncoder().encodeToString(keyHex.toByteArray(Charsets.US_ASCII)))
                                put("encrypt_type", 1)
                            })
                            if (image) put("mid_size", encryptedSize) else {
                                put("file_name", file.name); put("len", size.toString())
                            }
                        })
                    })
                })
            })
        }, weChatHeaders(credentials.token), beforeDispatch)
        checkWeChatResult(response)
    }

    override suspend fun send(
        connection: ChannelConnection,
        credentials: ChannelCredentials,
        message: ChannelInbound,
        text: String,
        part: Int,
        beforeDispatch: suspend () -> Unit,
    ) {
        validateBinding(connection, credentials, ChannelKind.WECHAT)
        validateReply(connection, message, text)
        require(credentials.token.isNotBlank() && message.replyContext.isNotBlank() &&
            message.replyContext.length <= 64 * 1024 && message.conversationId == connection.ownerId) {
            "WeChat reply context is missing or does not match the owner"
        }
        val result = http.json(base(credentials).resolve("ilink/bot/sendmessage")!!, buildJsonObject {
            put("base_info", weChatBaseInfo())
            put("msg", buildJsonObject {
                put("from_user_id", "")
                put("to_user_id", connection.ownerId)
                put("client_id", "mochi-${UUID.randomUUID()}")
                put("message_type", 2); put("message_state", 2)
                put("context_token", message.replyContext)
                put("item_list", buildJsonArray {
                    add(buildJsonObject {
                        put("type", 1); put("text_item", buildJsonObject { put("text", text) })
                    })
                })
            })
        }, weChatHeaders(credentials.token), beforeDispatch)
        checkWeChatResult(result)
    }

    private fun base(credentials: ChannelCredentials): HttpUrl {
        val official = officialWeChatOrigin(credentials.baseUrl).toHttpUrl()
        return fixtureBase ?: official
    }
}

// Tencent's iLink wire protocol mandates ECB/PKCS7 (Java's PKCS5Padding for AES).
// Use only for HTTPS media interoperability, with a new random key per upload, never local storage.
@Suppress("GetInstance")
private fun weChatMediaCipher(mode: Int, key: ByteArray): javax.crypto.Cipher =
    javax.crypto.Cipher.getInstance("AES/ECB/PKCS5Padding").apply {
        init(mode, javax.crypto.spec.SecretKeySpec(key, "AES"))
    }

data class WeChatQrCode(val code: String, val imageContent: String) {
    override fun toString() = "WeChatQrCode(redacted)"
}

sealed interface WeChatQrStatus {
    data class Pending(val scanned: Boolean) : WeChatQrStatus
    data object RequiresVerification : WeChatQrStatus
    data object Expired : WeChatQrStatus
    data object AlreadyBound : WeChatQrStatus
    data class Confirmed(
        val accountId: String,
        val ownerId: String,
        val credentials: ChannelCredentials,
    ) : WeChatQrStatus {
        override fun toString() = "WeChatQrStatus.Confirmed(redacted)"
    }
}

/**
 * Self-owner QR binding only. Poll once per call; the UI owns cancellation, interval, and confirmation.
 * Non-verified regional redirects fail closed rather than forwarding the QR token to arbitrary hosts.
 */
class WeChatQrLogin private constructor(
    client: OkHttpClient,
    private val apiBase: HttpUrl,
) {
    constructor(client: OkHttpClient = OkHttpClient()) : this(client, WECHAT_ORIGIN.toHttpUrl())
    internal constructor(client: OkHttpClient, fixtureBase: HttpUrl, fixture: Boolean = true) :
        this(client, fixtureBase) { require(fixture); requireFixtureOrigin(fixtureBase) }

    private val http = ChannelHttp(client)

    suspend fun requestQrCode(): WeChatQrCode {
        val result = http.json(apiBase.resolve("ilink/bot/get_bot_qrcode?bot_type=3")!!, buildJsonObject {
            put("local_token_list", buildJsonArray {})
        }, weChatHeaders())
        checkWeChatResult(result)
        return WeChatQrCode(result.required("qrcode"), result.required("qrcode_img_content"))
    }

    suspend fun pollQrCode(qr: WeChatQrCode, verificationCode: String = ""): WeChatQrStatus {
        require(qr.code.isNotBlank() && qr.code.length <= 8192) { "Invalid WeChat QR session" }
        require(verificationCode.length <= 32) { "Invalid WeChat verification code" }
        val url = apiBase.resolve("ilink/bot/get_qrcode_status")!!.newBuilder()
            .addQueryParameter("qrcode", qr.code).apply {
                if (verificationCode.isNotBlank()) addQueryParameter("verify_code", verificationCode)
            }.build()
        val result = http.json(url, headers = weChatHeaders())
        checkWeChatResult(result)
        return when (result.string("status")) {
            "wait" -> WeChatQrStatus.Pending(false)
            "scaned" -> WeChatQrStatus.Pending(true)
            "need_verifycode", "confirmed_but_need_verifycode" -> WeChatQrStatus.RequiresVerification
            "expired", "verify_code_blocked" -> WeChatQrStatus.Expired
            "binded_redirect" -> WeChatQrStatus.AlreadyBound
            "confirmed" -> {
                val account = result.required("ilink_bot_id")
                val owner = result.required("ilink_user_id")
                val base = officialWeChatOrigin(result.required("baseurl"))
                WeChatQrStatus.Confirmed(account, owner,
                    ChannelCredentials(account, "", result.required("bot_token"), base))
            }
            "scaned_but_redirect" -> throw ChannelTransportException(
                "WeChat regional QR redirects are not supported; no credentials were stored",
            )
            else -> throw ChannelTransportException("Unsupported WeChat QR status")
        }
    }
}

private val weChatRandom = SecureRandom()
private const val WECHAT_CDN = "https://novac2c.cdn.weixin.qq.com/c2c/"

internal fun weChatMediaKey(hex: String, encoded: String): ByteArray {
    val value = if (hex.isNotEmpty()) hex.toByteArray(Charsets.US_ASCII) else Base64.getDecoder().decode(encoded)
    if (value.size == 16 && hex.isEmpty()) return value
    val text = value.toString(Charsets.US_ASCII)
    require(text.matches(Regex("[a-fA-F0-9]{32}"))) { "Invalid WeChat media key" }
    return text.chunked(2).map { it.toInt(16).toByte() }.toByteArray()
}

private fun weChatHeaders(token: String = ""): Map<String, String> = buildMap {
    put("AuthorizationType", "ilink_bot_token")
    put("X-WECHAT-UIN", Base64.getEncoder().encodeToString(
        (weChatRandom.nextInt().toLong() and 0xffffffffL).toString().toByteArray(),
    ))
    put("iLink-App-Id", "bot")
    put("iLink-App-ClientVersion", "65536")
    if (token.isNotBlank()) put("Authorization", "Bearer $token")
}

private fun weChatBaseInfo() = buildJsonObject {
    put("channel_version", "1.0.0")
    put("bot_agent", "Mochi/1.0")
}

private fun checkWeChatResult(result: JsonObject) {
    // Protobuf JSON omits numeric zero fields on successful responses.
    if (listOf("ret", "errcode").any { result.containsKey(it) && result.number(it) == null }) {
        throw ChannelTransportException("Invalid WeChat response status")
    }
    val ret = result.number("ret") ?: 0
    val error = result.number("errcode") ?: 0
    if (ret != 0 || error != 0) throw ChannelTransportException(
        if (ret == -14 || error == -14) "WeChat login expired; reconnect on device" else "WeChat rejected the request",
        if (error != 0) error else ret,
    )
}
