package com.example.mochi_workbuddy

import java.security.MessageDigest
import kotlinx.serialization.json.*

internal data class DesktopDevice(val id: String, val name: String, val allowed: Boolean)

internal fun desktopDevice(value: JsonObject): DesktopDevice? = value.text("deviceId")?.let {
    DesktopDevice(it, value.text("deviceName")?.take(100) ?: "WorkBuddy computer",
        value["remoteViewFlag"]?.jsonPrimitive?.intOrNull == 1)
}

internal val RUNNING = setOf("running", "pending", "working", "queued", "processing", "generating", "streaming")
internal val TERMINAL = setOf("completed", "done", "finished", "success", "failed", "error", "cancelled", "canceled", "stopped")

internal fun remoteItems(value: JsonElement): List<JsonObject> {
    val list = value as? JsonArray ?: (value as? JsonObject)?.let { obj ->
        sequenceOf("items", "requests", "list", "records").mapNotNull { obj[it] as? JsonArray }.firstOrNull()
    } ?: throw RemoteFailure("Unrecognized desktop response.")
    return list.map { it.jsonObject }
}

internal fun project(value: JsonObject, names: List<String>) = buildJsonObject {
    names.forEach { name ->
        (value[name] as? JsonPrimitive)?.let { put(name, JsonPrimitive(it.content.take(256))) }
    }
}

internal fun messageText(value: JsonElement?, depth: Int = 0): String {
    if (depth > 4) return ""
    return when (value) {
        is JsonPrimitive -> if (value.isString) value.content.take(4000) else ""
        is JsonArray -> value.take(64).map { messageText(it, depth + 1) }.filter(String::isNotBlank).joinToString("\n").take(4000)
        is JsonObject -> when (value.text("type")) {
            null -> messageText(value["content"], depth + 1)
            "text" -> value.text("text").orEmpty().take(4000)
            else -> ""
        }
        else -> ""
    }
}

internal const val MAX_TEXT_OFFSET = 8 * 1024 * 1024

internal fun JsonObject.integer(name: String, default: Int, minimum: Int, maximum: Int): Int =
    get(name)?.let {
        require(it is JsonPrimitive && !it.isString)
        requireNotNull(it.intOrNull).also { number -> require(number in minimum..maximum) }
    } ?: default

internal fun JsonObject.expectedVersion(offset: Int): String? {
    val version = get("version")?.let {
        require(it is JsonPrimitive && it.isString && it.content.matches(Regex("[a-f0-9]{64}")))
        it.content
    }
    require(offset == 0 || version != null) { "Continue text with its returned version." }
    return version
}

internal fun textVersion(vararg values: String): String {
    val digest = MessageDigest.getInstance("SHA-256")
    values.forEach {
        val bytes = it.toByteArray(Charsets.UTF_8)
        digest.update("${bytes.size}:".toByteArray(Charsets.UTF_8))
        digest.update(bytes)
    }
    return digest.digest().joinToString("") { "%02x".format(it) }
}

internal data class TextSlice(val content: String, val total: Int, val next: Int?)

internal fun sliceText(value: String, offset: Int, limit: Int): TextSlice {
    val total = value.codePointCount(0, value.length)
    val start = minOf(offset, total)
    val end = minOf(start + limit, total)
    return TextSlice(
        value.substring(value.offsetByCodePoints(0, start), value.offsetByCodePoints(0, end)),
        total, end.takeIf { it < total },
    )
}

private data class ReadableText(val content: String, val limited: Boolean)

private fun readableText(value: JsonElement?): ReadableText {
    val output = StringBuilder()
    var limited = false
    fun append(text: String) {
        if (text.isBlank()) return
        if (output.isNotEmpty() && output.length < MAX_TEXT_OFFSET) output.append('\n')
        val remaining = MAX_TEXT_OFFSET - output.length
        var end = minOf(text.length, remaining)
        if (end in 1 until text.length && text[end - 1].isHighSurrogate() && text[end].isLowSurrogate()) end--
        output.append(text, 0, end)
        if (text.length > end) limited = true
    }
    fun visit(node: JsonElement?, depth: Int) {
        if (depth > 4) { if (node != null) limited = true; return }
        when (node) {
            is JsonPrimitive -> if (node.isString) append(node.content)
            is JsonArray -> {
                if (node.size > 64) limited = true
                node.take(64).forEach { visit(it, depth + 1) }
            }
            is JsonObject -> when (node.text("type")) {
                null -> visit(node["content"], depth + 1)
                "text" -> append(node.text("text").orEmpty())
            }
            else -> Unit
        }
    }
    visit(value, 0)
    return ReadableText(output.toString(), limited)
}

internal fun projectRequest(
    value: JsonObject, offset: Int = 0, limit: Int = 4000, expectedVersion: String? = null,
): JsonObject {
    val user = readableText(value["userMessage"])
    val assistant = readableText(value["assistantMessage"])
    val version = textVersion(user.content, assistant.content)
    if (expectedVersion != null && expectedVersion != version) throw RemoteFailure("Text changed. Read it again from offset 0.")
    val userSlice = sliceText(user.content, offset, limit)
    val assistantSlice = sliceText(assistant.content, offset, limit)
    require(offset <= maxOf(userSlice.total, assistantSlice.total)) { "Text offset is out of range." }
    val next = listOfNotNull(userSlice.next, assistantSlice.next).minOrNull()
    return buildJsonObject {
        put("request_id", value.text("id").orEmpty())
        put("state", value.text("state")?.take(80) ?: "unknown")
        put("user", userSlice.content); put("assistant", assistantSlice.content)
        put("offset", offset); put("version", version)
        put("truncated", offset > 0 || next != null || user.limited || assistant.limited)
        put("has_more", next != null)
        if (next != null) put("next_offset", next)
        if (user.limited || assistant.limited) put("text_limited", true)
    }
}
