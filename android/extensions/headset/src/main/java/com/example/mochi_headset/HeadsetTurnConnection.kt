package com.example.mochi_headset

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

internal enum class HeadsetTurnPhase { INTERACTIVE, BROWSER_PENDING, BROWSER_ACTIVE }

internal class HeadsetTurnConnection(
    private val scope: CoroutineScope,
    private val execute: suspend ((HeadsetTurnPhase) -> Unit) -> Unit,
    private val finished: () -> Unit = {},
) {
    private var job: Job? = null
    private var phase = HeadsetTurnPhase.INTERACTIVE
    val hasStarted get() = job != null
    val isActive get() = job?.isActive == true
    val canRewake get() = phase == HeadsetTurnPhase.BROWSER_PENDING
    val keepInBackground get() = phase != HeadsetTurnPhase.INTERACTIVE

    fun start() {
        val previous = job
        phase = HeadsetTurnPhase.INTERACTIVE
        val next = scope.launch(start = CoroutineStart.LAZY) {
            // Rapid replacements must still wait for every earlier binding to close.
            if (previous != null) withContext(NonCancellable) { previous.cancelAndJoin() }
            coroutineContext.ensureActive()
            val owner = coroutineContext[Job]
            try {
                execute { if (job == owner) phase = it }
            } finally {
                if (job == owner) finished()
            }
        }
        job = next
        next.start()
    }

    fun cancel() {
        job?.cancel()
    }
}
