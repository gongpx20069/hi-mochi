package com.example.mochi_pet.core.agent.llm

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

@Serializable
internal enum class InstructionMessageRole(val wireName: String) {
    @SerialName("system") SYSTEM("system"),
    @SerialName("developer") DEVELOPER("developer"),
}

@Serializable
internal data class ProviderMessageRoleRule(
    val providers: Set<String>,
    val apiProtocol: ApiProtocol,
    val role: InstructionMessageRole,
    val models: Set<String>? = null,
    val apiVersions: Set<String>? = null,
)

@Serializable
internal data class ProviderMessageRoles(
    val defaultRole: InstructionMessageRole,
    val rules: List<ProviderMessageRoleRule>,
) {
    init {
        require(defaultRole == InstructionMessageRole.SYSTEM) { "Unknown interfaces must use the system role" }
        require(rules.all {
            it.providers.isNotEmpty() && it.providers.all(String::isNotBlank) &&
                (it.models == null || it.models.isNotEmpty() && it.models.all(String::isNotBlank)) &&
                (it.apiVersions == null || it.apiVersions.isNotEmpty() && it.apiVersions.all(String::isNotBlank))
        }) { "Message role selectors must not be empty" }
    }

    fun roleFor(config: OpenAiProviderConfig): String {
        val provider = if (config.isOfficialAzureEndpoint()) "azure-openai" else config.catalogProvider()
        return (rules.firstOrNull {
            provider in it.providers && config.apiProtocol == it.apiProtocol &&
                (it.models == null || config.model.trim() in it.models) &&
                (it.apiVersions == null || config.apiVersion.trim() in it.apiVersions)
        }?.role ?: defaultRole).wireName
    }

    companion object {
        val bundled: ProviderMessageRoles by lazy {
            checkNotNull(ProviderMessageRoles::class.java.getResourceAsStream("/providers/message-roles.json")) {
                "Bundled provider message roles are missing"
            }.bufferedReader(Charsets.UTF_8).use { Json.decodeFromString<ProviderMessageRoles>(it.readText()) }
        }
    }
}

internal fun OpenAiChatRequest.withProviderMessageRoles(config: OpenAiProviderConfig): OpenAiChatRequest {
    if (messages.none { it.role == "developer" }) return this
    val role = ProviderMessageRoles.bundled.roleFor(config)
    if (role == "developer") return this
    return copy(messages = messages.map { if (it.role == "developer") it.copy(role = role) else it })
}
