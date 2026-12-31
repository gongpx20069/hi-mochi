package com.example.mochi_pet.platform.channels

import android.app.Application
import com.example.mochi_pet.MochiApplication
import com.example.mochi_pet.core.agent.PendingReport
import com.example.mochi_pet.core.channels.ConversationTaskStore
import com.example.mochi_pet.core.channels.FollowUpUpdate
import com.example.mochi_pet.core.browser.AssistanceMode
import com.example.mochi_pet.core.browser.UserAssistanceCoordinator
import com.example.mochi_pet.core.voice.SpeechPlaybackResult
import com.example.mochi_pet.core.voice.SpeechPurpose
import com.example.mochi_pet.core.voice.VoiceRuntime
import com.example.mochi_pet.feature.home.VoiceRuntimeFake
import com.example.mochi_pet.platform.voice.ExtensionVoiceSession
import com.example.mochi_extension.VoiceSessionContract as Contract
import java.lang.reflect.Proxy
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.test.runTest
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
class ConversationReportDeliveryTest {
    @Test fun `rewoken voice connection acknowledges the original task versions only after successful playback`() = runTest {
        for (playback in SpeechPlaybackResult.entries) {
            val runtime = ConversationRuntime(MochiApplication(), backgroundScope, unused(), unused())
            val report = PendingReport(listOf(FollowUpUpdate("previous", "Original query", "Which city?", 42)))
            val coordinator = UserAssistanceCoordinator()
            val original = async(start = CoroutineStart.UNDISPATCHED) {
                coordinator.ask("Which city?", false, null, emptyList(), AssistanceMode.EXTERNAL, "original")
                runtime.recordExternalReport("original", report)
                "Final answer"
            }
            var acknowledgements = 0
            fun connection(): ExtensionVoiceSession {
                var versions: List<com.example.mochi_pet.core.agent.UpdateVersion>? = null
                val voice = object : VoiceRuntime by VoiceRuntimeFake("London") {
                    override fun speak(
                        text: String, purpose: SpeechPurpose, previewVoiceId: String?, previewProfileId: String?,
                        onCompleted: (SpeechPlaybackResult) -> Unit,
                    ) {
                        onCompleted(if (purpose == SpeechPurpose.REPLY) playback else SpeechPlaybackResult.COMPLETED)
                    }
                }
                return ExtensionVoiceSession(voice, { Contract.OK }, { error("No reservation") }, { error("No new task") },
                    { id ->
                        assertEquals("original", id)
                        original.await().also { versions = runtime.takeExternalReportVersions(id) }
                    }, {}, coordinator, onSpoken = {
                        assertEquals(report.versions, versions)
                        acknowledgements++
                    })
            }
            connection().use { assertEquals(Contract.QUESTION, it.request(Contract.PREPARE, "").status) }
            assertFalse(original.isCompleted)
            connection().use {
                assertEquals(Contract.QUESTION, it.request(Contract.PREPARE, "").status)
                it.request(Contract.PROMPT, "")
                val answer = it.request(Contract.LISTEN, "").text
                val reply = it.request(Contract.CONTINUE, answer).text
                assertEquals("Final answer", reply)
                assertEquals(0, acknowledgements)
                it.request(Contract.SPEAK, reply)
                assertEquals(if (playback == SpeechPlaybackResult.COMPLETED) 1 else 0, acknowledgements)
            }
        }
    }

    @Test fun `completed task versions survive the submitting connection and cannot be claimed by another task`() = runTest {
        val runtime = ConversationRuntime(MochiApplication(), backgroundScope, unused(), unused())
        val report = PendingReport(listOf(FollowUpUpdate("previous", "Original query", "Which city?", 42)))
        runtime.recordExternalReport("original-task", report)
        assertNull(runtime.takeExternalReportVersions("different-task"))
        assertEquals(report.versions, runtime.takeExternalReportVersions("original-task"))
        assertNull(runtime.takeExternalReportVersions("original-task"))
        runtime.recordExternalReport("next-task", report.copy(tasks = listOf(
            FollowUpUpdate("previous", "Original query", "Which dates?", 43),
        )))
        assertNull(runtime.takeExternalReportVersions("original-task"))
        assertEquals(43L, runtime.takeExternalReportVersions("next-task")!!.single().revision)
        runtime.recordExternalReport("without-reports", null)
        assertNull(runtime.takeExternalReportVersions("without-reports"))
    }

    @Suppress("UNCHECKED_CAST")
    private inline fun <reified T> unused(): T =
        Proxy.newProxyInstance(T::class.java.classLoader, arrayOf(T::class.java)) { _, method, _ ->
            if (T::class.java == ConversationTaskStore::class.java && method.name == "getTasks") emptyFlow<Nothing>()
            else error("Unexpected ${method.name}")
        } as T
}
