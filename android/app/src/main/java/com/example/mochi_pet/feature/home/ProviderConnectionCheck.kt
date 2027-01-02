package com.example.mochi_pet.feature.home

import com.example.mochi_pet.core.resources.AgentPromptMessage
import com.example.mochi_pet.core.agent.llm.OpenAiChatClient
import com.example.mochi_pet.core.agent.llm.OpenAiChatMessage
import com.example.mochi_pet.core.agent.llm.OpenAiChatRequest
import com.example.mochi_pet.core.agent.llm.OpenAiProviderConfig
import com.example.mochi_pet.core.agent.llm.ProviderProtocolException
import com.example.mochi_pet.core.settings.ProviderSettingsInput
import com.example.mochi_pet.core.settings.validate
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

internal suspend fun checkProviderConnection(input: ProviderSettingsInput, client: OpenAiChatClient) {
    input.validate()
    val config = OpenAiProviderConfig(
        providerType = input.providerType, endpoint = input.endpoint.trim(),
        apiKey = input.apiKeyReplacement.orEmpty().trim(), model = input.model.trim(),
        apiVersion = input.apiVersion.trim(), apiProtocol = input.apiProtocol,
        timeoutSeconds = input.timeoutSeconds.toLong(),
        maxResponseBytes = input.maxResponseBytes, imageInputEnabled = input.imageInputEnabled,
    )
    val tool = buildJsonObject {
        put("type", "function")
        put("function", buildJsonObject {
            put("name", "mochi_connection_check")
            put("description", "A simulated readiness check. Call with empty arguments. No action will be executed.")
            put("parameters", buildJsonObject {
                put("type", "object")
                put("properties", buildJsonObject {})
                put("additionalProperties", false)
            })
        })
    }
    val response = withTimeout(config.timeoutSeconds * 1_000) {
        client.complete(config, OpenAiChatRequest(model = config.model, tools = listOf(tool),
            measurement = com.example.mochi_pet.core.diagnostics.RequestMeasurement(
                purpose = com.example.mochi_pet.core.diagnostics.RequestPurpose.DIAGNOSTIC),
            messages = listOf(OpenAiChatMessage("user", AgentPromptMessage.CONNECTION_CHECK.text))))
    }
    val message = response.choices.singleOrNull()?.message
    val call = message?.toolCalls?.singleOrNull()
    val arguments = call?.let {
        try { Json.parseToJsonElement(it.function.arguments) } catch (_: IllegalArgumentException) { null }
    }
    if (message?.role != "assistant" || call?.type != "function" || call.id.isBlank() ||
        call.function.name != "mochi_connection_check" || arguments != JsonObject(emptyMap())
    ) throw ProviderProtocolException("The model did not return the expected simulated tool call")
}
