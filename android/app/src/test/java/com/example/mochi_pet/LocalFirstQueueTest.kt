package com.example.mochi_pet

import com.example.mochi_pet.core.channels.LocalFirstQueue
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
class LocalFirstQueueTest {
    @Test
    fun voiceInputPausesAtSafePointUntilAdmissionOrSilence() = runTest {
        for (transcript in listOf(false, true)) {
            val events = mutableListOf<String>()
            val finishTool = CompletableDeferred<Unit>()
            val queue = LocalFirstQueue(backgroundScope) { throw AssertionError(it) }
            queue.submit("remote", false) {
                events += "tool"
                finishTool.await()
                queue.yieldToLocal({ events += "pause" }, { events += "resume" })
                events += "reply"
            }
            runCurrent()
            val input = queue.reserveLocalInput()
            queue.submit("remote-2", false) { events += "remote-2" }
            assertTrue(queue.hasLocalWaiting())
            assertEquals(listOf("tool"), events)
            finishTool.complete(Unit)
            runCurrent()
            assertEquals(listOf("tool", "pause"), events)
            if (transcript) queue.submit("local", true) { events += "local" }
            runCurrent()
            assertEquals(listOf("tool", "pause"), events)
            input.close()
            runCurrent()
            assertEquals(listOf("tool", "pause") + (if (transcript) listOf("local") else emptyList()) +
                listOf("resume", "reply", "remote-2"), events)
        }
    }

    @Test
    fun staleInputReleaseCannotAdmitWorkDuringNewListening() = runTest {
        val events = mutableListOf<String>()
        val queue = LocalFirstQueue(backgroundScope) { throw AssertionError(it) }
        val oldInput = queue.reserveLocalInput()
        val input = queue.reserveLocalInput()
        queue.submit("remote", false) { events += "remote" }
        queue.submit("local", true) { events += "local" }
        oldInput.close()
        oldInput.close()
        runCurrent()
        assertTrue(events.isEmpty())
        input.close()
        runCurrent()
        assertEquals(listOf("local", "remote"), events)
    }

    @Test
    fun cancellingRemoteWhileWaitingForSpeechDoesNotWaitForMicrophone() = runTest {
        val events = mutableListOf<String>()
        val finishTool = CompletableDeferred<Unit>()
        val queue = LocalFirstQueue(backgroundScope) { throw AssertionError(it) }
        queue.submit("remote", false) {
            try {
                finishTool.await()
                queue.yieldToLocal({ events += "pause" }, { events += "unexpected-resume" })
            } finally {
                events += "cancelled"
            }
        }
        runCurrent()
        val input = queue.reserveLocalInput()
        finishTool.complete(Unit)
        runCurrent()
        queue.cancel("remote")
        runCurrent()
        assertEquals(listOf("pause", "cancelled"), events)
        queue.submit("local", true) { events += "local" }
        input.close()
        runCurrent()
        assertEquals(listOf("pause", "cancelled", "local"), events)
    }

    @Test
    fun localRequestRunsBetweenSafePointsWithoutReplayingChannelWork() = runTest {
        val events = mutableListOf<String>()
        val wrote = CompletableDeferred<Unit>()
        val proceed = CompletableDeferred<Unit>()
        val queue = LocalFirstQueue(backgroundScope) { throw AssertionError(it) }
        queue.submit("remote", false) {
            events += "write"
            wrote.complete(Unit)
            proceed.await()
            queue.yieldToLocal({ events += "pause" }, { events += "resume" })
            events += "reply"
        }
        wrote.await()
        queue.submit("remote-2", false) { events += "remote-2" }
        queue.submit("local", true) { events += "local" }
        proceed.complete(Unit)
        runCurrent()
        assertEquals(listOf("write", "pause", "local", "resume", "reply", "remote-2"), events)
    }

    @Test
    fun cancellingPausedTaskDoesNotCancelTheLocalTask() = runTest {
        val events = mutableListOf<String>()
        val proceed = CompletableDeferred<Unit>()
        val finishLocal = CompletableDeferred<Unit>()
        val queue = LocalFirstQueue(backgroundScope) { throw AssertionError(it) }
        queue.submit("remote", false) {
            proceed.await()
            queue.yieldToLocal({}, {})
            events += "should-not-resume"
        }
        runCurrent()
        queue.submit("local", true) { finishLocal.await(); events += "local-completed" }
        proceed.complete(Unit)
        runCurrent()
        queue.cancel("remote")
        finishLocal.complete(Unit)
        runCurrent()
        assertEquals(listOf("local-completed"), events)
        queue.submit("next", true) { events += "next" }
        runCurrent()
        assertTrue("next" in events)
    }

    @Test
    fun queuedCancellationAndDuplicateSubmissionDoNotExecute() = runTest {
        val events = mutableListOf<String>()
        val blocker = CompletableDeferred<Unit>()
        val queue = LocalFirstQueue(backgroundScope) { throw AssertionError(it) }
        queue.submit("active", true) { blocker.await() }
        runCurrent()
        queue.submit("cancelled", false) { events += "cancelled" }
        queue.cancel("cancelled")
        queue.submit("next", false) { events += "next" }
        queue.submit("next", false) { events += "duplicate" }
        blocker.complete(Unit)
        runCurrent()
        assertEquals(listOf("next"), events)
    }
}
