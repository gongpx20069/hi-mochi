package com.example.mochi_pet.core.agent.context

import com.example.mochi_pet.core.agent.AgentOrchestrator
import com.example.mochi_pet.core.agent.AgentRunRequest
import com.example.mochi_pet.core.agent.llm.*
import com.example.mochi_pet.core.agent.tool.*
import com.example.mochi_pet.core.model.MochiSurface
import com.example.mochi_pet.core.navigation.NavigationPolicy
import java.time.LocalDate
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.*
import org.junit.Assert.*
import org.junit.Test

class ContextManagementTest {
    private val provider = OpenAiProviderConfig(
        endpoint = "https://fixture.invalid/v1", apiKey = "synthetic", model = "fixture",
    )
    private val summary = """{"completed":["Lookup completed once."],"findings":["A verified result."],"references":["call-1"]}"""

    @Test fun `calibration is bounded conservative and ignores tiny requests`() {
        var calibration = UsageCalibration().observe(100, 1000)
        assertTrue(calibration.ratios.isEmpty())
        repeat(3) { calibration = calibration.observe(10_000, 15_000) }
        assertEquals(16_500L, calibration.predict(10_000))
        repeat(20) { calibration = calibration.observe(10_000, 16_000) }
        assertEquals(8, calibration.ratios.size)
        assertEquals(17_600L, calibration.predict(10_000))
        assertEquals(22_000L, UsageCalibration().predict(10_000))
    }

    @Test fun `context and input limits remain distinct from output allowance`() {
        val snapshot = ContextSnapshot(limits = ModelLimits(128_000, 100_000, 64_000),
            outputParameterSupported = true)
        val budget = ContextBudget.from(snapshot)
        assertEquals(8192, budget.output)
        assertEquals(97_000L, budget.input)
        assertNull(ContextBudget.from(ContextSnapshot()).input)
    }

    @Test fun `estimator caches unchanged blocks and counts schemas with bounded chunks`() = runBlocking {
        var calls = 0
        val chunks = mutableListOf<Int>()
        val estimator = RequestTokenEstimator { calls++; chunks += it.length; it.length }
        val first = OpenAiChatMessage("user", "中文🙂".repeat(12_000))
        val schema = buildJsonObject { put("description", "Tool schema") }
        val request = OpenAiChatRequest(messages = listOf(first), tools = listOf(schema))
        val count = estimator.estimate(request)
        val initialCalls = calls
        assertEquals(count, estimator.estimate(request))
        assertEquals(initialCalls, calls)
        assertTrue(chunks.all { it <= 16_384 })
        assertTrue(estimator.estimate(request.copy(messages = request.messages + OpenAiChatMessage("assistant", "new"))).tokens > count.tokens)
        assertTrue(calls > initialCalls)
    }

    @Test fun `unknown capacity compacts trajectory without rewriting fixed history`() = runBlocking {
        val context = context()
        val original = context.fixed
        val requests = mutableListOf<OpenAiChatRequest>()
        val session = session(client { request ->
            requests += request
            response(if (isSummary(request)) summary else """{"reply":"done"}""")
        })
        session.complete(context, emptyList())
        assertEquals(original, context.fixed)
        assertNotNull(context.summary)
        assertTrue(context.trajectory.isEmpty())
        assertEquals(original, requests.last().messages.take(original.size))
        assertTrue(requests.last().messages.last().content!!.contains("Lookup completed once."))
        assertTrue(requests.all { it.tools.isEmpty() })
    }

    @Test fun `invalid summary leaves the original context intact`() = runBlocking {
        val context = context()
        val before = context.messages()
        val failure = assertThrows(AgentContextException::class.java) {
            runBlocking { session(client { response("""{"findings":["invented"],"references":["not-a-real-call"]}""") })
                .complete(context, emptyList()) }
        }
        assertEquals(ContextFailure.COMPACTION_FAILED, failure.reason)
        assertEquals(before, context.messages())
        assertNull(context.summary)
    }

    @Test fun `fenced JSON still passes strict summary validation without another model call`() = runBlocking {
        var summaries = 0
        val context = context()
        session(client { request ->
            if (isSummary(request)) { summaries++; response("```json\n$summary\n```") } else response("done")
        }).complete(context, emptyList())
        assertEquals(1, summaries)
        assertNotNull(context.summary)
    }

    @Test fun `malformed summary gets one bounded repair using original evidence`() = runBlocking {
        var summaries = 0
        val context = context()
        session(client { request ->
            if (!isSummary(request)) response("done") else {
                summaries++
                if (summaries == 1) response("not JSON") else {
                    assertTrue(request.messages.first().content!!.contains("previous output failed schema validation"))
                    assertTrue(request.messages.last().content!!.contains("reference=call-1"))
                    response(summary)
                }
            }
        }).complete(context, emptyList())
        assertEquals(2, summaries)
        assertNotNull(context.summary)
    }

