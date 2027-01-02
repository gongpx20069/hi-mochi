package com.example.mochi_pet.core.diagnostics

import com.example.mochi_pet.core.agent.llm.*
import java.io.IOException
import java.io.InterruptedIOException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import javax.net.ssl.SSLException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import org.junit.Assert.*
import org.junit.Test

class ModelTelemetryTest {
    private val config = OpenAiProviderConfig(endpoint = "https://example.test/v1", apiKey = "fixture-secret", model = "fixture")
    private val request = OpenAiChatRequest(messages = listOf(OpenAiChatMessage("user", "private fixture")),
        measurement = RequestMeasurement(estimatedInput = 100))

    @Test fun `main child compaction and retry share one root without duplicate finished requests`() = runBlocking {
        val sink = Sink()
        val client = TelemetryChatClient(object : OpenAiChatClient {
            override suspend fun complete(config: OpenAiProviderConfig, request: OpenAiChatRequest) =
                OpenAiChatResponse(usage = OpenAiUsage(100, 20, OpenAiUsageDetails(cachedTokens = 50),
                    OpenAiUsageDetails(reasoningTokens = 10)))
        }, sink)
        sink.inRun("root", "main", config) {
            client.complete(config, request)
            sink.inRun("child", "researcher", config) {
                client.complete(config, request.copy(measurement = request.measurement.copy(
                    purpose = RequestPurpose.COMPACTION, compactionId = "compact", before = 1000)))
                sink.compactionFinished("compact", sink.generation, 200)
                client.complete(config, request.copy(measurement = request.measurement.copy(attempt = 1)))
            }
        }
        assertEquals(3, sink.records.size)
        assertTrue(sink.records.values.all { it.rootId == "root" })
        assertEquals(listOf("main", "subagent", "subagent"), sink.records.values.map { it.actor })
        assertEquals(300L, sink.records.values.sumOf { it.input!! })
        assertEquals(60L, sink.records.values.sumOf { it.output!! })
        assertEquals(3, sink.tasks.values.single().requests)
        assertNotNull(sink.tasks.values.single().endedAt)
        assertEquals(200L, sink.compactions["compact"])
        val json = Json.encodeToString(OpenAiChatRequest.serializer(), request)
        assertFalse(json.contains("measurement"))
        assertFalse(json.contains("estimatedInput"))
    }

    @Test fun `failure and cancellation preserve unknown usage and propagate original failure`() = runBlocking {
        for (error in listOf(ProviderHttpException(429, "fixture-secret", errorCode = "insufficient_quota"), CancellationException("cancel"))) {
            val sink = Sink()
            val client = TelemetryChatClient(object : OpenAiChatClient {
                override suspend fun complete(config: OpenAiProviderConfig, request: OpenAiChatRequest): OpenAiChatResponse = throw error
            }, sink)
            try { client.complete(config, request); fail() } catch (caught: Exception) { assertSame(error, caught) }
            val record = sink.records.values.single()
            assertNull(record.input)
            assertNull(record.output)
            assertFalse(record.toString().contains("fixture-secret"))
            assertFalse(record.toString().contains("private fixture"))
            assertEquals(if (error is CancellationException) "cancelled" else "failed", record.status)
            if (error is CancellationException) {
                assertNull(record.failureReason)
                assertNull(record.errorTrace)
            } else {
                assertEquals("insufficient_quota", record.providerCode)
                assertTrue(record.errorTrace!!.contains("ProviderHttpException"))
            }
        }
    }

    @Test fun `unknown and invalid usage is not converted into zero but reported zero remains valid`() = runBlocking {
        val sink = Sink()
        val client = TelemetryChatClient(object : OpenAiChatClient {
            override suspend fun complete(config: OpenAiProviderConfig, request: OpenAiChatRequest) =
                OpenAiChatResponse(usage = OpenAiUsage(-1, 0, OpenAiUsageDetails(cachedTokens = 999)))
        }, sink)
        client.complete(config, request)
        val record = sink.records.values.single()
        assertNull(record.input)
        assertNull(record.cached)
        assertEquals(0L, record.output)
        assertNull(record.failureReason)
        assertNull(record.errorTrace)
    }

    @Test fun `telemetry distinguishes call and socket timeouts from other network failures and cancellation`() = runBlocking {
        val errors = listOf(
            ProviderNetworkException("private fixture", InterruptedIOException("timeout")) to "timeout",
            ProviderNetworkException("private fixture", SocketTimeoutException("timeout")) to "timeout",
            ProviderNetworkException("private fixture", UnknownHostException()) to "dns_failed",
            ProviderNetworkException("private fixture", SSLException("fixture")) to "tls_failed",
            ProviderNetworkException("private fixture", IOException("timeout is not type evidence")) to "network_failed",
            CancellationException("private fixture") to "cancelled",
        )
        for ((error, expected) in errors) {
            val sink = Sink()
            val client = TelemetryChatClient(object : OpenAiChatClient {
                override suspend fun complete(config: OpenAiProviderConfig, request: OpenAiChatRequest): OpenAiChatResponse =
                    throw error
            }, sink)
            try { client.complete(config, request); fail() } catch (caught: Exception) { assertSame(error, caught) }
            val record = sink.records.values.single()
            assertEquals(expected, record.errorCode)
            assertNull(record.httpStatus)
            assertNull(record.input)
            if (error is CancellationException) assertNull(record.errorTrace)
            else {
                assertEquals(expected, record.failureReason)
                assertTrue(record.errorTrace!!.contains("private fixture"))
            }
        }
    }

