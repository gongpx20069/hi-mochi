package com.example.mochi_pet.core.agent.context

import android.os.Bundle
import android.os.Debug
import android.os.SystemClock
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.example.mochi_pet.MochiApplication
import com.example.mochi_pet.core.agent.llm.*
import java.util.concurrent.atomic.AtomicLong
import kotlinx.coroutines.*
import kotlinx.serialization.json.*
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class ContextManagementDeviceTest {
    @Test fun packagedEncodingCompactsWithoutExecutingTools() = runBlocking {
        val context = syntheticContext()
        val fixed = context.fixed
        var summaries = 0
        val client = object : OpenAiChatClient {
            override suspend fun complete(config: OpenAiProviderConfig, request: OpenAiChatRequest): OpenAiChatResponse {
                assertTrue(request.tools.isEmpty())
                val summary = request.messages.first().content.orEmpty().startsWith("Compress execution records")
                if (summary) {
                    summaries++
                    val input = checkNotNull(request.measurement.estimatedInput)
                    val output = checkNotNull(request.outputTokenLimit)
                    assertTrue(input < checkNotNull(request.measurement.inputBudget))
                    assertTrue(input + output < 8192)
                } else assertNull(request.outputTokenLimit)
                return OpenAiChatResponse(listOf(OpenAiChoice(OpenAiChatMessage("assistant",
                    if (summary) """{"summary":"Synthetic lookup returned value=42.","references":["receipt-1"]}"""
                    else "Completed synthetic task."))))
            }
        }
        val provider = OpenAiProviderConfig(endpoint = "https://fixture.invalid/v1", apiKey = "fixture", model = "fixture")
        val session = ContextSession(provider, ContextSnapshot(limits = ModelLimits(context = 8192),
            outputLimitField = OutputLimitField.MAX_COMPLETION_TOKENS), client, DeviceKnowledge, {})
        val coldStart = System.nanoTime()
        session.complete(context, emptyList())
        val coldMillis = (System.nanoTime() - coldStart) / 1e6
        assertEquals(fixed, context.fixed)
        assertNotNull(context.summary)
        assertTrue(summaries > 0)
        assertTrue(context.trajectory.isEmpty())
        val compacted = RequestTokenEstimator().estimate(OpenAiChatRequest(messages = context.messages()))
        assertTrue(UsageCalibration().predict(compacted.tokens) <= 8192)
        assertEquals(listOf("receipt-1"), context.summary!!.references)
        val initialSummaries = summaries
        val runtime = Runtime.getRuntime()
        val threads = Thread.getAllStackTraces().size
        val heap = runtime.totalMemory() - runtime.freeMemory()
        val timings = List(20) {
            val start = System.nanoTime()
            session.complete(context, emptyList())
            (System.nanoTime() - start) / 1e6
        }.sorted()
        assertEquals(initialSummaries, summaries)
        InstrumentationRegistry.getInstrumentation().sendStatus(0, Bundle().apply {
            putString("contextPolicyMeasurement",
                "transport=synthetic-no-network capacity=8192 warmRequests=20 summaryCalls=$summaries " +
                    "coldCompactionMs=$coldMillis warmMedianMs=${timings[10]} warmP95Ms=${timings[18]} " +
                    "requestsPerSecond=${20_000.0 / timings.sum()} processThreadsBefore=$threads " +
                    "processThreadsAfter=${Thread.getAllStackTraces().size} processHeapBefore=$heap " +
                    "processHeapAfter=${runtime.totalMemory() - runtime.freeMemory()}")
        })
    }
}

@RunWith(AndroidJUnit4::class)
class ContextManagementAcceptanceTest {
    @Test fun benchmarkPackagedTokenizer() = runBlocking(Dispatchers.Default) {
        assumeTrue(arguments().getString("mochiContextBenchmark") == "true")
        val runtime = Runtime.getRuntime()
        fun heap() = runtime.totalMemory() - runtime.freeMemory()
        runtime.gc()
        delay(100)
        val before = heap()
        val peak = AtomicLong(before)
        val sampler = launch(Dispatchers.IO) {
            while (isActive) {
                peak.updateAndGet { maxOf(it, heap()) }
                delay(5)
            }
        }
        try {
            val first = SystemClock.elapsedRealtimeNanos()
            RequestTokenEstimator().estimate(OpenAiChatRequest(messages = listOf(OpenAiChatMessage("user", "First use."))))
            val firstMs = (SystemClock.elapsedRealtimeNanos() - first) / 1_000_000.0
            runtime.gc()
            delay(100)
            val initialized = heap()
            for ((language, seed) in listOf(
                "English" to "Mochi reads a synthetic execution receipt and preserves the verified result. ",
                "Chinese" to "这是用于测量上下文估算的合成文本，不包含用户数据。",
                "Mixed" to "Mochi 合成工具结果 value=42; reference=receipt-1. ",
            )) {
                val text = seed.repeat(100_000 / seed.length + 1).take(100_000)
                val durations = mutableListOf<Long>()
                var tokens = 0L
                repeat(15) {
                    val start = SystemClock.elapsedRealtimeNanos()
                    tokens = RequestTokenEstimator().estimate(OpenAiChatRequest(
                        messages = listOf(OpenAiChatMessage("user", text)))).tokens
                    durations += SystemClock.elapsedRealtimeNanos() - start
                }
                val sorted = durations.sorted()
                emit(buildJsonObject {
                    put("kind", "tokenizer"); put("language", language); put("characters", text.length)
                    put("iterations", durations.size); put("estimated_tokens", tokens)
                    put("median_ms", sorted[7] / 1_000_000.0); put("p95_ms", sorted[14] / 1_000_000.0)
                    put("estimated_tokens_per_second", tokens * 15 * 1_000_000_000.0 / durations.sum())
                    put("estimation_requests_per_second", 15 * 1_000_000_000.0 / durations.sum())
                })
            }
            runtime.gc()
            delay(100)
            emit(buildJsonObject {
                put("kind", "process"); put("first_use_ms", firstMs)
                put("heap_before_bytes", before); put("heap_initialized_bytes", initialized)
                put("heap_after_repeated_runs_bytes", heap()); put("sampled_peak_heap_bytes", peak.get())
                put("process_pss_kib", Debug.getPss())
                val threads = Thread.getAllStackTraces().keys
                put("process_threads", threads.size)
                put("dispatcher_workers", threads.count { it.name.startsWith("DefaultDispatcher-worker-") })
                put("available_processors", runtime.availableProcessors())
            })
        } finally {
            sampler.cancelAndJoin()
        }
    }

