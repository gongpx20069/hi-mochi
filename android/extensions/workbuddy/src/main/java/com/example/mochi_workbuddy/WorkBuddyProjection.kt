package com.example.mochi_workbuddy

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

internal fun projectRequest(value: JsonObject) = buildJsonObject {
    put("request_id", value.text("id").orEmpty())
    put("state", value.text("state")?.take(80) ?: "unknown")
    put("user", messageText(value["userMessage"]))
    put("assistant", messageText(value["assistantMessage"]))
}
