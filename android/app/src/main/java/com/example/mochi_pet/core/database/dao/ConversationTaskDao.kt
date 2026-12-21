package com.example.mochi_pet.core.database.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.Query
import androidx.room.Update
import com.example.mochi_pet.core.database.entity.ConversationTaskEntity
import com.example.mochi_pet.core.channels.ConversationTaskSummary
import com.example.mochi_pet.core.channels.CompletedLocalReply
import com.example.mochi_pet.core.channels.FollowUpUpdate
import kotlinx.coroutines.flow.Flow

data class ChannelRouteAvailability(val connectionId: String, val connectionRevision: Long)

private const val SUMMARY_COLUMNS = "id, connectionId, connectionName, createdAt, status, delivery, " +
    "COALESCE(error, deliveryError) AS error, step, deliveryPartsSent, deliveryPartsTotal, " +
    "substr(`query`, 1, 160) AS requestPreview, (connectionId IS NULL AND messageId GLOB 'follow-up:*') AS replyEvent"

@Dao
interface ConversationTaskDao {
    @Query("SELECT DISTINCT connectionId, connectionRevision FROM conversation_tasks WHERE connectionId IS NOT NULL AND replyCiphertext IS NOT NULL")
    suspend fun availableRoutes(): List<ChannelRouteAvailability>

    @Query("SELECT id FROM conversation_tasks WHERE connectionId=:connectionId AND connectionRevision=:revision ORDER BY createdAt DESC,id DESC LIMIT 1")
    suspend fun latestRoute(connectionId: String, revision: Long): String?

    @Query("""
        WITH active AS (
            SELECT id FROM conversation_tasks WHERE status IN ('QUEUED', 'RUNNING', 'PAUSING', 'PAUSED')
            ORDER BY createdAt, id LIMIT 64
        ), recent_channels AS (
            SELECT id FROM conversation_tasks WHERE connectionId IS NOT NULL
            AND status NOT IN ('QUEUED', 'RUNNING', 'PAUSING', 'PAUSED')
            ORDER BY createdAt DESC, id DESC LIMIT 20
        ), recent_failures AS (
            SELECT id FROM conversation_tasks WHERE status IN ('FAILED', 'INTERRUPTED', 'EXPIRED')
            OR delivery IN ('FAILED', 'UNKNOWN') ORDER BY createdAt DESC, id DESC LIMIT 12
        )
        SELECT """ + SUMMARY_COLUMNS + """ FROM conversation_tasks WHERE id IN (
            SELECT id FROM active UNION ALL SELECT id FROM recent_channels UNION ALL SELECT id FROM recent_failures
        ) ORDER BY createdAt, id
    """)
    fun observeTasks(): Flow<List<ConversationTaskSummary>>

    @Query("""
        WITH active AS (
            SELECT id FROM conversation_tasks WHERE connectionId = :connectionId
            AND status IN ('QUEUED', 'RUNNING', 'PAUSING', 'PAUSED') ORDER BY createdAt, id LIMIT 64
        ), recent AS (
            SELECT id FROM conversation_tasks WHERE connectionId = :connectionId
            AND status NOT IN ('QUEUED', 'RUNNING', 'PAUSING', 'PAUSED')
            ORDER BY createdAt DESC, id DESC LIMIT 20
        )
        SELECT """ + SUMMARY_COLUMNS + """ FROM conversation_tasks WHERE id IN (
            SELECT id FROM active UNION ALL SELECT id FROM recent
        ) ORDER BY createdAt, id
    """)
    fun observeConnectionTasks(connectionId: String): Flow<List<ConversationTaskSummary>>

    @Query("SELECT " + SUMMARY_COLUMNS + " FROM conversation_tasks WHERE id = :id")
    suspend fun summary(id: String): ConversationTaskSummary?

    @Query("SELECT " + SUMMARY_COLUMNS + " FROM conversation_tasks WHERE id = :id")
    fun observeSummary(id: String): Flow<ConversationTaskSummary?>

    @Query("SELECT " + SUMMARY_COLUMNS + " FROM conversation_tasks WHERE status = 'QUEUED' ORDER BY createdAt, id LIMIT 64")
    suspend fun queued(): List<ConversationTaskSummary>

    @Query("SELECT id FROM conversation_tasks WHERE delivery = 'PENDING' AND id > :afterId ORDER BY id LIMIT 64")
    suspend fun pendingDeliveryIds(afterId: String): List<String>

    @Query("""
        SELECT id, substr(`query`, 1, 2000) AS `query`, substr(reply, 1, 2000) AS reply FROM conversation_tasks
        WHERE connectionId IS NULL AND status = 'COMPLETED' AND messageId NOT GLOB 'follow-up:*'
        ORDER BY updatedAt DESC, id DESC LIMIT 10
    """)
    suspend fun recentLocalReplies(): List<CompletedLocalReply>

    @Query("""
        SELECT id, `query` AS title, reply AS result, updatedAt FROM conversation_tasks
        WHERE delivery = 'REPORT_PENDING' AND connectionId IS NULL AND messageId GLOB 'follow-up:*'
        AND status = 'COMPLETED' AND reply IS NOT NULL ORDER BY updatedAt DESC, id DESC
    """)
    fun pendingFollowUps(): Flow<List<FollowUpUpdate>>

    @Query("""UPDATE conversation_tasks SET delivery = 'NONE' WHERE id = :id AND updatedAt = :revision
        AND delivery = 'REPORT_PENDING' AND connectionId IS NULL AND messageId GLOB 'follow-up:*'""")
    suspend fun acknowledgeFollowUp(id: String, revision: Long)

    @Query("SELECT * FROM conversation_tasks WHERE id = :id")
    suspend fun get(id: String): ConversationTaskEntity?

    @Query("SELECT * FROM conversation_tasks WHERE dedupeKey = :key")
    suspend fun findReceipt(key: String): ConversationTaskEntity?

    @Query("SELECT * FROM conversation_tasks WHERE status IN ('RUNNING', 'PAUSING', 'PAUSED') OR delivery = 'SENDING'")
    suspend fun interrupted(): List<ConversationTaskEntity>

    @Query("SELECT * FROM conversation_tasks WHERE status = 'QUEUED' AND createdAt <= :cutoff")
    suspend fun expiredQueued(cutoff: Long): List<ConversationTaskEntity>

    @Query("SELECT COUNT(*) FROM conversation_tasks")
    suspend fun count(): Int

    @Query("SELECT COUNT(*) FROM conversation_tasks WHERE status IN ('QUEUED', 'RUNNING', 'PAUSING', 'PAUSED')")
    suspend fun pendingCount(): Int

    @Query("""
        SELECT COUNT(*) FROM conversation_tasks WHERE connectionId = :connectionId
        AND status IN ('QUEUED', 'RUNNING', 'PAUSING', 'PAUSED')
    """)
    suspend fun pendingCount(connectionId: String): Int

    @Query("""
        DELETE FROM conversation_tasks WHERE updatedAt < :cutoff
        AND status IN ('COMPLETED', 'FAILED', 'CANCELLED', 'INTERRUPTED', 'EXPIRED')
        AND delivery IN ('NONE', 'SENT', 'FAILED', 'UNKNOWN')
    """)
    suspend fun pruneReceipts(cutoff: Long)

    @Insert
    suspend fun insert(task: ConversationTaskEntity)

    @Update
    suspend fun update(task: ConversationTaskEntity)
}
