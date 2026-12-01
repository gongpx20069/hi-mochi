package com.example.mochi_pet.core.tasks

import java.util.UUID
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow

interface ExecutionLeaseHost {
    suspend fun acquire(owner: Job): ExecutionLease
    fun setCompanionMode(companion: Boolean)
}

interface ExecutionLease : AutoCloseable {
    fun progress(step: String)
    fun complete(preview: String)
    fun fail()
}

enum class ExecutionStatus { RUNNING, COMPLETED, FAILED, CANCELLED }

data class ExecutionNotice(
    val id: String,
    val status: ExecutionStatus = ExecutionStatus.RUNNING,
    val step: String = "",
    val preview: String = "",
    val revision: Long = 0,
) {
    val active: Boolean get() = status == ExecutionStatus.RUNNING
}

class ExecutionInterrupted(message: String) : CancellationException(message)

/** Owns notification identity, not a second execution scope or queue. */
class ExecutionSessions {
    private val mutableNotice = MutableStateFlow<ExecutionNotice?>(null)
    val notice = mutableNotice.asStateFlow()
    private var owner: Job? = null
    private var ready: CompletableDeferred<Unit>? = null

    @Synchronized
    fun begin(job: Job): Pair<ExecutionLease, CompletableDeferred<Unit>> {
        check(owner?.isActive != true) { "A conversation is already running" }
        val id = UUID.randomUUID().toString()
        val started = CompletableDeferred<Unit>()
        owner = job
        ready = started
        mutableNotice.value = ExecutionNotice(id)
        val lease = object : ExecutionLease {
            override fun progress(step: String) = update(id) { it.copy(step = step.take(160), revision = it.revision + 1) }
            override fun complete(preview: String) = finish(id, ExecutionStatus.COMPLETED, preview)
            override fun fail() = finish(id, ExecutionStatus.FAILED)
            override fun close() = finish(id, ExecutionStatus.CANCELLED)
        }
        job.invokeOnCompletion { lease.close() }
        return lease to started
    }

    @Synchronized
    fun acknowledge(id: String) {
        if (mutableNotice.value?.let { it.id == id && it.active } == true) ready?.complete(Unit)
    }

    @Synchronized
    fun stop(id: String, reason: String? = null) {
        if (mutableNotice.value?.let { it.id == id && it.active } != true) return
        val job = owner
        finish(id, if (reason == null) ExecutionStatus.CANCELLED else ExecutionStatus.FAILED)
        if (reason == null) job?.cancel() else job?.cancel(ExecutionInterrupted(reason))
    }

    @Synchronized
    private fun update(id: String, transform: (ExecutionNotice) -> ExecutionNotice) {
        val current = mutableNotice.value ?: return
        if (current.id == id && current.active) mutableNotice.value = transform(current)
    }

    @Synchronized
    private fun finish(id: String, status: ExecutionStatus, preview: String = "") {
        update(id) { it.copy(status = status, preview = preview) }
        if (mutableNotice.value?.id != id) return
        ready?.cancel()
        ready = null
        owner = null
    }
}
