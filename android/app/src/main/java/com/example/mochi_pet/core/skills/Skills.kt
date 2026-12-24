package com.example.mochi_pet.core.skills

import com.example.mochi_pet.core.resources.AgentResources
import com.example.mochi_pet.core.database.dao.SkillDao
import com.example.mochi_pet.core.database.entity.SkillEntity
import com.example.mochi_pet.core.memory.MEMORY_RECALL_SKILL
import com.example.mochi_pet.core.agent.tool.AgentTool
import com.example.mochi_pet.core.agent.tool.ToolErrorCode
import com.example.mochi_pet.core.agent.tool.ToolExecutionContext
import com.example.mochi_pet.core.agent.tool.ToolInputException
import com.example.mochi_pet.core.agent.tool.ToolResultEnvelope
import com.example.mochi_pet.core.agent.tool.ToolSchemaLanguage
import java.security.MessageDigest
import java.time.Clock
import java.time.Instant
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

enum class SkillOrigin {
    BUILT_IN,
    MARKET,
}

data class MochiSkill(
    val id: String,
    val name: String,
    val description: String,
    val content: String,
    val origin: SkillOrigin,
    val source: String,
    val sourceUrl: String,
    val upstreamVersion: String? = null,
    val upstreamDigest: String,
    val localDigest: String,
    val enabled: Boolean,
    val modified: Boolean,
    val updateAvailable: Boolean,
    val installedAt: Instant,
    val updatedAt: Instant,
    val lastCheckedAt: Instant? = null,
)

data class AgentSkillMetadata(
    val name: String,
    val description: String,
    val location: String,
)

suspend fun List<AgentSkillMetadata>.prepareForModel(
    prepareText: suspend (String) -> String,
): List<AgentSkillMetadata> = map { skill ->
    skill.copy(description = ToolSchemaLanguage.requireEnglishText(prepareText(skill.description)))
}

data class SkillReadiness(
    val requiredTools: Set<String>,
    val readyTools: Set<String>,
    val requirements: Map<String, Set<String>> =
        requiredTools.associateWith { setOf(it) },
    val anyToolRequirements: Map<String, Set<String>> = emptyMap(),
    val declarationError: String? = null,
) {
    val missingTools: Set<String>
        get() = requiredTools - readyTools

    val missingRequirements: Set<String>
        get() = requirements
            .filterValues { tools -> !readyTools.containsAll(tools) }
            .keys + anyToolRequirements.filterValues { tools -> tools.none { it in readyTools } }.keys +
            listOfNotNull(declarationError)

    val isReady: Boolean
        get() = missingRequirements.isEmpty()
}

data class SkillToolResolution(
    val readiness: SkillReadiness,
    val toolNames: Set<String>,
)

interface SkillRepository {
    suspend fun listSkills(): List<MochiSkill>

    suspend fun listEnabledMetadata(
        availableToolNames: Set<String>? = null,
    ): List<AgentSkillMetadata>

    suspend fun loadEnabledSkill(name: String): MochiSkill?

    suspend fun install(download: DownloadedSkill): MochiSkill

    suspend fun updateContent(id: String, content: String): MochiSkill

    suspend fun setEnabled(id: String, enabled: Boolean): MochiSkill

    suspend fun applyUpstream(download: DownloadedSkill): MochiSkill

    suspend fun markChecked(
        id: String,
        upstreamDigest: String,
    ): MochiSkill

    suspend fun delete(id: String)
}

