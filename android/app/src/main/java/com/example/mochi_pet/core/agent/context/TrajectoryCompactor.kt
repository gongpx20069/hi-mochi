package com.example.mochi_pet.core.agent.context

import com.example.mochi_pet.core.resources.AgentPromptMessage
import com.example.mochi_pet.core.resources.pendingUpdatesPolicy
import com.example.mochi_pet.core.diagnostics.ModelTelemetrySink
import com.example.mochi_pet.core.diagnostics.compactionFinished

import com.example.mochi_pet.core.agent.llm.OpenAiChatClient
import com.example.mochi_pet.core.agent.llm.OpenAiChatMessage
import com.example.mochi_pet.core.agent.llm.OpenAiChatRequest
import com.example.mochi_pet.core.agent.llm.OpenAiChatResponse
import com.example.mochi_pet.core.agent.llm.OpenAiProviderConfig
import com.example.mochi_pet.core.agent.llm.OpenAiProviderException
import com.example.mochi_pet.core.agent.llm.ProviderContextLimitException
import com.example.mochi_pet.core.agent.llm.OutputLimitField
import com.example.mochi_pet.core.agent.tool.ToolResultEnvelope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlin.math.max

@Serializable
data class TrajectorySummary(
    val summary: String,
    val references: List<String>,
) {
    fun validate(allowedReferences: Set<String>) {
        if (summary.isBlank() || summary.length > 16_000 || references.size > 100) {
            throw CompactionException(CompactionReason.INVALID_SCHEMA)
        }
        if (references.any { it !in allowedReferences }) throw CompactionException(CompactionReason.INVALID_REFERENCE)
    }
}

class AgentRunContext(
    val fixed: List<OpenAiChatMessage>,
    pendingUpdates: OpenAiChatMessage? = null,
    private val remainingReports: Int = 0,
) {
    var pendingUpdates: OpenAiChatMessage? = pendingUpdates
        private set
    private val hasPendingUpdates = pendingUpdates != null
    val trajectory = mutableListOf<OpenAiChatMessage>()
    private val appSnapshots = AppSnapshotHistory()
    var summary: TrajectorySummary? = null
        private set
    private var summaryMessage: OpenAiChatMessage? = null
    var completedTools: Long = 0
        private set

    fun append(message: OpenAiChatMessage) {
        trajectory += message
        if (message.role == "tool") completedTools++
    }

    internal fun appendTool(message: OpenAiChatMessage, name: String, result: ToolResultEnvelope) {
        append(message)
        appSnapshots.record(trajectory, name, result)
    }

    fun messages(extra: OpenAiChatMessage? = null): List<OpenAiChatMessage> {
        val input = pendingUpdates?.let { fixed.dropLast(1) + it + fixed.takeLast(1) } ?: fixed
        return buildList(input.size + trajectory.size + 2) {
            addAll(input)
            summaryMessage?.let { add(it) }
            trajectory.mapTo(this, appSnapshots::project)
            extra?.let { add(it) }
        }
    }

    fun candidate(summary: TrajectorySummary, tail: List<OpenAiChatMessage>, extra: OpenAiChatMessage?) =
        fixed + summaryMessage(summary) + tail + listOfNotNull(extra)

    fun commit(summary: TrajectorySummary, tail: List<OpenAiChatMessage>) {
        this.summary = summary
        summaryMessage = summaryMessage(summary)
        pendingUpdates = null
        trajectory.clear()
        trajectory.addAll(tail)
        appSnapshots.retain(tail)
    }

    fun failure(reason: ContextFailure, compactionReason: CompactionReason? = null): AgentContextException {
        val receipts = trajectory.filter { it.role == "tool" }.takeLast(24)
        val partial = if (summary == null && receipts.isEmpty()) null else {
            TrajectorySummary(
                summary = buildString {
                    summary?.summary?.let { append(it).append('\n') }
                    receipts.forEach {
                        append("Tool call ${it.toolCallId?.take(160)} returned an outcome; findings are not summarized.\n")
                    }
                    append("The task is incomplete. These bounded receipts are not verified findings; do not repeat completed actions.")
                },
                references = (summary?.references.orEmpty() + receipts.mapNotNull { it.toolCallId }
                    .filter { it.length <= 160 }).distinct().takeLast(100),
            )
        }
        return AgentContextException(reason, partial, compactionReason)
    }

    private fun summaryMessage(summary: TrajectorySummary) = OpenAiChatMessage(
        if (hasPendingUpdates) "developer" else "assistant",
        (if (hasPendingUpdates) pendingUpdatesPolicy(remainingReports) + "\n\n" else "") + AgentPromptMessage.SUMMARY_NOTICE.text +
            Json.encodeToString(TrajectorySummary.serializer(), summary),
    )
}

