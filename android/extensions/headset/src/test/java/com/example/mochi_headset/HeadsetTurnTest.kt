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
        val phases = mutableListOf<HeadsetTurnPhase>()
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
        assertNull(runHeadsetTurn(voice, route, "Open phone", phases::add) {})
        assertEquals(listOf(Contract.PREPARE, Contract.PROMPT, Contract.WAIT_FOR_BROWSER, Contract.CONTINUE, Contract.SPEAK), calls)
        assertEquals(listOf(HeadsetTurnPhase.BROWSER_PENDING, HeadsetTurnPhase.BROWSER_ACTIVE, HeadsetTurnPhase.INTERACTIVE), phases)
    }

    @Test fun `browser resolved during prompt skips the entry wait and keeps the final reply`() = runTest {
        val voice = object : VoiceSession {
            var result = Contract.OK
            override fun status() = result
            override suspend fun request(operation: Int, text: String): String {
                calls += operation
                assertFalse(recording)
                result = when (operation) {
                    Contract.PREPARE -> Contract.BROWSER
                    Contract.PROMPT -> Contract.ASSISTANCE_RESOLVED
                    else -> Contract.OK
                }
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
                    Contract.PROMPT -> {
                        assertTrue("Input route must be ready before asking", recording)
                        ""
                    }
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

    @Test fun `phone completion during prompt or listening continues without submitting silence`() = runTest {
        for (completedAt in listOf(Contract.PROMPT, Contract.LISTEN)) {
            calls.clear()
            val voice = object : VoiceSession {
                var result = Contract.OK
                override fun status() = result
                override suspend fun request(operation: Int, text: String): String {
                    calls += operation
                    result = when (operation) {
                        Contract.PREPARE -> Contract.QUESTION
                        completedAt -> Contract.ASSISTANCE_RESOLVED
                        else -> Contract.OK
                    }
                    if (operation == Contract.PROMPT) assertTrue(recording)
                    if (operation == Contract.CONTINUE) {
                        assertFalse(recording)
                        assertEquals("", text)
                        return "Final answer"
                    }
                    return ""
                }
            }
            assertNull(runHeadsetTurn(voice, route) {})
            assertTrue(Contract.CONTINUE in calls)
            assertTrue(Contract.SPEAK in calls)
            assertFalse(Contract.REPLY in calls)
            if (completedAt == Contract.PROMPT) assertFalse(Contract.LISTEN in calls)
        }
    }

    @Test fun `recognition failure gets only one retry cue and one extra listen`() = runTest {
        val voice = object : VoiceSession {
            var result = Contract.OK
            override fun status() = result
            override suspend fun request(operation: Int, text: String): String {
                calls += operation
                result = when (operation) {
                    Contract.PREPARE -> Contract.QUESTION
                    Contract.LISTEN -> Contract.RECOGNITION_RETRYABLE
                    else -> Contract.OK
                }
                if (operation in listOf(Contract.PROMPT, Contract.RETRY_INPUT, Contract.LISTEN)) assertTrue(recording)
                return ""
            }
        }
        assertNull(runHeadsetTurn(voice, route) {})
        assertEquals(1, calls.count { it == Contract.RETRY_INPUT })
        assertEquals(2, calls.count { it == Contract.LISTEN })
        assertFalse(Contract.CONTINUE in calls)
        assertFalse(recording)
    }

    @Test fun `phone answer during retry cue skips capture and continues the task`() = runTest {
        val voice = object : VoiceSession {
            var result = Contract.OK
            override fun status() = result
            override suspend fun request(operation: Int, text: String): String {
                calls += operation
                result = when (operation) {
                    Contract.PREPARE -> Contract.QUESTION
                    Contract.LISTEN -> Contract.RECOGNITION_RETRYABLE
                    Contract.RETRY_INPUT -> Contract.ASSISTANCE_RESOLVED
                    else -> Contract.OK
                }
                return if (operation == Contract.CONTINUE) "Final answer" else ""
            }
        }
        assertNull(runHeadsetTurn(voice, route) {})
        assertEquals(1, calls.count { it == Contract.LISTEN })
        assertTrue(Contract.SPEAK in calls)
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
