package com.example.mochi_pet.core.database.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import com.example.mochi_pet.core.database.entity.MessageDeliveryEntity

@Dao
interface MessageDeliveryDao {
    @Query("DELETE FROM message_deliveries WHERE createdAt < :cutoff AND state IN ('SENT','FAILED','UNKNOWN')")
    suspend fun prune(cutoff: Long)

    @Query("SELECT COUNT(*) FROM message_deliveries")
    suspend fun count(): Int

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insert(receipt: MessageDeliveryEntity): Long

    @Query("SELECT * FROM message_deliveries WHERE sourceTaskId=:source AND connectionId=:connection AND connectionRevision=:revision AND contentHash=:hash")
    suspend fun existing(source: String, connection: String, revision: Long, hash: String): MessageDeliveryEntity?

    @Query("UPDATE message_deliveries SET state='SENDING' WHERE id=:id AND state='PENDING'")
    suspend fun claim(id: String): Int

    @Query("UPDATE message_deliveries SET partsSent=:parts WHERE id=:id AND state='SENDING'")
    suspend fun confirm(id: String, parts: Int)

    @Query("UPDATE message_deliveries SET state=:state WHERE id=:id AND state IN ('PENDING','SENDING')")
    suspend fun finish(id: String, state: String)

    @Query("UPDATE message_deliveries SET state=CASE state WHEN 'SENDING' THEN 'UNKNOWN' ELSE 'FAILED' END WHERE state IN ('PENDING','SENDING')")
    suspend fun recover()
}
