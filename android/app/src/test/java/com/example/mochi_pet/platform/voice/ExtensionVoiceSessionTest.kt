package com.example.mochi_pet.platform.voice

import com.example.mochi_extension.VoiceSessionContract as Contract
import com.example.mochi_pet.core.browser.AssistanceMode
import com.example.mochi_pet.core.browser.UserAssistanceCoordinator
import com.example.mochi_pet.core.browser.UserAssistanceAnswer
import com.example.mochi_pet.core.voice.VoiceRuntime
import com.example.mochi_pet.core.voice.VoiceRuntimeState
import com.example.mochi_pet.core.voice.SpeechPlaybackResult
import com.example.mochi_pet.core.voice.SpeechPurpose
import com.example.mochi_pet.feature.home.VoiceRuntimeFake
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
class ExtensionVoiceSessionTest {
    @Test fun `browser entry finishes the handoff wait but retains the task until reply and playback`() = runTest {
        val coordinator = UserAssistanceCoordinator()
        val pending = async(start = CoroutineStart.UNDISPATCHED) {
            coordinator.ask("Sign in", true, null, emptyList(), AssistanceMode.EXTERNAL, "original")
        }
        val finalReply = CompletableDeferred<String>()
        val voice = VoiceRuntimeFake("")
        var acknowledged = 0
        ExtensionVoiceSession(voice, { Contract.OK }, { error("No new reservation") }, { error("No new task") },
            { assertEquals("original", it); pending.await(); finalReply.await() }, {}, coordinator,
            onSpoken = { acknowledged++ }).use { session ->
            assertEquals(Contract.BROWSER, session.request(Contract.PREPARE, "").status)
            session.request(Contract.PROMPT, "Open phone")
            val entered = async { session.request(Contract.WAIT_FOR_BROWSER, "") }
            runCurrent()
            assertFalse(entered.isCompleted)
            val id = checkNotNull(coordinator.request.value).id
            assertTrue(coordinator.enterBrowser(id))
            assertEquals(Contract.OK, entered.await().status)
            val continued = async { session.request(Contract.CONTINUE, "") }
            runCurrent()
            assertTrue(coordinator.respond(id, UserAssistanceAnswer("completed")))
            pending.await()
            runCurrent()
            assertFalse(continued.isCompleted)
            assertEquals(0, acknowledged)
            finalReply.complete("Original reply")
            val reply = continued.await()
            assertEquals("Original reply", reply.text)
            session.request(Contract.SPEAK, reply.text)
            assertEquals(1, acknowledged)
            assertEquals(listOf("Open phone", "Original reply"), voice.spokenTexts)
        }
    }

    @Test fun `browser resolution before entry wait does not leave the reply stranded`() = runTest {
        val coordinator = UserAssistanceCoordinator()
        val pending = async(start = CoroutineStart.UNDISPATCHED) {
            coordinator.ask("Sign in", true, null, emptyList(), AssistanceMode.EXTERNAL, "original")
        }
        ExtensionVoiceSession(VoiceRuntimeFake(""), { Contract.OK }, { error("No new reservation") },
            { error("No new task") }, { pending.await(); "Done" }, {}, coordinator).use { session ->
            session.request(Contract.PREPARE, "")
            session.request(Contract.PROMPT, "Open phone")
            coordinator.respond(checkNotNull(coordinator.request.value).id, UserAssistanceAnswer("cancelled"))
            pending.await()
            assertEquals(Contract.OK, session.request(Contract.WAIT_FOR_BROWSER, "").status)
            assertEquals("Done", session.request(Contract.CONTINUE, "").text)
        }
    }