class RoomSkillRepository(
    private val skillDao: SkillDao,
    private val clock: Clock = Clock.systemUTC(),
    private val journalEnabled: suspend () -> Boolean = { false },
) : SkillRepository {
    override suspend fun listSkills(): List<MochiSkill> = withContext(Dispatchers.IO) {
        val stored = skillDao.listAll()
        val retired = stored.filter { it.id in RETIRED_BUILT_IN_SKILL_IDS }
        retired.forEach { skillDao.delete(it) }
        val activeStored = stored.filterNot {
            it.id in RETIRED_BUILT_IN_SKILL_IDS
        }
        val overrides = activeStored.associateBy(SkillEntity::id)
        BUILT_IN_SKILLS.map { it.withEnablement(overrides) } + activeStored
            .filterNot { it.id in BUILT_IN_SKILL_IDS }
            .map(SkillEntity::toDomain)
    }

    private suspend fun MochiSkill.withEnablement(overrides: Map<String, SkillEntity>): MochiSkill {
        val legacyEnabled = BUILT_IN_SKILL_ID_ALIASES[id]?.mapNotNull { overrides[it]?.enabled }
            ?.takeIf { it.isNotEmpty() }?.any { it }
        return copy(enabled = if (id == MEMORY_RECALL_SKILL) journalEnabled() else
            overrides[id]?.enabled ?: legacyEnabled ?: enabled)
    }

    override suspend fun listEnabledMetadata(
        availableToolNames: Set<String>?,
    ): List<AgentSkillMetadata> =
        listSkills()
            .filter(MochiSkill::enabled)
            .filter { declaredSkillTools(it.content).error == null }
            .filter { skill ->
                availableToolNames == null ||
                    skill.readiness(availableToolNames).isReady
            }
            .map(MochiSkill::toAgentSkillMetadata)

    override suspend fun loadEnabledSkill(name: String): MochiSkill? = withContext(Dispatchers.IO) {
        val stored = skillDao.listAll().filterNot { it.id in RETIRED_BUILT_IN_SKILL_IDS }
        val overrides = stored.associateBy(SkillEntity::id)
        val matches = BUILT_IN_SKILLS.filter { it.standardName == name }
            .map { it.withEnablement(overrides) }.filter(MochiSkill::enabled) +
            stored.filter { it.enabled && it.id !in BUILT_IN_SKILL_IDS }
                .map(SkillEntity::toDomain).filter { it.standardName == name }
        if (matches.size > 1) throw ToolInputException("Ambiguous Skill name: $name. Rename or disable duplicate Skills.")
        matches.singleOrNull()
    }

    override suspend fun install(download: DownloadedSkill): MochiSkill {
        val now = clock.instant()
        val existing = skillDao.getById(download.marketId)
        val skill = MochiSkill(
            id = download.marketId,
            name = download.name,
            description = download.description,
            content = download.content,
            origin = SkillOrigin.MARKET,
            source = download.source,
            sourceUrl = download.sourceUrl,
            upstreamVersion = download.version,
            upstreamDigest = download.digest,
            localDigest = download.digest,
            enabled = existing?.enabled ?: false,
            modified = false,
            updateAvailable = false,
            installedAt = existing?.installedAtEpochMillis
                ?.let(Instant::ofEpochMilli)
                ?: now,
            updatedAt = now,
            lastCheckedAt = now,
        )
        skill.requireAgentSkillCompatible()
        skillDao.upsert(skill.toEntity())
        return skill
    }

    override suspend fun updateContent(
        id: String,
        content: String,
    ): MochiSkill {
        val existing = requireMarketSkill(id)
        val normalized = content.trim()
        require(normalized.isNotEmpty()) { "Skill content must not be empty" }
        require(normalized.length <= MAX_SKILL_CHARS) {
            "Skill content is too large"
        }
        val updated = existing.copy(
            content = normalized,
            localDigest = sha256(normalized),
            modified = sha256(normalized) != existing.upstreamDigest,
            updatedAtEpochMillis = clock.millis(),
        )
        updated.toDomain().requireAgentSkillCompatible()
        skillDao.upsert(updated)
        return updated.toDomain()
    }

    override suspend fun setEnabled(
        id: String,
        enabled: Boolean,
    ): MochiSkill {
        require(id != MEMORY_RECALL_SKILL) { "Memory Recall is managed by Daily journal in Settings" }
        BUILT_IN_SKILLS.firstOrNull { it.id == id }?.let { builtIn ->
            val updated = builtIn.copy(
                enabled = enabled,
                updatedAt = clock.instant(),
            )
            skillDao.upsert(updated.toEntity())
            return updated
        }
        val existing = requireMarketSkill(id).copy(
            enabled = enabled,
            updatedAtEpochMillis = clock.millis(),
        )
        skillDao.upsert(existing)
        return existing.toDomain()
    }

    override suspend fun applyUpstream(
        download: DownloadedSkill,
    ): MochiSkill {
        val existing = requireMarketSkill(download.marketId)
        val updated = existing.copy(
            name = download.name,
            description = download.description,
            content = download.content,
            sourceUrl = download.sourceUrl,
            upstreamVersion = download.version,
            upstreamDigest = download.digest,
            localDigest = download.digest,
            modified = false,
            updateAvailable = false,
            updatedAtEpochMillis = clock.millis(),
            lastCheckedAtEpochMillis = clock.millis(),
        )
        updated.toDomain().requireAgentSkillCompatible()
        skillDao.upsert(updated)
        return updated.toDomain()
    }

    override suspend fun markChecked(
        id: String,
        upstreamDigest: String,
    ): MochiSkill {
        val current = requireMarketSkill(id)
        val existing = current.copy(
            updateAvailable = upstreamDigest != current.upstreamDigest,
            lastCheckedAtEpochMillis = clock.millis(),
        )
        skillDao.upsert(existing)
        return existing.toDomain()
    }

    override suspend fun delete(id: String) {
        skillDao.delete(requireMarketSkill(id))
    }

    private suspend fun requireMarketSkill(id: String): SkillEntity =
        skillDao.getById(id)
            ?.takeUnless { it.id in BUILT_IN_SKILL_IDS }
            ?: throw IllegalArgumentException("Market skill not found")
}