    @Test fun `overflow retries inference once after compaction and retains pending image`() = runBlocking {
        val context = context()
        val image = OpenAiChatMessage("user", contentParts = listOf(
            OpenAiChatContentPart("image_url", imageUrl = OpenAiImageUrl("data:image/png;base64,synthetic")),
        ))
        var normal = 0
        var summaries = 0
        val session = session(client { request ->
            if (isSummary(request)) {
                summaries++
                assertFalse(request.messages.any { it.contentParts != null })
                response(summary)
            } else {
                normal++
                assertSame(image, request.messages.last())
                if (normal == 1) throw ProviderContextLimitException()
                response("""{"reply":"done"}""")
            }
        }, softBudget = Long.MAX_VALUE)
        session.complete(context, emptyList(), image)
        assertEquals(2, normal)
        assertEquals(1, summaries)
    }

    @Test fun `repeated provider overflow stops rather than looping`() = runBlocking {
        var normal = 0
        val failure = assertThrows(AgentContextException::class.java) {
            runBlocking {
                session(client { request ->
                    if (isSummary(request)) response(summary)
                    else { normal++; throw ProviderContextLimitException() }
                }, softBudget = Long.MAX_VALUE).complete(context(), emptyList())
            }
        }
        assertEquals(ContextFailure.PROVIDER_REJECTED, failure.reason)
        assertEquals(2, normal)
    }

    @Test fun `fixed input over known limit is not truncated or sent`() = runBlocking {
        var sent = false
        val context = AgentRunContext(listOf(OpenAiChatMessage("user", "x".repeat(5000))))
        val before = context.fixed
        val failure = assertThrows(AgentContextException::class.java) {
            runBlocking { session(client { sent = true; response("unused") },
                snapshot = ContextSnapshot(limits = ModelLimits(input = 2000)))
                .complete(context, emptyList()) }
        }

        assertEquals(ContextFailure.FIXED_INPUT_TOO_LARGE, failure.reason)
        assertFalse(sent)
        assertEquals(before, context.fixed)
    }

    @Test fun `catalog estimate alone cannot reject mandatory input`() = runBlocking {
        var sent = 0
        val context = AgentRunContext(listOf(OpenAiChatMessage("user", "x".repeat(5000))))
        session(client { sent++; response("done") },
            snapshot = ContextSnapshot(limits = ModelLimits(input = 2000, source = "catalog-snapshot")))
            .complete(context, emptyList())
        assertEquals(1, sent)
    }

    @Test fun `summary failure returns execution receipts without fabricating findings`() = runBlocking {
        val error = assertThrows(AgentContextException::class.java) {
            runBlocking { session(client { response("invalid") }).complete(context(), emptyList()) }
        }
        val partial = checkNotNull(error.partial)
        assertEquals(listOf("call-1"), partial.references)
        assertTrue(partial.findings.isEmpty())
        assertTrue(partial.completed.single().contains("returned an outcome"))
    }

    @Test fun `opaque reasoning counts an allowance rather than ciphertext length`() = runBlocking {
        val estimator = RequestTokenEstimator { it.length }
        fun message(ciphertext: String) = OpenAiChatMessage("assistant", responsesOutput = JsonArray(listOf(
            buildJsonObject { put("type", "reasoning"); put("encrypted_content", ciphertext) },
        )))
        val short = message("a")
        val long = message("a".repeat(100_000))
        assertEquals(estimator.estimate(OpenAiChatRequest(messages = listOf(short))),
            estimator.estimate(OpenAiChatRequest(messages = listOf(long))))
        assertTrue(estimator.estimate(OpenAiChatRequest(messages = listOf(long))).uncertain)
        val recorded = RequestTokenEstimator { it.length }
        recorded.recordOutput(short, 20_000)
        val before = recorded.estimate(OpenAiChatRequest(messages = listOf(short)))
        recorded.retain(listOf(short))
        assertEquals(before, recorded.estimate(OpenAiChatRequest(messages = listOf(short))))
        assertTrue(before.tokens >= 20_000)
    }

    @Test fun `cancellation during summarization does not commit a candidate`() = runBlocking {
        val context = context()
        val before = context.messages()
        assertThrows(CancellationException::class.java) {
            runBlocking { session(client { throw CancellationException("fixture") }).complete(context, emptyList()) }
        }
        assertEquals(before, context.messages())
    }

