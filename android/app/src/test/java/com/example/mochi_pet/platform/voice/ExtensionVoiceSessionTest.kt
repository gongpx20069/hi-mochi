package com.example.mochi_pet.platform.voice

import com.example.mochi_extension.VoiceSessionContract as Contract
import com.example.mochi_pet.core.browser.AssistanceMode
import com.example.mochi_pet.core.browser.UserAssistanceCoordinator
import com.example.mochi_pet.core.voice.SpeechPlaybackResult
import com.example.mochi_pet.core.voice.SpeechPurpose
import com.example.mochi_pet.feature.home.VoiceRuntimeFake
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ExtensionVoiceSessionTest {
    @Test fun `new wake resumes the same question without submitting and passes unrelated speech through`() = runTest {
        val coordinator = UserAssistanceCoordinator()
        val answer = async(start = CoroutineStart.UNDISPATCHED) {
            coordinator.ask("Which city?", false, null, emptyList(), AssistanceMode.EXTERNAL, "original")
        }
        fun wake() = ExtensionVoiceSession(VoiceRuntimeFake("change the music"), prepare = { Contract.OK },
            reserve = { error("no new input") }, submit = { error("no new task") },
            reply = { assertEquals("original", it); answer.await().answer }, dispose = {}, assistance = coordinator)
        wake().use { assertEquals(Contract.QUESTION, it.request(Contract.PREPARE, "").status) }
        wake().use {
            assertEquals("Which city?", it.request(Contract.PREPARE, "").text)
            assertEquals(Contract.OK, it.request(Contract.PROMPT, "").status)
            val heard = it.request(Contract.LISTEN, "").text
            assertEquals("change the music", it.request(Contract.CONTINUE, heard).text)
        }
    }

    private var reserved = false
    private var disposed = 0
    private var submitted = 0
    private fun session(voice: VoiceRuntimeFake, status: Int = Contract.OK) = ExtensionVoiceSession(
        voice, prepare = { status },
        reserve = { reserved = true; AutoCloseable { reserved = false } },
        submit = { assertTrue(reserved); submitted++; assertEquals("weather", it); "id" },
        reply = { assertFalse(reserved); assertEquals("id", it); "Sunny" },
        dispose = { disposed++ },
    )

    @Test fun `shared session keeps the input lease through submission but not agent work`() = runTest {
        val voice = VoiceRuntimeFake("weather")
        session(voice).use {
            assertEquals(Contract.OK, it.request(Contract.PREPARE, "").status)
            assertTrue(reserved)
            assertEquals(Contract.OK, it.request(Contract.ACKNOWLEDGE, "").status)
            assertEquals("weather", it.request(Contract.LISTEN, "").text)
            assertEquals("Sunny", it.request(Contract.REPLY, "weather").text)
            assertEquals(Contract.OK, it.request(Contract.SPEAK, "Sunny").status)
            assertEquals(Contract.FAILED, it.request(Contract.REPLY, "weather").status)
        }
        assertEquals(listOf(SpeechPurpose.WAKE_ACKNOWLEDGEMENT, SpeechPurpose.REPLY), voice.speechPurposes)
        assertEquals(1, submitted)
        assertEquals(1, disposed)
        assertFalse(reserved)
    }

    @Test fun `permission failure and invalid sequencing cannot open the microphone`() = runTest {
        val voice = VoiceRuntimeFake("weather")
        session(voice, Contract.MICROPHONE_PERMISSION).use {
            assertEquals(Contract.FAILED, it.request(Contract.LISTEN, "").status)
            assertEquals(Contract.MICROPHONE_PERMISSION, it.request(Contract.PREPARE, "").status)
            assertEquals(Contract.FAILED, it.request(Contract.ACKNOWLEDGE, "").status)
        }
        assertFalse(reserved)
        assertEquals(0, voice.listenCount)
        assertEquals(0, submitted)
    }

    @Test fun `cancelled acknowledgement and late completion cannot reopen a closed session`() = runTest {
        val voice = VoiceRuntimeFake("weather", autoCompleteSpeech = false)
        val session = session(voice)
        session.request(Contract.PREPARE, "")
        val job = launch(start = CoroutineStart.UNDISPATCHED) { session.request(Contract.ACKNOWLEDGE, "") }
        job.cancelAndJoin()
        session.close()
        voice.speechCallbacks.single()(SpeechPlaybackResult.COMPLETED)
        assertEquals(Contract.FAILED, session.request(Contract.LISTEN, "").status)
        assertEquals(0, voice.listenCount)
        assertFalse(reserved)
        session.close()
        assertEquals(1, disposed)
    }

    @Test fun `closing a local wait cannot cancel independently submitted agent work`() = runTest {
        val result = CompletableDeferred<String>()
        val agent = async { result.await() }
        val voice = VoiceRuntimeFake("weather")
        val session = ExtensionVoiceSession(voice, prepare = { Contract.OK },
            reserve = { AutoCloseable {} }, submit = { "task" }, reply = { agent.await() }, dispose = {})
        session.request(Contract.PREPARE, "")
        session.request(Contract.ACKNOWLEDGE, "")
        session.request(Contract.LISTEN, "")
        val wait = launch(start = CoroutineStart.UNDISPATCHED) { session.request(Contract.REPLY, "weather") }
        wait.cancelAndJoin()
        session.close()
        assertTrue(agent.isActive)
        result.complete("Finished")
        assertEquals("Finished", agent.await())
        assertEquals(listOf(SpeechPurpose.WAKE_ACKNOWLEDGEMENT), voice.speechPurposes)
    }
}
