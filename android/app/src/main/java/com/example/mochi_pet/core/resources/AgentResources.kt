package com.example.mochi_pet.core.resources

import com.example.mochi_pet.core.agent.tool.EnglishToolSchemas
import com.example.mochi_pet.core.agent.tool.ToolSchemaLanguage
import com.example.mochi_pet.core.skills.MochiSkill
import com.example.mochi_pet.core.skills.SkillOrigin
import java.io.InputStream
import java.security.MessageDigest
import java.time.Instant
import java.util.concurrent.ConcurrentHashMap
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

@Serializable
data class SkillProviderRequirement(val label: String, @SerialName("tool_prefixes") val toolPrefixes: Set<String>)

@Serializable
data class BundledSkillConfig(
    val version: Int,
    val id: String,
    @SerialName("display_name") val displayName: String,
    val order: Int,
    @SerialName("default_enabled") val defaultEnabled: Boolean,
    @SerialName("legacy_ids") val legacyIds: Set<String>,
    @SerialName("required_tools") val requiredTools: Set<String>,
    @SerialName("optional_tools") val optionalTools: Set<String>,
    @SerialName("provider_requirement") val providerRequirement: SkillProviderRequirement? = null,
)

@Serializable
data class BundledSkill(
    val name: String,
    val description: String,
    val document: String,
    val config: BundledSkillConfig,
    val resources: Set<String>,
)

@Serializable
private data class ResourceDigest(val sha256: String, val bytes: Int)

@Serializable
private data class ResourceIndex(
    val version: Int,
    val files: Map<String, ResourceDigest>,
    val skills: List<BundledSkill>,
    val annotations: Map<String, String> = emptyMap(),
)

@Serializable
private data class EnglishAnnotations(
    val version: Int,
    val name: String,
    @SerialName("source_sha256") val sourceSha256: String,
    val translations: Map<String, String>,
)

class AgentResourceCatalog(private val open: (String) -> InputStream) {
    private val texts = ConcurrentHashMap<String, String>()
    private val schemas = ConcurrentHashMap<String, JsonObject>()
    private val annotations = ConcurrentHashMap<String, EnglishAnnotations>()
    private val index by lazy {
        open("index.json").bufferedReader(Charsets.UTF_8).use { Json.decodeFromString<ResourceIndex>(it.readText()) }
            .also { require(it.version == 1) { "Unsupported bundled Agent resource version" } }
    }
    val skills: List<BundledSkill> get() = index.skills
    val skillsById: Map<String, BundledSkill> by lazy { skills.associateBy { it.config.id } }
    val skillsByName: Map<String, BundledSkill> by lazy { skills.associateBy(BundledSkill::name) }
    val legacyIds: Map<String, Set<String>> by lazy { skills.associate { it.config.id to it.config.legacyIds } }
    val builtInSkills: List<MochiSkill> by lazy {
        skills.map { skill ->
            val content = readText(skill.document)
            val digest = sha256(content)
            MochiSkill(
                id = skill.config.id,
                name = skill.config.displayName,
                description = skill.description,
                content = content,
                origin = SkillOrigin.BUILT_IN,
                source = "Mochi",
                sourceUrl = "",
                upstreamDigest = digest,
                localDigest = digest,
                enabled = skill.config.defaultEnabled,
                modified = false,
                updateAvailable = false,
                installedAt = Instant.EPOCH,
                updatedAt = Instant.EPOCH,
            )
        }
    }

    fun readText(path: String): String = texts.computeIfAbsent(path) {
        val expected = index.files[path] ?: error("Unknown bundled Agent resource: $path")
        val bytes = open(path).use { it.readBytes() }
        check(bytes.size == expected.bytes && sha256(bytes) == expected.sha256) { "Bundled Agent resource failed integrity validation: $path" }
        bytes.toString(Charsets.UTF_8)
    }

    fun skillResource(skillName: String, resourcePath: String): String? {
        val path = normalizeResourcePath(resourcePath)
        val skill = skillsByName[skillName] ?: return null
        if (path !in skill.resources) return null
        return readText("skills/$skillName/$path")
    }

    fun toolDefinition(name: String): JsonObject = schemas.computeIfAbsent(name) {
        val schema = Json.parseToJsonElement(readText("tools/builtin/$name/definition.json")).jsonObject
        check(schema.getValue("function").jsonObject.getValue("name").jsonPrimitive.content == name)
        ToolSchemaLanguage.requireEnglish(schema)
        schema
    }

    val tencentDescriptions: Map<String, String> by lazy {
        Json.decodeFromString<Map<String, String>>(readText("tools/tencent-docs/descriptions.en.json"))
    }
    val feishuDescriptions: Map<String, String> by lazy {
        Json.decodeFromString<Map<String, String>>(readText("tools/feishu/descriptions.en.json"))
    }
    val dingTalkDocumentDescriptions: Map<String, String> by lazy {
        Json.decodeFromString<Map<String, String>>(readText("tools/dingtalk-docs/descriptions.en.json"))
    }
    val dingTalkChatDescriptions: Map<String, String> by lazy {
        Json.decodeFromString<Map<String, String>>(readText("tools/dingtalk-chat/descriptions.en.json"))
    }

    val promptMessages: Map<String, String> by lazy {
        Json.decodeFromString<Map<String, String>>(readText("prompts/messages.json")).also { messages ->
            check(messages.keys == AgentPromptMessage.entries.map { it.name }.toSet()) {
                "Bundled prompt message IDs do not match the runtime contract"
            }
            messages.values.forEach {
                check(it.isNotBlank()) { "Bundled prompt message must not be blank" }
                ToolSchemaLanguage.requireEnglishText(it)
            }
        }
    }

    fun englishAnnotations(schema: JsonObject): Map<String, String>? {
        val name = schema["function"]?.jsonObject?.get("name")?.jsonPrimitive?.content ?: return null
        val path = index.annotations[name] ?: return null
        val entry = annotations.computeIfAbsent(path) { Json.decodeFromString<EnglishAnnotations>(readText(it)) }
        check(entry.version == 1 && entry.name == name) { "Invalid bundled English annotation identity: $path" }
        if (entry.sourceSha256 != EnglishToolSchemas.schemaFingerprint(schema)) return null
        return entry.translations
    }

    fun preloadToolDefinitions() {
        index.files.keys.filter { it.startsWith("tools/builtin/") && it.endsWith("/definition.json") }
            .forEach { toolDefinition(it.removePrefix("tools/builtin/").substringBefore('/')) }
    }

    companion object {
        fun normalizeResourcePath(value: String): String {
            val normalized = value.replace('\\', '/')
            require(normalized.length in 1..240 && normalized.split('/').all {
                Regex("[A-Za-z0-9][A-Za-z0-9_.-]*").matches(it)
            }) { "resource_path must be a registered relative Skill path" }
            require(normalized.startsWith("references/") || normalized.startsWith("assets/")) {
                "Only registered Skill references and assets can be read"
            }
            return normalized
        }

        fun sha256(value: String): String = sha256(value.toByteArray(Charsets.UTF_8))
        private fun sha256(bytes: ByteArray): String = MessageDigest.getInstance("SHA-256")
            .digest(bytes).joinToString("") { "%02x".format(it) }
    }
}

object AgentResources {
    val catalog = AgentResourceCatalog { path ->
        checkNotNull(AgentResources::class.java.getResourceAsStream("/assets/agent_resource/$path")) {
            "Bundled Agent resource is missing: $path"
        }
    }

    fun toolDefinition(name: String): JsonObject = catalog.toolDefinition(name)
}