    @Test fun `browser rewake repeats before takeover but stays quiet after entry without a new task`() = runTest {
        val coordinator = UserAssistanceCoordinator()
        val pending = async(start = CoroutineStart.UNDISPATCHED) {
            coordinator.ask("Sign in", true, null, emptyList(), AssistanceMode.EXTERNAL, "original")
        }
        val voice = VoiceRuntimeFake("")
        repeat(3) { index ->
            if (index == 2) assertTrue(coordinator.enterBrowser(checkNotNull(coordinator.request.value).id))
            ExtensionVoiceSession(voice, { Contract.OK }, { error("No reservation") }, { error("No new task") },
                { pending.await(); "Done" }, {}, coordinator).use {
                assertEquals(Contract.BROWSER, it.request(Contract.PREPARE, "").status)
                assertEquals(Contract.OK, it.request(Contract.PROMPT, "Open phone").status)
            }
        }
        assertEquals(listOf("Open phone", "Open phone"), voice.spokenTexts)
        assertEquals(0, voice.listenCount)
        assertEquals("timed_out", pending.await().outcome)
        assertEquals(600_000L, testScheduler.currentTime)
    }

    @Test fun `browser rewake does not restart the three minute entry deadline`() = runTest {
        val coordinator = UserAssistanceCoordinator()
        val pending = async(start = CoroutineStart.UNDISPATCHED) {
            coordinator.ask("Sign in", true, null, emptyList(), AssistanceMode.EXTERNAL, "original")
        }
        kotlinx.coroutines.delay(179_000)
        ExtensionVoiceSession(VoiceRuntimeFake(""), { Contract.OK }, { error("No reservation") }, { error("No new task") },
            { pending.await(); null }, {}, coordinator).use {
            assertEquals(Contract.BROWSER, it.request(Contract.PREPARE, "").status)
            it.request(Contract.PROMPT, "Open phone")
            assertEquals(Contract.OK, it.request(Contract.WAIT_FOR_BROWSER, "").status)
            assertEquals("timed_out", pending.await().outcome)
            assertEquals(180_000L, testScheduler.currentTime)
        }
    }

    @Test fun `long external answers continue the original task with a truncated answer`() = runTest {
        val coordinator = UserAssistanceCoordinator()
        val pending = async(start = CoroutineStart.UNDISPATCHED) {
            coordinator.ask("Details?", false, null, emptyList(), AssistanceMode.EXTERNAL, "original")
        }
        ExtensionVoiceSession(VoiceRuntimeFake("x".repeat(3_000)), { Contract.OK },
            { error("No reservation") }, { error("No new task") }, { pending.await().answer }, {}, coordinator).use {
            it.request(Contract.PREPARE, "")
            it.request(Contract.PROMPT, "")
            val text = it.request(Contract.LISTEN, "").text
            assertEquals("x".repeat(2_000), it.request(Contract.CONTINUE, text).text)
        }
    }

    @Test fun `initial silence still plays pending reports instead of entering the retry path`() = runTest {
        val base = VoiceRuntimeFake("")
        val voice = object : VoiceRuntime by base {
            override val state = MutableStateFlow(VoiceRuntimeState(retryableRecognition = true))
            override fun startListening(onFinalTranscript: (String) -> Unit, onNoResult: () -> Unit, manualEndpoint: Boolean) = onNoResult()
        }
        ExtensionVoiceSession(voice, { Contract.OK }, { AutoCloseable {} },
            { assertEquals("", it); "report" }, { "Pending update" }, {}, reportsReady = { true }).use {
            it.request(Contract.PREPARE, "")
            it.request(Contract.ACKNOWLEDGE, "")
            assertEquals(Contract.REPORT_READY, it.request(Contract.LISTEN, "").status)
            assertEquals("Pending update", it.request(Contract.REPLY, "").text)
            assertFalse(SpeechPurpose.RECOGNITION_RETRY in base.speechPurposes)
        }
    }

