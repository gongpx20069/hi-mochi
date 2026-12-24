package com.example.mochi_workbuddy

import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.*
import okhttp3.*
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.RequestBody.Companion.toRequestBody
import okio.ByteString

internal class WorkBuddyChannel(
    private val client: OkHttpClient,
    private val credentials: JsonObject,
    private val user: String,
    private val sender: String,
    private val target: String,
) {
    private val codec = WorkBuddyEnvelope(credentials)
    private val stopped = AtomicBoolean(false)
    private val opened = CompletableDeferred<Unit>()
    private val sequence = AtomicInteger()
    private val pending = ConcurrentHashMap<Int, CompletableDeferred<JsonObject>>()
    private val replies = ConcurrentHashMap<String, CompletableDeferred<JsonObject>>()
    private val chunks = mutableMapOf<String, Array<ByteArray?>>()
    private var buffered = 0
    @Volatile private var socket: WebSocket? = null
    val connected get() = opened.isCompleted && !stopped.get()

    private fun trustedUrl(field: String, websocket: Boolean = false): String {
        val raw = credentials.text(field) ?: throw RemoteFailure("Missing channel address.")
        require(raw.startsWith(if (websocket) "wss://" else "https://"))
        val url = raw.replaceFirst("wss://", "https://").toHttpUrl()
        require(url.host == "www.workbuddy.cn" && url.port == 443 && url.username.isEmpty() && url.password.isEmpty())
        return raw
    }

    suspend fun connect() {
        val request = Request.Builder().url(trustedUrl("cfWsUrl", websocket = true))
            .header("Origin", WORKBUDDY_ORIGIN).build()
        socket = client.newWebSocket(request, object : WebSocketListener() {
            override fun onOpen(webSocket: WebSocket, response: Response) { opened.complete(Unit) }
            override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) { close() }
            override fun onClosed(webSocket: WebSocket, code: Int, reason: String) { close() }
            override fun onClosing(webSocket: WebSocket, code: Int, reason: String) { close() }
            override fun onMessage(webSocket: WebSocket, bytes: ByteString) { close() }
            override fun onMessage(webSocket: WebSocket, text: String) {
                try { receive(text) } catch (_: Exception) { close() }
            }
        })
        withTimeout(12_000) { opened.await() }
        rpc("connect", buildJsonObject {
            put("token", credentials.getValue("connectToken"))
            putJsonObject("data") { put("deviceId", sender); put("clientType", "web") }
        })
    }

    private suspend fun rpc(method: String, args: JsonObject): JsonObject {
        val id = sequence.incrementAndGet()
        val reply = CompletableDeferred<JsonObject>()
        pending[id] = reply
        try {
            check(!stopped.get() && socket?.send(buildJsonObject { put("id", id); put(method, args) }.toString()) == true)
            return withTimeout(12_000) { reply.await() }
        } finally { pending.remove(id) }
    }

    @Synchronized private fun receive(raw: String) {
        require(raw.length <= 4_000_000)
        for (line in raw.lineSequence().filter(String::isNotBlank)) {
            val frame = Json.parseToJsonElement(line).jsonObject
            if (frame.isEmpty()) { socket?.send("{}"); continue }
            frame["id"]?.jsonPrimitive?.intOrNull?.let { id ->
                pending.remove(id)?.let { reply ->
                    if (frame["error"] != null) reply.completeExceptionally(RemoteFailure("Channel request rejected."))
                    else reply.complete(frame)
                }
            }
            val push = frame["push"] as? JsonObject ?: continue
            val channel = push.text("channel") ?: continue
            val listener = replies[channel] ?: continue
            if (listener.isCompleted) continue
            val envelope = (push["pub"] as? JsonObject)?.get("data") as? JsonObject ?: continue
            val bytes = codec.decode(envelope, channel)
            val key = "$channel/${envelope.text("msgId")}"
            val total = envelope.getValue("partTotal").jsonPrimitive.int
            val index = envelope.getValue("partIndex").jsonPrimitive.int
            val parts = chunks[key] ?: arrayOfNulls<ByteArray>(total).also {
                require(chunks.size < 8)
                chunks[key] = it
            }
            require(parts.size == total)
            if (parts[index] == null) {
                require(buffered + bytes.size <= 8 * 1024 * 1024)
                parts[index] = bytes
                buffered += bytes.size
            }
            if (parts.all { it != null }) {
                val output = java.io.ByteArrayOutputStream()
                parts.forEach { output.write(it!!) }
                buffered -= output.size()
                chunks.remove(key)
                listener.complete(Json.parseToJsonElement(output.toByteArray().decodeToString(throwOnInvalidSequence = true)).jsonObject)
            }
        }
    }

    suspend fun request(method: String, args: JsonArray, onPublish: () -> Unit = {}): JsonElement {
        val id = UUID.randomUUID().toString()
        val replyName = "reply:$id#$user"
        val destination = "executor:$target"
        val response = CompletableDeferred<JsonObject>()
        replies[replyName] = response
        var published = false
        try {
            rpc("subscribe", buildJsonObject { put("channel", replyName) })
            val payload = buildJsonObject {
                put("type", method); put("args", args); put("requestId", id); put("replyChannel", replyName)
            }
            val encoded = buildJsonObject {
                put("channel", destination); put("data", codec.encode(payload, destination, sender))
            }.toString().toRequestBody("application/json".toMediaType())
            val body = object : RequestBody() {
                override fun contentType() = encoded.contentType()
                override fun contentLength() = encoded.contentLength()
                override fun writeTo(sink: okio.BufferedSink) = encoded.writeTo(sink)
                override fun isOneShot() = true
            }
            val publish = Request.Builder().url(trustedUrl("apisixPublishUrl"))
                .header("Authorization", "Bearer ${credentials.text("publishToken") ?: error("Missing channel grant.")}")
                .header("X-User-Id", user).header("X-Channel", destination).header("X-Channel-Scope", "executor")
                .post(body).build()
            try {
                published = true
                onPublish()
                val result = client.requestJson(publish)
                if (result["error"] != null && result["error"] != JsonNull ||
                    result["code"]?.jsonPrimitive?.intOrNull?.let { it != 0 } == true) {
                    val code = (result["error"] as? JsonObject)?.get("code")?.jsonPrimitive?.intOrNull
                        ?: result["code"]?.jsonPrimitive?.intOrNull
                    // Permission denial is definite; generic relay errors may follow publication.
                    if (code == 103 || code == 403) throw RequestNotAccepted()
                    throw RemoteFailure("Channel publish failed. Check status before retrying a write.")
                }
            } catch (e: java.io.IOException) {
                // A verified desktop reply can arrive before the HTTP acknowledgement.
                if (!response.isCompleted || response.isCancelled) throw e
            }
            val answer = withTimeout(20_000) { response.await() }
            if (answer["success"]?.jsonPrimitive?.booleanOrNull != true) throw RemoteFailure("Desktop rejected the operation.")
            return answer["result"] ?: JsonNull
        } catch (e: CancellationException) { throw e
        } catch (e: AuthorizationExpired) { throw e
        } catch (e: Exception) {
            if (!published) throw RequestNotAccepted()
            throw e
        } finally {
            replies.remove(replyName)
            synchronized(this) {
                chunks.keys.filter { it.startsWith("$replyName/") }.forEach { key ->
                    buffered -= chunks.remove(key)!!.sumOf { it?.size ?: 0 }
                }
            }
            if (connected) socket?.send(buildJsonObject {
                put("id", sequence.incrementAndGet())
                putJsonObject("unsubscribe") { put("channel", replyName) }
            }.toString())
        }
    }

    @Synchronized fun close() {
        if (!stopped.compareAndSet(false, true)) return
        val failure = RemoteFailure("WorkBuddy channel closed. Check status before retrying a write.")
        opened.completeExceptionally(failure)
        pending.values.forEach { it.completeExceptionally(failure) }
        replies.values.forEach { it.completeExceptionally(failure) }
        pending.clear(); replies.clear(); chunks.clear(); buffered = 0
        socket?.cancel()
    }
}
