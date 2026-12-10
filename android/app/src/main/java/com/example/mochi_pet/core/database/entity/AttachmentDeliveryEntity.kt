package com.example.mochi_pet.core.database.entity

import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

@Entity(tableName = "attachment_deliveries", indices = [
    Index(value = ["sourceTaskId", "routeTaskId", "version"], unique = true),
    Index(value = ["attachmentId"]),
])
data class AttachmentDeliveryEntity(
    @PrimaryKey val id: String,
    val attachmentId: String,
    val sourceTaskId: String,
    val routeTaskId: String,
    val connectionId: String,
    val connectionRevision: Long,
    val version: String,
    val state: String,
    val createdAt: Long,
)
