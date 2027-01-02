package com.example.mochi_pet.core.diagnostics

import android.database.sqlite.SQLiteException
import com.example.mochi_pet.core.agent.context.CompactionReason
import androidx.room.withTransaction
import com.example.mochi_pet.core.database.*
import java.util.concurrent.atomic.AtomicLong
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

data class TelemetryRecord(
    val id: String, val rootId: String?, val actor: String, val purpose: String,
    val startedAt: Long, val durationMillis: Long, val input: Long?, val output: Long?,
    val cached: Long?, val reasoning: Long?, val estimatedInput: Long?, val inputBudget: Long?,
    val capacitySource: String, val uncertain: Boolean, val attempt: Int,
    val before: Long?, val after: Long?, val status: String, val httpStatus: Int?, val errorCode: String?,
    val compactionOutcome: String? = null, val compactionReason: String? = null,
    val failureReason: String? = null, val errorTrace: String? = null, val providerCode: String? = null,
)

data class TokenStatistics(
    val samples: Long = 0, val total: Long? = null, val average: Double? = null, val maximum: Long? = null,
)

data class TelemetrySnapshot(
    val requests: Long = 0, val tasks: Long = 0,
    val requestInput: TokenStatistics = TokenStatistics(), val requestOutput: TokenStatistics = TokenStatistics(),
    val taskInput: TokenStatistics = TokenStatistics(), val taskOutput: TokenStatistics = TokenStatistics(),
    val firstAt: Long? = null, val bytes: Long = 0,
    val records: List<TelemetryRecord> = emptyList(), val hasNext: Boolean = false,
)

