package com.example.mochi_pet.platform.browser

import kotlin.coroutines.AbstractCoroutineContextElement
import kotlin.coroutines.CoroutineContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.job
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/** Only an observation may be interrupted, never a turn that might submit a form. */
internal class BrowserGate {
    private var busy = false
    private val waiting = mutableListOf<Pair<Int, CompletableDeferred<Unit>>>()
    private var observer: Job? = null

    suspend fun acquire(wait: Boolean, background: Boolean = false) {
        val ticket = synchronized(this) {
            if (!busy) {
                busy = true
                return
            }
            check(wait || observer != null) { "Stop the active browser task before opening a website manually." }
            val priority = if (!wait) 0 else if (background) 2 else 1
            val next = priority to CompletableDeferred<Unit>()
            waiting.add(next)
            observer?.cancel()
            next
        }
        try {
            ticket.second.await()
        } catch (cancelled: CancellationException) {
            synchronized(this) {
                if (!waiting.remove(ticket)) release()
            }
            throw cancelled
        }
    }

    @Synchronized fun release() {
        val next = waiting.minByOrNull { it.first }
        if (next == null) busy = false else {
            waiting.remove(next)
            next.second.complete(Unit)
        }
    }

    suspend fun <T : Any> observe(block: suspend () -> T): T? = try {
        coroutineScope {
            val job = currentCoroutineContext().job
            synchronized(this@BrowserGate) {
                if (busy) return@coroutineScope null
                busy = true
                observer = job
            }
            try {
                block()
            } finally {
                synchronized(this@BrowserGate) {
                    observer = null
                    release()
                }
            }
        }
    } catch (cancelled: CancellationException) {
        currentCoroutineContext().ensureActive()
        null
    }
}

internal class BrowserTurn(val runtime: AgentBrowserRuntime, val background: Boolean = false) :
    AbstractCoroutineContextElement(Key) {
    companion object Key : CoroutineContext.Key<BrowserTurn>

    private val mutex = Mutex()
    var acquired = false
        private set
    var actor: String? = null
    var continuation: com.example.mochi_pet.platform.followup.FollowUpEvent? = null

    suspend fun acquire() = mutex.withLock {
        if (!acquired) {
            runtime.beginTurn()
            acquired = true
            runtime.setActor(actor)
        }
    }

    suspend fun release() = withContext(NonCancellable) {
        if (acquired) {
            acquired = false
            runtime.closeTurn()
        }
    }
}

internal suspend fun <T> AgentBrowserRuntime?.withBrowserTurn(background: Boolean = false, block: suspend () -> T): T {
    if (this == null) return block()
    val turn = BrowserTurn(this, background)
    return try {
        withContext(turn) { block() }
    } finally {
        turn.release()
    }
}
