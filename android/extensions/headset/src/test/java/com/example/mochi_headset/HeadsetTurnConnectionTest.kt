package com.example.mochi_headset

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
class HeadsetTurnConnectionTest {
    @Test fun `rapid replacements wait for old cleanup and cannot finish the successor`() = runTest {
        val released = CompletableDeferred<Unit>()
        val events = mutableListOf<String>()
        var starts = 0
        var finishes = 0
        val connection = HeadsetTurnConnection(this, execute = { phase ->
            val id = ++starts
            events += "start$id"
            phase(HeadsetTurnPhase.BROWSER_PENDING)
            try {
                awaitCancellation()
            } finally {
                if (id == 1) withContext(NonCancellable) { released.await() }
                phase(HeadsetTurnPhase.INTERACTIVE)
                events += "close$id"
            }
        }, finished = { finishes++ })
        connection.start()
        runCurrent()
        connection.start()
        runCurrent()
        connection.start()
        runCurrent()
        assertEquals(listOf("start1"), events)
        released.complete(Unit)
        runCurrent()
        assertEquals(listOf("start1", "close1", "start2"), events)
        assertEquals(0, finishes)
        assertTrue(connection.canRewake)
        connection.cancel()
        runCurrent()
        assertEquals(listOf("start1", "close1", "start2", "close2"), events)
        assertEquals(1, finishes)
    }
}
