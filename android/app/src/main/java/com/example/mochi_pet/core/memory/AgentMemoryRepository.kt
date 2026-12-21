package com.example.mochi_pet.core.memory

import com.example.mochi_pet.core.agent.llm.OpenAiChatMessage
import com.example.mochi_pet.core.database.dao.AgentMemoryDao
import com.example.mochi_pet.core.database.entity.AgentMemoryEntity
import java.time.Clock
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.UUID
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map

data class MemoryContext(
    val recentMessages: List<OpenAiChatMessage>,
    val recentConversation: List<MemoryMessage>,
    val recalledLines: List<String>,
)

data class MemoryMessage(
    val role: String,
    val content: String,
    val createdAt: Instant,
    val id: String = "",
    val taskId: String? = null,
    val sourceConnectionId: String? = null,
    val sourceName: String? = null,
    val sourcePlatform: String? = null,
    val taskStatus: String? = null,
    val sourceRunId: String? = null,
    val imageId: String? = null,
    val fileId: String? = null,
)

interface AgentMemoryRepository {
    fun observeHistory(limit: Int = 200): Flow<List<MemoryMessage>> = flowOf(emptyList())

    suspend fun saveScheduledTurn(runId: String, userText: String, assistantText: String) =
        saveTurn(userText, assistantText)

    suspend fun loadContext(
        query: String,
        recentTurns: Int,
    ): MemoryContext

    suspend fun loadLocalContext(query: String, recentTurns: Int): MemoryContext =
        loadContext(query, recentTurns)

    suspend fun loadFollowUpContext(query: String, originalTaskId: String): MemoryContext =
        MemoryContext(emptyList(), emptyList(), emptyList())

    suspend fun saveTurn(
        userText: String,
        assistantText: String,
    )
}

class RoomAgentMemoryRepository(
    private val dao: AgentMemoryDao,
    private val clock: Clock = Clock.systemUTC(),
    private val promptZone: ZoneId = ZoneId.systemDefault(),
) : AgentMemoryRepository {
    private var lastStoredAtEpochMillis = 0L

    override fun observeHistory(limit: Int): Flow<List<MemoryMessage>> {
        require(limit in 1..1_000)
        return dao.observeHistory(limit).map { rows -> rows.asReversed().mapNotNull { it.toMemoryMessage() } }
    }

    override suspend fun loadContext(
        query: String,
        recentTurns: Int,
    ): MemoryContext {
        require(recentTurns in 1..50)
        return context(query, dao.listRecentMessages(recentTurns * 2).asReversed())
    }

    override suspend fun loadLocalContext(query: String, recentTurns: Int): MemoryContext {
        require(recentTurns in 1..50)
        var remaining = recentTurns * 2
        val failures = mutableSetOf<String>()
        val recent = mutableListOf<AgentMemoryEntity>()
        for (row in dao.listRecentLocalContext(remaining)) {
            val failed = row.type == "pending_user_msg"
            if (failed && !failures.add(checkNotNull(row.taskId))) continue
            val slots = if (failed) 2 else 1
            if (remaining < slots) break
            recent += row
            remaining -= slots
            if (remaining == 0) break
        }
        return context(query, recent.asReversed())
    }

    override suspend fun loadFollowUpContext(query: String, originalTaskId: String): MemoryContext =
        MemoryContext(
            recentMessages = emptyList(),
            recentConversation = emptyList(),
            recalledLines = recall(query, dao.taskMessageIds(originalTaskId).toSet()),
        )

    private suspend fun context(query: String, recent: List<AgentMemoryEntity>): MemoryContext =
        MemoryContext(
            recentMessages = buildList {
                for (row in recent) {
                    val role = row.role ?: continue
                    if (role != "user" && role != "assistant") continue
                    add(OpenAiChatMessage(role = role, content = row.modelContent()))
                    if (row.type == "pending_user_msg") {
                        add(OpenAiChatMessage(role = "assistant", content = "该 query 中断，操作结果未知。"))
                    }
                }
            },
            recentConversation = recent.mapNotNull { it.toMemoryMessage() },
            recalledLines = recall(query, recent.mapTo(mutableSetOf(), AgentMemoryEntity::id)),
        )

    private suspend fun recall(query: String, excludedIds: Set<String>): List<String> {
        val search = MemoryLexicalSearch.prepareQuery(query)
        val hits = if (search.terms.isEmpty()) {
            emptyList()
        } else {
            val candidates = search.preferredMatchQuery?.let { matchQuery ->
                dao.search(
                    matchQuery = matchQuery,
                    excludedIds = excludedIds,
                    limit = MAX_SEARCH_CANDIDATES,
                )
            }.orEmpty().toMutableList()
            if (candidates.size < MAX_SEARCH_CANDIDATES) {
                candidates += dao.search(
                    matchQuery = search.matchQuery,
                    excludedIds = excludedIds + candidates.map(AgentMemoryEntity::id),
                    limit = MAX_SEARCH_CANDIDATES - candidates.size,
                )
            }
            MemoryLexicalSearch.rank(
                query = query,
                queryTerms = search.terms,
                candidates = candidates,
            )
                .take(MAX_MEMORY_HITS)
        }
        val recalled = linkedMapOf<String, AgentMemoryEntity>()
        if (hits.isNotEmpty()) {
            (hits + dao.listNeighbors(hits.map(AgentMemoryEntity::id)))
                .filterNot { it.id in excludedIds }
                .forEach { recalled[it.id] = it }
        }
        return recalled.values
            .sortedBy(AgentMemoryEntity::createdAtEpochMillis)
            .map { it.toPromptLine(promptZone) }
    }

    override suspend fun saveTurn(
        userText: String,
        assistantText: String,
    ) = persistTurn(userText, assistantText, null)

    override suspend fun saveScheduledTurn(runId: String, userText: String, assistantText: String) =
        persistTurn(userText, assistantText, runId)

    private suspend fun persistTurn(userText: String, assistantText: String, sourceRunId: String?) {
        val user = userText.trim()
        val assistant = assistantText.trim()
        if (user.isEmpty() || assistant.isEmpty()) {
            return
        }
        val turnId = UUID.randomUUID().toString()
        val timestamp = synchronized(this) {
            maxOf(clock.millis(), lastStoredAtEpochMillis + 2).also {
                lastStoredAtEpochMillis = it
            }
        }
        dao.insertTurn(
            listOf(
                messageEntity(
                    turnId = turnId,
                    role = "user",
                    content = user,
                    createdAtEpochMillis = timestamp,
                    sourceRunId = sourceRunId,
                ),
                messageEntity(
                    turnId = turnId,
                    role = "assistant",
                    content = assistant,
                    createdAtEpochMillis = timestamp + 1,
                    sourceRunId = sourceRunId,
                ),
            ),
        )
    }

    private fun messageEntity(
        turnId: String,
        role: String,
        content: String,
        createdAtEpochMillis: Long,
        sourceRunId: String?,
    ): AgentMemoryEntity {
        val storedContent = content.take(MAX_MEMORY_CONTENT_CHARS)
        return AgentMemoryEntity(
            id = UUID.randomUUID().toString(),
            turnId = turnId,
            role = role,
            type = "${role}_msg",
            content = storedContent,
            searchText = searchableMemoryText(storedContent),
            createdAtEpochMillis = createdAtEpochMillis,
            sourceRunId = sourceRunId,
        )
    }
}

