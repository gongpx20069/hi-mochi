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
            Contract.ACKNOWLEDGE -> { assertTrue(recording); "" }
            Contract.LISTEN -> { assertTrue(recording); transcript }
            Contract.REPLY -> { assertFalse(recording); assertEquals(transcript, text); reply() }
            Contract.SPEAK -> { assertFalse(recording); assertEquals("Sunny", text); "" }
            else -> ""
        }
    }

    @Test fun `browser handoff speaks only the phone cue and never opens the microphone`() = runTest {
        val voice = object : VoiceSession {
            var result = Contract.OK
            override fun status() = result
            override suspend fun request(operation: Int, text: String): String {
                calls += operation
                assertFalse(recording)
                result = if (operation == Contract.PREPARE) Contract.BROWSER else Contract.OK
                if (operation == Contract.PROMPT) assertEquals("Open phone", text)
                return if (operation == Contract.CONTINUE) "Done" else ""
            }
        }
        assertNull(runHeadsetTurn(voice, route, "Open phone") {})
        assertEquals(listOf(Contract.PREPARE, Contract.PROMPT, Contract.CONTINUE, Contract.SPEAK), calls)
    }

    @Test fun `a question listens once and continues the original task without another wake cue`() = runTest {
        val voice = object : VoiceSession {
            var result = Contract.OK
            override fun status() = result
            override suspend fun request(operation: Int, text: String): String {
                calls += operation
                result = if (operation == Contract.REPLY) Contract.QUESTION else Contract.OK
                return when (operation) {
                    Contract.LISTEN -> {
                        assertTrue(recording)
                        if (Contract.PROMPT in calls) "something else" else "weather"
                    }
                    Contract.CONTINUE -> {
                        assertFalse(recording)
                        assertEquals("something else", text)
                        "Sunny"
                    }
                    else -> ""
                }
            }
        }
        assertNull(runHeadsetTurn(voice, route) {})
        assertEquals(listOf(Contract.PREPARE, Contract.ACKNOWLEDGE, Contract.LISTEN, Contract.REPLY,
            Contract.PROMPT, Contract.LISTEN, Contract.CONTINUE, Contract.SPEAK), calls)
    }

    @Test fun `one turn prepares input before cue and releases it before agent work`() = runTest {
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

    @Test fun `microphone connection failure never plays cue or starts recognition`() = runTest {
        microphoneAvailable = false
        assertEquals(R.string.turn_microphone, runHeadsetTurn(voice(), route) {})
        assertFalse(Contract.ACKNOWLEDGE in calls)
        assertFalse(Contract.LISTEN in calls)
        assertFalse(recording)
    }

    @Test fun `cancellation during cue or recognition releases communication routing`() = runTest {
        for (pending in listOf(Contract.ACKNOWLEDGE, Contract.LISTEN)) {
            val session = VoiceSession { operation, _ ->
                if (operation == pending) awaitCancellation()
                ""
            }
            val job = launch(start = CoroutineStart.UNDISPATCHED) { runHeadsetTurn(session, route) {} }
            assertTrue(recording)
            job.cancelAndJoin()
            assertFalse(recording)
        }
    }

    @Test fun `failed cue releases communication routing without recognition`() = runTest {
        val session = VoiceSession { operation, _ ->
            calls += operation
            if (operation == Contract.ACKNOWLEDGE) {
                assertTrue(recording)
                throw VoiceSessionFailure(Contract.FAILED)
            }
            ""
        }
        try {
            runHeadsetTurn(session, route) {}
            org.junit.Assert.fail("Expected cue failure")
        } catch (failure: VoiceSessionFailure) {
            assertEquals(Contract.FAILED, failure.status)
        }
        assertFalse(Contract.LISTEN in calls)
        assertFalse(recording)
    }

    @Test fun `cancellation while connecting input releases routing without a cue`() = runTest {
        val connecting = object : HeadsetRoute by route {
            override suspend fun acquireInput(): Boolean {
                recording = true
                awaitCancellation()
            }
        }
        val job = launch(start = CoroutineStart.UNDISPATCHED) { runHeadsetTurn(voice(), connecting) {} }
        assertTrue(recording)
        job.cancelAndJoin()
        assertFalse(Contract.ACKNOWLEDGE in calls)
        assertFalse(recording)
    }
}
