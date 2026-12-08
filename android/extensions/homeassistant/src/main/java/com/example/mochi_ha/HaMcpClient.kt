package com.example.mochi_ha

import android.util.Log
import java.io.IOException
import java.util.concurrent.atomic.AtomicLong
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import okhttp3.Call
import okhttp3.Callback
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response

internal class HaMcpClient(
    private val config: HaConnection,
    private val http: OkHttpClient = HaNetwork.client(config),
) {
    private val endpoint = HaNetwork.url(config)
    private var session: String? = null
    private var version = "2025-03-26"
    private val sequence = AtomicLong()

    suspend fun <T> withSession(action: suspend HaMcpClient.() -> T): T {
        try {
            initialize()
            return action()
        } finally {
            session?.let { id ->
                withContext(NonCancellable) {
                    try {
                        withTimeout(500) {
                            http.read(Request.Builder().url(endpoint).delete()
                                .header("Authorization", "Bearer ${config.accessToken}")
                                .header("Mcp-Session-Id", id).header("MCP-Protocol-Version", version).build()) {
                                requireHa(it.isSuccessful || it.code in setOf(404, 405), HaError.CONNECTION)
                            }
                        }
                    } catch (_: TimeoutCancellationException) {
                        Log.w("MochiHA", "MCP session cleanup timed out; no tool was retried.")
                    } catch (_: IOException) {
                        Log.w("MochiHA", "MCP session cleanup failed; no tool was retried.")
                    }
                }
            }
        }
    }

    suspend fun initialize() {
        val result = rpc("initialize", buildJsonObject {
            put("protocolVersion", version)
            put("capabilities", JsonObject(emptyMap()))
            put("clientInfo", buildJsonObject { put("name", "Mochi Home Assistant"); put("version", "1") })
        })
        version = result.text("protocolVersion")
        requireHa(version in setOf("2024-11-05", "2025-03-26", "2025-06-18", "2025-11-25"), HaError.PROTOCOL)
        rpc("notifications/initialized", JsonObject(emptyMap()), notification = true)
    }

    suspend fun tools(): List<HaTool> {
        val found = mutableListOf<HaTool>()
        val cursors = mutableSetOf<String>()
        var cursor: String? = null
        do {
            val page = rpc("tools/list", buildJsonObject { cursor?.let { put("cursor", it) } })
            val tools = page["tools"] as? JsonArray ?: throw HaException(HaError.PROTOCOL)
            requireHa(found.size + tools.size <= 128, HaError.LIMIT)
            tools.forEach { element ->
                val tool = element as? JsonObject ?: throw HaException(HaError.PROTOCOL)
                val name = tool.text("name")
                val description = tool.optionalText("description").orEmpty()
                val schema = tool["inputSchema"] as? JsonObject ?: throw HaException(HaError.PROTOCOL)
                requireHa(name.matches(Regex("[A-Za-z0-9_.-]{1,128}")) &&
                    description.toByteArray().size <= 16_384 &&
                    schema.toString().toByteArray().size <= 60 * 1_024, HaError.LIMIT)
                requireHa(schema["type"] == JsonPrimitive("object") &&
                    "_ha_revision" !in ((schema["properties"] as? JsonObject)?.keys ?: emptySet()) &&
                    "x-ha-revision" !in schema, HaError.PROTOCOL)
                val readOnly = ((tool["annotations"] as? JsonObject)?.get("readOnlyHint") as? JsonPrimitive)
                    ?.booleanOrNull == true
                found += HaTool(name, description, schema, readOnly)
            }
            cursor = page.optionalText("nextCursor")
            cursor?.let { requireHa(it.length <= 1_024 && cursors.add(it), HaError.PROTOCOL) }
        } while (cursor != null && cursors.size < 16)
        requireHa(cursor == null && found.map { it.name }.distinct().size == found.size, HaError.PROTOCOL)
        requireHa(found.sumOf { it.schema.toString().toByteArray().size + it.description.toByteArray().size } <= 512 * 1_024,
            HaError.LIMIT)
        return found
    }

    suspend fun call(name: String, arguments: JsonObject): JsonObject {
        val result = rpc("tools/call", buildJsonObject { put("name", name); put("arguments", arguments) })
        requireHa(result["isError"] == null || (result["isError"] as? JsonPrimitive)?.booleanOrNull != null, HaError.PROTOCOL)
        requireHa((result["isError"] as? JsonPrimitive)?.booleanOrNull != true, HaError.REMOTE_TOOL)
        requireHa(result["content"] is JsonArray, HaError.PROTOCOL)
        // MCP results are data only. This client never follows resource links or executes server requests.
        return result
    }

    private suspend fun rpc(method: String, params: JsonObject, notification: Boolean = false): JsonObject {
        val id = if (notification) null else sequence.incrementAndGet()
        val body = buildJsonObject {
            put("jsonrpc", "2.0")
            id?.let { put("id", it) }
            put("method", method)
            put("params", params)
        }
        val request = Request.Builder().url(endpoint)
            .header("Authorization", "Bearer ${config.accessToken}")
            .header("Accept", "application/json, text/event-stream")
            .apply {
                if (method != "initialize") header("MCP-Protocol-Version", version)
                session?.let { header("Mcp-Session-Id", it) }
            }
            .post(body.toString().toRequestBody("application/json".toMediaType())).build()
        return http.read(request) { response ->
            checkHaStatus(response)
            response.header("Mcp-Session-Id")?.let {
                requireHa(it.length in 1..256 && it.all { char -> char.code in 33..126 }, HaError.PROTOCOL)
                requireHa(session == null || session == it, HaError.PROTOCOL)
                session = it
            }
            if (notification) return@read JsonObject(emptyMap())
            val source = response.body.source()
            val contentType = response.body.contentType()?.let { "${it.type}/${it.subtype}" }
            val message = when (contentType) {
                "application/json" -> parseHaObject(readBounded(response))
                "text/event-stream" -> {
                    val data = StringBuilder()
                    var scanned = 0
                    var matched: JsonObject? = null
                    while (matched == null && !source.exhausted()) {
                        val line = source.readUtf8LineStrict(256 * 1_024)
                        scanned += line.toByteArray().size + 1
                        requireHa(scanned <= 1_024 * 1_024, HaError.LIMIT)
                        if (line.isEmpty()) {
                            if (data.isNotEmpty()) {
                                val event = parseHaObject(data.toString())
                                data.clear()
                                requireHa(event["method"] == null || event["id"] == null, HaError.PROTOCOL)
                                if (event["id"] == JsonPrimitive(id)) matched = event
                            }
                        } else if (line.startsWith("data:")) {
                            data.append(line.substring(5).removePrefix(" ")).append('\n')
                            requireHa(data.toString().toByteArray().size <= 256 * 1_024, HaError.LIMIT)
                        }
                    }
                    matched ?: throw HaException(HaError.PROTOCOL)
                }
                else -> throw HaException(HaError.PROTOCOL)
            }
            requireHa(message["jsonrpc"] == JsonPrimitive("2.0") && message["id"] == JsonPrimitive(id) &&
                message["method"] == null, HaError.PROTOCOL)
            requireHa(message["error"] == null || message["error"] == JsonNull, HaError.REMOTE_TOOL)
            config.redact(message["result"] as? JsonObject ?: throw HaException(HaError.PROTOCOL))
        }
    }
}

