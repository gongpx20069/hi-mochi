package com.example.mochi_pet.core.diagnostics

import android.content.ContextWrapper
import android.os.Bundle
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.example.mochi_pet.core.agent.llm.*
import com.example.mochi_pet.core.database.TelemetryDatabase
import java.io.File
import java.util.UUID
import kotlinx.coroutines.*
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class TelemetryDeviceTest {
    @Test fun boundedMetadataCollectionAndClearPreserveOtherAppData() = runBlocking {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val app = instrumentation.targetContext
        val directory = File(app.cacheDir, "telemetry-fixture-${UUID.randomUUID()}").apply { check(mkdirs()) }
        val isolated = object : ContextWrapper(app) {
            override fun getNoBackupFilesDir(): File = directory
        }
        val database = TelemetryDatabase.create(isolated)
        val job = SupervisorJob()
        val failures = java.util.concurrent.CopyOnWriteArrayList<String>()
        val repository = ModelTelemetryRepository(database, CoroutineScope(job + Dispatchers.IO), { failures += it })
        try {
            val coldStart = System.nanoTime()
            repository.maintain()
            val coldMillis = (System.nanoTime() - coldStart) / 1e6
            val config = OpenAiProviderConfig(endpoint = "https://fixture.invalid", apiKey = "fixture",
                model = "fixture", contextIdentity = "fixture")
            val client = TelemetryChatClient(object : OpenAiChatClient {
                override suspend fun complete(config: OpenAiProviderConfig, request: OpenAiChatRequest) =
                    OpenAiChatResponse(usage = OpenAiUsage(100, 20))
            }, repository)
            val request = OpenAiChatRequest(messages = emptyList(), measurement = RequestMeasurement(estimatedInput = 120))
            val durations = mutableListOf<Double>()
            val runtime = Runtime.getRuntime()
            val heapBefore = runtime.totalMemory() - runtime.freeMemory()
            val threadsBefore = Thread.getAllStackTraces().size
            val batchStart = System.nanoTime()
            repeat(100) { task ->
                repository.inRun("fixture-$task", "main", config) {
                    repeat(10) {
                        val start = System.nanoTime()
                        client.complete(config, request)
                        durations += (System.nanoTime() - start) / 1e6
                    }
                }
                repository.snapshot("fixture", System.currentTimeMillis())
            }
            val start = System.nanoTime()
            val snapshot = repository.snapshot("fixture", System.currentTimeMillis())
            val queryMillis = (System.nanoTime() - start) / 1e6
            val batchMillis = (System.nanoTime() - batchStart) / 1e6
            assertEquals(1000L, snapshot.requests)
            assertEquals(100L, snapshot.tasks)
            assertEquals(100_000L, snapshot.requestInput.total)
            assertEquals(1000.0, snapshot.taskInput.average!!, 0.001)
            assertTrue(failures.isEmpty())
            assertTrue(snapshot.bytes < ModelTelemetryRepository.SPACE_BUDGET)
            val sorted = durations.sorted()
            instrumentation.sendStatus(0, Bundle().apply {
                putString("telemetryMeasurement",
                    "syntheticCalls=1000 tasks=100 transport=no-network estimates=reused " +
                        "storageBytes=${snapshot.bytes} coldDatabaseMs=$coldMillis " +
                        "captureMedianMs=${sorted[500]} captureP95Ms=${sorted[950]} snapshotMs=$queryMillis " +
                        "batchMs=$batchMillis requestsPerSecond=${1_000_000.0 / batchMillis} " +
                        "processJavaThreadsBefore=$threadsBefore processJavaThreadsAfter=${Thread.getAllStackTraces().size} " +
                        "processHeapBefore=$heapBefore processHeapAfter=${runtime.totalMemory() - runtime.freeMemory()}")
            })
            repository.clear()
            val empty = repository.snapshot(null, System.currentTimeMillis())
            assertEquals(0L, empty.requests)
            assertTrue(empty.bytes < snapshot.bytes)
        } finally {
            job.cancelAndJoin()
            database.close()
            isolated.deleteDatabase(File(directory, "provider-telemetry.db").absolutePath)
            check(directory.delete())
        }
    }
}
