package com.example.mochi_pet.core.diagnostics

import com.example.mochi_pet.core.agent.context.RequestTokenEstimator
import com.example.mochi_pet.core.agent.context.CompactionReason
import com.example.mochi_pet.core.agent.llm.*
import java.security.MessageDigest
import java.util.UUID
import java.util.concurrent.atomic.AtomicInteger
import kotlin.coroutines.AbstractCoroutineContextElement
import kotlin.coroutines.CoroutineContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.withContext

enum class RequestPurpose { INFERENCE, COMPACTION, DIAGNOSTIC, JOURNAL, OTHER }

data class RequestMeasurement(
    val purpose: RequestPurpose = RequestPurpose.OTHER,
    val estimatedInput: Long? = null,
    val inputBudget: Long? = null,
    val capacitySource: String = "unknown",
    val uncertain: Boolean = false,
    val attempt: Int = 0,
    val compactionId: String? = null,
    val before: Long? = null,
)

data class ModelRequestRecord(
    val id: String,
    val identity: String,
    val rootId: String?,
    val actor: String,
    val purpose: RequestPurpose,
    val startedAt: Long,
    val durationMillis: Long,
    val input: Long?,
    val output: Long?,
    val cached: Long?,
    val reasoning: Long?,
    val measurement: RequestMeasurement,
    val status: String,
    val httpStatus: Int?,
    val errorCode: String?,
    val failureReason: String? = null,
    val errorTrace: String? = null,
    val providerCode: String? = null,
)

data class ModelTaskRecord(
    val id: String, val identity: String, val startedAt: Long,
    val endedAt: Long? = null, val requests: Int = 0,
)

interface ModelTelemetrySink {
    val generation: Long
    fun request(generation: Long, record: ModelRequestRecord)
    fun task(generation: Long, record: ModelTaskRecord)
    fun compaction(generation: Long, id: String, after: Long?, reason: CompactionReason? = null)
}

private class ModelRunScope(
    val root: ModelTaskRecord,
    val actor: String,
    val generation: Long,
    val requests: AtomicInteger,
) : AbstractCoroutineContextElement(Key) {
    companion object Key : CoroutineContext.Key<ModelRunScope>
}

fun OpenAiProviderConfig.telemetryIdentity(): String = contextIdentity ?: MessageDigest.getInstance("SHA-256")
    .digest("$providerType|$apiProtocol|$endpoint|$model".toByteArray())
    .joinToString("") { "%02x".format(it) }

suspend fun <T> ModelTelemetrySink.inRun(
    id: String, actor: String, config: OpenAiProviderConfig,
    clock: () -> Long = System::currentTimeMillis, block: suspend () -> T,
): T {
    val parent = currentCoroutineContext()[ModelRunScope]
    val scope = ModelRunScope(
        parent?.root ?: ModelTaskRecord(id, config.telemetryIdentity(), clock()),
        if (actor == "main") "main" else "subagent",
        parent?.generation ?: generation,
        parent?.requests ?: AtomicInteger(),
    )
    if (parent == null) task(scope.generation, scope.root)
    try {
        return withContext(scope) { block() }
    } finally {
        if (parent == null) task(scope.generation,
            scope.root.copy(endedAt = clock(), requests = scope.requests.get()))
    }
}

suspend fun ModelTelemetrySink.compactionFinished(id: String, generation: Long, after: Long? = null, reason: CompactionReason? = null) {
    compaction(currentCoroutineContext()[ModelRunScope]?.generation ?: generation, id, after, reason)
}

class TelemetryChatClient(
    private val delegate: OpenAiChatClient,
    private val sink: ModelTelemetrySink,
    private val clock: () -> Long = System::currentTimeMillis,
    private val elapsed: () -> Long = { System.nanoTime() / 1_000_000 },
) : OpenAiChatClient {
    override suspend fun complete(config: OpenAiProviderConfig, request: OpenAiChatRequest): OpenAiChatResponse {
        val run = currentCoroutineContext()[ModelRunScope]
        val generation = run?.generation ?: sink.generation
        val supplied = request.measurement
        val measurement = if (supplied.estimatedInput != null) supplied else withContext(Dispatchers.Default) {
            val estimate = RequestTokenEstimator().estimate(request)
            supplied.copy(estimatedInput = estimate.tokens, uncertain = estimate.uncertain)
        }
        val purpose = if (measurement.purpose == RequestPurpose.OTHER && run != null) RequestPurpose.INFERENCE
            else measurement.purpose
        val started = clock()
        val start = elapsed()
        run?.requests?.incrementAndGet()
        val initial = ModelRequestRecord(
            UUID.randomUUID().toString(), config.telemetryIdentity(), run?.root?.id,
            run?.actor ?: "other", purpose, started, 0, null, null, null, null,
            measurement.copy(purpose = purpose), "unfinished", null, null,
        )
        sink.request(generation, initial)
        var response: OpenAiChatResponse? = null
        var failure: Exception? = null
        try {
            return delegate.complete(config, request).also { response = it }
        } catch (error: Exception) {
            failure = error
            throw error
        } finally {
            val error = failure
            val usage = response?.usage
            val input = usage?.inputTokens.validTokens()
            val output = usage?.outputTokens.validTokens()
            sink.request(generation, initial.copy(
                durationMillis = (elapsed() - start).coerceAtLeast(0), input = input, output = output,
                cached = usage?.inputDetails?.cachedTokens.validTokens()?.takeIf { input != null && it <= input },
                reasoning = usage?.outputDetails?.reasoningTokens.validTokens()?.takeIf { output != null && it <= output },
                status = when {
                    error is CancellationException -> "cancelled"
                    error != null -> "failed"
                    response != null -> "success"
                    else -> "unfinished"
                },
                httpStatus = (error as? ProviderHttpException)?.statusCode ?: (error as? ProviderProtocolException)?.httpStatus,
                errorCode = error?.let { providerFailure(it).code },
                failureReason = error?.takeUnless { it is CancellationException }?.let {
                    (it as? ProviderProtocolException)?.reason?.description ?: providerFailure(it).advice
                },
                errorTrace = error?.takeUnless { it is CancellationException }?.let { safeProviderTrace(it, listOf(config.apiKey)) },
                providerCode = safeProviderCode(
                    (error as? ProviderHttpException)?.errorCode ?: (error as? ProviderProtocolException)?.providerCode,
                    listOf(config.apiKey),
                ),
            ))
        }
    }
}

private fun Long?.validTokens(): Long? = this?.takeIf { it in 0..16_777_216 }
