package com.example.mochi_pet.core.agent.context

import com.example.mochi_pet.core.agent.llm.OpenAiChatMessage
import com.example.mochi_pet.core.agent.tool.AgentToolJson
import com.example.mochi_pet.core.agent.tool.ToolResultEnvelope
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.put

/** Keep full recent observations for compaction; only project a delta into normal inference requests. */
internal class AppSnapshotHistory {
    private class Page(val message: OpenAiChatMessage, val appId: String, val data: JsonObject, val snapshot: JsonObject) {
        val rows = snapshot.getValue("controls").jsonArray

        private fun replace(fields: JsonObject): OpenAiChatMessage {
            val result = ToolResultEnvelope.success(JsonObject(data - "snapshot" + fields))
            return message.copy(content = AgentToolJson.encode(result))
        }

        fun expired() = replace(buildJsonObject {
            put("expired", true)
            snapshot["text"]?.let { put("text", it) }
            val labels = rows.map {
                val row = it.jsonArray
                if (row.size == 5) JsonArray(listOf(row[1], row[4])) else row[1]
            }
            if (labels.isNotEmpty()) put("labels", JsonArray(labels))
            put("truncated", snapshot.getValue("truncated"))
        })

        fun delta(base: Page): OpenAiChatMessage? {
            if (appId != base.appId ||
                snapshot["truncated"] != JsonPrimitive(false) || base.snapshot["truncated"] != JsonPrimitive(false)
            ) return null
            val scope = snapshot["scope"] ?: return null
            if ("scope" !in base.snapshot) return null
            val delta = buildJsonArray {
                add(scope)
                rows.forEachIndexed { index, item ->
                    val row = item.jsonArray
                    val old = base.rows.getOrNull(index)?.jsonArray
                    if (old == row) return@forEachIndexed
                    // A short row changes only the label, never actions, role or checked state.
                    if (old != null && old.size == row.size && (2 until row.size).all { old[it] == row[it] }) {
                        add(JsonArray(row.subList(0, 2)))
                    } else add(row)
                }
                // A mostly different page is easier to interpret directly than as a patch.
                if ((delta.size - 1) * 2 > rows.size || rows.size * 2 < base.rows.size) return null
            }
            val projected = replace(buildJsonObject {
                put("delta", delta)
                if (rows.size != base.rows.size) put("count", rows.size)
                if (snapshot["text"] != base.snapshot["text"]) put("text", snapshot["text"] ?: JsonArray(emptyList()))
            })
            return projected.takeIf { it.content.orEmpty().length < message.content.orEmpty().length }
        }
    }

    private var base: Page? = null
    private var latest: Page? = null
    private var delta: OpenAiChatMessage? = null

    fun record(trajectory: MutableList<OpenAiChatMessage>, name: String, result: ToolResultEnvelope) {
        val appId = result.snapshotAppId ?: return
        val data = result.data as? JsonObject ?: return
        val snapshot = data["snapshot"] as? JsonObject ?: return
        val page = Page(trajectory.last(), appId, data, snapshot)
        base?.let { old ->
            val index = trajectory.indexOfLast { it === old.message }
            if (index >= 0) trajectory[index] = old.expired()
        }
        base = latest
        latest = page
        delta = if (name == "app_read" || "outcome" in data) null else base?.let(page::delta)
    }

    fun project(message: OpenAiChatMessage) = if (message === latest?.message) delta ?: message else message

    fun retain(tail: List<OpenAiChatMessage>) {
        if (tail.none { it === base?.message }) {
            base = null
            delta = null
        }
        if (tail.none { it === latest?.message }) latest = null
    }
}
