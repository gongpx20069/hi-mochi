package com.example.mochi_pet.core.database

import android.content.Context
import androidx.room.*
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase
import java.io.File

@Entity(tableName = "model_requests", indices = [Index("startedAt"), Index("identity"), Index("rootId"), Index("compactionId")])
data class TelemetryRequestEntity(
    @PrimaryKey val id: String,
    val identity: String,
    val rootId: String?,
    val actor: String,
    val purpose: String,
    val startedAt: Long,
    val durationMillis: Long,
    val input: Long?,
    val output: Long?,
    val cached: Long?,
    val reasoning: Long?,
    val estimatedInput: Long?,
    val inputBudget: Long?,
    val capacitySource: String,
    val uncertain: Boolean,
    val attempt: Int,
    val compactionId: String?,
    val before: Long?,
    val after: Long? = null,
    val status: String,
    val httpStatus: Int?,
    val errorCode: String?,
    val compactionOutcome: String? = null,
    val compactionReason: String? = null,
    val failureReason: String? = null,
    val errorTrace: String? = null,
    val providerCode: String? = null,
)

@Entity(tableName = "model_tasks", indices = [Index("startedAt")])
data class TelemetryTaskEntity(
    @PrimaryKey val id: String, val identity: String, val startedAt: Long,
    val endedAt: Long?, val requests: Int,
)

data class TelemetryUsageRow(
    val count: Long,
    val inputCount: Long,
    val outputCount: Long,
    val inputTotal: Long?,
    val outputTotal: Long?,
    val inputAverage: Double?,
    val outputAverage: Double?,
    val inputMaximum: Long?,
    val outputMaximum: Long?,
    val firstAt: Long?,
)

data class TelemetryTaskUsageRow(
    val count: Long,
    val inputCount: Long,
    val outputCount: Long,
    val inputAverage: Double?,
    val outputAverage: Double?,
    val inputMaximum: Long?,
    val outputMaximum: Long?,
)

@Dao
interface TelemetryDao {
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insert(request: TelemetryRequestEntity)
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insert(task: TelemetryTaskEntity)
    @Query("UPDATE model_requests SET `after` = :after, compactionOutcome = :outcome, compactionReason = :reason WHERE compactionId = :id")
    suspend fun compacted(id: String, after: Long?, outcome: String, reason: String?)
    @Query("DELETE FROM model_requests WHERE startedAt < :cutoff")
    suspend fun expireRequests(cutoff: Long)
    @Query("DELETE FROM model_tasks WHERE startedAt < :cutoff")
    suspend fun expireTasks(cutoff: Long)
    @Query("DELETE FROM model_requests WHERE id IN (SELECT id FROM model_requests ORDER BY startedAt DESC, id DESC LIMIT -1 OFFSET :keep)")
    suspend fun trimRequests(keep: Int)
    @Query("DELETE FROM model_tasks WHERE id IN (SELECT id FROM model_tasks ORDER BY startedAt DESC, id DESC LIMIT -1 OFFSET :keep)")
    suspend fun trimTasks(keep: Int)
    @Query("SELECT COUNT(*) FROM model_requests")
    suspend fun requestCount(): Int
    @Query("DELETE FROM model_requests")
    suspend fun clearRequests()
    @Query("DELETE FROM model_tasks")
    suspend fun clearTasks()

    @Query("""
        SELECT COUNT(*) AS count, COUNT(input) AS inputCount, COUNT(output) AS outputCount,
        SUM(input) AS inputTotal, SUM(output) AS outputTotal,
        AVG(input) AS inputAverage, AVG(output) AS outputAverage,
        MAX(input) AS inputMaximum, MAX(output) AS outputMaximum, MIN(startedAt) AS firstAt
        FROM model_requests WHERE startedAt BETWEEN :cutoff AND :asOf
        AND (:identity IS NULL OR identity = :identity) AND purpose != 'DIAGNOSTIC'
    """)
    suspend fun usage(identity: String?, cutoff: Long, asOf: Long): TelemetryUsageRow

    @Query("""
        SELECT COUNT(*) AS count, COUNT(i) AS inputCount, COUNT(o) AS outputCount,
        AVG(i) AS inputAverage, AVG(o) AS outputAverage, MAX(i) AS inputMaximum, MAX(o) AS outputMaximum
        FROM (
            SELECT t.id,
            CASE WHEN COUNT(r.id) = t.requests AND COUNT(r.input) = t.requests THEN SUM(r.input) END AS i,
            CASE WHEN COUNT(r.id) = t.requests AND COUNT(r.output) = t.requests THEN SUM(r.output) END AS o
            FROM model_tasks t JOIN model_requests r ON r.rootId = t.id
            WHERE t.startedAt >= :cutoff AND t.endedAt <= :asOf
            AND r.startedAt BETWEEN :cutoff AND :asOf AND r.purpose != 'DIAGNOSTIC'
            AND (:identity IS NULL OR r.identity = :identity)
            GROUP BY t.id
        )
    """)
    suspend fun tasks(identity: String?, cutoff: Long, asOf: Long): TelemetryTaskUsageRow

    @Query("""
        SELECT * FROM model_requests WHERE startedAt BETWEEN :cutoff AND :asOf
        AND (:identity IS NULL OR identity = :identity)
        AND (:source = 'all' OR (:source = 'compaction' AND purpose = 'COMPACTION')
            OR (:source = 'main' AND actor = 'main' AND purpose != 'COMPACTION')
            OR (:source = 'subagent' AND actor = 'subagent' AND purpose != 'COMPACTION')
            OR (:source = 'diagnostic' AND purpose = 'DIAGNOSTIC'))
        AND (:failures = 0 OR status != 'success' OR compactionOutcome IN ('failed', 'cancelled'))
        ORDER BY startedAt DESC, id DESC LIMIT :limit OFFSET :offset
    """)
    suspend fun recent(identity: String?, cutoff: Long, asOf: Long, source: String, failures: Boolean, offset: Int, limit: Int): List<TelemetryRequestEntity>
}

@Database(entities = [TelemetryRequestEntity::class, TelemetryTaskEntity::class], version = 3, exportSchema = true)
abstract class TelemetryDatabase : RoomDatabase() {
    abstract fun telemetryDao(): TelemetryDao

    companion object {
        val MIGRATION_2_3 = object : Migration(2, 3) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE model_requests ADD COLUMN failureReason TEXT")
                db.execSQL("ALTER TABLE model_requests ADD COLUMN errorTrace TEXT")
                db.execSQL("ALTER TABLE model_requests ADD COLUMN providerCode TEXT")
            }
        }

        val MIGRATION_1_2 = object : Migration(1, 2) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE model_requests ADD COLUMN compactionOutcome TEXT")
                db.execSQL("ALTER TABLE model_requests ADD COLUMN compactionReason TEXT")
            }
        }

        fun create(context: Context): TelemetryDatabase = Room.databaseBuilder(
            context.applicationContext, TelemetryDatabase::class.java,
            File(context.noBackupFilesDir, "provider-telemetry.db").absolutePath,
        ).addMigrations(MIGRATION_1_2, MIGRATION_2_3).setJournalMode(JournalMode.TRUNCATE).addCallback(object : Callback() {
            override fun onOpen(db: SupportSQLiteDatabase) {
                val mode = db.query("PRAGMA auto_vacuum").use { it.moveToFirst(); it.getInt(0) }
                if (mode != 1) {
                    db.execSQL("PRAGMA auto_vacuum=FULL")
                    db.execSQL("VACUUM")
                }
            }
        }).build()
    }
}