private fun SkillEntity.toDomain(): MochiSkill =
    MochiSkill(
        id = id,
        name = name,
        description = description,
        content = content,
        origin = SkillOrigin.MARKET,
        source = source,
        sourceUrl = sourceUrl,
        upstreamVersion = upstreamVersion,
        upstreamDigest = upstreamDigest,
        localDigest = localDigest,
        enabled = enabled,
        modified = modified,
        updateAvailable = updateAvailable,
        installedAt = Instant.ofEpochMilli(installedAtEpochMillis),
        updatedAt = Instant.ofEpochMilli(updatedAtEpochMillis),
        lastCheckedAt = lastCheckedAtEpochMillis?.let(Instant::ofEpochMilli),
    )

private fun MochiSkill.toEntity(): SkillEntity =
    SkillEntity(
        id = id,
        name = name,
        description = description,
        content = content,
        source = source,
        sourceUrl = sourceUrl,
        upstreamVersion = upstreamVersion,
        upstreamDigest = upstreamDigest,
        localDigest = localDigest,
        enabled = enabled,
        modified = modified,
        updateAvailable = updateAvailable,
        installedAtEpochMillis = installedAt.toEpochMilli(),
        updatedAtEpochMillis = updatedAt.toEpochMilli(),
        lastCheckedAtEpochMillis = lastCheckedAt?.toEpochMilli(),
    )

fun sha256(content: String): String =
    MessageDigest.getInstance("SHA-256")
        .digest(content.toByteArray())
        .joinToString("") { "%02x".format(it) }

private const val MAX_SKILL_CHARS = 200_000

