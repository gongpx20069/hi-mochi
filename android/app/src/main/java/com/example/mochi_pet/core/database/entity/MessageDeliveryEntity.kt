package com.example.mochi_pet.core.database.entity

import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

@Entity(tableName = "message_deliveries", indices = [
    Index(value = ["sourceTaskId", "connectionId", "connectionRevision", "contentHash"], unique = true),
])
data class MessageDeliveryEntity(
    @PrimaryKey val id: String,
    val sourceTaskId: String,
    val routeTaskId: String,
    val connectionId: String,
    val connectionRevision: Long,
    val contentHash: String,
    val state: String,
    val partsSent: Int,
    val partsTotal: Int,
    val createdAt: Long,
)
