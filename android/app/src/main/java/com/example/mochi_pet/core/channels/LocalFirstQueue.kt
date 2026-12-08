package com.example.mochi_pet.core.channels

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.async
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/** Paused work keeps its coroutine; only this owner admits another execution. */
class LocalFirstQueue(
    private val scope: CoroutineScope,
    private val onFailure: (Throwable) -> Unit,
) {
    private data class Entry(val id: String, val local: Boolean, val work: suspend () -> Unit)
    private val mutex = Mutex()
    private val pending = mutableListOf<Entry>()
    private val admitted = mutableSetOf<String>()
    private val executing = mutableMapOf<String, Deferred<Unit>>()
    private val signal = Channel<Unit>(Channel.CONFLATED)
    private val localInputs = MutableStateFlow<Set<Any>>(emptySet())

    init {
        scope.launch {
            for (ignored in signal) {
                while (true) {
                    val entry = takeNext(localOnly = false) ?: break
                    execute(entry)
                }
            }
        }
    }

    suspend fun submit(id: String, local: Boolean, work: suspend () -> Unit) {
        mutex.withLock {
            if (!admitted.add(id)) return
            pending += Entry(id, local, work)
        }
        signal.trySend(Unit)
    }

    suspend fun cancel(id: String) {
        mutex.withLock {
            if (pending.removeAll { it.id == id }) admitted.remove(id)
            executing[id]?.cancel()
        }
    }

    fun reserveLocalInput(): AutoCloseable {
        val token = Any()
        localInputs.update { it + token }
        return AutoCloseable {
            localInputs.update { it - token }
            signal.trySend(Unit)
        }
    }

    suspend fun hasLocalWaiting(): Boolean = mutex.withLock {
        localInputs.value.isNotEmpty() || pending.any { it.local }
    }

    suspend fun yieldToLocal(before: suspend () -> Unit, after: suspend () -> Unit): Boolean {
        if (!hasLocalWaiting()) return false
        before()
        while (true) {
            localInputs.first { it.isEmpty() }
            val local = takeNext(localOnly = true)
            if (local == null) {
                if (localInputs.value.isNotEmpty()) continue
                break
            }
            // Cancellation must not abandon local work, but idle voice waits stay cancellable.
            withContext(NonCancellable) { execute(local) }
        }
        currentCoroutineContext().ensureActive()
        after()
        return true
    }

    private suspend fun takeNext(localOnly: Boolean): Pair<Entry, Deferred<Unit>>? = mutex.withLock {
        if (pending.isEmpty() || localInputs.value.isNotEmpty()) return@withLock null
        val local = pending.indexOfFirst { it.local }
        if (localOnly && local < 0) return@withLock null
        val entry = pending.removeAt(if (local < 0) 0 else local)
        val job = scope.async(start = CoroutineStart.LAZY) { entry.work() }
        executing[entry.id] = job
        entry to job
    }

    private suspend fun execute(selected: Pair<Entry, Deferred<Unit>>) {
        val (entry, job) = selected
        try {
            job.start()
            job.await()
        } catch (error: CancellationException) {
            if (!currentCoroutineContext().isActive) {
                job.cancel()
                throw error
            }
        } catch (error: Exception) {
            onFailure(error)
        } finally {
            withContext(NonCancellable) {
                mutex.withLock {
                    executing.remove(entry.id)
                    admitted.remove(entry.id)
                }
            }
        }
    }
}