class LoadSkillTool(
    private val repository: SkillRepository,
    private val availableToolNames: Set<String>,
    private val prepareText: suspend (String) -> String = { ToolSchemaLanguage.requireEnglishText(it) },
    private val availableToolNamesProvider: suspend () -> Set<String> = { availableToolNames },
) : AgentTool {
    override val name: String = "load_skill"

    override val schema: JsonObject = AgentResources.toolDefinition(name)

    override suspend fun execute(
        arguments: JsonObject,
        context: ToolExecutionContext,
    ): ToolResultEnvelope {
        if (arguments.keys.any { it !in setOf("skill_name", "tool_cursor", "resource_path", "resource_cursor") }) {
            throw ToolInputException("Unexpected load_skill fields")
        }
        val skillName = (arguments["skill_name"] as? JsonPrimitive)?.takeIf { it.isString }?.content
            ?.takeIf(::isValidSkillName) ?: throw ToolInputException("skill_name must be an exact listed Skill name")
        val cursor = if ("tool_cursor" in arguments) {
            (arguments["tool_cursor"] as? JsonPrimitive)?.takeIf { it.isString }?.content
                ?: throw ToolInputException("tool_cursor must be a string")
        } else null
        val resourcePath = arguments.optionalResourceField("resource_path")
        val resourceCursor = arguments.optionalResourceField("resource_cursor")
        if (resourceCursor != null && resourcePath == null) throw ToolInputException("resource_cursor requires resource_path")
        if (cursor != null && resourcePath != null) throw ToolInputException("tool_cursor and resource_path are mutually exclusive")
        val skill = repository.loadEnabledSkill(skillName)
            ?: return ToolResultEnvelope.error(
                ToolErrorCode.NOT_FOUND,
                "Skill is unavailable or disabled: $skillName",
            )
        val availableToolNames = availableToolNamesProvider()
        val resolution = skill.resolveTools(availableToolNames)
        val readiness = resolution.readiness
        if (!readiness.isReady) {
            return ToolResultEnvelope.error(
                ToolErrorCode.PERMISSION_DENIED,
                "Skill requires disabled or unavailable tools: " +
                    readiness.missingRequirements.sorted().joinToString(),
            )
        }
        if (resourcePath != null) {
            val normalized = com.example.mochi_pet.core.resources.AgentResourceCatalog.normalizeResourcePath(resourcePath)
            val source = if (skill.origin == SkillOrigin.BUILT_IN) withContext(Dispatchers.IO) {
                AgentResources.catalog.skillResource(skillName, normalized)
            } else null
            if (source == null) return ToolResultEnvelope.error(ToolErrorCode.NOT_FOUND, "Skill resource is not registered: $normalized")
            val text = ToolSchemaLanguage.requireEnglishText(prepareText(source))
            val page = try {
                SkillResourcePage.read(skill, normalized, text, resourceCursor)
            } catch (_: SkillResourceChangedException) {
                return ToolResultEnvelope.error(ToolErrorCode.STALE_REF, "Skill resource changed; load it again without resource_cursor.")
            }
            currentCoroutineContext().ensureActive()
            if (repository.loadEnabledSkill(skillName) != skill ||
                skill.resolveTools(availableToolNamesProvider()) != resolution
            ) return ToolResultEnvelope.error(ToolErrorCode.STALE_REF, "Skill or its available Tools changed while reading its resource.")
            return ToolResultEnvelope.success(buildJsonObject {
                put("name", skillName)
                put("resource_path", normalized)
                put("content", page.content)
                page.nextCursor?.let { put("next_resource_cursor", it) }
            })
        }
        val directory = try {
            SkillToolDirectory.page(skill, resolution.toolNames, context.toolDirectory, cursor)
        } catch (_: SkillToolDirectoryChangedException) {
            return ToolResultEnvelope.error(ToolErrorCode.STALE_REF, "Skill or Tool directory changed; load the Skill again without tool_cursor.")
        }
        val document = if (cursor == null) skill.standardDocument(resolution.toolNames, prepareText) else ""
        if (repository.loadEnabledSkill(skillName) != skill ||
            skill.resolveTools(availableToolNamesProvider()) != resolution
        ) {
            return ToolResultEnvelope.error(ToolErrorCode.STALE_REF, "Skill or its available Tools changed during preparation; load it again.")
        }
        return ToolResultEnvelope.success(
            buildJsonObject {
                put("name", skill.standardName)
                put("location", skill.toAgentSkillMetadata().location)
                put("content", document + directory.content)
                if (cursor == null && skill.origin == SkillOrigin.BUILT_IN) {
                    val resources = AgentResources.catalog.skillsByName[skillName]?.resources.orEmpty()
                    if (resources.isNotEmpty()) put("resources", JsonArray(resources.sorted().map(::JsonPrimitive)))
                }
                if (directory.totalCount > 0) put("related_tool_count", directory.totalCount)
                directory.nextCursor?.let { put("next_tool_cursor", it) }
            },
        )
    }
}

private fun JsonObject.optionalResourceField(name: String): String? =
    if (name !in this) null else (this[name] as? JsonPrimitive)?.takeIf { it.isString }?.content
        ?: throw ToolInputException("$name must be a string")

private val MochiSkill.standardName: String
    get() = when (origin) {
        SkillOrigin.BUILT_IN -> id.substringAfter("builtin:")
        SkillOrigin.MARKET -> parseFrontmatterField(content, "name")
            ?.takeIf(::isValidSkillName)
            ?: name.toSkillSlug()
    }