    @Test fun `failed protocol requests retain typed details causes and frames with credentials redacted`() = runBlocking {
        val cause = IOException("""decode failure {"api_key":"nested-key","password":"nested-pass"} Authorization: Bearer bearer-value""")
        cause.stackTrace = arrayOf(StackTraceElement("fixture.Parser", "decode", "Parser.kt", 42))
        cause.addSuppressed(IllegalStateException("suppressed fixture"))
        val error = ProviderProtocolException("fixture-secret at invalid output", ProviderProtocolReason.COMMENTARY_ONLY,
            cause, httpStatus = 200)
        val sink = Sink()
        val client = TelemetryChatClient(object : OpenAiChatClient {
            override suspend fun complete(config: OpenAiProviderConfig, request: OpenAiChatRequest): OpenAiChatResponse = throw error
        }, sink)
        try { client.complete(config, request); fail() } catch (caught: Exception) { assertSame(error, caught) }
        val record = sink.records.values.single()
        assertEquals("invalid_response", record.errorCode)
        assertEquals(200, record.httpStatus)
        assertEquals("protocol.commentary_only", record.failureReason)
        val trace = record.errorTrace!!
        assertTrue(trace.contains("Caused by: java.io.IOException"))
        assertTrue(trace.contains("Parser.kt:42"))
        assertTrue(trace.contains("Suppressed: java.lang.IllegalStateException"))
        assertTrue(trace.contains("decode failure"))
        for (secret in listOf("fixture-secret", "nested-key", "nested-pass", "bearer-value")) assertFalse(trace.contains(secret))
        assertFalse(trace.contains("private fixture"))
    }

    @Test fun `context recovery exceptions retain HTTP status and sanitized provider code in telemetry`() = runBlocking {
        for (code in listOf("context_window_exceeded", config.apiKey)) {
            val error = ProviderContextLimitException(contextTokens = 32768, httpStatus = 413, providerCode = code)
            val sink = Sink()
            val client = TelemetryChatClient(object : OpenAiChatClient {
                override suspend fun complete(config: OpenAiProviderConfig, request: OpenAiChatRequest): OpenAiChatResponse = throw error
            }, sink)
            try { client.complete(config, request); fail() } catch (caught: Exception) { assertSame(error, caught) }
            val record = sink.records.values.single()
            assertEquals("context_length_exceeded", record.errorCode)
            assertEquals("context_length_exceeded", record.failureReason)
            assertEquals(413, record.httpStatus)
            assertEquals(code.takeUnless { it == config.apiKey }, record.providerCode)
            assertFalse(record.toString().contains(config.apiKey))
        }
    }

    @Test fun `exception diagnostics bound deep cyclic and large traces`() {
        val first = IOException("first")
        val second = IOException("second", first)
        first.initCause(second)
        assertTrue(safeProviderTrace(first).contains("cyclic exceptions omitted"))
        val large = IOException("x".repeat(50_000))
        large.stackTrace = Array(100) { StackTraceElement("fixture." + "a".repeat(500), "method", "File.kt", it) }
        val trace = safeProviderTrace(large)
        assertTrue(trace.length <= 16_384)
        assertTrue(trace.contains("truncated"))
    }

    @Test fun `quota auth and network advice is evidence based and messages are redacted`() {
        val quota = providerFailure(ProviderHttpException(429, "", errorCode = "insufficient_quota"))
        assertTrue(quota.advice.contains("Repeated retries will not restore quota"))
        assertEquals("request_limited", providerFailure(ProviderHttpException(429, "")).code)
        assertEquals("rate_limited", providerFailure(ProviderHttpException(429, "", errorCode = "rate_limit_exceeded")).code)
        assertTrue(providerFailure(ProviderHttpException(401, "")).advice.contains("cannot identify"))
        val text = safeProviderMessage("fixture-secret https://host.test/path?token=hidden Authorization: Bearer abc user@example.test",
            listOf("fixture-secret"))!!
        assertFalse(text.contains("fixture-secret"))
        assertFalse(text.contains("host.test"))
        assertFalse(text.contains("abc"))
        assertFalse(text.contains("user@example.test"))
    }

    private class Sink : ModelTelemetrySink {
        override val generation = 0L
        val records = linkedMapOf<String, ModelRequestRecord>()
        val tasks = linkedMapOf<String, ModelTaskRecord>()
        val compactions = mutableMapOf<String, Long>()
        override fun request(generation: Long, record: ModelRequestRecord) { records[record.id] = record }
        override fun task(generation: Long, record: ModelTaskRecord) { tasks[record.id] = record }
        override fun compaction(generation: Long, id: String, after: Long?, reason: com.example.mochi_pet.core.agent.context.CompactionReason?) {
            if (after != null) compactions[id] = after
        }
    }
}
