package com.example.mochi_pet.core.tasks

import kotlinx.coroutines.Job
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ExecutionSessionsTest {
    @Test fun `old cleanup and notification actions cannot stop the replacement`() {
        val sessions = ExecutionSessions()
        val firstOwner = Job()
        val (first, _) = sessions.begin(firstOwner)
        val firstId = sessions.notice.value!!.id
        firstOwner.cancel()
        val secondOwner = Job()
        val (second, ready) = sessions.begin(secondOwner)
        first.close()
        first.progress("stale")
        sessions.stop(firstId)
        assertTrue(secondOwner.isActive)
        second.progress("Researcher")
        assertEquals("Researcher", sessions.notice.value!!.step)
        sessions.acknowledge(firstId)
        assertFalse(ready.isCompleted)
        sessions.acknowledge(sessions.notice.value!!.id)
        assertTrue(ready.isCompleted)
        secondOwner.cancel()
        assertEquals(ExecutionStatus.CANCELLED, sessions.notice.value!!.status)
    }

    @Test fun `completion is terminal and does not cancel the caller`() {
        val sessions = ExecutionSessions()
        val owner = Job()
        val (lease, _) = sessions.begin(owner)
        lease.complete("Readable answer")
        lease.close()
        lease.fail()
        owner.cancel()
        assertEquals(ExecutionStatus.COMPLETED, sessions.notice.value!!.status)
        assertEquals("Readable answer", sessions.notice.value!!.preview)
    }

    @Test fun `system stop records failure before cancelling exactly its owner`() {
        val sessions = ExecutionSessions()
        val owner = Job()
        sessions.begin(owner)
        var cause: Throwable? = null
        owner.invokeOnCompletion { cause = it }
        sessions.stop(sessions.notice.value!!.id, "System interrupted")
        assertTrue(owner.isCancelled)
        assertTrue(cause is ExecutionInterrupted)
        assertEquals(ExecutionStatus.FAILED, sessions.notice.value!!.status)
    }
}