private suspend fun MochiSkill.standardDocument(
    resolvedToolNames: Set<String>,
    prepareText: suspend (String) -> String,
): String {
    val modelDescription = ToolSchemaLanguage.requireEnglishText(prepareText(description))
    val modelSource = ToolSchemaLanguage.requireEnglishText(prepareText(source.ifBlank { "local" }))
    val modelBody = ToolSchemaLanguage.requireEnglishText(prepareText(stripFrontmatter(content).trim()))
    return buildString {
        appendLine("---")
        appendLine("name: $standardName")
        appendLine(
            "description: \"" +
                modelDescription.replace("\n", " ").trim().yamlEscape() +
                "\"",
        )
        appendLine("metadata:")
        appendLine(
            "  source: \"${modelSource.yamlEscape()}\"",
        )
        resolvedToolNames.takeIf { it.isNotEmpty() }?.let { tools ->
            appendLine("allowed-tools: ${tools.sorted().joinToString(" ")}")
        }
        appendLine("---")
        appendLine()
        append(modelBody)
    }
}

val MochiSkill.requiredToolNames: Set<String>
    get() = bundledConfig?.requiredTools
        ?: declaredSkillTools(content).names

private fun MochiSkill.toAgentSkillMetadata(): AgentSkillMetadata =
    requireAgentSkillCompatible().let {
        AgentSkillMetadata(
            name = standardName,
            description = description.trim(),
            location = when (origin) {
                SkillOrigin.BUILT_IN ->
                    "builtin://$standardName/SKILL.md"
                SkillOrigin.MARKET ->
                    "installed://$standardName/SKILL.md"
            },
        )
    }

private fun MochiSkill.requireAgentSkillCompatible(): MochiSkill {
    require(isValidSkillName(standardName)) {
        "Skill name is not Agent Skills compatible"
    }
    require(description.trim().length in 1..1024) {
        "Skill description must contain 1-1024 characters"
    }
    require(declaredSkillTools(content).error == null) { INVALID_SKILL_TOOLS }
    return this
}

private fun String.toSkillSlug(): String =
    lowercase()
        .replace(Regex("[^a-z0-9]+"), "-")
        .trim('-')
        .take(64)
        .trimEnd('-')
        .ifBlank { "installed-skill" }

private fun String.yamlEscape(): String =
    replace("\\", "\\\\").replace("\"", "\\\"")

private val SKILL_NAME_PATTERN = Regex("[a-z0-9]+(?:-[a-z0-9]+)*")

internal fun isValidSkillName(value: String): Boolean =
    value.length in 1..64 && SKILL_NAME_PATTERN.matches(value)

private fun parseFrontmatterField(
    content: String,
    field: String,
): String? {
    val lines = content.removePrefix("\uFEFF").lineSequence().iterator()
    if (!lines.hasNext() || lines.next().trim() != "---") return null
    var value: String? = null
    for (line in lines) {
        if (line.trim() == "---") return value
        val separator = line.indexOf(':')
        if (value == null && separator > 0 && line.substring(0, separator).trim() == field) {
            value = line.substring(separator + 1).trim().trim('"', '\'')
        }
    }
    return null
}

private fun stripFrontmatter(content: String): String {
    val lines = content.removePrefix("\uFEFF").lines()
    if (lines.firstOrNull()?.trim() != "---") {
        return content
    }
    val end = lines.drop(1).indexOfFirst { it.trim() == "---" }
    return if (end < 0) content else lines.drop(end + 2).joinToString("\n")
}

private const val INVALID_SKILL_TOOLS = "Invalid Skill tool declaration"
private data class DeclaredSkillTools(val names: Set<String>, val error: String? = null)

