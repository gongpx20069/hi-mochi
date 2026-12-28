package com.example.mochi_pet.core.database.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.Query
import androidx.room.Transaction
import com.example.mochi_pet.core.database.entity.AgentMemoryFtsEntity
import com.example.mochi_pet.core.database.entity.AgentMemoryEntity
import kotlinx.coroutines.flow.Flow
import com.example.mochi_pet.core.channels.ChannelHistorySource
import com.example.mochi_pet.core.channels.ChannelMessageSummary
import com.example.mochi_pet.core.channels.ChannelMessageContent

private const val CHANNEL_MESSAGE_COLUMNS = "id, task_id AS taskId, source_connection_id AS connectionId, " +
    "COALESCE(source_name, '') AS sourceName, COALESCE(source_platform, '') AS platform, " +
    "created_at_epoch_millis AS createdAt, substr(content, 1, 180) AS preview, task_status AS status"
private const val CHANNEL_MESSAGE_WINDOW = """
    AND role = 'user' AND type IN ('user_msg', 'pending_user_msg') AND task_id IS NOT NULL
    AND created_at_epoch_millis >= :start AND created_at_epoch_millis < :end
    AND created_at_epoch_millis <= :before
    AND (created_at_epoch_millis < :before OR id < :beforeId)
    ORDER BY created_at_epoch_millis DESC, id DESC LIMIT 21
"""

@Dao
interface AgentMemoryDao {
    @Query("SELECT * FROM agent_memories WHERE task_id = :taskId AND role = 'user' LIMIT 1")
    suspend fun taskInput(taskId: String): AgentMemoryEntity?

    @Query("SELECT image_id FROM agent_memories WHERE task_id = :taskId AND role = 'user' LIMIT 1")
    suspend fun inputImageId(taskId: String): String?

    @Query("SELECT DISTINCT image_id FROM agent_memories WHERE image_id IN (:ids)")
    suspend fun referencedImageIds(ids: List<String>): List<String>

    @Query("SELECT " + CHANNEL_MESSAGE_COLUMNS + " FROM agent_memories WHERE source_connection_id IS NOT NULL " +
        CHANNEL_MESSAGE_WINDOW)
    fun observeChannelMessages(start: Long, end: Long, before: Long, beforeId: String): Flow<List<ChannelMessageSummary>>

    @Query("SELECT " + CHANNEL_MESSAGE_COLUMNS + " FROM agent_memories WHERE source_connection_id = :connectionId " +
        CHANNEL_MESSAGE_WINDOW)
    fun observeConnectionMessages(connectionId: String, start: Long, end: Long, before: Long, beforeId: String): Flow<List<ChannelMessageSummary>>

    @Query("""
        WITH sources AS (
            SELECT DISTINCT source_connection_id FROM agent_memories WHERE source_connection_id IS NOT NULL
        )
        SELECT source_connection_id AS id, COALESCE(source_name, '') AS name,
            COALESCE(source_platform, '') AS platform FROM agent_memories
        WHERE id IN (
            SELECT (SELECT id FROM agent_memories
                WHERE source_connection_id = sources.source_connection_id AND role = 'user' AND task_id IS NOT NULL
                ORDER BY created_at_epoch_millis DESC, id DESC LIMIT 1)
            FROM sources
        )
        ORDER BY name, id
    """)
    fun observeChannelSources(): Flow<List<ChannelHistorySource>>

    @Query("""
        SELECT role, content, created_at_epoch_millis AS createdAt, image_id AS imageId, file_id AS fileId FROM agent_memories
        WHERE task_id = :taskId AND source_connection_id = :connectionId
            AND role IN ('user', 'assistant') AND type IN ('user_msg', 'pending_user_msg', 'assistant_msg', 'image_msg', 'file_msg')
        ORDER BY created_at_epoch_millis, id LIMIT 128
    """)
    fun observeChannelConversation(taskId: String, connectionId: String): Flow<List<ChannelMessageContent>>

    @Query("""
        SELECT * FROM agent_memories
        WHERE type IN ('user_msg', 'assistant_msg', 'pending_user_msg', 'image_msg', 'file_msg', 'app_control_report')
        ORDER BY created_at_epoch_millis DESC, id DESC LIMIT :limit
    """)
    fun observeHistory(limit: Int): Flow<List<AgentMemoryEntity>>

    @Query("SELECT content FROM agent_memories WHERE id = :id AND type = 'app_control_report'")
    suspend fun appControlReport(id: String): String?

