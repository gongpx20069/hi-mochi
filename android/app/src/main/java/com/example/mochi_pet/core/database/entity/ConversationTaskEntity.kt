package com.example.mochi_pet.core.database.entity

import androidx.room.Entity
import androidx.room.ColumnInfo
import androidx.room.Index
import androidx.room.PrimaryKey

@Entity(
    tableName = "conversation_tasks",
    indices = [
        Index(value = ["dedupeKey"], unique = true),
        Index(value = ["status", "createdAt"]),
        Index(value = ["connectionId", "status"]),
        Index(value = ["createdAt", "id"]),
        Index(value = ["delivery", "id"]),
        Index(value = ["connectionId", "status", "updatedAt", "id"]),
        Index(value = ["connectionId", "createdAt", "id"]),
    ],
)
data class ConversationTaskEntity(
    @PrimaryKey val id: String,
    val dedupeKey: String?,
    val connectionId: String?,
    val connectionName: String,
    val platform: String,
    val accountId: String,
    val connectionRevision: Long,
    val conversationId: String,
    val senderId: String,
    val messageId: String,
    val replyCiphertext: String?,
    val replyIv: String?,
    val query: String,
    val createdAt: Long,
    val updatedAt: Long,
    val status: String,
    val reply: String?,
    val error: String?,
    val delivery: String,
    val deliveryError: String?,
    val step: String,
    @ColumnInfo(defaultValue = "0") val deliveryPartsSent: Int = 0,
    @ColumnInfo(defaultValue = "0") val deliveryPartsTotal: Int = 0,
    @ColumnInfo(defaultValue = "'HOST'") val interactionPolicy: String = "HOST",
)
