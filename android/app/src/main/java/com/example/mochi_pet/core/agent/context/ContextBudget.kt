package com.example.mochi_pet.core.agent.context

import com.example.mochi_pet.core.agent.llm.OpenAiProviderConfig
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
    val outputParameterSupported: Boolean = false,
    val metadataState: String = "unknown",
)

interface ContextKnowledge {
    suspend fun snapshot(provider: OpenAiProviderConfig): ContextSnapshot
    suspend fun cachedSnapshot(provider: OpenAiProviderConfig): ContextSnapshot = snapshot(provider)
    suspend fun observe(identity: String?, raw: Long, actual: Long)
    suspend fun tighten(identity: String?, limits: ModelLimits)
}

enum class ContextFailure {
    FIXED_INPUT_TOO_LARGE, COMPACTION_FAILED, COMPACTION_EXHAUSTED, PROVIDER_REJECTED,
}

class AgentContextException(
    val reason: ContextFailure,
    val partial: TrajectorySummary? = null,
) : Exception("Agent context management failed: ${reason.name}")

data class ContextBudget(val input: Long?, val output: Int?) {
    val trigger: Long? get() = input?.let { it * 9 / 10 }

    companion object {
        fun from(snapshot: ContextSnapshot, limits: ModelLimits = snapshot.limits): ContextBudget {
            val output = if (snapshot.outputParameterSupported) {
                minOf(8192L, limits.output?.toLong() ?: 8192L, limits.context?.div(4) ?: 8192L)
                    .coerceAtLeast(1).toInt()
            } else null
            val available = listOfNotNull(
                limits.input,
                limits.context?.let { it - (output ?: 8192) },
            ).minOrNull()
            return ContextBudget(available?.let { it - max(512, it * 3 / 100) }, output)
        }
    }
}