    @Test fun `repeated orchestrator compaction never replays executed tools`() = runBlocking {
        var executions = 0
        var normal = 0
        var summaries = 0
        val tool = object : AgentTool {
            override val name = "get_current_weather"
            override val schema = functionToolSchema(name, "Read weather", buildJsonObject {}, emptyList())
            override suspend fun execute(arguments: JsonObject, context: ToolExecutionContext): ToolResultEnvelope {
                executions++
                return ToolResultEnvelope.success(buildJsonObject { put("text", "x".repeat(90_000)) })
            }
        }
        val runner = AgentOrchestrator(
            client { request ->
                if (isSummary(request)) {
                    summaries++
                    response(summary)
                } else if (++normal <= 3) {
                    OpenAiChatResponse(listOf(OpenAiChoice(OpenAiChatMessage(
                        "assistant", toolCalls = listOf(OpenAiToolCall("call-$normal",
                            function = OpenAiFunctionCall(tool.name, "{}"))),
                    ))))
                } else response("""{"reply":"done","emotion":"neutral"}""")
            },
            ToolRegistry(listOf(tool)), NavigationPolicy(), {},
            contextManagement = ContextManagement(Knowledge()),
        )
        val result = runner.run(AgentRunRequest(provider, "Find weather", "neutral",
            ToolExecutionContext(LocalDate.of(2026, 12, 1), MochiSurface.Face)))
        assertEquals("done", result.reply)
        assertEquals(3, executions)
        assertTrue(summaries in 3..9)
        assertEquals(4, normal)
    }

    @Test fun `compaction preserves complete recent Responses continuation blocks`() = runBlocking {
        val context = context()
        val estimator = RequestTokenEstimator { it.length }
        val retained = (2..3).flatMap { number ->
            val id = "call-$number"
            val output = JsonArray(listOf(
                buildJsonObject { put("type", "reasoning"); put("encrypted_content", "opaque-$number") },
                buildJsonObject { put("type", "function_call"); put("call_id", id)
                    put("name", "fixture"); put("arguments", "{}") },
            ))
            val assistant = OpenAiChatMessage("assistant", responsesOutput = output,
                toolCalls = listOf(OpenAiToolCall(id, function = OpenAiFunctionCall("fixture", "{}"))))
            estimator.recordOutput(assistant, 20)
            listOf(assistant, OpenAiChatMessage("tool", "short result", toolCallId = id))
        }
        retained.forEach(context::append)
        val session = ContextSession(provider, ContextSnapshot(), client { request ->
            if (isSummary(request)) response(summary) else {
                assertEquals(retained, request.messages.takeLast(4))
                assertSame(retained.first().responsesOutput, request.messages[request.messages.size - 4].responsesOutput)
                response("done")
            }
        }, Knowledge(), {}, estimator = estimator)
        session.complete(context, emptyList())
        assertEquals(retained, context.trajectory)
    }

    private fun context(): AgentRunContext {
        val context = AgentRunContext(listOf(
            OpenAiChatMessage("system", "Original rules"),
            OpenAiChatMessage("user", "Historical question"),
            OpenAiChatMessage("assistant", "Historical answer"),
            OpenAiChatMessage("user", "Current task"),
        ))
        context.append(OpenAiChatMessage("assistant", toolCalls = listOf(
            OpenAiToolCall("call-1", function = OpenAiFunctionCall("fixture", "{}")),
        )))
        context.append(OpenAiChatMessage("tool", "x".repeat(5000), toolCallId = "call-1"))
        return context
    }

    private fun session(
        client: OpenAiChatClient,
        softBudget: Long = 8192,
        snapshot: ContextSnapshot = ContextSnapshot(),
    ) = ContextSession(provider, snapshot, client, Knowledge(), {},
        estimator = RequestTokenEstimator { it.length }, unknownTrajectoryBudget = softBudget)

    private class Knowledge : ContextKnowledge {
        override suspend fun snapshot(provider: OpenAiProviderConfig) = ContextSnapshot()
        override suspend fun observe(identity: String?, raw: Long, actual: Long) = Unit
        override suspend fun tighten(identity: String?, limits: ModelLimits) = Unit
    }
    private fun client(block: suspend (OpenAiChatRequest) -> OpenAiChatResponse) = object : OpenAiChatClient {
        override suspend fun complete(config: OpenAiProviderConfig, request: OpenAiChatRequest) = block(request)
    }
    private fun response(text: String) = OpenAiChatResponse(listOf(OpenAiChoice(OpenAiChatMessage("assistant", text))))
    private fun isSummary(request: OpenAiChatRequest) =
        request.messages.first().content.orEmpty().startsWith("Compress execution records")
}
