package com.example.mochi_pet.core.database

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase
import com.example.mochi_pet.core.database.dao.CalendarEventDao
import com.example.mochi_pet.core.database.dao.AgentMemoryDao
import com.example.mochi_pet.core.database.dao.TodoDao
import com.example.mochi_pet.core.database.dao.SkillDao
import com.example.mochi_pet.core.database.dao.AgentScheduleDao
import com.example.mochi_pet.core.database.entity.CalendarEventEntity
import com.example.mochi_pet.core.database.entity.AgentMemoryFtsEntity
import com.example.mochi_pet.core.database.entity.AgentMemoryEntity
import com.example.mochi_pet.core.database.entity.TodoEntity
import com.example.mochi_pet.core.database.entity.SkillEntity
import com.example.mochi_pet.core.database.entity.AgentScheduleEntity
import com.example.mochi_pet.core.database.entity.AgentScheduleRunEntity
import com.example.mochi_pet.core.database.entity.PlannerReminderReceiptEntity
import com.example.mochi_pet.core.memory.MemoryLexicalSearch
import com.example.mochi_pet.core.database.dao.JournalDao
import com.example.mochi_pet.core.database.entity.DailyJournalEntity
import com.example.mochi_pet.core.database.entity.JournalSettingsEntity
import com.example.mochi_pet.core.database.entity.JournalSearchEntity
import com.example.mochi_pet.core.database.dao.MemoryRecallDao
import com.example.mochi_pet.core.database.dao.ConversationTaskDao
import com.example.mochi_pet.core.database.entity.ConversationTaskEntity

@Database(
    entities = [
        CalendarEventEntity::class,
        TodoEntity::class,
        SkillEntity::class,
        AgentMemoryEntity::class,
        AgentMemoryFtsEntity::class,
        AgentScheduleEntity::class,
        AgentScheduleRunEntity::class,
        PlannerReminderReceiptEntity::class,
        DailyJournalEntity::class,
        JournalSettingsEntity::class,
        JournalSearchEntity::class,
        ConversationTaskEntity::class,
        com.example.mochi_pet.core.database.entity.AttachmentDeliveryEntity::class,
        com.example.mochi_pet.core.database.entity.MessageDeliveryEntity::class,
    ],
    version = 16,
    exportSchema = true,
)
abstract class MochiDatabase : RoomDatabase() {
    abstract fun calendarEventDao(): CalendarEventDao

    abstract fun todoDao(): TodoDao

    abstract fun skillDao(): SkillDao

    abstract fun agentMemoryDao(): AgentMemoryDao

    abstract fun agentScheduleDao(): AgentScheduleDao

    abstract fun journalDao(): JournalDao
    abstract fun memoryRecallDao(): MemoryRecallDao
    abstract fun conversationTaskDao(): ConversationTaskDao
    abstract fun attachmentDeliveryDao(): com.example.mochi_pet.core.database.dao.AttachmentDeliveryDao
    abstract fun messageDeliveryDao(): com.example.mochi_pet.core.database.dao.MessageDeliveryDao

