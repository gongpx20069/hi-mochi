package com.example.mochi_pet.core.agent.context

import java.util.concurrent.atomic.AtomicBoolean
import kotlin.coroutines.AbstractCoroutineContextElement
import kotlin.coroutines.CoroutineContext
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.withContext

class ContextRunScope : AbstractCoroutineContextElement(Key) {
    companion object Key : CoroutineContext.Key<ContextRunScope>
    private val recovery = AtomicBoolean()
    private val successes = mutableMapOf<Any, Long>()
    private val reported = mutableMapOf<Any, ModelLimits>()

    fun claimRecovery(): Boolean = recovery.compareAndSet(false, true)

    @Synchronized fun maxSuccess(key: Any, raw: Long): Long =
        maxOf(successes[key] ?: 0, raw).also { successes[key] = it }

    @Synchronized fun tighten(key: Any, limits: ModelLimits): ModelLimits =
        (reported[key] ?: ModelLimits()).tighten(limits).also { reported[key] = it }
}

suspend fun <T> inContextRun(block: suspend () -> T): T =
    withContext(currentCoroutineContext()[ContextRunScope] ?: ContextRunScope()) { block() }