data class ContextMetrics(
    val estimatedInput: Long,
    val actualInput: Long? = null,
    val capacity: Long? = null,
    val capacitySource: String,
    val uncertain: Boolean,
    val compactions: Int,
    val metadataState: String = "unknown",
    val compactionReason: CompactionReason? = null,
)

class ContextManagement(val knowledge: ContextKnowledge, private val telemetry: ModelTelemetrySink? = null) {
    suspend fun snapshot(provider: OpenAiProviderConfig) = knowledge.snapshot(provider)

    suspend fun admitReport(
        report: com.example.mochi_pet.core.agent.PendingReport?,
        goal: String,
        snapshot: ContextSnapshot,
    ): com.example.mochi_pet.core.agent.PendingReport? = withContext(Dispatchers.Default) {
        if (report == null || report.tasks.isEmpty()) return@withContext report
        val budget = SummaryBudget(snapshot.limits, snapshot.calibration)
        val counter = RequestTokenEstimator()
        val builder = com.example.mochi_pet.core.agent.AgentPromptBuilder()
        val header = counter.text(budget.instruction(budget.outputReserve, budget.outputReserve)) +
            counter.text(SummaryBudget.header(goal)) + 32
        suspend fun fits(candidate: com.example.mochi_pet.core.agent.PendingReport): Boolean =
            budget.admits(counter.text(builder.pendingUpdates(candidate)!!.content!!), header)
        if (fits(report)) return@withContext report
        fun prefix(size: Int) = report.copy(
            tasks = report.tasks.take(size),
            remainingCount = report.remainingCount + report.tasks.size - size,
        )
        var low = 0
        var high = report.tasks.size
        while (low + 1 < high) {
            currentCoroutineContext().ensureActive()
            val middle = (low + high) / 2
            if (fits(prefix(middle))) low = middle else high = middle
        }
        prefix(low)
    }

    fun session(
        provider: OpenAiProviderConfig,
        snapshot: ContextSnapshot,
        client: OpenAiChatClient,
        compacting: (Boolean) -> Unit,
        metrics: (ContextMetrics) -> Unit = {},
    ) = ContextSession(provider, snapshot, client, knowledge, compacting, metrics, telemetry = telemetry)
}

