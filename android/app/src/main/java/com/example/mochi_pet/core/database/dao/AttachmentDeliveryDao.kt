package com.example.mochi_pet.core.database.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import com.example.mochi_pet.core.channels.FileDeliverySummary
import com.example.mochi_pet.core.database.entity.AttachmentDeliveryEntity
import kotlinx.coroutines.flow.Flow

@Dao
interface AttachmentDeliveryDao {
    @Query("DELETE FROM attachment_deliveries WHERE createdAt < :cutoff AND state IN ('SENT','FAILED','UNKNOWN')")
    suspend fun prune(cutoff: Long)

    @Query("SELECT COUNT(*) FROM attachment_deliveries")
    suspend fun count(): Int

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insert(receipt: AttachmentDeliveryEntity): Long

    @Query("SELECT * FROM attachment_deliveries WHERE sourceTaskId=:source AND routeTaskId=:route AND version=:version")
    suspend fun existing(source: String, route: String, version: String): AttachmentDeliveryEntity?

    @Query("""
        SELECT delivery.connectionId, COALESCE(route.source_name, '') AS connectionName,
            COALESCE(route.source_platform, '') AS platform, delivery.state
        FROM attachment_deliveries AS delivery
        LEFT JOIN agent_memories AS route ON route.task_id = delivery.routeTaskId AND route.role = 'user'
        WHERE delivery.attachmentId = :id
        ORDER BY delivery.createdAt DESC, delivery.id DESC LIMIT 1
    """)
    fun observeDelivery(id: String): Flow<FileDeliverySummary?>

    @Query("UPDATE attachment_deliveries SET state='SENDING' WHERE id=:id AND state='PENDING'")
    suspend fun claim(id: String): Int

    @Query("UPDATE attachment_deliveries SET state=:state WHERE id=:id AND state IN ('PENDING','SENDING')")
    suspend fun finish(id: String, state: String)

    @Query("UPDATE attachment_deliveries SET state=CASE state WHEN 'SENDING' THEN 'UNKNOWN' ELSE 'FAILED' END WHERE state IN ('PENDING','SENDING')")
    suspend fun recover()
}
