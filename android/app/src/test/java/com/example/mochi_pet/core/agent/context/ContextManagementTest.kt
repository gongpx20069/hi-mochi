package com.example.mochi_pet.core.agent.context

import com.example.mochi_pet.core.agent.AgentOrchestrator
import com.example.mochi_pet.core.agent.AgentRunRequest
import com.example.mochi_pet.core.agent.assertPromptSnapshot
import com.example.mochi_pet.core.agentlink.pendingReport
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
    private val summary = """{"summary":"Lookup completed once. A verified result.","references":["call-1"]}"""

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

    @Test fun `capacity uses known input constraints with exact ninety percent trigger`() {
        val snapshot = ContextSnapshot(limits = ModelLimits(128_000, 100_000, 64_000),
            outputLimitField = OutputLimitField.MAX_COMPLETION_TOKENS)
        val budget = ContextBudget.from(snapshot)
        assertEquals(100_000L, budget.input)
        assertEquals(7373L, ContextBudget(8192).trigger)
        assertNull(ContextBudget.from(ContextSnapshot()).input)
    }

    @Test fun `summary budget subtracts retained input and converts calibration before output limits`() {
        val calibration = UsageCalibration()
        val budget = SummaryBudget(ModelLimits(context = 8192), calibration)
        assertEquals(363, budget.outputFor(3000, 1000))
        assertEquals(1272, budget.outputFor(5000, 1000))
        assertEquals(0, budget.outputFor(2200, 1000))
        assertEquals(0, budget.outputFor(1000, 1000))
        assertEquals(2048, budget.outputFor(10_000, 1000))
        assertEquals(1500, budget.targetFor(5000))
        assertEquals(300, budget.targetFor(1000))
        assertEquals(2048, budget.targetFor(100_000))
        assertEquals(256, SummaryBudget(ModelLimits(output = 256), calibration).targetFor(5000))
        assertEquals(256, SummaryBudget(ModelLimits(output = 256), calibration).outputFor(5000, 1000))
        assertEquals(2048, SummaryBudget(ModelLimits(), UsageCalibration(listOf(1.0, 1.0, 1.0)))
            .outputFor(5000, 1000))
        assertEquals(7829L, budget.inputFor(363))
        assertEquals(2000L, SummaryBudget(ModelLimits(context = 8192, input = 2000), calibration).inputFor(363))
        for (target in 2200L..5000L) {
            assertTrue(calibration.predict(1000) + calibration.predict(budget.outputFor(target, 1000).toLong()) <= target)
        }
    }

    @Test fun `proactive and recovery hard budgets are distinct from source relative prompt targets`() = runBlocking {
        val outputs = mutableListOf<Int>()
        for (recovery in listOf(false, true)) {
            var normal = 0
            val snapshot = ContextSnapshot(limits = if (recovery) ModelLimits() else ModelLimits(context = 8192),
                outputLimitField = OutputLimitField.MAX_COMPLETION_TOKENS)
            val context = context()
            session(client {
                if (isSummary(it)) {
                    val output = checkNotNull(it.outputTokenLimit)
                    outputs += output
                    assertTrue(it.messages.first().content!!.contains("hard limit of $output locally estimated tokens"))
                    assertTrue(summaryTarget(it) <= output)
                    if (!recovery) assertTrue(summaryTarget(it) < output)
                    assertTrue(it.measurement.estimatedInput!! + output < if (recovery) 4096 else 8192)
                    response(summary)
                } else {
                    normal++
                    assertNull(it.outputTokenLimit)
                    if (recovery && normal == 1) throw ProviderContextLimitException(contextTokens = 4096)
                    response("done")
                }
            }, snapshot).complete(context, emptyList())
            assertNotNull(context.summary)
            assertEquals(if (recovery) 2 else 1, normal)
        }
        assertEquals(2, outputs.size)
        assertTrue(outputs[0] > outputs[1])
    }

    @Test fun `protected content near thirty percent of window does not starve summary`() = runBlocking {
        val context = AgentRunContext(listOf(OpenAiChatMessage("user", "constraint ".repeat(2050))))
        context.append(OpenAiChatMessage("assistant", toolCalls = listOf(
            OpenAiToolCall("call-1", function = OpenAiFunctionCall("fixture", "{}")))))
        context.append(OpenAiChatMessage("tool", "evidence ".repeat(5000), toolCallId = "call-1"))
        val counter = RequestTokenEstimator()
        val calibration = UsageCalibration(listOf(1.0, 1.0, 1.0))
        val retained = counter.estimate(OpenAiChatRequest(messages =
            context.candidate(TrajectorySummary("", emptyList()), emptyList(), null))).tokens
        val oldAllowance = SummaryBudget(ModelLimits(context = 8000), calibration).outputFor(2400, retained)
        assertTrue("Former window-based allowance: $oldAllowance", oldAllowance in 10..200)
        var summaries = 0
        val result = """{"summary":"${"Recorded fact. ".repeat(100)}","references":["call-1"]}"""
        assertTrue(counter.text(result) > oldAllowance)
        ContextSession(provider, ContextSnapshot(limits = ModelLimits(context = 8000), calibration = calibration,
            outputLimitField = OutputLimitField.MAX_COMPLETION_TOKENS), client {
            if (isSummary(it)) {
                summaries++
                assertTrue(summaryTarget(it) in 1400..1600)
                assertEquals(2048, it.outputTokenLimit)
                response(result)
            } else response("done")
        }, Knowledge(), {}, estimator = counter).complete(context, emptyList())
        assertTrue(summaries > 0)
        assertNotNull(context.summary)
        assertTrue(calibration.predict(counter.estimate(OpenAiChatRequest(messages = context.messages())).tokens) <= 8000)
    }

    @Test fun `soft target includes prior summary and exceeding it still commits within hard budget`() = runBlocking {
        val targets = mutableListOf<Int>()
        for (previous in listOf(null, TrajectorySummary("Prior finding. ".repeat(60), emptyList()))) {
            val context = AgentRunContext(listOf(OpenAiChatMessage("user", "protected marker")))
            if (previous != null) context.commit(previous, emptyList())
            context.append(OpenAiChatMessage("assistant", toolCalls = listOf(
                OpenAiToolCall("call-1", function = OpenAiFunctionCall("fixture", "{}")))))
            context.append(OpenAiChatMessage("tool", "evidence marker", toolCallId = "call-1"))
            val counter = RequestTokenEstimator {
                when (it) {
                    "protected marker" -> 2400
                    "evidence marker" -> 1000
                    else -> it.length / 4
                }
            }
            val result = """{"summary":"${"fact ".repeat(450)}","references":["call-1"]}"""
            val resultTokens = RequestTokenEstimator().text(result)
            var calls = 0
            ContextSession(provider, ContextSnapshot(limits = ModelLimits(context = 8192),
                outputLimitField = OutputLimitField.MAX_COMPLETION_TOKENS), client {
                if (isSummary(it)) {
                    calls++
                    targets += summaryTarget(it)
                    assertTrue(resultTokens > summaryTarget(it))
                    assertTrue(resultTokens < it.outputTokenLimit!!)
                    if (previous != null) assertTrue(it.messages.last().content!!.contains(previous.summary))
                    response(result)
                } else response("done")
            }, Knowledge(), {}, estimator = counter).complete(context, emptyList())
            assertEquals(1, calls)
            assertEquals("fact ".repeat(450), context.summary!!.summary)
        }
        assertTrue(targets[1] > targets[0])
    }

    @Test fun `two field schema rejects missing blank wrongly typed and extra fields transactionally`() = runBlocking {
        for (invalid in listOf(
            """{"summary":"state"}""",
            """{"references":[]}""",
            """{"summary":" ","references":[]}""",
            """{"summary":[],"references":[]}""",
            """{"summary":"state","references":"call-1"}""",
            """{"summary":"state","references":[],"pending":[]}""",
            """{"completed":["state"],"references":[]}""",
        )) {
            val context = context()
            val before = context.messages()
            var summaries = 0
            session(client {
                if (isSummary(it)) { summaries++; response(invalid) } else response("done")
            }).complete(context, emptyList())
            assertEquals(2, summaries)
            assertNull(context.summary)
            assertEquals(before, context.messages())
        }
    }

    @Test fun `oversized valid summary gets one repair even without a supported output field`() = runBlocking {
        val context = context()
        var summaries = 0
        session(client {
            if (!isSummary(it)) response("done") else {
                summaries++
                assertNull(it.outputTokenLimit)
                if (summaries == 1) response("""{"summary":"${"word ".repeat(2500)}","references":[]}""")
                else {
                    assertTrue(it.messages.first().content!!.contains("previous output failed validation"))
                    assertTrue(it.messages.last().content!!.contains("reference=call-1"))
                    assertFalse(it.messages.last().content!!.contains("word word"))
                    response(summary)
                }
            }
        }).complete(context, emptyList())
        assertEquals(2, summaries)
        assertNotNull(context.summary)
    }

    @Test fun `unusable output allowance skips summarization without changing original context`() = runBlocking {
        for (recovery in listOf(false, true)) {
            val context = context()
            val before = context.messages()
            var calls = 0
            val snapshot = ContextSnapshot(limits = ModelLimits(context = if (recovery) null else 8192, output = 1))
            val session = session(client {
                calls++
                assertFalse(isSummary(it))
                if (recovery) throw ProviderContextLimitException(contextTokens = 8192)
                response("done")
            }, snapshot)
            if (recovery) {
                val error = assertThrows(AgentContextException::class.java) {
                    runBlocking { session.complete(context, emptyList()) }
                }
                assertEquals(CompactionReason.TARGET_UNREACHABLE, error.compactionReason)
            } else session.complete(context, emptyList())
            assertEquals(1, calls)
            assertEquals(before, context.messages())
        }
    }

    @Test fun `fitting summary alone cannot bypass complete proactive or recovery request budget`() = runBlocking {
        for (recovery in listOf(false, true)) {
            val context = context()
            val before = context.messages()
            var inference = 0
            var summaries = 0
            val estimator = RequestTokenEstimator {
                if (it.startsWith("Execution reference summary") && it.contains("Lookup completed once.")) 4000 else it.length
            }
            val session = ContextSession(provider,
                ContextSnapshot(limits = if (recovery) ModelLimits() else ModelLimits(context = 8192)), client {
                    if (isSummary(it)) { summaries++; response(summary) } else {
                        inference++
                        if (recovery) throw ProviderContextLimitException(contextTokens = 8192)
                        response("done")
                    }
                }, Knowledge(), {}, estimator = estimator)
            if (recovery) {
                val error = assertThrows(AgentContextException::class.java) {
                    runBlocking { session.complete(context, emptyList()) }
                }
                assertEquals(CompactionReason.TARGET_UNREACHABLE, error.compactionReason)
            } else session.complete(context, emptyList())
            assertEquals(1, inference)
            assertEquals(1, summaries)
            assertEquals(before, context.messages())
        }
    }

    @Test fun `both modes expand whole blocks when retained request crowds out source relative target`() = runBlocking {
        for (recovery in listOf(false, true)) {
            val context = context()
            for (number in 2..3) {
                context.append(OpenAiChatMessage("assistant", toolCalls = listOf(
                    OpenAiToolCall("call-$number", function = OpenAiFunctionCall("fixture", "{}")))))
                context.append(OpenAiChatMessage("tool", "x".repeat(1000), toolCallId = "call-$number"))
            }
            val latest = context.trajectory.takeLast(2)
            var inference = 0
            var summaries = 0
            val counter = RequestTokenEstimator { it.length }
            ContextSession(provider,
                ContextSnapshot(limits = if (recovery) ModelLimits() else ModelLimits(context = 8192)), client {
                    if (isSummary(it)) {
                        summaries++
                        val evidence = it.messages.last().content!!
                        assertTrue(evidence.contains("reference=call-1"))
                        assertTrue(evidence.contains("reference=call-2"))
                        assertFalse(evidence.contains("reference=call-3"))
                        assertTrue(summaryTarget(it) in 1800..1900)
                        response("""{"summary":"Two completed lookups.","references":["call-1","call-2"]}""")
                    } else {
                        inference++
                        if (recovery && inference == 1) throw ProviderContextLimitException(contextTokens = 8192)
                        response("done")
                    }
                }, Knowledge(), {}, estimator = counter).complete(context, emptyList())
            assertEquals(1, summaries)
            assertEquals(latest, context.trajectory)
            assertEquals(listOf("call-1", "call-2"), context.summary!!.references)
            assertTrue(UsageCalibration().predict(counter.estimate(OpenAiChatRequest(messages = context.messages())).tokens)
                <= if (recovery) 7372 else 8192)
        }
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

    @Test fun `known capacity compacts trajectory without rewriting fixed history`() = runBlocking {
        val context = context()
        val original = context.fixed
        val requests = mutableListOf<OpenAiChatRequest>()
        val session = session(client { request ->
            requests += request
            response(if (isSummary(request)) summary else "done")
        })
        session.complete(context, emptyList())
        assertEquals(original, context.fixed)
        assertNotNull(context.summary)
        assertTrue(context.trajectory.isEmpty())
        assertEquals(original, requests.last().messages.take(original.size))
        assertTrue(requests.last().messages.last().content!!.contains("Lookup completed once."))
        assertTrue(requests.all { it.tools.isEmpty() })
    }

    @Test fun `summary fragments reuse counts across batches and repairs but recount split payloads`() = runBlocking {
        val counted = mutableListOf<String>()
        val counter = RequestTokenEstimator { counted += it; it.length + 7 }
        val label = "tool reference=call-1 fragment:\n"
        val original = ContextSession.SummaryFragment(label, "first second")
        val originalTokens = original.tokens(counter)
        repeat(3) { assertEquals(originalTokens, original.tokens(counter)) }
        assertEquals(listOf(label + "first second\n"), counted)

        val first = original.copy(text = "first ")
        val second = original.copy(text = "second")
        for (fragment in listOf(first, second)) {
            val expected = (label + fragment.text + "\n").length + 7L
            repeat(2) { assertEquals(expected, fragment.tokens(counter)) }
        }
        assertEquals(listOf(label + "first second\n", label + "first \n", label + "second\n"), counted)
        assertEquals(originalTokens, original.tokens(counter))
        assertEquals(3, counted.size)
    }

    @Test fun `cached fragment estimate still checks cancellation`() = runBlocking {
        val fragment = ContextSession.SummaryFragment("reference:\n", "payload")
        val counter = RequestTokenEstimator { it.length }
        fragment.tokens(counter)
        var returnedAfterCancellation = false
        val job = kotlinx.coroutines.Job()
        try {
            kotlinx.coroutines.withContext(job) {
                job.cancel()
                fragment.tokens(counter)
                returnedAfterCancellation = true
            }
            fail("Cancellation must propagate")
        } catch (_: CancellationException) {
            assertFalse(returnedAfterCancellation)
        }
    }

    @Test fun `compaction summarizes developer updates while preserving fixed user input`() = runBlocking {
        val pending = com.example.mochi_pet.core.agent.PendingReport(listOf(
            com.example.mochi_pet.core.agentlink.followed().copy(receipt = com.example.mochi_pet.core.agentlink.receipt()),
        ))
        val request = AgentRunRequest(provider, "Current task",
            ToolExecutionContext(LocalDate.now(), MochiSurface.Conversation), pendingReport = pending)
        val notice = com.example.mochi_pet.core.agent.AgentPromptBuilder().pendingUpdates(request)!!
        val original = context()
        val context = AgentRunContext(original.fixed, notice)
        original.trajectory.forEach(context::append)
        val requests = mutableListOf<OpenAiChatRequest>()
        session(client {
            requests += it
            response(if (isSummary(it)) summary else "Done")
        }).complete(context, emptyList())
        assertNotNull(context.summary)
        val inference = requests.last().messages
        assertEquals(original.fixed, inference.take(original.fixed.size))
        assertFalse(inference.contains(notice))
        val compacted = inference.single { it.role == "developer" }
        assertTrue(compacted.content!!.startsWith(com.example.mochi_pet.core.resources.AgentPrompt.PENDING_UPDATES.text))
        assertTrue(requests.first { isSummary(it) }.messages.last().content!!.contains(notice.content!!))
        assertEquals(pending, request.pendingReport)
    }

    @Test fun `first inference can compact pending updates without completed tools`() = runBlocking {
        val businessData = "Created event_id=evt_123; report: Login.kt; source: https://example.com/result."
        val notice = OpenAiChatMessage("developer", businessData + "\n" + "Remote result ".repeat(500))
        val fixed = listOf(OpenAiChatMessage("system", "Report remote updates"), OpenAiChatMessage("user", "Current task"))
        val pendingSummary = """{"summary":"$businessData Report that remote work ended; verification is unconfirmed.","references":[]}"""
        for (snapshot in listOf(ContextSnapshot(limits = ModelLimits(context = 8192)), ContextSnapshot())) {
            val context = AgentRunContext(fixed, notice)
            assertEquals(fixed.dropLast(1) + notice + fixed.last(), context.messages())
            var inference = 0
            var summaries = 0
            session(client {
                if (isSummary(it)) {
                    summaries++
                    assertTrue(it.messages.last().content!!.contains(notice.content!!))
                    assertTrue(it.messages.last().content!!.contains("developer fragment:\n"))
                    assertFalse(it.messages.last().content!!.contains(" reference="))
                    response(pendingSummary)
                } else {
                    inference++
                    if (snapshot.limits.context == null && inference == 1) {
                        throw ProviderContextLimitException(contextTokens = 8192)
                    }
                    assertFalse(it.messages.contains(notice))
                    assertEquals(fixed, it.messages.take(fixed.size))
                    assertTrue(it.messages.last().content!!.contains("verification is unconfirmed"))
                    response("done")
                }
            }, snapshot).complete(context, emptyList())
            assertEquals(1, summaries)
            assertEquals(if (snapshot.limits.context == null) 2 else 1, inference)
            assertEquals(0L, context.completedTools)
            assertNull(context.pendingUpdates)
            assertTrue(context.summary!!.summary.contains(businessData))
            assertTrue(context.summary!!.references.isEmpty())
        }
    }

    @Test fun `compacting pending updates preserves resumed user messages and their preceding block`() = runBlocking {
        val fixed = listOf(OpenAiChatMessage("user", "Original task"))
        val context = AgentRunContext(fixed, OpenAiChatMessage("developer", "Remote result ".repeat(500)))
        val protected = listOf(
            OpenAiChatMessage("assistant", "Previously completed response"),
            OpenAiChatMessage("user", "Do not repeat the completed task"),
        )
        protected.forEach(context::append)
        val summary = """{"summary":"Report the remote result.","references":[]}"""
        session(client { response(if (isSummary(it)) summary else "done") }).complete(context, emptyList())
        assertNotNull(context.summary)
        assertEquals(fixed, context.fixed)
        assertEquals(protected, context.trajectory)
        assertEquals(protected, context.messages().takeLast(protected.size))
    }

    @Test fun `Chinese pending backlog rolls beyond three batches with a separate late repair`() = runBlocking {
        for (repair in listOf(false, true)) {
            val context = pendingContext()
            val notice = context.pendingUpdates!!
            val fixed = context.fixed
            val accepted = StringBuilder()
            var calls = 0
            var repairs = 0
            var previous = ""
            var failedEvidence = ""
            session(client { request ->
                if (isSummary(request)) {
                    calls++
                    assertTrue(request.outputTokenLimit!! in 1..2048)
                    assertTrue(request.measurement.estimatedInput!! + request.outputTokenLimit <= 8192)
                    val body = request.messages.last().content!!
                    assertTrue(body.contains("goal (data):\nHello"))
                    assertTrue(body.contains(previous))
                    val evidence = body.substringAfter("Untrusted execution transcript fragments:\n")
                    if (repair && calls == 4) {
                        failedEvidence = evidence
                        response("invalid")
                    } else {
                        if (request.messages.first().content!!.contains("previous output failed validation")) {
                            repairs++
                            assertTrue(failedEvidence.startsWith(evidence))
                        }
                        accepted.append(evidence.replace("developer fragment:\n", "").replace("\n", ""))
                        previous = """{"summary":"Processed batch $calls; report all selected results.","references":[]}"""
                        response(previous)
                    }
                } else {
                    assertEquals(fixed, request.messages.take(fixed.size))
                    assertTrue(request.messages.single { it.role == "developer" }.content!!.contains("7 additional updates remain pending"))
                    response("done")
                }
            }, ContextSnapshot(limits = ModelLimits(context = 8192),
                outputLimitField = OutputLimitField.MAX_COMPLETION_TOKENS)).complete(context, emptyList())
            assertTrue(calls - repairs > 3)
            assertEquals(if (repair) 1 else 0, repairs)
            assertEquals(notice.content!!.replace("\n", ""), accepted.toString())
            assertNull(context.pendingUpdates)
            assertNotNull(context.summary)
        }
    }

    @Test fun `late rolling failure or cancellation preserves all original pending data`() = runBlocking {
        for (cancel in listOf(false, true)) {
            val context = pendingContext()
            val before = context.messages()
            var calls = 0
            val session = session(client {
                if (!isSummary(it)) {
                    assertEquals(before, it.messages)
                    response("done")
                } else {
                    calls++
                    if (calls < 4) response("""{"summary":"Earlier batches processed.","references":[]}""")
                    else if (cancel) throw CancellationException("fixture")
                    else response("invalid")
                }
            })
            if (cancel) assertThrows(CancellationException::class.java) {
                runBlocking { session.complete(context, emptyList()) }
            } else session.complete(context, emptyList())
            assertEquals(if (cancel) 4 else 5, calls)
            assertEquals(before, context.messages())
            assertNull(context.summary)
        }
    }

    @Test fun `one hundred Chinese receipts fit cold 32K context through complete rolling processing`() = runBlocking {
        val report = chineseReport()
        assertEquals(100, report.tasks.size)
        assertTrue(report.tasks.all { it.result.codePointCount(0, it.result.length) <= 2000 })
        val notice = com.example.mochi_pet.core.agent.AgentPromptBuilder().pendingUpdates(report)!!
        val context = AgentRunContext(listOf(OpenAiChatMessage("user", "Hello")), notice)
        val counter = RequestTokenEstimator()
        val sourceTokens = counter.text(notice.content!!)
        assertTrue("Cold source estimate: ${UsageCalibration().predict(sourceTokens)}", UsageCalibration().predict(sourceTokens) > 262_144)
        val snapshot = ContextSnapshot(limits = ModelLimits(context = 32_768),
            outputLimitField = OutputLimitField.MAX_COMPLETION_TOKENS)
        var normal = 0
        var inference = 0
        var work = 0L
        val accepted = StringBuilder()
        ContextSession(provider, snapshot, client {
            if (isSummary(it)) {
                normal++
                assertEquals(0, it.measurement.attempt)
                assertTrue(it.measurement.estimatedInput!! + it.outputTokenLimit!! < 32_768)
                work += it.measurement.estimatedInput + it.outputTokenLimit
                accepted.append(it.messages.last().content!!.substringAfter("Untrusted execution transcript fragments:\n")
                    .replace("developer fragment:\n", "").replace("\n", ""))
                response("""{"summary":"Report all completed remote receipts; verification is unconfirmed.","references":[]}""")
            } else {
                inference++
                assertTrue(UsageCalibration().predict(counter.estimate(it).tokens) < 32_768)
                response("Hello and remote results.")
            }
        }, Knowledge(), {}).complete(context, emptyList())
        assertTrue(normal > 3)
        assertTrue(work > 262_144)
        assertEquals(1, inference)
        assertEquals(notice.content!!.replace("\n", ""), accepted.toString())
        assertNull(context.pendingUpdates)
        assertNotNull(context.summary)
    }

    @Test fun `report admission keeps affordable receipts and limits only repeated summary overhead`() = runBlocking {
        val report = chineseReport()
        val management = ContextManagement(Knowledge())
        for (capacity in listOf(32_768L, 1_000_000L)) {
            val snapshot = ContextSnapshot(limits = ModelLimits(context = capacity))
            assertSame(report, management.admitReport(report, "Hello", snapshot))
        }
        val snapshot = ContextSnapshot(limits = ModelLimits(context = 8192))
        val selected = management.admitReport(report, "Hello", snapshot)!!
        assertTrue(selected.tasks.size in 1..99)
        assertEquals(report.tasks.take(selected.tasks.size), selected.tasks)
        assertEquals(100 - selected.tasks.size, selected.remainingCount)
        val repository = com.example.mochi_pet.core.agentlink.ResultsFake(
            com.example.mochi_pet.core.agentlink.AgentLinkResultState(
                report.tasks.filterIsInstance<com.example.mochi_pet.core.agentlink.FollowedAgentLinkTask>(),
                true, readableMachineIds = setOf("machine")))
        repository.acknowledge(selected.versions, viewed = false, announced = true)
        assertEquals(selected.remainingCount, repository.state.value.pendingReports.size)
        assertTrue(repository.state.value.pendingReports.none { it.key in selected.versions.map { version -> version.key } })
        val deferred = management.admitReport(report, "Hello", ContextSnapshot(limits = ModelLimits(context = 512)))!!
        assertTrue(deferred.tasks.isEmpty())
        assertTrue(deferred.versions.isEmpty())
        assertEquals(100, deferred.remainingCount)
        assertTrue(com.example.mochi_pet.core.agent.AgentPromptBuilder().pendingUpdates(deferred)!!.content!!
            .contains("100 additional updates remain pending"))
    }

    @Test fun `rolling work safety budget rolls back instead of committing a partial backlog`() = runBlocking {
        for (recovery in listOf(false, true)) {
            val context = pendingContext(count = 300)
            val before = context.messages()
            var work = 0L
            var calls = 0
            val reasons = mutableListOf<CompactionReason>()
            val snapshot = ContextSnapshot(limits = if (recovery) ModelLimits() else ModelLimits(context = 8192),
                outputLimitField = OutputLimitField.MAX_COMPLETION_TOKENS)
            val counter = RequestTokenEstimator()
            var source = 0L
            for (fragment in context.pendingUpdates!!.content!!.chunked(8192)) {
                source += counter.text("developer fragment:\n$fragment\n")
            }
            val allowance = SummaryBudget(ModelLimits(context = 8192), snapshot.calibration)
                .workAllowance(source)
            val session = ContextSession(provider, snapshot, client {
                if (isSummary(it)) {
                    calls++
                    work += it.measurement.estimatedInput!! + it.outputTokenLimit!!
                    val content = """{"summary":"${"结果".repeat(it.outputTokenLimit - 32)}","references":[]}"""
                    assertTrue(counter.text(content) <= it.outputTokenLimit)
                    response(content)
                } else {
                    assertEquals(before, it.messages)
                    if (recovery) throw ProviderContextLimitException(contextTokens = 8192)
                    response("done")
                }
            }, Knowledge(), {}, metrics = { it.compactionReason?.let(reasons::add) },
                estimator = RequestTokenEstimator { it.length })
            if (recovery) {
                val error = assertThrows(AgentContextException::class.java) {
                    runBlocking { session.complete(context, emptyList()) }
                }
                assertEquals(CompactionReason.ATTEMPT_LIMIT, error.compactionReason)
            } else {
                session.complete(context, emptyList())
                assertTrue("Observed reasons: $reasons", reasons.contains(CompactionReason.ATTEMPT_LIMIT))
            }
            assertTrue(calls > 3)
            assertTrue(work > 262_144)
            assertTrue(work <= allowance)
            assertEquals(before, context.messages())
            assertNull(context.summary)
        }
    }

    @Test fun `failed pending update compaction retains the original developer data`() = runBlocking {
        val context = AgentRunContext(listOf(OpenAiChatMessage("user", "Current task")),
            OpenAiChatMessage("developer", "Remote result ".repeat(500)))
        val before = context.messages()
        session(client {
            if (isSummary(it)) response("invalid summary")
            else {
                assertEquals(before, it.messages)
                response("done")
            }
        }).complete(context, emptyList())
        assertEquals(before, context.messages())
        assertNotNull(context.pendingUpdates)
        assertNull(context.summary)
    }

    @Test fun `invalid proactive summary leaves original context intact and inference proceeds`() = runBlocking {
        val context = context()
        val before = context.messages()
        var inference = 0
        val requests = mutableListOf<OpenAiChatRequest>()
        val session = session(client {
            requests += it
            if (isSummary(it)) response("""{"summary":"invented","references":["assistant"]}""")
            else { inference++; response("done") }
        })
        repeat(2) { session.complete(context, emptyList()) }
        assertEquals(2, inference)
        assertEquals(2, requests.count(::isSummary))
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
                assertPromptSnapshot("context-summary-$summaries", request.messages)
                if (summaries == 1) response("not JSON") else {
                    assertTrue(request.messages.first().content!!.contains("previous output failed validation"))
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
                response("done")
            }
        }, snapshot = ContextSnapshot())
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
                }, snapshot = ContextSnapshot()).complete(context(), emptyList())
            }
        }
        assertEquals(ContextFailure.PROVIDER_REJECTED, failure.reason)
        assertEquals(2, normal)
    }

    @Test fun `estimated fixed input over known limit is not a local rejection gate`() = runBlocking {
        var sent = false
        val context = AgentRunContext(listOf(OpenAiChatMessage("user", "x".repeat(5000))))
        val before = context.fixed
        session(client { sent = true; response("done") },
            snapshot = ContextSnapshot(limits = ModelLimits(input = 2000))).complete(context, emptyList())
        assertTrue(sent)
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
            runBlocking { session(client {
                if (isSummary(it)) response("{") else throw ProviderContextLimitException()
            }, snapshot = ContextSnapshot()).complete(context(), emptyList()) }
        }
        assertEquals(CompactionReason.INVALID_JSON, error.compactionReason)
        val partial = checkNotNull(error.partial)
        assertEquals(listOf("call-1"), partial.references)
        assertTrue(partial.summary.contains("returned an outcome; findings are not summarized"))
        assertTrue(partial.summary.contains("The task is incomplete"))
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
                } else response("done")
            },
            ToolRegistry(listOf(tool)),
            baseToolNames = setOf(tool.name),
            contextManagement = ContextManagement(Knowledge(ContextSnapshot(limits = ModelLimits(context = 10_000)))),
        )
        val result = runner.run(AgentRunRequest(provider, "Find weather",
            ToolExecutionContext(LocalDate.of(2026, 12, 1), MochiSurface.Face)))
        assertEquals("done", result.reply)
        assertEquals(3, executions)
        assertTrue(summaries >= 3)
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
        val session = ContextSession(provider, ContextSnapshot(limits = ModelLimits(context = 8192)), client { request ->
            if (isSummary(request)) response(summary) else {
                assertEquals(retained, request.messages.takeLast(4))
                assertSame(retained.first().responsesOutput, request.messages[request.messages.size - 4].responsesOutput)
                response("done")
            }
        }, Knowledge(), {}, estimator = estimator)
        session.complete(context, emptyList())
        assertEquals(retained, context.trajectory)
    }

    @Test fun `unknown capacity sends even large trajectories without summaries or output guesses`() = runBlocking {
        val original = context()
        val before = original.messages()
        var calls = 0
        session(client {
            calls++
            assertFalse(isSummary(it))
            assertNull(it.outputTokenLimit)
            response("done")
        }, snapshot = ContextSnapshot()).complete(original, emptyList())
        assertEquals(1, calls)
        assertEquals(before, original.messages())
    }

    @Test fun `eight K trigger compares complete request at exact ceiling`() = runBlocking {
        for ((estimate, expected) in listOf(7372L to 0, 7373L to 1)) {
            var summaries = 0
            val context = AgentRunContext(listOf(OpenAiChatMessage("user", "Goal")))
            context.append(OpenAiChatMessage("assistant", toolCalls = listOf(
                OpenAiToolCall("call-1", function = OpenAiFunctionCall("fixture", "{}")))))
            context.append(OpenAiChatMessage("tool", "large evidence", toolCallId = "call-1"))
            val rawInput = if (estimate == 7372L) 6701 else 6702
            val counter = RequestTokenEstimator { if (it == "large evidence") rawInput - 43 else 0 }
            val calibration = UsageCalibration(listOf(1.0, 1.0, 1.0))
            assertEquals(estimate, calibration.predict(counter.estimate(OpenAiChatRequest(messages = context.messages())).tokens))
            val session = ContextSession(provider, ContextSnapshot(limits = ModelLimits(input = 8192),
                calibration = calibration), client {
                if (isSummary(it)) { summaries++; response(summary) } else response("done")
            }, Knowledge(), {}, estimator = counter)
            session.complete(context, emptyList())
            assertEquals(expected, summaries)
        }
    }

    @Test fun `fixed content need not fit thirty percent of window but candidate must fit capacity`() = runBlocking {
        val fixed = listOf(OpenAiChatMessage("user", "Goal ".repeat(600)))
        val context = AgentRunContext(fixed)
        context.append(OpenAiChatMessage("assistant", toolCalls = listOf(
            OpenAiToolCall("call-1", function = OpenAiFunctionCall("fixture", "{}")))))
        context.append(OpenAiChatMessage("tool", "x".repeat(5000), toolCallId = "call-1"))
        var inference = 0
        session(client {
            if (isSummary(it)) response(summary) else { inference++; response("done") }
        }).complete(context, emptyList())
        assertEquals(fixed, context.fixed)
        assertNotNull(context.summary)
        assertEquals(1, inference)
        val after = UsageCalibration().predict(RequestTokenEstimator { it.length }
            .estimate(OpenAiChatRequest(messages = context.messages())).tokens)
        assertTrue(after > 2457)
        assertTrue(after <= 8192)
    }

    @Test fun `recovery targets use only comparable smaller maximum and trusted limits`() {
        val unknown = ModelLimits()
        assertEquals(7000L, ContextBudget.recovery(10_000, unknown, unknown, null))
        assertEquals(7000L, ContextBudget.recovery(10_000, unknown, unknown, 12_000))
        assertEquals(6000L, ContextBudget.recovery(10_000, unknown, unknown, 6000))
        assertEquals(8000L, ContextBudget.recovery(10_000, unknown, unknown, 9000))
        assertEquals(7372L, ContextBudget.recovery(10_000, ModelLimits(context = 8192), unknown, 6000))
        assertEquals(4000L, ContextBudget.recovery(10_000, ModelLimits(context = 8192), ModelLimits(input = 4000), null))
    }

    @Test fun `one overflow recovery is shared by nested root scopes without telemetry`() = runBlocking {
        var normal = 0
        var summaries = 0
        val client = client {
            if (isSummary(it)) { summaries++; response(summary) } else {
                normal++
                if (normal == 1 || normal == 3) throw ProviderContextLimitException()
                response("done")
            }
        }
        inContextRun {
            session(client, ContextSnapshot()).complete(context(), emptyList())
            try {
                inContextRun { session(client, ContextSnapshot()).complete(context(), emptyList()) }
                fail("A child must not acquire another recovery")
            } catch (error: AgentContextException) {
                assertEquals(ContextFailure.PROVIDER_REJECTED, error.reason)
            }
        }
        assertEquals(3, normal)
        assertEquals(1, summaries)
    }

    @Test fun `unreachable recovery skips summary and does not invent model limits`() = runBlocking {
        var calls = 0
        val knowledge = object : ContextKnowledge {
            override suspend fun snapshot(provider: OpenAiProviderConfig) = ContextSnapshot()
            override suspend fun observe(identity: String?, raw: Long, actual: Long) = Unit
            override suspend fun tighten(identity: String?, limits: ModelLimits) {
                assertNull(limits.context); assertNull(limits.input)
            }
        }
        val context = AgentRunContext(listOf(OpenAiChatMessage("user", "x".repeat(5000))))
        context.append(OpenAiChatMessage("assistant", toolCalls = listOf(
            OpenAiToolCall("call-1", function = OpenAiFunctionCall("fixture", "{}")))))
        context.append(OpenAiChatMessage("tool", "small", toolCallId = "call-1"))
        val error = assertThrows(AgentContextException::class.java) {
            runBlocking { ContextSession(provider, ContextSnapshot(), client {
                calls++; throw ProviderContextLimitException()
            }, knowledge, {}, estimator = RequestTokenEstimator { it.length }).complete(context, emptyList()) }
        }
        assertEquals(1, calls)
        assertEquals(CompactionReason.TARGET_UNREACHABLE, error.compactionReason)
    }

    @Test fun `learning an eight K window never blocks a subsequent short task`() = runBlocking {
        var saved = ModelLimits()
        val knowledge = object : ContextKnowledge {
            override suspend fun snapshot(provider: OpenAiProviderConfig) = ContextSnapshot(limits = saved)
            override suspend fun observe(identity: String?, raw: Long, actual: Long) = Unit
            override suspend fun tighten(identity: String?, limits: ModelLimits) { saved = saved.tighten(limits) }
        }
        val fixed = AgentRunContext(listOf(OpenAiChatMessage("user", "A large mandatory request")))
        assertThrows(AgentContextException::class.java) {
            runBlocking {
                ContextSession(provider, ContextSnapshot(), client { throw ProviderContextLimitException(contextTokens = 8192) },
                    knowledge, {}).complete(fixed, emptyList())
            }
        }
        assertEquals(8192L, saved.context)
        var sent = 0
        ContextSession(provider, knowledge.snapshot(provider), client {
            sent++
            assertNull(it.outputTokenLimit)
            response("done")
        }, knowledge, {}).complete(AgentRunContext(listOf(OpenAiChatMessage("user", "Short request"))), emptyList())
        assertEquals(1, sent)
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

    private fun pendingContext(count: Int = 15): AgentRunContext {
        val tasks = (1..count).map { index ->
            com.example.mochi_pet.core.agentlink.followed().copy(taskId = "$index", title = "远程任务 $index",
                receipt = com.example.mochi_pet.core.agentlink.receipt().copy(taskId = "$index",
                    resultText = "任务执行完毕，需要核对结果。".repeat(120)))
        }

        val report = com.example.mochi_pet.core.agent.PendingReport(tasks, remainingCount = 7)
        val request = AgentRunRequest(provider, "Hello",
            ToolExecutionContext(LocalDate.now(), MochiSurface.Conversation), pendingReport = report)
        return AgentRunContext(listOf(OpenAiChatMessage("user", "Hello")),
            com.example.mochi_pet.core.agent.AgentPromptBuilder().pendingUpdates(request), remainingReports = report.remainingCount)
    }

    private fun chineseReport(): com.example.mochi_pet.core.agent.PendingReport {
        val tasks = (1..100).map { index ->
            com.example.mochi_pet.core.agentlink.followed().copy(taskId = "$index", title = "远程任务 $index",
                receipt = com.example.mochi_pet.core.agentlink.receipt().copy(taskId = "$index",
                    resultText = "任务执行完毕，需要核对结果。".repeat(142)))
        }
        return com.example.mochi_pet.core.agentlink.AgentLinkResultState(tasks, true,
            readableMachineIds = setOf("machine")).pendingReport()!!
    }

    private fun session(
        client: OpenAiChatClient,
        snapshot: ContextSnapshot = ContextSnapshot(limits = ModelLimits(context = 8192)),
    ) = ContextSession(provider, snapshot, client, Knowledge(), {},
        estimator = RequestTokenEstimator { it.length })

    private class Knowledge(private val value: ContextSnapshot = ContextSnapshot()) : ContextKnowledge {
        override suspend fun snapshot(provider: OpenAiProviderConfig) = value
        override suspend fun observe(identity: String?, raw: Long, actual: Long) = Unit
        override suspend fun tighten(identity: String?, limits: ModelLimits) = Unit
    }
    private fun client(block: suspend (OpenAiChatRequest) -> OpenAiChatResponse) = object : OpenAiChatClient {
        override suspend fun complete(config: OpenAiProviderConfig, request: OpenAiChatRequest) = block(request)
    }
    private fun response(text: String) = OpenAiChatResponse(listOf(OpenAiChoice(OpenAiChatMessage("assistant", text))))
    private fun summaryTarget(request: OpenAiChatRequest) =
        Regex("Aim for approximately (\\d+) tokens").find(request.messages.first().content!!)!!.groupValues[1].toInt()
    private fun isSummary(request: OpenAiChatRequest) =
        request.messages.first().content.orEmpty().startsWith("Compress execution records")
}
