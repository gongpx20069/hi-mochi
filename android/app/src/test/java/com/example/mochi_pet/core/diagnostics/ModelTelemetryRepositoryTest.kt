package com.example.mochi_pet.core.diagnostics

import android.app.Application
import android.content.Context
import androidx.test.core.app.ApplicationProvider
import androidx.room.withTransaction
import com.example.mochi_pet.core.agent.llm.*
import com.example.mochi_pet.core.database.TelemetryDatabase
import com.example.mochi_pet.core.database.TelemetryRequestEntity
import java.io.File
import kotlinx.coroutines.*
import kotlinx.serialization.json.*
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
class ModelTelemetryRepositoryTest {
    private lateinit var database: TelemetryDatabase
    private lateinit var repository: ModelTelemetryRepository
    private lateinit var job: Job
    private lateinit var file: File
    private val now = 40L * 24 * 60 * 60 * 1000
    private val errors = mutableListOf<String>()

    @Before fun setup() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        file = File(context.noBackupFilesDir, "provider-telemetry.db")
        context.deleteDatabase(file.absolutePath)
        database = TelemetryDatabase.create(context)
        job = SupervisorJob()
        repository = ModelTelemetryRepository(database, CoroutineScope(job + Dispatchers.IO), { errors += it }, { now })
    }

    @After fun cleanup() = runBlocking {
        job.cancelAndJoin()
        database.close()
        ApplicationProvider.getApplicationContext<Context>().deleteDatabase(file.absolutePath)
        Unit
    }

    @Test fun `aggregates include child and compaction once and exclude incomplete task samples and checks`() = runBlocking {
        val g = repository.generation
        repository.task(g, ModelTaskRecord("complete", "profile", now - 100, now, 2))
        repository.task(g, ModelTaskRecord("partial", "profile", now - 100, now, 2))
        repository.request(g, record("a", "complete", 100, 10))
        repository.request(g, record("b", "complete", 300, 30).copy(actor = "subagent", purpose = RequestPurpose.COMPACTION,
            measurement = RequestMeasurement(estimatedInput = 350, compactionId = "compact", before = 1000)))
        repository.compaction(g, "compact", 300)
        repository.request(g, record("c", "partial", 200, 20))
        repository.request(g, record("d", "partial", null, null).copy(status = "failed"))
        repository.request(g, record("check", null, 999, 999).copy(purpose = RequestPurpose.DIAGNOSTIC))
        val snapshot = repository.snapshot("profile", now)
        assertEquals(4L, snapshot.requests)
        assertEquals(600L, snapshot.requestInput.total)
        assertEquals(200.0, snapshot.requestInput.average!!, 0.001)
        assertEquals(3L, snapshot.requestInput.samples)
        assertEquals(2L, snapshot.tasks)
        assertEquals(1L, snapshot.taskInput.samples)
        assertEquals(400.0, snapshot.taskInput.average!!, 0.001)
        assertEquals(5, snapshot.records.size)
        assertEquals(1, repository.snapshot("profile", now, "compaction").records.size)
        assertEquals(300L, snapshot.records.single { it.id == "b" }.after)
        assertEquals("d", repository.snapshot("profile", now, failures = true).records.single().id)
        assertEquals(0L, repository.snapshot("other", now).requests)
        assertTrue(errors.isEmpty())
    }

    @Test fun `retention removes old data and partial tasks never become complete averages`() = runBlocking {
        val g = repository.generation
        repository.task(g, ModelTaskRecord("task", "profile", now - 100, now, 2))
        repository.request(g, record("old", "task", 500, 10).copy(startedAt = now - ModelTelemetryRepository.RETENTION_MILLIS - 1))
        repository.request(g, record("recent", "task", 100, 10))
        val snapshot = repository.snapshot("profile", now)
        assertEquals(1L, snapshot.requests)
        assertEquals(0L, snapshot.taskInput.samples)
        assertNull(snapshot.taskInput.average)
        assertEquals("recent", snapshot.records.single().id)
    }

    @Test fun `clear rejects in flight completions and reclaims storage without changing another database`() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val unrelated = context.openOrCreateDatabase("telemetry-isolation-fixture.db", Context.MODE_PRIVATE, null)
        unrelated.execSQL("CREATE TABLE evidence (value TEXT)")
        unrelated.execSQL("INSERT INTO evidence VALUES ('preserve')")
        val reached = CompletableDeferred<Unit>()
        val release = CompletableDeferred<Unit>()
        val client = TelemetryChatClient(object : OpenAiChatClient {
            override suspend fun complete(config: OpenAiProviderConfig, request: OpenAiChatRequest): OpenAiChatResponse {
                reached.complete(Unit)
                release.await()
                return OpenAiChatResponse(usage = OpenAiUsage(10, 2))
            }
        }, repository, { now })
        val config = OpenAiProviderConfig(endpoint = "https://example.test", apiKey = "fixture", model = "fixture")
        val call = launch {
            repository.inRun("running", "main", config, clock = { now }) {
                client.complete(config, OpenAiChatRequest(messages = emptyList(),
                    measurement = RequestMeasurement(estimatedInput = 10)))
            }
        }
        reached.await()
        assertEquals(1L, repository.snapshot(null, now).requests)
        repository.clear()
        release.complete(Unit)
        call.join()
        val snapshot = repository.snapshot(null, now)
        assertEquals(0L, snapshot.requests)
        assertTrue(snapshot.bytes < 128 * 1024)
        unrelated.rawQuery("SELECT value FROM evidence", null).use {
            assertTrue(it.moveToFirst()); assertEquals("preserve", it.getString(0))
        }
        unrelated.close()
        context.deleteDatabase("telemetry-isolation-fixture.db")
        Unit
    }

    @Test fun `schema reopens data and pagination is bounded with stable ordering`() = runBlocking {
        for (index in 0..25) {
            repository.request(repository.generation, record("request-$index", null, 100, 1).copy(startedAt = now - index,
                status = if (index == 0) "failed" else "success",
                failureReason = "fixture detail", errorTrace = "fixture trace", providerCode = "fixture_code"))
            if (index % 10 == 0) repository.snapshot(null, now)
        }
        val first = repository.snapshot(null, now)
        assertEquals((0..9).map { "request-$it" }, first.records.map { it.id })
        assertTrue(first.hasNext)
        assertEquals("fixture detail", first.records.first().failureReason)
        assertEquals("fixture trace", first.records.first().errorTrace)
        assertEquals("fixture_code", first.records.first().providerCode)
        assertTrue(first.records.drop(1).all { it.failureReason == null && it.errorTrace == null && it.providerCode == null })
        val second = repository.snapshot(null, now, offset = 10)
        assertEquals((10..19).map { "request-$it" }, second.records.map { it.id })
        assertTrue(second.hasNext)
        val last = repository.snapshot(null, now, offset = 20)
        assertEquals((20..25).map { "request-$it" }, last.records.map { it.id })
        assertFalse(last.hasNext)
        val fullLastPage = repository.snapshot(null, now - 6, offset = 10)
        assertEquals((16..25).map { "request-$it" }, fullLastPage.records.map { it.id })
        assertFalse(fullLastPage.hasNext)
        job.cancelAndJoin()
        database.close()
        database = TelemetryDatabase.create(ApplicationProvider.getApplicationContext())
        assertEquals(26, database.telemetryDao().requestCount())
        assertEquals("fixture trace", database.telemetryDao().recent("profile", 0, now, "all", false, 0, 1).single().errorTrace)
        val schema = javaClass.classLoader!!.getResourceAsStream(
            "com.example.mochi_pet.core.database.TelemetryDatabase/1.json")
        assertNotNull(schema)
        schema!!.close()
    }

    @Test fun `record cap evicts oldest rows and clear physically shrinks the database`() = runBlocking {
        val row = TelemetryRequestEntity("fixture", "profile", null, "main", "INFERENCE",
            now, 10, 100, 10, null, null, 120, null, "unknown", false, 0, null, null,
            status = "success", httpStatus = null, errorCode = null)
        database.withTransaction {
            repeat(ModelTelemetryRepository.MAX_RECORDS + 1) { index ->
                database.telemetryDao().insert(row.copy(id = "row-$index", startedAt = now - index))
            }
        }
        val snapshot = repository.snapshot("profile", now)
        assertEquals(ModelTelemetryRepository.MAX_RECORDS.toLong(), snapshot.requests)
        assertTrue(snapshot.bytes < ModelTelemetryRepository.SPACE_BUDGET)
        assertEquals("row-0", snapshot.records.first().id)
        repository.clear()
        val empty = repository.snapshot(null, now)
        assertEquals(0L, empty.requests)
        assertTrue(empty.bytes < snapshot.bytes / 10)
    }

    @Test fun `malformed response diagnostics survive reopen with excerpts but without credentials or request text`() = runBlocking {
        val http = OkHttpClient.Builder().addInterceptor { chain ->
            Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1).code(200).message("OK")
                .body("""{"choices":"fixture-private-text","output":"fixture-private-text","api_key":"fixture-key","password":"fixture-password"}""".toResponseBody())
                .build()
        }.build()
        val client = TelemetryChatClient(OkHttpOpenAiChatClient(http), repository, { now })
        for (protocol in ApiProtocol.entries) {
            val config = OpenAiProviderConfig(endpoint = "https://example.test/v1", apiKey = "fixture-key",
                model = "fixture", apiProtocol = protocol)
            val request = OpenAiChatRequest(messages = listOf(OpenAiChatMessage("user", "REQUEST_NOT_RECORDED")),
                measurement = RequestMeasurement(estimatedInput = 10))
            val error = runCatching { client.complete(config, request) }.exceptionOrNull()
            assertTrue(error is ProviderProtocolException)
        }
        assertEquals(2, repository.snapshot(null, now).records.size)
        job.cancelAndJoin()
        database.close()
        database = TelemetryDatabase.create(ApplicationProvider.getApplicationContext())
        job = SupervisorJob()
        repository = ModelTelemetryRepository(database, CoroutineScope(job + Dispatchers.IO), { errors += it }, { now })
        val records = repository.snapshot(null, now).records
        assertEquals(2, records.size)
        for (record in records) {
            assertEquals("failed", record.status)
            assertEquals("invalid_response", record.errorCode)
            assertEquals("protocol.invalid_json", record.failureReason)
            assertEquals(200, record.httpStatus)
            val trace = record.errorTrace!!
            assertTrue(trace.contains("Caused by:"))
            assertTrue(trace.contains("JsonDecodingException"))
            assertTrue(trace.contains("fixture-private-text"))
            assertFalse(trace.contains("fixture-key"))
            assertFalse(trace.contains("fixture-password"))
            assertFalse(trace.contains("REQUEST_NOT_RECORDED"))
        }
        assertTrue(errors.isEmpty())
    }

    @Test fun `released telemetry schemas migrate in place without inventing old failure details`() = runBlocking {
        for (version in 1..2) {
            job.cancelAndJoin()
            database.close()
            val context = ApplicationProvider.getApplicationContext<Context>()
            context.deleteDatabase(file.absolutePath)
            val schema = checkNotNull(javaClass.classLoader!!.getResourceAsStream(
                "com.example.mochi_pet.core.database.TelemetryDatabase/$version.json")).use {
                Json.parseToJsonElement(it.bufferedReader().readText()).jsonObject.getValue("database").jsonObject
            }
            android.database.sqlite.SQLiteDatabase.openOrCreateDatabase(file, null).use { old ->
                schema.getValue("entities").jsonArray.forEach { element ->
                    val entity = element.jsonObject
                    val table = entity.getValue("tableName").jsonPrimitive.content
                    old.execSQL(entity.getValue("createSql").jsonPrimitive.content.replace("\${TABLE_NAME}", table))
                    entity["indices"]?.jsonArray?.forEach {
                        old.execSQL(it.jsonObject.getValue("createSql").jsonPrimitive.content.replace("\${TABLE_NAME}", table))
                    }
                }
                schema.getValue("setupQueries").jsonArray.forEach { old.execSQL(it.jsonPrimitive.content) }
                old.execSQL("""INSERT INTO model_requests
                    (id, identity, actor, purpose, startedAt, durationMillis, input, output, capacitySource, uncertain, attempt, status, compactionId)
                    VALUES ('legacy', 'profile', 'main', 'COMPACTION', ${now - 10}, 20, 100, 10, 'unknown', 0, 0, 'success', 'compact')""")
                old.version = version
            }
            database = TelemetryDatabase.create(context)
            job = SupervisorJob()
            repository = ModelTelemetryRepository(database, CoroutineScope(job + Dispatchers.IO), { errors += it }, { now })
            val migrated = repository.snapshot("profile", now)
            assertEquals(100L, migrated.requestInput.total)
            assertNull(migrated.records.single().compactionOutcome)
            assertNull(migrated.records.single().failureReason)
            assertNull(migrated.records.single().errorTrace)
            assertNull(migrated.records.single().providerCode)
            repository.compaction(repository.generation, "compact", null,
                com.example.mochi_pet.core.agent.context.CompactionReason.INVALID_REFERENCE)
            val failed = repository.snapshot("profile", now, failures = true).records.single()
            assertEquals("success", failed.status)
            assertEquals("failed", failed.compactionOutcome)
            assertEquals("invalid_reference", failed.compactionReason)
            assertTrue(errors.isEmpty())
        }
    }

    private fun record(id: String, root: String?, input: Long?, output: Long?) = ModelRequestRecord(
        id, "profile", root, "main", RequestPurpose.INFERENCE, now - 10, 50, input, output,
        null, null, RequestMeasurement(estimatedInput = 120), "success", null, null,
    )
}