private fun AgentMemoryEntity.toMemoryMessage(): MemoryMessage? {
    val messageRole = role ?: return null
    if (messageRole != "user" && messageRole != "assistant") {
        return null
    }
    return MemoryMessage(
        role = messageRole,
        content = content,
        createdAt = Instant.ofEpochMilli(createdAtEpochMillis),
        id = id,
        taskId = taskId,
        sourceConnectionId = sourceConnectionId,
        sourceName = sourceName,
        sourcePlatform = sourcePlatform,
        taskStatus = taskStatus,
        sourceRunId = sourceRunId,
        imageId = imageId,
        fileId = fileId,
    )
}

internal fun searchableMemoryText(value: String): String =
    MemoryLexicalSearch.searchableText(value)

internal fun memoryTerms(value: String): List<String> =
    MemoryLexicalSearch.terms(value)

private fun AgentMemoryEntity.toPromptLine(zoneId: ZoneId): String {
    val speaker = if (role == "assistant") "Mochi" else "User"
    val timestamp = Instant.ofEpochMilli(createdAtEpochMillis)
        .atZone(zoneId)
        .format(DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss"))
    return "- [$timestamp] $speaker: ${modelContent()}"
}

private fun AgentMemoryEntity.modelContent(): String {
    val text = if (imageId == null) content else "$content\n[Historical image omitted; do not claim to see it.]"
    if (role == "assistant") return text
    val source = if (sourceRunId != null) "scheduled" else modelSource(sourcePlatform)
    return "(from $source) $text"
}

internal fun modelSource(platform: String?): String = when (platform?.lowercase(java.util.Locale.ROOT)) {
    "local", "wechat", "feishu", "dingtalk", "scheduled", "agent" -> platform.lowercase(java.util.Locale.ROOT)
    else -> "unknown"
}
private const val MAX_MEMORY_CONTENT_CHARS = 20_000
private const val MAX_SEARCH_CANDIDATES = 150
private const val MAX_MEMORY_HITS = 5