    @Test fun `phone completion stops prompt or capture and keeps the original reply reachable`() = runTest {
        for (duringPrompt in listOf(true, false)) {
            val coordinator = UserAssistanceCoordinator()
            val pending = async(start = CoroutineStart.UNDISPATCHED) {
                coordinator.ask("Which city?", false, null, emptyList(), AssistanceMode.EXTERNAL, "original")
            }
            val base = VoiceRuntimeFake("", autoCompleteSpeech = !duringPrompt)
            var stoppedInput = false
            val voice = object : VoiceRuntime by base {
                override fun startListening(onFinalTranscript: (String) -> Unit, onNoResult: () -> Unit, manualEndpoint: Boolean) = Unit
                override fun stopListening() { stoppedInput = true }
            }
            val session = ExtensionVoiceSession(voice, { Contract.OK }, { error("No reservation") },
                { error("No new task") }, { pending.await(); "Final answer" }, {}, coordinator)
            session.use {
                assertEquals(Contract.QUESTION, it.request(Contract.PREPARE, "").status)
                if (!duringPrompt) it.request(Contract.PROMPT, "")
                val operation = async { it.request(if (duringPrompt) Contract.PROMPT else Contract.LISTEN, "") }
                runCurrent()
                val id = checkNotNull(coordinator.request.value).id
                coordinator.respond(id, UserAssistanceAnswer("completed", "Hangzhou"))
                assertEquals(Contract.ASSISTANCE_RESOLVED, operation.await().status)
                if (duringPrompt) assertEquals(1, base.stopSpeakingCount) else assertTrue(stoppedInput)
                assertEquals("Final answer", it.request(Contract.CONTINUE, "").text)
            }
        }
    }

    @Test fun `resolved before prompt does not play obsolete speech`() = runTest {
        val coordinator = UserAssistanceCoordinator()
        val pending = async(start = CoroutineStart.UNDISPATCHED) {
            coordinator.ask("Which city?", false, null, emptyList(), AssistanceMode.EXTERNAL, "original")
        }
        val voice = VoiceRuntimeFake("")
        ExtensionVoiceSession(voice, { Contract.OK }, { error("No reservation") }, { error("No new task") },
            { pending.await(); "Done" }, {}, coordinator).use {
            it.request(Contract.PREPARE, "")
            coordinator.respond(checkNotNull(coordinator.request.value).id, UserAssistanceAnswer("completed", "Hangzhou"))
            pending.await()
            assertEquals(Contract.ASSISTANCE_RESOLVED, it.request(Contract.PROMPT, "").status)
            assertTrue(voice.spokenTexts.isEmpty())
            assertEquals("Done", it.request(Contract.CONTINUE, "").text)
        }
    }

    @Test fun `retryable recognition is exposed without choosing an automatic retry`() = runTest {
        val coordinator = UserAssistanceCoordinator()
        val pending = async(start = CoroutineStart.UNDISPATCHED) {
            coordinator.ask("Which city?", false, null, emptyList(), AssistanceMode.EXTERNAL, "original")
        }
        val base = VoiceRuntimeFake("")
        val voice = object : VoiceRuntime by base {
            override val state = MutableStateFlow(VoiceRuntimeState(errorMessage = "No match", retryableRecognition = true))
            override fun startListening(onFinalTranscript: (String) -> Unit, onNoResult: () -> Unit, manualEndpoint: Boolean) = onNoResult()
        }
        ExtensionVoiceSession(voice, { Contract.OK }, { error("No reservation") }, { error("No new task") },
            { null }, {}, coordinator).use {
            it.request(Contract.PREPARE, "")
            it.request(Contract.PROMPT, "")
            assertEquals(Contract.RECOGNITION_RETRYABLE, it.request(Contract.LISTEN, "").status)
            assertEquals(listOf(SpeechPurpose.INPUT_PROMPT), base.speechPurposes)
            it.request(Contract.RETRY_INPUT, "")
            assertEquals(SpeechPurpose.RECOGNITION_RETRY, base.speechPurposes.last())
        }
        pending.cancelAndJoin()
    }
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