    companion object {
        const val DATABASE_NAME = "mochi.db"

        fun create(context: Context): MochiDatabase =
            Room.databaseBuilder(
                context.applicationContext,
                MochiDatabase::class.java,
                DATABASE_NAME,
            )
                .addMigrations(
                    MIGRATION_1_2,
                    MIGRATION_2_3,
                    MIGRATION_3_4,
                    MIGRATION_4_5,
                    MIGRATION_5_6,
                    MIGRATION_6_7,
                    MIGRATION_7_8,
                    MIGRATION_8_9,
                    MIGRATION_9_10,
                    MIGRATION_10_11,
                    MIGRATION_11_12,
                    MIGRATION_12_13,
                    MIGRATION_13_14,
                    MIGRATION_14_15,
                    MIGRATION_15_16,
                )
                .build()

        val MIGRATION_15_16 = object : Migration(15, 16) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE conversation_tasks ADD COLUMN interactionPolicy TEXT NOT NULL DEFAULT 'HOST'")
                db.execSQL("UPDATE conversation_tasks SET interactionPolicy='EXTERNAL_SINGLE_TURN' " +
                    "WHERE connectionId IS NULL AND substr(messageId,1,8)='headset:'")
            }
        }

        val MIGRATION_14_15 = object : Migration(14, 15) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("CREATE TABLE IF NOT EXISTS message_deliveries (" +
                    "id TEXT NOT NULL PRIMARY KEY, sourceTaskId TEXT NOT NULL, routeTaskId TEXT NOT NULL, " +
                    "connectionId TEXT NOT NULL, connectionRevision INTEGER NOT NULL, contentHash TEXT NOT NULL, " +
                    "state TEXT NOT NULL, partsSent INTEGER NOT NULL, partsTotal INTEGER NOT NULL, createdAt INTEGER NOT NULL)")
                db.execSQL("CREATE UNIQUE INDEX index_message_deliveries_sourceTaskId_connectionId_connectionRevision_contentHash " +
                    "ON message_deliveries(sourceTaskId,connectionId,connectionRevision,contentHash)")
            }
        }

        val MIGRATION_13_14 = object : Migration(13, 14) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE agent_memories ADD COLUMN file_id TEXT")
                db.execSQL("CREATE TABLE IF NOT EXISTS attachment_deliveries (" +
                    "id TEXT NOT NULL PRIMARY KEY, attachmentId TEXT NOT NULL, sourceTaskId TEXT NOT NULL, " +
                    "routeTaskId TEXT NOT NULL, connectionId TEXT NOT NULL, connectionRevision INTEGER NOT NULL, " +
                    "version TEXT NOT NULL, state TEXT NOT NULL, createdAt INTEGER NOT NULL)")
                db.execSQL("CREATE UNIQUE INDEX index_attachment_deliveries_sourceTaskId_routeTaskId_version " +
                    "ON attachment_deliveries(sourceTaskId,routeTaskId,version)")
                db.execSQL("CREATE INDEX index_attachment_deliveries_attachmentId ON attachment_deliveries(attachmentId)")
            }
        }

        val MIGRATION_12_13 = object : Migration(12, 13) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE agent_memories ADD COLUMN image_id TEXT")
                db.execSQL("CREATE INDEX index_agent_memories_image_id ON agent_memories(image_id)")
            }
        }

        val MIGRATION_11_12 = object : Migration(11, 12) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("CREATE INDEX index_agent_memories_role_created_at_epoch_millis_id " +
                    "ON agent_memories(role, created_at_epoch_millis, id)")
                db.execSQL("CREATE INDEX index_agent_memories_source_connection_id_role_created_at_epoch_millis_id " +
                    "ON agent_memories(source_connection_id, role, created_at_epoch_millis, id)")
            }
        }

        val MIGRATION_10_11 = object : Migration(10, 11) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE conversation_tasks ADD COLUMN deliveryPartsSent INTEGER NOT NULL DEFAULT 0")
                db.execSQL("ALTER TABLE conversation_tasks ADD COLUMN deliveryPartsTotal INTEGER NOT NULL DEFAULT 0")
                db.execSQL("CREATE INDEX index_conversation_tasks_createdAt_id ON conversation_tasks(createdAt, id)")
                db.execSQL("CREATE INDEX index_conversation_tasks_delivery_id ON conversation_tasks(delivery, id)")
                db.execSQL("CREATE INDEX index_conversation_tasks_connectionId_status_updatedAt_id " +
                    "ON conversation_tasks(connectionId, status, updatedAt, id)")
                db.execSQL("CREATE INDEX index_conversation_tasks_connectionId_createdAt_id " +
                    "ON conversation_tasks(connectionId, createdAt, id)")
            }
        }

        val MIGRATION_9_10 = object : Migration(9, 10) {
            override fun migrate(db: SupportSQLiteDatabase) {
                listOf("task_id", "source_connection_id", "source_name", "source_platform",
                    "source_provenance", "task_status").forEach {
                    db.execSQL("ALTER TABLE agent_memories ADD COLUMN $it TEXT")
                }
                db.execSQL("CREATE INDEX index_agent_memories_task_id ON agent_memories(task_id)")
                db.execSQL("""
                    CREATE TABLE IF NOT EXISTS conversation_tasks (
                        id TEXT NOT NULL PRIMARY KEY, dedupeKey TEXT,
                        connectionId TEXT, connectionName TEXT NOT NULL, platform TEXT NOT NULL,
                        accountId TEXT NOT NULL, connectionRevision INTEGER NOT NULL,
                        conversationId TEXT NOT NULL, senderId TEXT NOT NULL, messageId TEXT NOT NULL,
                        replyCiphertext TEXT, replyIv TEXT, query TEXT NOT NULL,
                        createdAt INTEGER NOT NULL, updatedAt INTEGER NOT NULL, status TEXT NOT NULL,
                        reply TEXT, error TEXT, delivery TEXT NOT NULL, deliveryError TEXT, step TEXT NOT NULL
                    )
                """.trimIndent())
                db.execSQL("CREATE UNIQUE INDEX index_conversation_tasks_dedupeKey ON conversation_tasks(dedupeKey)")
                db.execSQL("CREATE INDEX index_conversation_tasks_status_createdAt ON conversation_tasks(status, createdAt)")
                db.execSQL("CREATE INDEX index_conversation_tasks_connectionId_status ON conversation_tasks(connectionId, status)")
            }
        }

        val MIGRATION_8_9 = object : Migration(8, 9) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE journal_settings ADD COLUMN revision INTEGER NOT NULL DEFAULT 0")
                db.execSQL("CREATE VIRTUAL TABLE IF NOT EXISTS `journal_search` USING FTS4(`date` TEXT NOT NULL, `search_text` TEXT NOT NULL)")
                db.query("SELECT date, title, text FROM daily_journals WHERE status != 'DELETED' AND text != ''").use { rows ->
                    while (rows.moveToNext()) {
                        db.execSQL("INSERT INTO journal_search (date, search_text) VALUES (?, ?)",
                            arrayOf(rows.getString(0), MemoryLexicalSearch.searchableText("${rows.getString(1)} ${rows.getString(2)}")))
                    }
                }
            }
        }

        val MIGRATION_7_8 = object : Migration(7, 8) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE daily_journals ADD COLUMN conversationCount INTEGER")
                db.execSQL("ALTER TABLE daily_journals ADD COLUMN userScheduleCount INTEGER")
                db.execSQL("ALTER TABLE daily_journals ADD COLUMN taskCount INTEGER")
                db.execSQL("ALTER TABLE daily_journals ADD COLUMN generatedAt INTEGER")
            }
        }

        val MIGRATION_6_7 = object : Migration(6, 7) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE agent_memories ADD COLUMN source_run_id TEXT")
                db.execSQL("""
                    CREATE TABLE daily_journals (
                        date TEXT NOT NULL PRIMARY KEY, timezone TEXT NOT NULL, status TEXT NOT NULL,
                        title TEXT NOT NULL, text TEXT NOT NULL, error TEXT, updatedAt INTEGER NOT NULL, claim TEXT
                    )
                """.trimIndent())
                db.execSQL("CREATE TABLE journal_settings (id INTEGER NOT NULL PRIMARY KEY, enabled INTEGER NOT NULL, since TEXT)")
            }
        }

        val MIGRATION_1_2 = object : Migration(1, 2) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `skills` (
                        `id` TEXT NOT NULL,
                        `name` TEXT NOT NULL,
                        `description` TEXT NOT NULL,
                        `content` TEXT NOT NULL,
                        `source` TEXT NOT NULL,
                        `source_url` TEXT NOT NULL,
                        `upstream_version` TEXT,
                        `upstream_digest` TEXT NOT NULL,
                        `local_digest` TEXT NOT NULL,
                        `enabled` INTEGER NOT NULL,
                        `modified` INTEGER NOT NULL,
                        `update_available` INTEGER NOT NULL,
                        `installed_at_epoch_millis` INTEGER NOT NULL,
                        `updated_at_epoch_millis` INTEGER NOT NULL,
                        `last_checked_at_epoch_millis` INTEGER,
                        PRIMARY KEY(`id`)
                    )
                    """.trimIndent(),
                )
                db.execSQL(
                    "CREATE INDEX IF NOT EXISTS `index_skills_source` " +
                        "ON `skills` (`source`)",
                )
                db.execSQL(
                    "CREATE INDEX IF NOT EXISTS `index_skills_enabled` " +
                        "ON `skills` (`enabled`)",
                )
            }
        }

        val MIGRATION_2_3 = object : Migration(2, 3) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `agent_memories` (
                        `id` TEXT NOT NULL,
                        `turn_id` TEXT,
                        `role` TEXT,
                        `type` TEXT NOT NULL,
                        `content` TEXT NOT NULL,
                        `search_text` TEXT NOT NULL,
                        `created_at_epoch_millis` INTEGER NOT NULL,
                        PRIMARY KEY(`id`)
                    )
                    """.trimIndent(),
                )
                db.execSQL(
                    "CREATE INDEX IF NOT EXISTS " +
                        "`index_agent_memories_turn_id` " +
                        "ON `agent_memories` (`turn_id`)",
                )
                db.execSQL(
                    "CREATE INDEX IF NOT EXISTS `index_agent_memories_type` " +
                        "ON `agent_memories` (`type`)",
                )
                db.execSQL(
                    "CREATE INDEX IF NOT EXISTS " +
                        "`index_agent_memories_created_at_epoch_millis` " +
                        "ON `agent_memories` (`created_at_epoch_millis`)",
                )
            }
        }

        val MIGRATION_3_4 = object : Migration(3, 4) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `agent_schedules` (
                        `id` TEXT NOT NULL,
                        `name` TEXT NOT NULL,
                        `prompt` TEXT NOT NULL,
                        `type` TEXT NOT NULL,
                        `run_at_epoch_millis` INTEGER,
                        `local_time` TEXT,
                        `days_of_week` TEXT NOT NULL,
                        `interval_minutes` INTEGER,
                        `timezone` TEXT NOT NULL,
                        `enabled` INTEGER NOT NULL,
                        `next_run_at_epoch_millis` INTEGER,
                        `last_result` TEXT,
                        `created_at_epoch_millis` INTEGER NOT NULL,
                        `updated_at_epoch_millis` INTEGER NOT NULL,
                        PRIMARY KEY(`id`)
                    )
                    """.trimIndent(),
                )
                db.execSQL(
                    "CREATE INDEX IF NOT EXISTS " +
                        "`index_agent_schedules_enabled` " +
                        "ON `agent_schedules` (`enabled`)",
                )
                db.execSQL(
                    "CREATE INDEX IF NOT EXISTS " +
                        "`index_agent_schedules_next_run_at_epoch_millis` " +
                        "ON `agent_schedules` (`next_run_at_epoch_millis`)",
                )
            }
        }

        val MIGRATION_4_5 = object : Migration(4, 5) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    """
                    CREATE VIRTUAL TABLE IF NOT EXISTS `agent_memory_fts`
                    USING FTS4(
                        `memory_id` TEXT NOT NULL,
                        `search_text` TEXT NOT NULL
                    )
                    """.trimIndent(),
                )
                val insert = db.compileStatement(
                    """
                    INSERT INTO `agent_memory_fts` (`memory_id`, `search_text`)
                    VALUES (?, ?)
                    """.trimIndent(),
                )
                try {
                    db.query(
                        """
                        SELECT `id`, `content`
                        FROM `agent_memories`
                        ORDER BY `created_at_epoch_millis` ASC
                        """.trimIndent(),
                    ).use { cursor ->
                        val idColumn = cursor.getColumnIndexOrThrow("id")
                        val contentColumn =
                            cursor.getColumnIndexOrThrow("content")
                        while (cursor.moveToNext()) {
                            insert.clearBindings()
                            insert.bindString(1, cursor.getString(idColumn))
                            insert.bindString(
                                2,
                                MemoryLexicalSearch.searchableText(
                                    cursor.getString(contentColumn),
                                ),
                            )
                            insert.executeInsert()
                        }

                    }
                } finally {
                    insert.close()
                }
            }
        }

        val MIGRATION_5_6 = object : Migration(5, 6) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE calendar_events ADD COLUMN completed_at_epoch_millis INTEGER")
                db.execSQL("ALTER TABLE calendar_events ADD COLUMN revision INTEGER NOT NULL DEFAULT 0")
                db.execSQL("ALTER TABLE calendar_events ADD COLUMN series_id TEXT REFERENCES calendar_events(id) ON DELETE CASCADE")
                db.execSQL("ALTER TABLE calendar_events ADD COLUMN occurrence_start_at_epoch_millis INTEGER")
                db.execSQL("ALTER TABLE calendar_events ADD COLUMN cancelled INTEGER NOT NULL DEFAULT 0")
                db.execSQL("ALTER TABLE calendar_events ADD COLUMN priority TEXT NOT NULL DEFAULT 'NORMAL'")
                db.execSQL("ALTER TABLE todos ADD COLUMN revision INTEGER NOT NULL DEFAULT 0")
                db.execSQL("CREATE INDEX index_calendar_events_series_id ON calendar_events(series_id)")
                db.execSQL("ALTER TABLE agent_schedules ADD COLUMN ends_at_epoch_millis INTEGER")
                db.execSQL("ALTER TABLE agent_schedules ADD COLUMN max_runs INTEGER")
                db.execSQL("ALTER TABLE agent_schedules ADD COLUMN planned_runs INTEGER NOT NULL DEFAULT 0")
                db.execSQL("ALTER TABLE agent_schedules ADD COLUMN revision INTEGER NOT NULL DEFAULT 0")
                db.execSQL(
                    """
                    UPDATE agent_schedules SET last_result = 'INTERRUPTED',
                        enabled = CASE WHEN type = 'ONCE' THEN 0 ELSE enabled END
                    WHERE enabled = 1 AND next_run_at_epoch_millis IS NULL
                    """.trimIndent(),
                )
                db.execSQL(
                    """
                    CREATE TABLE agent_schedule_runs (
                        id TEXT NOT NULL PRIMARY KEY, schedule_id TEXT NOT NULL,
                        revision INTEGER NOT NULL, name TEXT NOT NULL, prompt TEXT NOT NULL,
                        manual INTEGER NOT NULL, planned_at INTEGER, state TEXT NOT NULL,
                        created_at INTEGER NOT NULL, started_at INTEGER, finished_at INTEGER,
                        output TEXT, error TEXT
                    )
                    """.trimIndent(),
                )
                db.execSQL("CREATE INDEX index_agent_schedule_runs_schedule_id_created_at ON agent_schedule_runs(schedule_id, created_at)")
                db.execSQL("CREATE TABLE planner_reminder_receipts (id TEXT NOT NULL PRIMARY KEY, deliveredAt INTEGER NOT NULL)")
            }
        }
    }
}