class ModelTelemetryRepository(
    private val database: TelemetryDatabase,
    scope: CoroutineScope,
    private val report: (String) -> Unit,
    private val clock: () -> Long = System::currentTimeMillis,
) : ModelTelemetrySink {
    private data class Write(val generation: Long?, val action: suspend () -> Unit)
    private val epoch = AtomicLong()
    override val generation: Long get() = epoch.get()
    private val writes = Channel<Write>(128)
    private val submission = Any()
    private val storageGate = Mutex()
    private val mutableError = MutableStateFlow<String?>(null)
    val error = mutableError.asStateFlow()
    private val dao = database.telemetryDao()
    private var lastPruned = 0L
    private var writesSincePrune = 0

    init {
        scope.launch(Dispatchers.IO) {
            for (write in writes) {
                try {
                    storageGate.withLock {
                        if (write.generation == null || write.generation == generation) {
                            write.action()
                            if (++writesSincePrune >= 64 || clock() - lastPruned >= 60_000) prune()
                        }
                    }
                } catch (error: CancellationException) {
                    throw error
                } catch (error: SQLiteException) {
                    failed("Local telemetry storage is unavailable. Some usage records may be missing.")
                } catch (error: IllegalStateException) {
                    failed("Local telemetry storage is unavailable. Some usage records may be missing.")
                }
            }
        }
    }

    override fun request(generation: Long, record: ModelRequestRecord) = enqueue(generation) {
        val m = record.measurement
        dao.insert(TelemetryRequestEntity(
            record.id, record.identity, record.rootId, record.actor, record.purpose.name,
            record.startedAt, record.durationMillis, record.input, record.output, record.cached, record.reasoning,
            m.estimatedInput, m.inputBudget, m.capacitySource, m.uncertain, m.attempt, m.compactionId, m.before,
            status = record.status, httpStatus = record.httpStatus, errorCode = record.errorCode,
            failureReason = record.failureReason.takeIf { record.status == "failed" },
            errorTrace = record.errorTrace.takeIf { record.status == "failed" },
            providerCode = record.providerCode.takeIf { record.status == "failed" },
        ))
    }

    override fun task(generation: Long, record: ModelTaskRecord) = enqueue(generation) {
        dao.insert(TelemetryTaskEntity(record.id, record.identity, record.startedAt, record.endedAt, record.requests))
    }

    override fun compaction(generation: Long, id: String, after: Long?, reason: CompactionReason?) = enqueue(generation) {
        dao.compacted(id, after, when (reason) {
            null -> "committed"
            CompactionReason.CANCELLED -> "cancelled"
            else -> "failed"
        }, reason?.name?.lowercase(java.util.Locale.ROOT))
    }

    private fun enqueue(generation: Long, action: suspend () -> Unit) {
        synchronized(submission) {
            if (generation == this.generation && writes.trySend(Write(generation, action)).isFailure) {
                failed("Local telemetry is busy. Some usage records may be missing.")
            }
        }
    }

    private fun failed(message: String) {
        if (mutableError.value != message) report(message)
        mutableError.value = message
    }

    suspend fun clear() = withContext(Dispatchers.IO) {
        storageGate.withLock {
            synchronized(submission) { epoch.incrementAndGet() }
            database.withTransaction { dao.clearRequests(); dao.clearTasks() }
            mutableError.value = null
        }
    }

    suspend fun maintain() = withContext(Dispatchers.IO) {
        storageGate.withLock { prune() }
    }

    suspend fun snapshot(
        identity: String?, asOf: Long, source: String = "all", failures: Boolean = false, offset: Int = 0,
    ): TelemetrySnapshot = withContext(Dispatchers.IO) {
        require(offset >= 0)
        val barrier = CompletableDeferred<Unit>()
        writes.send(Write(null) { barrier.complete(Unit) })
        barrier.await()
        storageGate.withLock {
            prune()
            val cutoff = clock() - RETENTION_MILLIS
            database.withTransaction {
                val usage = dao.usage(identity, cutoff, asOf)
                val tasks = dao.tasks(identity, cutoff, asOf)
                val records = dao.recent(identity, cutoff, asOf, source, failures, offset, PAGE_SIZE + 1)
                TelemetrySnapshot(
                    usage.count, tasks.count,
                    TokenStatistics(usage.inputCount, usage.inputTotal, usage.inputAverage, usage.inputMaximum),
                    TokenStatistics(usage.outputCount, usage.outputTotal, usage.outputAverage, usage.outputMaximum),
                    TokenStatistics(tasks.inputCount, average = tasks.inputAverage, maximum = tasks.inputMaximum),
                    TokenStatistics(tasks.outputCount, average = tasks.outputAverage, maximum = tasks.outputMaximum),
                    usage.firstAt, storageBytes(), records.take(PAGE_SIZE).map {
                        TelemetryRecord(it.id, it.rootId, it.actor, it.purpose, it.startedAt, it.durationMillis,
                            it.input, it.output, it.cached, it.reasoning, it.estimatedInput, it.inputBudget,
                            it.capacitySource, it.uncertain, it.attempt, it.before, it.after, it.status, it.httpStatus, it.errorCode,
                            it.compactionOutcome, it.compactionReason, it.failureReason, it.errorTrace, it.providerCode)
                    }, records.size > PAGE_SIZE,
                )
            }
        }
    }

    private suspend fun prune() {
        database.withTransaction {
            val cutoff = clock() - RETENTION_MILLIS
            dao.expireRequests(cutoff)
            dao.expireTasks(cutoff)
            dao.trimRequests(MAX_RECORDS)
            dao.trimTasks(MAX_RECORDS)
        }
        while (storageBytes() > SPACE_BUDGET * 4 / 5 && dao.requestCount() > 0) {
            database.withTransaction {
                val keep = (dao.requestCount() - 500).coerceAtLeast(0)
                dao.trimRequests(keep)
                dao.trimTasks(keep)
            }
        }
        lastPruned = clock()
        writesSincePrune = 0
    }

    private fun storageBytes(): Long {
        val db = database.openHelper.readableDatabase
        val pages = db.query("PRAGMA page_count").use { it.moveToFirst(); it.getLong(0) }
        val size = db.query("PRAGMA page_size").use { it.moveToFirst(); it.getLong(0) }
        return pages * size + listOf("-journal", "-wal", "-shm").sumOf {
            java.io.File(db.path + it).length()
        }
    }

    companion object {
        const val PAGE_SIZE = 10
        const val RETENTION_MILLIS = 30L * 24 * 60 * 60 * 1000
        const val SPACE_BUDGET = 20L * 1024 * 1024
        const val MAX_RECORDS = 20_000
    }
}
