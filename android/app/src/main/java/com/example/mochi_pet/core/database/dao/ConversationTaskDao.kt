package com.example.mochi_pet.core.database.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.Query
import androidx.room.Update
import com.example.mochi_pet.core.database.entity.ConversationTaskEntity
import kotlinx.coroutines.flow.Flow

@Dao
interface ConversationTaskDao {
    @Query("SELECT * FROM conversation_tasks ORDER BY createdAt, id")
    fun observeTasks(): Flow<List<ConversationTaskEntity>>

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
