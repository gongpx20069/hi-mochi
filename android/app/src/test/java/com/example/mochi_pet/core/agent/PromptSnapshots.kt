package com.example.mochi_pet.core.agent

import com.example.mochi_pet.core.agent.llm.OpenAiChatMessage
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals

private val snapshotJson = Json { prettyPrint = true }

internal fun assertPromptSnapshot(name: String, messages: List<OpenAiChatMessage>) {
    val actual = snapshotJson.encodeToString(messages) + "\n"
    val expected = checkNotNull(object {}.javaClass.getResourceAsStream("/prompts/$name.json")) {
        "Missing prompt regression fixture: $name"
    }.bufferedReader().use { it.readText() }
    assertEquals(name, expected, actual)
}