private fun declaredSkillTools(content: String): DeclaredSkillTools {
    val lines = content.removePrefix("\uFEFF").lineSequence().iterator()
    if (!lines.hasNext() || lines.next().trim() != "---") return DeclaredSkillTools(emptySet())
    val header = mutableListOf<String>()
    var closed = false
    for (line in lines) {
        if (line.trim() == "---") {
            closed = true
            break
        }
        header += line
    }
    if (!closed) return DeclaredSkillTools(emptySet(), INVALID_SKILL_TOOLS)
    val fields = header.joinToString("\n").trimIndent().lines()
    val key = Regex("""^(?:allowed-tools|"allowed-tools"|'allowed-tools')\s*:""")
    val declarations = fields.indices.filter { key.containsMatchIn(fields[it]) }
    if (declarations.isEmpty()) return DeclaredSkillTools(emptySet())
    if (declarations.size != 1) return DeclaredSkillTools(emptySet(), INVALID_SKILL_TOOLS)
    val index = declarations.single()
    val scalar = fields[index].substringAfter(':').trim()
    val continuation = fields.drop(index + 1).takeWhile {
        it.isBlank() || it.first().isWhitespace() || it.startsWith("- ")
    }
        .map(String::trim).filter(String::isNotEmpty)
    val entries = when {
        scalar.isEmpty() && continuation.all { it.startsWith("- ") } -> continuation.map { it.removePrefix("- ") }
        scalar in setOf(">", ">-", "|", "|-") -> listOf(continuation.joinToString(" "))
        continuation.isNotEmpty() -> return DeclaredSkillTools(emptySet(), INVALID_SKILL_TOOLS)
        scalar.startsWith("[") && scalar.endsWith("]") -> scalar.drop(1).dropLast(1).split(',')
        else -> listOf(scalar)
    }
    val names = linkedSetOf<String>()
    for (entry in entries) {
        val value = entry.trim()
        val unquoted = when {
            value.startsWith('"') && value.endsWith('"') && value.length >= 2 -> value.drop(1).dropLast(1)
            value.startsWith('\'') && value.endsWith('\'') && value.length >= 2 -> value.drop(1).dropLast(1)
            else -> value
        }
        for (name in unquoted.split(Regex("\\s+")).filter(String::isNotEmpty)) {
            if (!Regex("[A-Za-z0-9_.-]+").matches(name)) {
                return DeclaredSkillTools(emptySet(), INVALID_SKILL_TOOLS)
            }
            names += name
        }
    }
    return DeclaredSkillTools(names)
}

private val MochiSkill.bundledConfig
    get() = if (origin == SkillOrigin.BUILT_IN) AgentResources.catalog.skillsById[id]?.config else null

private fun MochiSkill.providerToolNames(available: Set<String>): Set<String> =
    bundledConfig?.providerRequirement?.toolPrefixes?.let { prefixes ->
        if (id == "builtin:agentlink") {
            val sharedChat = com.example.mochi_pet.core.agentlink.AGENTLINK_TOOLS
            buildSet {
                if (available.containsAll(sharedChat)) addAll(sharedChat)
                if ("workbuddy_chat" in available) {
                    add("workbuddy_chat")
                    if ("workbuddy_files" in available) add("workbuddy_files")
                }
            }
        } else available.filterTo(mutableSetOf()) { name -> prefixes.any(name::startsWith) }
    }.orEmpty()

fun MochiSkill.readiness(
    availableToolNames: Set<String>,
): SkillReadiness = resolveTools(availableToolNames).readiness

fun MochiSkill.resolveTools(availableToolNames: Set<String>): SkillToolResolution {
    val declared = declaredSkillTools(content)
    val required = bundledConfig?.requiredTools ?: declared.names
    val providerTools = providerToolNames(availableToolNames)
    val readyTools = required.intersect(availableToolNames) + providerTools
    return SkillToolResolution(
        readiness = SkillReadiness(
            requiredTools = required,
            readyTools = readyTools,
            anyToolRequirements = bundledConfig?.providerRequirement?.label?.let { mapOf(it to providerTools) }.orEmpty(),
            declarationError = declared.error,
        ),
        toolNames = readyTools + bundledConfig?.optionalTools.orEmpty().intersect(availableToolNames),
    )
}

private val BUILT_IN_SKILLS get() = AgentResources.catalog.builtInSkills

private val RETIRED_BUILT_IN_SKILL_IDS = setOf(
    "builtin:scheduled-automations",
    "builtin:travel-transport",
    "builtin:dianping-discovery",
)

private val BUILT_IN_SKILL_ID_ALIASES get() = AgentResources.catalog.legacyIds

private val BUILT_IN_SKILL_IDS by lazy {
    buildSet {
        AgentResources.catalog.skills.mapTo(this) { it.config.id }
        BUILT_IN_SKILL_ID_ALIASES.values.forEach(::addAll)
    }
}