    @Query("UPDATE agent_memories SET task_status = :status WHERE task_id = :taskId")
    suspend fun updateTaskStatus(taskId: String, status: String)

    @Query("""
        UPDATE agent_memories SET type = 'user_msg', search_text = :searchText,
        task_status = 'COMPLETED' WHERE id = :id AND type = 'pending_user_msg'
    """)
    suspend fun promoteTaskInput(id: String, searchText: String): Int

    @Query(
        """
        SELECT * FROM agent_memories
        WHERE type IN ('user_msg', 'assistant_msg')
        ORDER BY created_at_epoch_millis DESC, id DESC
        LIMIT :messageLimit
        """,
    )
    suspend fun listRecentMessages(
        messageLimit: Int,
    ): List<AgentMemoryEntity>

    @Query("""
        SELECT m.* FROM agent_memories AS m
        WHERE m.type IN ('user_msg', 'assistant_msg') OR (
            m.type = 'pending_user_msg' AND m.role = 'user'
            AND m.source_connection_id IS NULL AND m.source_platform = 'local'
            AND m.source_run_id IS NULL AND m.task_status IN ('FAILED', 'INTERRUPTED')
            AND EXISTS (
                SELECT 1 FROM conversation_tasks AS task
                WHERE task.id = m.task_id AND task.status = m.task_status AND task.reply IS NULL
                    AND task.connectionId IS NULL AND task.platform = 'local'
                    AND task.conversationId = '' AND task.messageId NOT LIKE 'follow-up:%'
            )
            AND NOT EXISTS (
                SELECT 1 FROM agent_memories AS reply
                WHERE reply.task_id = m.task_id AND reply.type = 'assistant_msg'
            )
        )
        ORDER BY m.created_at_epoch_millis DESC, m.id DESC LIMIT :messageLimit
    """)
    suspend fun listRecentLocalContext(messageLimit: Int): List<AgentMemoryEntity>

    @Query("SELECT id FROM agent_memories WHERE task_id = :taskId AND type IN ('user_msg', 'assistant_msg')")
    suspend fun taskMessageIds(taskId: String): List<String>

    @Query(
        """
        SELECT memories.*
        FROM agent_memories AS memories
        INNER JOIN agent_memory_fts
            ON agent_memory_fts.memory_id = memories.id
        WHERE agent_memory_fts.search_text MATCH :matchQuery
            AND memories.id NOT IN (:excludedIds)
            AND memories.type IN ('user_msg', 'assistant_msg')
        ORDER BY memories.created_at_epoch_millis DESC
        LIMIT :limit
        """,
    )
    suspend fun search(
        matchQuery: String,
        excludedIds: Collection<String>,
        limit: Int,
    ): List<AgentMemoryEntity>

    @Query(
        """
        SELECT * FROM agent_memories
        WHERE id IN (
            SELECT (
                SELECT neighbor.id FROM agent_memories AS neighbor
                WHERE neighbor.created_at_epoch_millis < hit.created_at_epoch_millis
                    AND neighbor.type IN ('user_msg', 'assistant_msg')
                ORDER BY neighbor.created_at_epoch_millis DESC
                LIMIT 1
            )
            FROM agent_memories AS hit WHERE hit.id IN (:hitIds)
            UNION ALL
            SELECT (
                SELECT neighbor.id FROM agent_memories AS neighbor
                WHERE neighbor.created_at_epoch_millis > hit.created_at_epoch_millis
                    AND neighbor.type IN ('user_msg', 'assistant_msg')
                ORDER BY neighbor.created_at_epoch_millis ASC
                LIMIT 1
            )
            FROM agent_memories AS hit WHERE hit.id IN (:hitIds)
        )
        """,
    )
    suspend fun listNeighbors(
        hitIds: List<String>,
    ): List<AgentMemoryEntity>

    @Insert
    suspend fun insertMemoryRows(memories: List<AgentMemoryEntity>)

    @Transaction
    suspend fun insertAll(memories: List<AgentMemoryEntity>) {
        insertMemoryRows(memories)
        insertSearchRows(
            memories.filter { it.type in setOf("user_msg", "assistant_msg") }.map { memory ->
                AgentMemoryFtsEntity(
                    memoryId = memory.id,
                    searchText = memory.searchText,
                )
            },
        )
    }

    @Insert
    suspend fun insertSearchRows(memories: List<AgentMemoryFtsEntity>)

    @Transaction
    suspend fun insertTurn(memories: List<AgentMemoryEntity>) =
        insertAll(memories)
}