    @Test fun chatCompaction() = verifyProvider(ApiProtocol.CHAT_COMPLETIONS)
    @Test fun responsesCompaction() = verifyProvider(ApiProtocol.RESPONSES)

    private fun verifyProvider(protocol: ApiProtocol) = runBlocking(Dispatchers.Default) {
        assumeTrue(arguments().getString("mochiContextProviderAcceptance") == "true")
        val app = InstrumentationRegistry.getInstrumentation().targetContext.applicationContext as MochiApplication
        val repository = app.providerSettingsRepository
        val profiles = repository.loadProfiles()
        val profile = profiles.profiles.sortedByDescending { it.id == profiles.activeId }.firstOrNull {
            it.settings.apiProtocol == protocol && it.settings.isReady
        }
        check(profile != null) { "No configured $protocol connection for authorized acceptance" }
        val provider = repository.loadProfileRuntimeConfig(profile.id).forForegroundRequest()
        var calls = 0
        val requestLimit = arguments().getString("mochiContextRequestLimit")?.toIntOrNull() ?: 4
        check(requestLimit in 1..4)
        val transport = OkHttpOpenAiChatClient()
        val client = object : OpenAiChatClient {
            override suspend fun complete(config: OpenAiProviderConfig, request: OpenAiChatRequest): OpenAiChatResponse {
                check(++calls <= requestLimit) { "Synthetic acceptance request limit reached" }
                check(request.tools.isEmpty())
                try {
                    return transport.complete(config, request).also { response ->
                        if (request.messages.first().content.orEmpty().startsWith("Compress execution records")) {
                            val text = response.choices.singleOrNull()?.message?.content.orEmpty().trim()
                            emit(buildJsonObject {
                                put("kind", "summary-format"); put("protocol", protocol.name)
                                put("characters", text.length); put("fenced", text.startsWith("```"))
                                val parsed = try { Json.parseToJsonElement(text) }
                                    catch (_: kotlinx.serialization.SerializationException) { null }
                                put("json_object", parsed is JsonObject)
                                if (parsed is JsonObject) {
                                    val fields = setOf("summary", "references")
                                    put("unexpected_field_count", (parsed.keys - fields).size)
                                    put("summary_string", (parsed["summary"] as? JsonPrimitive)?.isString == true)
                                    put("references_array", parsed["references"] is JsonArray)
                                }
                            })
                        }
                    }
                } catch (error: OpenAiProviderException) {
                    throw AssertionError("Synthetic $protocol acceptance failed: ${error.javaClass.simpleName}")
                }
            }
        }
        val context = syntheticContext()
        val start = SystemClock.elapsedRealtime()
        withTimeout(120_000) {
            val response = ContextSession(provider, ContextSnapshot(limits = ModelLimits(context = 8192),
                outputLimitField = provider.outputLimitField()),
                client, DeviceKnowledge, {}).complete(context, emptyList())
            check(!response.choices.single().message.content.isNullOrBlank())
            check(response.choices.single().message.toolCalls.isNullOrEmpty())
            check(context.summary != null)
            emit(buildJsonObject {
                put("kind", "provider"); put("protocol", protocol.name); put("requests", calls)
                put("duration_ms", SystemClock.elapsedRealtime() - start)
                response.usage?.validInput?.let { put("reported_input_tokens", it) }
                put("compacted", true)
            })
        }
    }

    private fun arguments() = InstrumentationRegistry.getArguments()
    private fun emit(data: JsonObject) = InstrumentationRegistry.getInstrumentation().sendStatus(0,
        Bundle().apply { putString("mochiContextMeasurement", data.toString()) })
}

private fun syntheticContext() = AgentRunContext(listOf(
    OpenAiChatMessage("system", "Use only the synthetic receipts. Reply with a short confirmation, never execute actions."),
    OpenAiChatMessage("user", "Confirm the synthetic lookup result value=42."),
)).apply {
    append(OpenAiChatMessage("assistant", toolCalls = listOf(
        OpenAiToolCall("receipt-1", function = OpenAiFunctionCall("synthetic_lookup", "{}")),
    )))
    append(OpenAiChatMessage("tool", "Synthetic receipt value=42. ".repeat(1000), toolCallId = "receipt-1"))
}

private object DeviceKnowledge : ContextKnowledge {
    override suspend fun snapshot(provider: OpenAiProviderConfig) = ContextSnapshot()
    override suspend fun observe(identity: String?, raw: Long, actual: Long) = Unit
    override suspend fun tighten(identity: String?, limits: ModelLimits) = Unit
}
