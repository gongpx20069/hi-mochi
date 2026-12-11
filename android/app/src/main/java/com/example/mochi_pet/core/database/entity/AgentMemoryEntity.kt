package com.example.mochi_pet.core.database.entity

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

@Entity(
    tableName = "agent_memories",
    indices = [
        Index(value = ["turn_id"]),
        Index(value = ["type"]),
        Index(value = ["created_at_epoch_millis"]),
        Index(value = ["task_id"]),
        Index(value = ["image_id"]),
        Index(value = ["role", "created_at_epoch_millis", "id"]),
        Index(value = ["source_connection_id", "role", "created_at_epoch_millis", "id"]),
    ],
)
data class AgentMemoryEntity(
    @PrimaryKey
    val id: String,
    @ColumnInfo(name = "turn_id")
    val turnId: String?,
    val role: String?,
    val type: String,
    val content: String,
    @ColumnInfo(name = "search_text")
    val searchText: String,
    @ColumnInfo(name = "created_at_epoch_millis")
    val createdAtEpochMillis: Long,
    @ColumnInfo(name = "source_run_id")
    val sourceRunId: String? = null,
    @ColumnInfo(name = "task_id")
    val taskId: String? = null,
    @ColumnInfo(name = "source_connection_id")
    val sourceConnectionId: String? = null,
    @ColumnInfo(name = "source_name")
    val sourceName: String? = null,
    @ColumnInfo(name = "source_platform")
    val sourcePlatform: String? = null,
    @ColumnInfo(name = "source_provenance")
    val sourceProvenance: String? = null,
    @ColumnInfo(name = "task_status")
    val taskStatus: String? = null,
    @ColumnInfo(name = "image_id")
    val imageId: String? = null,
    @ColumnInfo(name = "file_id")
    val fileId: String? = null,
)