class ContextSession(
    private val provider: OpenAiProviderConfig,
    private val snapshot: ContextSnapshot,
    private val client: OpenAiChatClient,
    private val knowledge: ContextKnowledge,
    private val compacting: (Boolean) -> Unit,
    private val metrics: (ContextMetrics) -> Unit = {},
    private val estimator: RequestTokenEstimator = RequestTokenEstimator(),
    private val telemetry: ModelTelemetrySink? = null,
) {
    private val json = Json { ignoreUnknownKeys = false }
    private var limits = snapshot.limits
    private var calibration = snapshot.calibration
    private var compactions = 0
    private var lastAttemptedTools = -1L
    private val standaloneScope = ContextRunScope()

    suspend fun complete(
        context: AgentRunContext,
        tools: List<JsonObject>,
        extra: OpenAiChatMessage? = null,
    ): OpenAiChatResponse {
        val run = currentCoroutineContext()[ContextRunScope] ?: standaloneScope
        val key = snapshot.identity ?: provider
        var trusted = run.tighten(key, if (limits.source.startsWith("provider")) limits else ModelLimits())
        if (trusted.context != null || trusted.input != null) limits = trusted.copy(output = limits.output)
        val budget = ContextBudget.from(snapshot, limits)
        var request = request(context.messages(extra), tools)
        var estimate = estimator.estimate(request)
        val predicted = calibration.predict(estimate.tokens)
        if (budget.trigger?.let { predicted >= it } == true && context.completedTools > lastAttemptedTools) {
            val failure = compact(context, tools, extra, predicted, budget.input!!)
            if (failure != null) metrics(ContextMetrics(predicted, capacity = budget.input, capacitySource = limits.source,
                uncertain = estimate.uncertain, compactions = compactions, metadataState = snapshot.metadataState,
                compactionReason = failure))
            request = request(context.messages(extra), tools)
            estimate = estimator.estimate(request)
        }
        var recovery = false
        while (true) {
            currentCoroutineContext().ensureActive()
            val input = calibration.predict(estimate.tokens)
            val capacity = ContextBudget.from(snapshot, limits).input
            metrics(ContextMetrics(input, capacity = capacity, capacitySource = limits.source,
                uncertain = estimate.uncertain, compactions = compactions, metadataState = snapshot.metadataState))
            try {
                val response = client.complete(provider, request.copy(
                    measurement = com.example.mochi_pet.core.diagnostics.RequestMeasurement(
                        purpose = com.example.mochi_pet.core.diagnostics.RequestPurpose.INFERENCE,
                        estimatedInput = input, inputBudget = capacity, capacitySource = limits.source,
                        uncertain = estimate.uncertain, attempt = if (recovery) 1 else 0,
                    ),
                ))
                currentCoroutineContext().ensureActive()
                response.choices.firstOrNull()?.message?.let { estimator.recordOutput(it, response.usage?.outputTokens) }
                val actual = response.usage?.validInput
                if (!estimate.uncertain) {
                    run.maxSuccess(key, estimate.tokens)
                    knowledge.successful(snapshot.identity, estimate.tokens)
                }
                if (!estimate.uncertain && actual != null && estimate.tokens >= 2048) {
                    calibration = calibration.observe(estimate.tokens, actual)
                    knowledge.observe(snapshot.identity, estimate.tokens, actual)
                }
                metrics(ContextMetrics(input, actual, capacity, limits.source, estimate.uncertain,
                    compactions, snapshot.metadataState))
                return response
            } catch (error: ProviderContextLimitException) {
                if (recovery || !run.claimRecovery()) throw context.failure(ContextFailure.PROVIDER_REJECTED)
                val observed = ModelLimits(error.contextTokens, error.inputTokens, source = "provider-rejection")
                    .validated()
                trusted = run.tighten(key, observed)
                if (trusted.context != null || trusted.input != null) limits = trusted.copy(output = limits.output)
                knowledge.tighten(snapshot.identity, observed)
                val maximum = run.maxSuccess(key, snapshot.maxSuccessRaw)
                val success = maximum.takeIf { it > 0 && !estimate.uncertain }?.let(calibration::predict)
                val target = ContextBudget.recovery(input, observed, trusted, success)
                val failure = compact(context, tools, extra, input, target)
                if (failure != null) {
                    throw context.failure(ContextFailure.COMPACTION_FAILED, failure)
                }
                recovery = true
                request = request(context.messages(extra), tools)
                estimate = estimator.estimate(request)
            }
        }
    }

    private fun request(messages: List<OpenAiChatMessage>, tools: List<JsonObject>, output: Int? = null) =
        OpenAiChatRequest(provider.model, messages, tools, output)

    private suspend fun compact(
        context: AgentRunContext,
        tools: List<JsonObject>,
        extra: OpenAiChatMessage?,
        before: Long,
        inputTarget: Long,
    ): CompactionReason? = withContext(Dispatchers.Default) {
        lastAttemptedTools = context.completedTools
        if (compactions >= 8) return@withContext CompactionReason.ATTEMPT_LIMIT
        val blocks = completeBlocks(context.trajectory)
        val protectedStart = blocks.indexOfFirst { block -> block.any { it.role == "user" } }
            .let { if (it < 0) blocks.size else max(0, it - 1) }
        if (protectedStart == 0 && context.pendingUpdates == null) return@withContext CompactionReason.TARGET_UNREACHABLE
        val minimumGain = max(1, (before + 19) / 20)
        val hardTarget = minOf(inputTarget, before - minimumGain)
        val protected = context.fixed + blocks.drop(protectedStart).flatten() + listOfNotNull(extra)
        if (calibration.predict(estimator.estimate(request(protected, tools)).tokens) > hardTarget) {
            return@withContext CompactionReason.TARGET_UNREACHABLE
        }
        val budget = SummaryBudget(limits, calibration)
        val envelope = TrajectorySummary("", emptyList())
        val minimumOutput = estimator.text(json.encodeToString(TrajectorySummary.serializer(), envelope.copy(summary = ".")))
        val previousTokens = context.summary?.let { estimator.text(json.encodeToString(TrajectorySummary.serializer(), it)) } ?: 0L
        var selected = if (context.pendingUpdates != null) max(0, protectedStart - 2) else max(1, protectedStart - 2)
        var old: List<OpenAiChatMessage>
        var tail: List<OpenAiChatMessage>
        var summaryTarget: Int
        var output: Int
        while (true) {
            currentCoroutineContext().ensureActive()
            old = listOfNotNull(context.pendingUpdates) + blocks.take(selected).flatten()
            tail = blocks.drop(selected).flatten()
            val kept = estimator.estimate(request(context.candidate(envelope, tail, extra), tools))
            val source = estimator.estimate(request(old, emptyList())).tokens + previousTokens
            summaryTarget = budget.targetFor(source)
            output = budget.outputFor(hardTarget, kept.tokens)
            if (selected == protectedStart || output >= maxOf(minimumOutput, summaryTarget.toLong())) break
            selected++
        }
        if (output < minimumOutput) return@withContext CompactionReason.TARGET_UNREACHABLE
        compactions++
        compacting(true)
        val compactionId = java.util.UUID.randomUUID().toString()
        val generation = telemetry?.generation
        try {
            val summary = summarize(context, old, compactionId, before, budget, minOf(summaryTarget, output), output)
            val candidate = context.candidate(summary, tail, extra)
            val after = calibration.predict(estimator.estimate(request(candidate, tools)).tokens)
            if (before - after < minimumGain) throw CompactionException(CompactionReason.INSUFFICIENT_REDUCTION)
            if (after > inputTarget) throw CompactionException(CompactionReason.TARGET_UNREACHABLE)
            currentCoroutineContext().ensureActive()
            context.commit(summary, tail)
            telemetry?.compactionFinished(compactionId, generation!!, after)
            null
        } catch (error: CompactionException) {
            telemetry?.compactionFinished(compactionId, generation!!, reason = error.reason)
            error.reason
        } catch (error: CancellationException) {
            telemetry?.compactionFinished(compactionId, generation!!, reason = CompactionReason.CANCELLED)
            throw error
        } finally {
            estimator.retain(context.messages(extra))
            compacting(false)
        }
    }

    private fun completeBlocks(messages: List<OpenAiChatMessage>): List<List<OpenAiChatMessage>> {
        val blocks = mutableListOf<MutableList<OpenAiChatMessage>>()
        for (message in messages) {
            if (message.role != "tool") blocks += mutableListOf<OpenAiChatMessage>()
            require(blocks.isNotEmpty()) { "Tool result without assistant call" }
            blocks.last() += message
        }
        for (block in blocks) {
            val calls = block.first().toolCalls.orEmpty().map { it.id }
            val results = block.drop(1).map { it.toolCallId }
            require(calls == results) { "Incomplete Tool block cannot be compacted" }
        }
        return blocks
    }

    private suspend fun summarize(
        context: AgentRunContext,
        selected: List<OpenAiChatMessage>,
        compactionId: String,
        before: Long,
        budget: SummaryBudget,
        summaryTarget: Int,
        outputReserve: Int,
    ): TrajectorySummary {
        val pieces = selected.flatMap { message ->
            val reference = message.toolCallId?.let { " reference=$it" }.orEmpty()
            val label = "${message.role}$reference fragment:\n"
            val text = buildString {
                append(message.content.orEmpty())
                message.toolCalls.orEmpty().forEach {
                    append("\ncall=").append(it.id).append(" tool=").append(it.function.name)
                        .append(" arguments=").append(it.function.arguments)
                }
            }
            buildList {
                var start = 0
                while (start < text.length) {
                    currentCoroutineContext().ensureActive()
                    var end = minOf(start + 8192, text.length)
                    if (end < text.length && Character.isHighSurrogate(text[end - 1])) end--
                    add(SummaryFragment(label, text.substring(start, end)))
                    start = end
                }
            }
        }.toMutableList()
        val allowedReferences = selected.mapNotNull { it.toolCallId }.toSet() +
            context.summary?.references.orEmpty()
        val goal = context.fixed.lastOrNull { it.role == "user" || it.role == "developer" }?.content.orEmpty()
        var offset = 0
        var summary = context.summary
        var repairing = false
        var repaired = false
        val counter = RequestTokenEstimator()
        var sourceTokens = 0L
        for (piece in pieces) sourceTokens += piece.tokens(counter)
        var remainingWork = budget.workAllowance(sourceTokens)
        val summaryOutput = if (snapshot.outputLimitField == OutputLimitField.NONE) null else outputReserve
        val summaryInputBudget = budget.inputFor(outputReserve)
        if (summaryInputBudget <= 0) throw CompactionException(CompactionReason.TARGET_UNREACHABLE)
        while (offset < pieces.size) {
            currentCoroutineContext().ensureActive()
            val header = SummaryBudget.header(goal,
                summary?.let { json.encodeToString(TrajectorySummary.serializer(), it) }.orEmpty())
            val instruction = budget.instruction(summaryTarget, outputReserve) + if (repairing) {
                AgentPromptMessage.SUMMARY_REPAIR.text
            } else ""
            val system = OpenAiChatMessage("system", instruction)
            val body = StringBuilder(header)
            var added = 0
            var tokens = counter.text(instruction) + counter.text(header) + 32
            while (offset + added < pieces.size) {
                val piece = pieces[offset + added]
                val text = piece.label + piece.text + "\n"
                val next = tokens + piece.tokens(counter)
                if (calibration.predict(next) >= summaryInputBudget) {
                    if (added == 0 && piece.text.length > 512) {
                        var midpoint = piece.text.length / 2
                        if (Character.isHighSurrogate(piece.text[midpoint - 1])) midpoint--
                        pieces[offset] = piece.copy(text = piece.text.substring(0, midpoint))
                        pieces.add(offset + 1, piece.copy(text = piece.text.substring(midpoint)))
                        continue
                    }
                    break
                }
                body.append(text)
                tokens = next
                added++
            }
            if (added == 0) throw CompactionException(CompactionReason.TARGET_UNREACHABLE)
            if (!repairing) {
                val work = calibration.predict(tokens) + outputReserve
                if (work > remainingWork) throw CompactionException(CompactionReason.ATTEMPT_LIMIT)
                remainingWork -= work
            }
            try {
                val response = client.complete(provider, request(
                    listOf(system, OpenAiChatMessage("user", body.toString())), emptyList(),
                    summaryOutput,
                ).copy(measurement = com.example.mochi_pet.core.diagnostics.RequestMeasurement(
                    purpose = com.example.mochi_pet.core.diagnostics.RequestPurpose.COMPACTION,
                    estimatedInput = calibration.predict(tokens), inputBudget = summaryInputBudget,
                    capacitySource = limits.source, compactionId = compactionId, before = before,
                    attempt = if (repairing) 1 else 0,
                )))
                val message = response.choices.singleOrNull()?.message
                    ?: throw CompactionException(CompactionReason.INVALID_SCHEMA)
                if (!message.toolCalls.isNullOrEmpty()) throw CompactionException(CompactionReason.INVALID_SCHEMA)
                val content = message.content
                    ?: throw CompactionException(CompactionReason.INVALID_SCHEMA)
                if (content.length > 16_000) throw CompactionException(CompactionReason.INVALID_SCHEMA)
                val trimmed = content.trim()
                val jsonText = if ((trimmed.startsWith("```json\n") || trimmed.startsWith("```\n")) &&
                    trimmed.endsWith("\n```")
                ) trimmed.substringAfter('\n').dropLast(4) else trimmed
                val element = try { json.parseToJsonElement(jsonText) } catch (_: SerializationException) {
                    throw CompactionException(CompactionReason.INVALID_JSON)
                }
                val candidate = try { json.decodeFromJsonElement(TrajectorySummary.serializer(), element) }
                    catch (_: SerializationException) { throw CompactionException(CompactionReason.INVALID_SCHEMA) }
                candidate.validate(allowedReferences)
                if (counter.text(json.encodeToString(TrajectorySummary.serializer(), candidate)) > outputReserve) {
                    throw CompactionException(CompactionReason.INVALID_SCHEMA)
                }
                summary = candidate
                repairing = false
            } catch (error: OpenAiProviderException) {
                throw CompactionException(CompactionReason.SUMMARY_REQUEST_FAILED)
            } catch (error: CompactionException) {
                if (repaired || error.reason !in setOf(CompactionReason.INVALID_JSON,
                        CompactionReason.INVALID_SCHEMA, CompactionReason.INVALID_REFERENCE)) throw error
                repaired = true
                repairing = true
                continue
            }
            offset += added
        }
        return summary ?: throw CompactionException(CompactionReason.INVALID_SCHEMA)
    }

    internal data class SummaryFragment(val label: String, val text: String) {
        private var estimatedTokens: Long? = null

        suspend fun tokens(counter: RequestTokenEstimator): Long {
            currentCoroutineContext().ensureActive()
            return estimatedTokens ?: counter.text(label + text + "\n").also { estimatedTokens = it }
        }
    }
}
