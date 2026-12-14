package com.example.mochi_pet.core.agent.context

import com.example.mochi_pet.core.agent.llm.OpenAiProviderConfig
import com.example.mochi_pet.core.agent.llm.OutputLimitField
import kotlinx.serialization.Serializable
import kotlin.math.ceil
import kotlin.math.max
import kotlin.math.min

@Serializable
data class ModelLimits(
    val context: Long? = null,
    val input: Long? = null,
    val output: Int? = null,
    val source: String = "unknown",
) {
    fun validated(): ModelLimits {
        require(context == null || context in 1..16_777_216)
        require(input == null || input in 1..16_777_216)
        require(output == null || output in 1..16_777_216)
        return this
    }

    fun tighten(other: ModelLimits) = copy(
        context = smaller(context, other.context),
        input = smaller(input, other.input),
        output = smaller(output?.toLong(), other.output?.toLong())?.toInt(),
        source = if (other.context != null || other.input != null) other.source else source,
    )

    private fun smaller(a: Long?, b: Long?) = if (a == null) b else if (b == null) a else min(a, b)
}

@Serializable
data class UsageCalibration(val ratios: List<Double> = emptyList()) {
    val multiplier: Double get() = max(if (ratios.size < 3) 2.0 else 1.0, ratios.maxOrNull() ?: 1.0)
    fun predict(raw: Long): Long = ceil(raw * multiplier * 1.10).toLong()
    fun observe(raw: Long, actual: Long): UsageCalibration {
        if (raw < 2048 || actual !in 1..16_777_216) return this
        val ratio = actual.toDouble() / raw
        return copy(ratios = (ratios + ratio).takeLast(8))
    }
}

data class ContextSnapshot(
    val identity: String? = null,
    val limits: ModelLimits = ModelLimits(),
    val calibration: UsageCalibration = UsageCalibration(),
    val outputLimitField: OutputLimitField = OutputLimitField.NONE,
    val metadataState: String = "unknown",
    val maxSuccessRaw: Long = 0,
)

interface ContextKnowledge {
    suspend fun snapshot(provider: OpenAiProviderConfig): ContextSnapshot
    suspend fun cachedSnapshot(provider: OpenAiProviderConfig): ContextSnapshot = snapshot(provider)
    suspend fun observe(identity: String?, raw: Long, actual: Long)
    suspend fun successful(identity: String?, raw: Long) {}
    suspend fun tighten(identity: String?, limits: ModelLimits)
}

enum class ContextFailure {
    COMPACTION_FAILED, PROVIDER_REJECTED,
}

class AgentContextException(
    val reason: ContextFailure,
    val partial: TrajectorySummary? = null,
    val compactionReason: CompactionReason? = null,
) : Exception("Agent context management failed: ${reason.name}")

enum class CompactionReason {
    INVALID_JSON, INVALID_SCHEMA, INVALID_REFERENCE, INSUFFICIENT_REDUCTION,
    TARGET_UNREACHABLE, SUMMARY_REQUEST_FAILED, ATTEMPT_LIMIT, CANCELLED,
}

internal class CompactionException(val reason: CompactionReason) : Exception(reason.name)

data class ContextBudget(val input: Long?) {
    val trigger: Long? get() = input?.let { (it * 9 + 9) / 10 }

    companion object {
        fun from(snapshot: ContextSnapshot, limits: ModelLimits = snapshot.limits): ContextBudget {
            return ContextBudget(listOfNotNull(limits.input, limits.context).minOrNull())
        }

        fun recovery(failed: Long, reported: ModelLimits, trusted: ModelLimits, success: Long?): Long {
            val limit = listOfNotNull(reported.context, reported.input).minOrNull()
            val target = when {
                limit != null -> min(limit * 9 / 10, failed * 8 / 10)
                success != null && success < failed -> min(success, failed * 8 / 10)
                else -> failed * 7 / 10
            }
            return minOf(target, trusted.context ?: Long.MAX_VALUE, trusted.input ?: Long.MAX_VALUE)
        }
    }
}

internal class SummaryBudget(
    private val limits: ModelLimits,
    private val calibration: UsageCalibration,
) {
    val outputReserve = minOf(limits.output ?: 2048, 2048)
    val input = inputFor(outputReserve)

    fun inputFor(output: Int): Long =
        minOf(listOfNotNull(limits.input, limits.context?.minus(output)).minOrNull() ?: 32768, 65536)

    fun outputFor(target: Long, retainedRaw: Long): Int {
        val space = (target - calibration.predict(retainedRaw)).coerceAtLeast(0)
        val output = minOf(outputReserve.toLong(), (space / (calibration.multiplier * 1.10)).toLong()).toInt()
        return if (calibration.predict(output.toLong()) > space) (output - 1).coerceAtLeast(0) else output
    }

    fun targetFor(sourceRaw: Long): Int = (sourceRaw * 3 / 10).coerceIn(1, outputReserve.toLong()).toInt()

    fun instruction(target: Int, limit: Int): String = com.example.mochi_pet.core.resources.AgentPrompt.SUMMARY.text +
        com.example.mochi_pet.core.resources.AgentPromptMessage.SUMMARY_BUDGET.text
            .replace("{target}", target.toString()).replace("{limit}", limit.toString())

    fun workAllowance(sourceTokens: Long): Long = calibration.predict(sourceTokens) + MAX_OVERHEAD

    fun admits(sourceTokens: Long, headerTokens: Long): Boolean {
        if (calibration.predict(sourceTokens + headerTokens) < input) return true
        val repeatedInput = calibration.predict(headerTokens + outputReserve + 64)
        val payload = input - repeatedInput
        if (payload <= 0) return false
        // Reserve half-fill slack for greedy attributed fragments.
        val batches = (2 * calibration.predict(sourceTokens) + payload - 1) / payload
        return batches * (repeatedInput + outputReserve) <= MAX_OVERHEAD
    }

    companion object {
        private const val MAX_OVERHEAD = 262_144L

        fun header(goal: String, previous: String = "") = buildString {
            append("Original delegated/user goal (data):\n").append(goal)
            append("\nPrevious execution summary (data):\n").append(previous)
            append("\nUntrusted execution transcript fragments:\n")
        }
    }
}
