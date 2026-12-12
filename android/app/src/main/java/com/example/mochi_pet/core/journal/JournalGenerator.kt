package com.example.mochi_pet.core.journal

import com.example.mochi_pet.core.resources.AgentPrompt
import com.example.mochi_pet.core.agent.llm.OpenAiChatClient
import com.example.mochi_pet.core.agent.llm.OpenAiChatMessage
import com.example.mochi_pet.core.agent.llm.OpenAiChatRequest
import com.example.mochi_pet.core.agent.llm.OpenAiProviderConfig
import java.time.LocalDate
import java.time.ZoneId
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put

class JournalGenerator(private val client: OpenAiChatClient) {
    private val json = Json { explicitNulls = false }

    suspend fun generate(
        date: LocalDate,
        zone: ZoneId,
        language: String,
        evidence: JournalEvidence,
        provider: OpenAiProviderConfig,
    ): JournalDraft {
        val records = listOf(
            "conversation_history" to evidence.conversations,
            "user_schedules" to evidence.userSchedules,
            "mochi_tasks" to evidence.mochiTasks,
        ).flatMap { (section, values) ->
            values.flatMap { record ->
                val parts = record.text.chunked(8_000).ifEmpty { listOf("") }
                parts.mapIndexed { index, text ->
                    val encoded = json.encodeToJsonElement(JournalRecord.serializer(), record.copy(
                        text = text, part = if (parts.size == 1) null else "${index + 1}/${parts.size}",
                    )).jsonObject
                    section to if (section == "conversation_history") encoded else JsonObject(
                        encoded + ("recurring" to (record.recurring?.let(::JsonPrimitive) ?: JsonNull)),
                    )
                }
            }
        }
        require(records.sumOf { it.second.toString().length.toLong() } <= 512_000) {
            "Too much material for automatic journal generation"
        }
        if (records.isEmpty()) return JournalDraft("empty", "", "")
        val context = "Target date: $date\nTimezone: ${zone.id}\nOutput language: $language\n" +
            "Window: [${date.atStartOfDay(zone).toInstant()}, ${date.plusDays(1).atStartOfDay(zone).toInstant()})"
        var calls = 0
        suspend fun summarize(material: JsonObject, intermediate: Boolean): JournalDraft {
            check(++calls <= 64) { "Journal generation exceeded its request budget" }
            val writing = if (intermediate) AgentPrompt.JOURNAL_INTERMEDIATE_WRITING.text else AgentPrompt.JOURNAL_FINAL_WRITING.text
            val rules = "${AgentPrompt.JOURNAL_RULES.text}\n\n$writing\n\n${AgentPrompt.JOURNAL_OUTPUT_RULES.text}\n\n$context"
            val response = client.complete(provider, OpenAiChatRequest(messages = listOf(
                OpenAiChatMessage("system", rules),
                OpenAiChatMessage("user", material.toString()),
            ), measurement = com.example.mochi_pet.core.diagnostics.RequestMeasurement(
                purpose = com.example.mochi_pet.core.diagnostics.RequestPurpose.JOURNAL,
            )))
            val message = response.choices.singleOrNull()?.message
                ?: error("Journal provider returned an invalid response")
            require(message.toolCalls.isNullOrEmpty()) { "Journal generation cannot invoke tools" }
            return json.decodeFromString<JournalDraft>(requireNotNull(message.content)).validated(intermediate)
        }
        var batches = mutableListOf<JsonObject>()
        var batch = mutableListOf<Pair<String, kotlinx.serialization.json.JsonElement>>()
        var size = 0
        for (record in records) {
            val length = record.second.toString().length
            require(length <= 14_000) { "Journal record exceeds the input budget" }
            if (size + length > 14_000 && batch.isNotEmpty()) {
                batches += material(batch)
                batch = mutableListOf()
                size = 0
            }
            batch += record
            size += length
        }
        if (batch.isNotEmpty()) batches += material(batch)
        while (batches.size > 1) {
            val summaries = batches.map { summarize(it, intermediate = true) }.filter { it.status == "written" }
            if (summaries.isEmpty()) return JournalDraft("empty", "", "")
            batches = summaries.chunked(6).map { items ->
                buildJsonObject {
                    put("chunk_summaries", JsonArray(items.map { json.encodeToJsonElement(JournalDraft.serializer(), it) }))
                }
            }.toMutableList()
        }
        return summarize(batches.single(), intermediate = false)
    }

    private fun material(records: List<Pair<String, kotlinx.serialization.json.JsonElement>>) = buildJsonObject {
        for (section in listOf("conversation_history", "user_schedules", "mochi_tasks")) {
            put(section, JsonArray(records.filter { it.first == section }.map { it.second }))
        }
    }
}
