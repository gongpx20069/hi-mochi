package com.example.mochi_pet.core.database.entity

import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

@Entity(
    tableName = "conversation_tasks",
    indices = [
        Index(value = ["dedupeKey"], unique = true),
        Index(value = ["status", "createdAt"]),
        Index(value = ["connectionId", "status"]),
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
)
