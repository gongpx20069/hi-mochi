package com.example.mochi_headset

import com.example.mochi_extension.VoiceSessionContract as Contract
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class HeadsetTurnTest {
    private var connected = true
    private var microphoneAvailable = true
    private var recording = false
    private val calls = mutableListOf<Int>()
    private val route = object : HeadsetRoute {
        override fun canPlay() = connected
        override suspend fun acquireInput(): Boolean {
            recording = connected && microphoneAvailable
            return recording
        }
        override fun releaseInput() { recording = false }
    }
    private fun voice(transcript: String = "weather", reply: () -> String = { "Sunny" }) = VoiceSession { operation, text ->
        calls += operation
        when (operation) {
            Contract.LISTEN -> { assertTrue(recording); transcript }
            Contract.REPLY -> { assertFalse(recording); assertEquals(transcript, text); reply() }
            Contract.SPEAK -> { assertFalse(recording); assertEquals("Sunny", text); "" }
            else -> ""
        }
    }

    @Test fun `one turn releases routing before agent work and speaks once`() = runTest {
        assertNull(runHeadsetTurn(voice(), route) {})
        assertEquals(listOf(Contract.PREPARE, Contract.ACKNOWLEDGE, Contract.LISTEN, Contract.REPLY, Contract.SPEAK), calls)
        assertFalse(recording)
    }

    @Test fun `silence does not submit and disconnected route suppresses reply`() = runTest {
        assertNull(runHeadsetTurn(voice(""), route) {})
        assertFalse(Contract.REPLY in calls)
        calls.clear()
        assertEquals(R.string.turn_route, runHeadsetTurn(voice(reply = { connected = false; "Sunny" }), route) {})
        assertFalse(Contract.SPEAK in calls)
    }

    @Test fun `microphone connection failure never starts recognition`() = runTest {
        microphoneAvailable = false
        assertEquals(R.string.turn_microphone, runHeadsetTurn(voice(), route) {})
        assertFalse(Contract.LISTEN in calls)
        assertFalse(recording)
    }

    @Test fun `cancellation during recognition releases communication routing`() = runTest {
        val session = VoiceSession { operation, _ ->
            if (operation == Contract.LISTEN) awaitCancellation()
            ""
        }
        val job = launch(start = CoroutineStart.UNDISPATCHED) { runHeadsetTurn(session, route) {} }
        assertTrue(recording)
        job.cancelAndJoin()
        assertFalse(recording)
    }
}