internal suspend fun <T> OkHttpClient.read(request: Request, decode: (Response) -> T): T =
    suspendCancellableCoroutine { continuation ->
        val call = newCall(request)
        continuation.invokeOnCancellation { call.cancel() }
        call.enqueue(object : Callback {
            override fun onFailure(call: Call, e: IOException) {
                continuation.resumeWithException(if (e is HaException) e else HaException(HaError.CONNECTION))
            }
            override fun onResponse(call: Call, response: Response) {
                try {
                    val result = response.use(decode)
                    continuation.resume(result)
                } catch (failure: IOException) {
                    continuation.resumeWithException(if (failure is HaException) failure else HaException(HaError.CONNECTION))
                } catch (_: SerializationException) {
                    continuation.resumeWithException(HaException(HaError.PROTOCOL))
                } catch (_: IllegalArgumentException) {
                    continuation.resumeWithException(HaException(HaError.PROTOCOL))
                }
            }
        })
    }

internal fun checkHaStatus(response: Response) {
    requireHa(response.code !in setOf(401, 403), HaError.AUTHORIZATION)
    requireHa(response.isSuccessful, HaError.CONNECTION)
}

internal fun readBounded(response: Response): String {
    val maximum = 256L * 1_024
    requireHa(response.body.contentLength() <= maximum, HaError.LIMIT)
    val source = response.body.source()
    requireHa(!source.request(maximum + 1), HaError.LIMIT)
    return source.readUtf8()
}

internal fun parseHaObject(value: String): JsonObject =
    Json.parseToJsonElement(value) as? JsonObject ?: throw HaException(HaError.PROTOCOL)

internal fun JsonObject.optionalText(key: String): String? {
    val value = this[key] ?: return null
    if (value == JsonNull) return null
    requireHa(value is JsonPrimitive && value.isString, HaError.PROTOCOL)
    return value.jsonPrimitive.content
}

internal fun JsonObject.text(key: String): String = optionalText(key) ?: throw HaException(HaError.PROTOCOL)
