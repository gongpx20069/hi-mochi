package com.example.mochi_pet.core.database

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import java.io.File
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = android.app.Application::class)
class MochiDatabaseMigrationTest {
    private lateinit var context: Context
    private lateinit var databaseFile: File

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        databaseFile = context.getDatabasePath(DATABASE_NAME)
        context.deleteDatabase(DATABASE_NAME)
    }

    @After
    fun tearDown() {
        context.deleteDatabase(DATABASE_NAME)
    }

    @Test
    fun `migration 4 to 5 rebuilds memory FTS with current tokenizer`() {
        createDatabaseFromSchema(version = 4).apply {
            execSQL(
                """
                INSERT INTO agent_memories (
                    id,
                    turn_id,
                    role,
                    type,
                    content,
                    search_text,
                    created_at_epoch_millis
                ) VALUES (
                    'legacy-memory',
                    'legacy-turn',
                    'user',
                    'user_msg',
                    'Mochi上海旅行',
                    ' 上 海 上海 ',
                    1
                )
                """.trimIndent(),
            )
            close()
        }

        val database = Room.databaseBuilder(
            context,
            MochiDatabase::class.java,
            DATABASE_NAME,
        )
            .addMigrations(MochiDatabase.MIGRATION_15_16, MochiDatabase.MIGRATION_4_5, MochiDatabase.MIGRATION_5_6, MochiDatabase.MIGRATION_6_7, MochiDatabase.MIGRATION_7_8, MochiDatabase.MIGRATION_8_9, MochiDatabase.MIGRATION_9_10, MochiDatabase.MIGRATION_10_11, MochiDatabase.MIGRATION_11_12, MochiDatabase.MIGRATION_12_13, MochiDatabase.MIGRATION_13_14, MochiDatabase.MIGRATION_14_15)
            .allowMainThreadQueries()
            .build()
        try {
            database.openHelper.writableDatabase.query(
                """
                SELECT memory_id, search_text
                FROM agent_memory_fts
                WHERE search_text MATCH '"mochi"'
                """.trimIndent(),
            ).use { cursor ->
                assertTrue(cursor.moveToFirst())
                assertEquals("legacy-memory", cursor.getString(0))
                assertTrue(cursor.getString(1).contains(" mochi "))
            }
            database.openHelper.writableDatabase.query("SELECT content, source_run_id FROM agent_memories").use {
                assertTrue(it.moveToFirst())
                assertEquals("Mochi上海旅行", it.getString(0))
                assertTrue(it.isNull(1))
            }
        } finally {
            database.close()
        }
    }

    @Test
    fun `all released schemas migrate with planner records and indefinite schedules preserved`() {
        for (version in 1..15) {
            context.deleteDatabase(DATABASE_NAME)
            createDatabaseFromSchema(version).apply {
                execSQL("""INSERT INTO calendar_events
                    (id,title,description,start_at_epoch_millis,end_at_epoch_millis,all_day,timezone_id,recurrence_rule,location,reminder_at_epoch_millis,created_at_epoch_millis,updated_at_epoch_millis)
                    VALUES ('event','Keep',NULL,1000,2000,0,'UTC','FREQ=DAILY',NULL,NULL,1,1)""")
                execSQL("""INSERT INTO todos
                    (id,content,status,priority,scheduled_date_epoch_day,due_at_epoch_millis,reminder_at_epoch_millis,completed_at_epoch_millis,created_at_epoch_millis,updated_at_epoch_millis)
                    VALUES ('todo','Done','COMPLETED','HIGH',1,NULL,NULL,2,1,2)""")
                if (version >= 4) execSQL("""INSERT INTO agent_schedules
                    (id,name,prompt,type,run_at_epoch_millis,local_time,days_of_week,interval_minutes,timezone,enabled,next_run_at_epoch_millis,last_result,created_at_epoch_millis,updated_at_epoch_millis)
                    VALUES ('plan','Keep','Read','EVERY',NULL,NULL,'',15,'UTC',1,NULL,NULL,1,1)""")
                close()
            }
            val database = Room.databaseBuilder(context, MochiDatabase::class.java, DATABASE_NAME)
                .addMigrations(MochiDatabase.MIGRATION_15_16, MochiDatabase.MIGRATION_1_2, MochiDatabase.MIGRATION_2_3,
                    MochiDatabase.MIGRATION_3_4, MochiDatabase.MIGRATION_4_5, MochiDatabase.MIGRATION_5_6, MochiDatabase.MIGRATION_6_7, MochiDatabase.MIGRATION_7_8, MochiDatabase.MIGRATION_8_9, MochiDatabase.MIGRATION_9_10, MochiDatabase.MIGRATION_10_11, MochiDatabase.MIGRATION_11_12, MochiDatabase.MIGRATION_12_13, MochiDatabase.MIGRATION_13_14, MochiDatabase.MIGRATION_14_15)
                .allowMainThreadQueries().build()
            try {
                val db = database.openHelper.writableDatabase
                db.query("SELECT COUNT(*) FROM daily_journals").use {
                    assertTrue(it.moveToFirst())
                    assertEquals(0, it.getInt(0))
                }
                db.query("SELECT COUNT(*) FROM journal_settings WHERE enabled = 1").use {
                    assertTrue(it.moveToFirst())
                    assertEquals(0, it.getInt(0))
                }
                db.query("SELECT recurrence_rule, revision, series_id FROM calendar_events WHERE id='event'").use {
                    assertTrue(it.moveToFirst())
                    assertEquals("FREQ=DAILY", it.getString(0))
                    assertEquals(0, it.getLong(1))
                    assertTrue(it.isNull(2))
                }
                db.query("SELECT status, priority, completed_at_epoch_millis FROM todos WHERE id='todo'").use {
                    assertTrue(it.moveToFirst())
                    assertEquals("COMPLETED", it.getString(0))
                    assertEquals("HIGH", it.getString(1))
                    assertEquals(2, it.getLong(2))
                }
                if (version >= 4) db.query("SELECT ends_at_epoch_millis, enabled, last_result FROM agent_schedules").use {
                    assertTrue(it.moveToFirst())
                    assertTrue(it.isNull(0))
                    assertEquals(1, it.getInt(1))
                    assertEquals(if (version < 6) "INTERRUPTED" else null, it.getString(2))
                }
            } finally { database.close() }
        }
    }

    @Test
    fun `journal migration preserves existing content without inventing source counts`() {
        createDatabaseFromSchema(7).apply {
            execSQL("INSERT INTO daily_journals (date,timezone,status,title,text,error,updatedAt,claim) VALUES ('2026-11-08','Asia/Shanghai','READY','Decision','Saved paragraph',NULL,123,NULL)")
            close()
        }
        val database = Room.databaseBuilder(context, MochiDatabase::class.java, DATABASE_NAME)
            .addMigrations(MochiDatabase.MIGRATION_15_16, MochiDatabase.MIGRATION_7_8, MochiDatabase.MIGRATION_8_9, MochiDatabase.MIGRATION_9_10, MochiDatabase.MIGRATION_10_11, MochiDatabase.MIGRATION_11_12, MochiDatabase.MIGRATION_12_13, MochiDatabase.MIGRATION_13_14, MochiDatabase.MIGRATION_14_15).allowMainThreadQueries().build()
        try {
            database.openHelper.writableDatabase.query("SELECT title,text,conversationCount,userScheduleCount,taskCount,generatedAt FROM daily_journals").use {
                assertTrue(it.moveToFirst())
                assertEquals("Decision", it.getString(0))
                assertEquals("Saved paragraph", it.getString(1))
                for (column in 2..5) assertTrue(it.isNull(column))
            }
        } finally { database.close() }
    }

    @Test
    fun `recall migration indexes retained journal content without enabling settings`() {
        createDatabaseFromSchema(8).apply {
            execSQL("INSERT INTO journal_settings (id,enabled,since) VALUES (0,0,'2026-11-01')")
            execSQL("INSERT INTO daily_journals (date,timezone,status,title,text,error,updatedAt,claim) VALUES ('2026-11-08','Asia/Shanghai','FAILED','旅行','决定去杭州',NULL,123,NULL)")
            execSQL("INSERT INTO daily_journals (date,timezone,status,title,text,error,updatedAt,claim) VALUES ('2026-11-07','UTC','DELETED','','',NULL,124,NULL)")
            close()
        }
        val database = Room.databaseBuilder(context, MochiDatabase::class.java, DATABASE_NAME)
            .addMigrations(MochiDatabase.MIGRATION_15_16, MochiDatabase.MIGRATION_8_9, MochiDatabase.MIGRATION_9_10, MochiDatabase.MIGRATION_10_11, MochiDatabase.MIGRATION_11_12, MochiDatabase.MIGRATION_12_13, MochiDatabase.MIGRATION_13_14, MochiDatabase.MIGRATION_14_15).allowMainThreadQueries().build()
        try {
            val db = database.openHelper.writableDatabase
            db.query("""SELECT date FROM journal_search WHERE search_text MATCH '"杭州"'""").use {
                assertTrue(it.moveToFirst())
                assertEquals("2026-11-08", it.getString(0))
                assertTrue(!it.moveToNext())
            }
            db.query("SELECT enabled,since,revision FROM journal_settings").use {
                assertTrue(it.moveToFirst())
                assertEquals(0, it.getInt(0))
                assertEquals("2026-11-01", it.getString(1))
                assertEquals(0, it.getInt(2))
            }
        } finally { database.close() }
    }

    @Test
    fun `task migration preserves legacy memory FTS and scheduled provenance`() {
        createDatabaseFromSchema(9).apply {
            execSQL("""INSERT INTO agent_memories
                (id,turn_id,role,type,content,search_text,created_at_epoch_millis,source_run_id)
                VALUES ('saved','turn','user','user_msg','Original scheduled copy',' original scheduled copy ',123,'run')""")
            execSQL("INSERT INTO agent_memory_fts (memory_id,search_text) VALUES ('saved',' original scheduled copy ')")
            close()
        }
        val database = Room.databaseBuilder(context, MochiDatabase::class.java, DATABASE_NAME)
            .addMigrations(MochiDatabase.MIGRATION_15_16, MochiDatabase.MIGRATION_9_10, MochiDatabase.MIGRATION_10_11, MochiDatabase.MIGRATION_11_12, MochiDatabase.MIGRATION_12_13, MochiDatabase.MIGRATION_13_14, MochiDatabase.MIGRATION_14_15).allowMainThreadQueries().build()
        try {
            val db = database.openHelper.writableDatabase
            db.query("""SELECT m.content,m.source_run_id,m.created_at_epoch_millis,m.task_id,m.source_provenance
                FROM agent_memories m JOIN agent_memory_fts f ON f.memory_id=m.id
                WHERE f.search_text MATCH '"scheduled"'""").use {
                assertTrue(it.moveToFirst())
                assertEquals("Original scheduled copy", it.getString(0))
                assertEquals("run", it.getString(1))
                assertEquals(123, it.getLong(2))
                assertTrue(it.isNull(3))
                assertTrue(it.isNull(4))
            }
            db.query("SELECT COUNT(*) FROM conversation_tasks").use {
                assertTrue(it.moveToFirst())
                assertEquals(0, it.getInt(0))
            }
        } finally {
            database.close()
        }
    }

    @Test
    fun `outbox migration preserves encrypted routes and pending sent and ambiguous receipts`() {
        createDatabaseFromSchema(10).apply {
            for (delivery in listOf("PENDING", "SENDING", "SENT")) {
                execSQL("""
                    INSERT INTO conversation_tasks
                    (id,dedupeKey,connectionId,connectionName,platform,accountId,connectionRevision,
                     conversationId,senderId,messageId,replyCiphertext,replyIv,query,createdAt,updatedAt,
                     status,reply,error,delivery,deliveryError,step)
                    VALUES (?,?,'connection','Channel','FEISHU','account',3,'chat','owner','message',
                        'encrypted-fixture','iv-fixture','Saved request',1,2,'COMPLETED','Saved reply',NULL,?,NULL,'')
                """.trimIndent(), arrayOf(delivery, "dedupe-$delivery", delivery))
            }
            close()
        }
        val database = Room.databaseBuilder(context, MochiDatabase::class.java, DATABASE_NAME)
            .addMigrations(MochiDatabase.MIGRATION_15_16, MochiDatabase.MIGRATION_10_11, MochiDatabase.MIGRATION_11_12, MochiDatabase.MIGRATION_12_13, MochiDatabase.MIGRATION_13_14, MochiDatabase.MIGRATION_14_15).allowMainThreadQueries().build()
        try {
            database.openHelper.readableDatabase.query("""
                SELECT id,delivery,replyCiphertext,replyIv,query,reply,deliveryPartsSent,deliveryPartsTotal
                FROM conversation_tasks ORDER BY id
            """.trimIndent()).use {
                assertEquals(3, it.count)
                while (it.moveToNext()) {
                    assertEquals(it.getString(0), it.getString(1))
                    assertEquals("encrypted-fixture", it.getString(2))
                    assertEquals("iv-fixture", it.getString(3))
                    assertEquals("Saved request", it.getString(4))
                    assertEquals("Saved reply", it.getString(5))
                    assertEquals(0, it.getInt(6))
                    assertEquals(0, it.getInt(7))
                }
            }
        } finally { database.close() }
    }

    @Test
    fun `channel history migration preserves messages and indexes channel date pagination`() {
        createDatabaseFromSchema(11).apply {
            execSQL("""INSERT INTO agent_memories
                (id,turn_id,role,type,content,search_text,created_at_epoch_millis,task_id,source_connection_id,source_name,source_platform,task_status)
                VALUES ('saved','turn','user','pending_user_msg','Saved channel request','',123,'task','wx','Original name','WECHAT','FAILED')""")
            close()
        }
        val database = Room.databaseBuilder(context, MochiDatabase::class.java, DATABASE_NAME)
            .addMigrations(MochiDatabase.MIGRATION_15_16, MochiDatabase.MIGRATION_11_12, MochiDatabase.MIGRATION_12_13, MochiDatabase.MIGRATION_13_14, MochiDatabase.MIGRATION_14_15).allowMainThreadQueries().build()
        try {
            val db = database.openHelper.readableDatabase
            db.query("SELECT content,task_status,source_connection_id FROM agent_memories WHERE id='saved'").use {
                assertTrue(it.moveToFirst())
                assertEquals("Saved channel request", it.getString(0))
                assertEquals("FAILED", it.getString(1))
                assertEquals("wx", it.getString(2))
            }
            db.query("""EXPLAIN QUERY PLAN SELECT id FROM agent_memories
                WHERE source_connection_id='wx' AND role='user' AND created_at_epoch_millis>=0
                AND created_at_epoch_millis<200 ORDER BY created_at_epoch_millis DESC,id DESC LIMIT 21""").use {
                assertTrue(it.moveToFirst())
                assertTrue(it.getString(3).contains("index_agent_memories_source_connection_id_role_created_at_epoch_millis_id"))
            }
        } finally { database.close() }
    }

    @Test
    fun `file attachment migration preserves image history and survives reopen`() {
        createDatabaseFromSchema(13).apply {
            execSQL("""INSERT INTO agent_memories
                (id,turn_id,role,type,content,search_text,created_at_epoch_millis,image_id)
                VALUES ('saved','turn','user','user_msg','Saved image','',123,'original-image')""")
            close()
        }
        repeat(2) { iteration ->
            val database = Room.databaseBuilder(context, MochiDatabase::class.java, DATABASE_NAME)
                .addMigrations(MochiDatabase.MIGRATION_15_16, MochiDatabase.MIGRATION_13_14, MochiDatabase.MIGRATION_14_15).allowMainThreadQueries().build()
            try {
                val db = database.openHelper.writableDatabase
                db.query("SELECT content,image_id,file_id FROM agent_memories WHERE id='saved'").use {
                    assertTrue(it.moveToFirst())
                    assertEquals("Saved image", it.getString(0))
                    assertEquals("original-image", it.getString(1))
                    if (iteration == 0) assertTrue(it.isNull(2)) else assertEquals("saved-file", it.getString(2))
                }
                if (iteration == 0) db.execSQL("UPDATE agent_memories SET file_id='saved-file' WHERE id='saved'")
            } finally { database.close() }
        }
    }

    @Test
    fun `external reply ownership migrates only local legacy receipts and survives reopen`() {
        createDatabaseFromSchema(15).apply {
            for ((id, connection) in listOf("external" to null, "channel" to "channel", "host" to null)) {
                execSQL("""INSERT INTO conversation_tasks
                    (id,connectionId,connectionName,platform,accountId,connectionRevision,conversationId,senderId,
                    messageId,query,createdAt,updatedAt,status,delivery,step)
                    VALUES (?,?,'','local','',0,'','',?,'Keep request',1,1,'QUEUED','NONE','')""",
                    arrayOf(id, connection, if (id == "host") "ordinary" else "headset:legacy"))
            }
            close()
        }
        repeat(2) {
            val database = Room.databaseBuilder(context, MochiDatabase::class.java, DATABASE_NAME)
                .addMigrations(MochiDatabase.MIGRATION_15_16).allowMainThreadQueries().build()
            try {
                val db = database.openHelper.writableDatabase
                db.query("SELECT id,interactionPolicy,query FROM conversation_tasks ORDER BY id").use { rows ->
                    while (rows.moveToNext()) {
                        assertEquals(if (rows.getString(0) == "external") "EXTERNAL_SINGLE_TURN" else "HOST", rows.getString(1))
                        assertEquals("Keep request", rows.getString(2))
                    }
                }
                db.execSQL("UPDATE conversation_tasks SET messageId='no-prefix'")
            } finally { database.close() }
        }
    }

    private fun createDatabaseFromSchema(version: Int): SQLiteDatabase {
        databaseFile.parentFile?.mkdirs()
        val schemaPath =
            "com.example.mochi_pet.core.database.MochiDatabase/$version.json"
        val schema = checkNotNull(
            javaClass.classLoader?.getResourceAsStream(schemaPath),
        ) {
            "Missing Room schema resource: $schemaPath"
        }.use { input ->
            Json.parseToJsonElement(input.bufferedReader().readText())
                .jsonObject
                .getValue("database")
                .jsonObject
        }
        return SQLiteDatabase.openOrCreateDatabase(databaseFile, null).apply {
            schema.getValue("entities")
                .jsonArray
                .forEach { entityElement ->
                    val entity = entityElement.jsonObject
                    val tableName = entity.getValue("tableName")
                        .jsonPrimitive
                        .content
                    execSQL(
                        entity.getValue("createSql")
                            .jsonPrimitive
                            .content
                            .replace("\${TABLE_NAME}", tableName),
                    )
                    entity["indices"]
                        ?.jsonArray
                        ?.forEach { indexElement ->
                            execSQL(
                                indexElement.jsonObject
                                    .getValue("createSql")
                                    .jsonPrimitive
                                    .content
                                    .replace("\${TABLE_NAME}", tableName),
                            )
                        }
                }
            schema.getValue("setupQueries")
                .jsonArray
                .forEach { query ->
                    execSQL(query.jsonPrimitive.content)
                }
            setVersion(version)
        }
    }

    private companion object {
        const val DATABASE_NAME = "memory-migration-test"
    }
}
