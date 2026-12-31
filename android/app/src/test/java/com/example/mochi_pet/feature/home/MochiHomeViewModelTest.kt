package com.example.mochi_pet.feature.home

import com.example.mochi_pet.core.agent.AgentRunRequest

import androidx.lifecycle.SavedStateHandle
import com.example.mochi_pet.core.agent.AgentReply
import com.example.mochi_pet.core.agent.AgentRunner
import com.example.mochi_pet.core.agent.llm.OpenAiProviderConfig
import com.example.mochi_pet.core.agent.llm.ProviderNetworkException
import com.example.mochi_pet.core.database.PlannerStore
import com.example.mochi_pet.core.model.CalendarEvent
import com.example.mochi_pet.core.model.CalendarEventDraft
import com.example.mochi_pet.core.model.MochiTodo
import com.example.mochi_pet.core.model.MochiTodoDraft
import com.example.mochi_pet.core.model.MochiSurface
import com.example.mochi_pet.core.model.TodoPriority
import com.example.mochi_pet.core.model.TodoStatus
import com.example.mochi_pet.core.navigation.MochiNavigationIntent
import com.example.mochi_pet.core.navigation.NavigationDecision
import com.example.mochi_pet.core.navigation.UiDirective
import com.example.mochi_pet.core.navigation.UiDirectiveSink
import com.example.mochi_pet.core.navigation.NavigateMochiUiTool
import com.example.mochi_pet.core.navigation.NavigationPolicy
import com.example.mochi_pet.core.presentation.CardAction
import com.example.mochi_pet.core.presentation.CardActionType
import com.example.mochi_pet.core.presentation.CardItem
import com.example.mochi_pet.core.presentation.CardPlacement
import com.example.mochi_pet.core.presentation.CardPresentation
import com.example.mochi_pet.core.presentation.CardType
import com.example.mochi_pet.core.settings.ProviderSettingsInput
import com.example.mochi_pet.core.settings.ProviderSettingsRepository
import com.example.mochi_pet.core.settings.ProviderSettingsSummary
import com.example.mochi_pet.core.weather.CurrentWeather
import com.example.mochi_pet.core.weather.WeatherRepository
import com.example.mochi_pet.core.update.ApkDownload
import com.example.mochi_pet.core.update.ExtensionApk
import com.example.mochi_pet.core.agentlink.AgentLinkUiAction
import com.example.mochi_pet.core.voice.VoiceRuntime
import com.example.mochi_pet.core.voice.SpeechPlaybackResult
import com.example.mochi_pet.core.voice.SpeechPurpose
import com.example.mochi_pet.core.voice.SpeechVoice
import com.example.mochi_pet.core.browser.AssistanceMode
import com.example.mochi_pet.core.browser.UserAssistanceAnswer
import com.example.mochi_pet.core.browser.UserAssistanceCoordinator
import com.example.mochi_pet.core.agentlink.AgentLinkResultState
import com.example.mochi_pet.core.agentlink.ResultsFake
import com.example.mochi_pet.core.agentlink.followed
import com.example.mochi_pet.core.agentlink.receipt
import com.example.mochi_pet.core.voice.IFLYTEK_BASIC_VOICES
import com.example.mochi_pet.core.settings.SpeechProvider
import com.example.mochi_pet.core.settings.SpeechSettingsRepository
import com.example.mochi_pet.core.settings.SpeechSettingsSummary
import com.example.mochi_pet.core.settings.SpeechSettingsInput
import com.example.mochi_pet.core.settings.SpeechRuntimeConfig
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.async
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext
import com.example.mochi_pet.core.voice.VoiceRuntimeState
import com.example.mochi_pet.core.wake.WakeCaptureStatus
import com.example.mochi_pet.core.wake.WakeKeyword
import com.example.mochi_pet.core.wake.WakeRuntime
import com.example.mochi_pet.core.wake.WakeRuntimeState
import java.time.Clock
import java.io.InterruptedIOException
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.util.Locale
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class MochiHomeViewModelTest {
    @Test fun `returning from headset setup leaves the tool catalog untouched`() {
        val model = MochiHomeViewModel(
            plannerStore = PlannerStoreFake(),
            ioDispatcher = Dispatchers.Unconfined, mainDispatcher = Dispatchers.Unconfined,
        )
        model.openExtension(com.example.mochi_pet.core.extensions.ExtensionActivityTarget(
            com.example.mochi_extension.HeadsetContract.PACKAGE, "com.example.mochi_headset.HeadsetSetupActivity",
        ))
        model.consumeExtensionActivityTarget()
        val before = model.toolsState.value
        model.completeExtensionSetup(com.example.mochi_extension.HeadsetContract.PACKAGE, true)
        assertEquals(before, model.toolsState.value)
    }

    @Test fun `app reports restore companion focus and deliver replies without duplicating saved history`() {
        val voice = VoiceRuntimeFake("")
        val model = MochiHomeViewModel(
            plannerStore = PlannerStoreFake(), voiceRuntime = voice,
            ioDispatcher = Dispatchers.Unconfined, mainDispatcher = Dispatchers.Unconfined,
        )
        model.navigate(MochiNavigationIntent.ShowConversation)
        val report = com.example.mochi_pet.platform.channels.AppControlReport(
            MochiSurface.Face, focusMode = true, text = "Done", followUp = false, pendingReport = null,
        )
        model.presentAppReport(report)
        assertEquals(MochiSurface.Face, model.surface.value)
        assertTrue(model.focusMode.value)
        assertEquals(listOf("Done"), voice.spokenTexts)
        model.presentAppReport(report.copy(text = "Interrupted"))
        assertEquals(MochiSurface.Face, model.surface.value)
        assertTrue(model.focusMode.value)
        assertEquals(listOf("Done", "Interrupted"), voice.spokenTexts)

        val chat = report.copy(surface = MochiSurface.Conversation, focusMode = false)
        model.presentAppReport(chat.copy(text = "Interrupted"))
        assertEquals(MochiSurface.Conversation, model.surface.value)
        assertFalse(model.focusMode.value)
        val history = model.conversationState.value.messages
        model.presentAppReport(chat)
        assertEquals(history, model.conversationState.value.messages)
        assertEquals(listOf("Done", "Interrupted", "Interrupted", "Done"), voice.spokenTexts)
    }

    @Test fun `automatic browser keeps wake capture open but manual browsing and takeover close it`() {
        val browser = com.example.mochi_pet.platform.browser.AgentBrowserUiState(active = true)
        val wake = WakeRuntimeFake()
        val model = dictationViewModel(HoldingVoiceRuntimeFake(), wake)
        model.setCompanionVisible(!browserBlocksCompanionCapture(browser))
        assertTrue(wake.allowed)
        for (interactive in listOf(browser.copy(manual = true), browser.copy(userControl = true))) {
            model.setCompanionVisible(!browserBlocksCompanionCapture(interactive))
            assertFalse(wake.allowed)
        }
        model.setCompanionVisible(!browserBlocksCompanionCapture(browser))
        model.onAppVisibilityChanged(false)
        assertFalse(wake.allowed)
    }

    private fun assistanceModel(coordinator: UserAssistanceCoordinator, voice: VoiceRuntime, wake: WakeRuntimeFake) =
        MochiHomeViewModel(
            plannerStore = PlannerStoreFake(), voiceRuntime = voice, wakeRuntime = wake,
            assistanceCoordinator = coordinator, providerSettingsRepository = ProviderSettingsRepositoryFake(),
            reserveLocalInput = { error("Assistance must not start another task") },
            ioDispatcher = Dispatchers.Unconfined, mainDispatcher = Dispatchers.Unconfined,
        ).also { it.setCompanionVisible(true) }

    @Test fun `companion retries silence or no match only once but never retries service failures`() =
        kotlinx.coroutines.runBlocking {
            for (error in listOf(null, "No match", "Network failure")) {
                val retryable = error != "Network failure"
                val coordinator = UserAssistanceCoordinator()
                val base = VoiceRuntimeFake("")
                var listens = 0
                val voice = object : VoiceRuntime by base {
                    override fun startListening(onFinalTranscript: (String) -> Unit, onNoResult: () -> Unit, manualEndpoint: Boolean) {
                        listens++
                        base.state.value = base.state.value.copy(retryableRecognition = retryable,
                            errorMessage = error)
                        onNoResult()
                    }
                }
                val model = assistanceModel(coordinator, voice, WakeRuntimeFake())
                val pending = async(start = CoroutineStart.UNDISPATCHED) {
                    coordinator.ask("When?", false, null, emptyList(), AssistanceMode.COMPANION)
                }
                val id = checkNotNull(coordinator.request.value).id
                model.showAssistance(id, true)
                assertEquals(if (retryable) 2 else 1, listens)
                assertEquals(if (retryable) 1 else 0, base.speechPurposes.count { it == SpeechPurpose.RECOGNITION_RETRY })
                assertFalse(pending.isCompleted)
                assertEquals(AssistanceAudio.IDLE, model.assistanceAudio.value)
                model.answerAssistance(id, UserAssistanceAnswer("cancelled"))
                pending.await()
            }
        }

    @Test fun `answer during retry cue prevents late playback callback from restarting capture`() =
        kotlinx.coroutines.runBlocking {
            val coordinator = UserAssistanceCoordinator()
            val base = VoiceRuntimeFake("", autoCompleteSpeech = false)
            var listens = 0
            val voice = object : VoiceRuntime by base {
                override fun startListening(onFinalTranscript: (String) -> Unit, onNoResult: () -> Unit, manualEndpoint: Boolean) {
                    listens++
                    base.state.value = base.state.value.copy(retryableRecognition = true, errorMessage = "No match")
                    onNoResult()
                }
            }
            val model = assistanceModel(coordinator, voice, WakeRuntimeFake())
            val pending = async(start = CoroutineStart.UNDISPATCHED) {
                coordinator.ask("When?", false, null, listOf("Today"), AssistanceMode.COMPANION)
            }
            val id = checkNotNull(coordinator.request.value).id
            model.showAssistance(id, true)
            base.speechCallbacks.first()(SpeechPlaybackResult.COMPLETED)
            assertEquals(SpeechPurpose.RECOGNITION_RETRY, base.speechPurposes.last())
            model.answerAssistance(id, UserAssistanceAnswer("completed", "Today"))
            base.speechCallbacks.last()(SpeechPlaybackResult.COMPLETED)
            assertEquals(1, listens)
            assertEquals("Today", pending.await().answer)
        }

    @Test fun `companion reads every choice before listening and repeats them on wake without resubmitting`() =
        kotlinx.coroutines.runBlocking {
            val coordinator = UserAssistanceCoordinator()
            val voice = VoiceRuntimeFake(" ", autoCompleteSpeech = false)
            val wake = WakeRuntimeFake()
            val model = assistanceModel(coordinator, voice, wake)
            val result = async(start = CoroutineStart.UNDISPATCHED) {
                coordinator.ask("When?", false, null, listOf("Today", "Tomorrow"), AssistanceMode.COMPANION)
            }
            val id = checkNotNull(coordinator.request.value).id
            model.showAssistance(id, true)
            model.startVoiceInput()
            assertFalse(wake.allowed)
            assertEquals(listOf("When?\n\nToday; Tomorrow."), voice.spokenTexts)
            assertEquals(0, voice.listenCount)
            voice.speechCallbacks.single()(SpeechPlaybackResult.COMPLETED)
            assertEquals(1, voice.listenCount)
            assertTrue(wake.allowed)
            assertFalse(result.isCompleted)
            model.startVoiceInput(acknowledgeWake = true)
            voice.speechCallbacks.last()(SpeechPlaybackResult.COMPLETED)
            assertTrue(wake.allowed)
            assertEquals(2, voice.listenCount)
            voice.transcripts.addLast("  cancel?  ")
            model.startVoiceInput()
            assertEquals(List(3) { "When?\n\nToday; Tomorrow." }, voice.spokenTexts)
            voice.speechCallbacks.last()(SpeechPlaybackResult.COMPLETED)
            model.answerAssistance(id, UserAssistanceAnswer("completed", "Today"))
            assertEquals(UserAssistanceAnswer("completed", "  cancel?  "), result.await())
            assertTrue(wake.allowed)
        }

    @Test fun `companion free text questions and chat choice questions keep their original prompt`() =
        kotlinx.coroutines.runBlocking {
            for (mode in listOf(AssistanceMode.COMPANION, AssistanceMode.SCREEN)) {
                val coordinator = UserAssistanceCoordinator()
                val voice = VoiceRuntimeFake("", autoCompleteSpeech = false)
                val model = assistanceModel(coordinator, voice, WakeRuntimeFake())
                val result = async(start = CoroutineStart.UNDISPATCHED) {
                    coordinator.ask("When?", false, null,
                        if (mode == AssistanceMode.SCREEN) listOf("Today", "Tomorrow") else emptyList(), mode)
                }
                val id = checkNotNull(coordinator.request.value).id
                model.showAssistance(id, true)
                assertEquals(listOf("When?"), voice.spokenTexts)
                model.answerAssistance(id, UserAssistanceAnswer("cancelled"))
                result.await()
            }
        }

    @Test fun `screen dictation only fills a draft and late recognition loses to a button`() =
        kotlinx.coroutines.runBlocking {
            val coordinator = UserAssistanceCoordinator()
            val voice = HoldingVoiceRuntimeFake()
            val model = assistanceModel(coordinator, voice, WakeRuntimeFake())
            val result = async(start = CoroutineStart.UNDISPATCHED) {
                coordinator.ask("When?", false, null, listOf("Today"))
            }
            val id = checkNotNull(coordinator.request.value).id
            model.showAssistance(id, true)
            assertNull(voice.transcript)
            var draft = ""
            model.toggleAssistanceVoice(id) { draft = it }
            checkNotNull(voice.transcript)("Tomorrow")
            assertEquals("Tomorrow", draft)
            assertFalse(result.isCompleted)
            model.toggleAssistanceVoice(id) { draft = it }
            model.answerAssistance(id, UserAssistanceAnswer("completed", "Today"))
            checkNotNull(voice.transcript)("Late")
            assertEquals("Tomorrow", draft)
            assertEquals("Today", result.await().answer)
            assertFalse(voice.state.value.isListening)
        }

    @Test fun `hiding invalidates delayed speech and expiring a question stops its recognition`() =
        kotlinx.coroutines.runBlocking {
            val coordinator = UserAssistanceCoordinator()
            val voice = HoldingVoiceRuntimeFake()
            val wake = WakeRuntimeFake().apply { holdPause = true }
            val model = assistanceModel(coordinator, voice, wake)
            val result = async(start = CoroutineStart.UNDISPATCHED) {
                coordinator.ask("When?", false, null, emptyList(), AssistanceMode.COMPANION)
            }
            val id = checkNotNull(coordinator.request.value).id
            model.showAssistance(id, true)
            model.hideAssistance(id)
            checkNotNull(wake.paused)()
            assertNull(voice.transcript)
            wake.holdPause = false
            model.showAssistance(id, true)
            model.startVoiceInput()
            assertTrue(voice.state.value.isListening)
            result.cancel()
            result.join()
            assertFalse(voice.state.value.isListening)
            checkNotNull(voice.transcript)("Too late")
            assertNull(coordinator.request.value)
        }

    @Test fun `external questions and browser requests never start host recognition`() =
        kotlinx.coroutines.runBlocking {
            val coordinator = UserAssistanceCoordinator()
            val voice = VoiceRuntimeFake("Not an answer")
            val wake = WakeRuntimeFake()
            val model = assistanceModel(coordinator, voice, wake)
            for (mode in listOf(AssistanceMode.EXTERNAL, AssistanceMode.COMPANION)) {
                val result = async(start = CoroutineStart.UNDISPATCHED) {
                    coordinator.ask("Continue?", mode == AssistanceMode.COMPANION, null, emptyList(), mode)
                }
                val id = checkNotNull(coordinator.request.value).id
                model.showAssistance(id, true)
                model.startVoiceInput(acknowledgeWake = true)
                model.toggleAssistanceVoice(id) { error("Unexpected draft") }
                assertEquals(mode == AssistanceMode.COMPANION, wake.allowed)
                assertEquals(0, voice.listenCount)
                if (mode == AssistanceMode.EXTERNAL) assertTrue(voice.spokenTexts.isEmpty())
                else {
                    assertEquals(listOf("Continue?", "Continue?"), voice.spokenTexts)
                    val browser = com.example.mochi_pet.platform.browser.AgentBrowserUiState(active = true, userControl = true)
                    assertFalse(browserBlocksCompanionCapture(browser, coordinator.request.value))
                    assertTrue(coordinator.enterBrowser(id))
                    assertTrue(browserBlocksCompanionCapture(browser, coordinator.request.value))
                    assertFalse(wake.allowed)
                    model.startVoiceInput(acknowledgeWake = true)
                    assertEquals(2, voice.spokenTexts.size)
                    assertEquals(0, voice.listenCount)
                }
                model.answerAssistance(id, UserAssistanceAnswer("completed", "OK"))
                assertEquals("OK", result.await().answer)
            }
        }

    @Test fun `companion answers and chat dictated drafts truncate long transcripts without an error`() =
        kotlinx.coroutines.runBlocking {
            for (mode in listOf(AssistanceMode.COMPANION, AssistanceMode.SCREEN)) {
                val coordinator = UserAssistanceCoordinator()
                val voice = VoiceRuntimeFake("detail ".repeat(400))
                val model = assistanceModel(coordinator, voice, WakeRuntimeFake())
                val waiting = async(start = CoroutineStart.UNDISPATCHED) {
                    coordinator.ask("Details?", false, null, emptyList(), mode)
                }
                val id = checkNotNull(coordinator.request.value).id
                model.showAssistance(id, true)
                if (mode == AssistanceMode.SCREEN) {
                    var draft = ""
                    model.toggleAssistanceVoice(id) { draft = it }
                    assertEquals("detail ".repeat(400).take(2_000), draft)
                    assertFalse(waiting.isCompleted)
                    model.answerAssistance(id, UserAssistanceAnswer("completed", draft))
                }
                assertEquals("detail ".repeat(400).take(2_000), waiting.await().answer)
                assertNull(model.assistanceFeedback.value)
            }
        }

    @Test fun `wake listening reserves local priority immediately and releases on silence or exit`() {
        for (exit in listOf("silence", "stop", "background", "blank", "permission")) {
            var reservations = 0
            val voice = HoldingVoiceRuntimeFake()
            val model = MochiHomeViewModel(
                plannerStore = PlannerStoreFake(), voiceRuntime = voice, wakeRuntime = WakeRuntimeFake(),
                reserveLocalInput = { reservations++; AutoCloseable { reservations-- } },
                ioDispatcher = Dispatchers.Unconfined, mainDispatcher = Dispatchers.Unconfined,
            )
            model.setCompanionVisible(true)
            model.startVoiceInput(acknowledgeWake = true)
            assertEquals(1, reservations)
            assertTrue(voice.state.value.isListening)
            assertEquals(ChatPipelineStage.LISTENING, model.pipelineState.value.stage)
            when (exit) {
                "silence" -> voice.noResult!!.invoke()
                "stop" -> model.stopVoiceInput()
                "background" -> model.onAppVisibilityChanged(false)
                "blank" -> voice.transcript!!.invoke(" ")
                "permission" -> model.reportMicrophonePermissionDenied()
            }
            assertEquals(exit, 0, reservations)
            if (exit == "blank") assertEquals(ChatPipelineStage.IDLE, model.pipelineState.value.stage)
        }
    }

    @Test fun `follow up listening owns its reservation independently of the completed transcript`() {
        var reservations = 0
        val voice = HoldingVoiceRuntimeFake()
        val model = MochiHomeViewModel(
            plannerStore = PlannerStoreFake(), voiceRuntime = voice, wakeRuntime = WakeRuntimeFake(),
            providerSettingsRepository = ProviderSettingsRepositoryFake(),
            agentRunnerBuilder = { _, _, _ -> AgentRunner { AgentReply("Done") } },
            reserveLocalInput = { reservations++; AutoCloseable { reservations-- } },
            ioDispatcher = Dispatchers.Unconfined, mainDispatcher = Dispatchers.Unconfined,
        )
        model.startVoiceInput()
        val oldSilence = checkNotNull(voice.noResult)
        voice.transcript!!.invoke("Question")
        oldSilence()
        assertEquals(1, reservations)
        assertEquals(ChatPipelineStage.LISTENING, model.pipelineState.value.stage)
        voice.noResult!!.invoke()
        assertEquals(0, reservations)
    }

    @Test fun `late callbacks cannot release the newer voice reservation`() {
        var reservations = 0
        val voice = HoldingVoiceRuntimeFake()
        val wake = WakeRuntimeFake()
        val model = MochiHomeViewModel(
            plannerStore = PlannerStoreFake(), voiceRuntime = voice, wakeRuntime = wake,
            reserveLocalInput = { reservations++; AutoCloseable { reservations-- } },
            ioDispatcher = Dispatchers.Unconfined, mainDispatcher = Dispatchers.Unconfined,
        )
        model.startVoiceInput()
        val oldSilence = checkNotNull(voice.noResult)
        val oldTranscript = checkNotNull(voice.transcript)
        model.startVoiceInput()
        oldSilence()
        oldTranscript("Stale request")
        assertEquals(1, reservations)
        assertEquals(ChatPipelineStage.LISTENING, model.pipelineState.value.stage)
        model.stopVoiceInput()
        assertEquals(0, reservations)

        wake.holdPause = true
        model.startVoiceInput(acknowledgeWake = true)
        val paused = checkNotNull(wake.paused)
        assertEquals(1, reservations)
        model.setCompanionVisible(false)
        paused()
        assertEquals(0, reservations)
        assertEquals(ChatPipelineStage.IDLE, model.pipelineState.value.stage)
    }

    @Test fun `appearance changes preserve voice playback task ownership and the composer draft`() = kotlinx.coroutines.runBlocking {
        val settings = com.example.mochi_pet.core.settings.DataStoreAgentSettingsRepository(
            com.example.mochi_pet.core.settings.SpeechPreferencesDataStore())
        val reply = CompletableDeferred<AgentReply>()
        val voice = VoiceRuntimeFake("Question", autoCompleteSpeech = false)
        val model = MochiHomeViewModel(
            plannerStore = PlannerStoreFake(), agentSettingsRepository = settings,
            providerSettingsRepository = ProviderSettingsRepositoryFake(),
            agentRunnerBuilder = { _, _, _ -> AgentRunner { reply.await() } },
            voiceRuntime = voice, wakeRuntime = WakeRuntimeFake(),
            ioDispatcher = Dispatchers.Unconfined, mainDispatcher = Dispatchers.Unconfined,
        )
        model.startVoiceInput()
        model.updateConversationDraft("Keep my draft")
        val stage = model.pipelineState.value
        val surface = model.surface.value
        model.setAppearance(com.example.mochi_pet.core.settings.AppAppearance.LIGHT)
        assertEquals(stage, model.pipelineState.value)
        assertEquals(surface, model.surface.value)
        assertTrue(model.conversationState.value.isSending)
        assertEquals("Keep my draft", model.conversationState.value.draft)
        assertEquals(com.example.mochi_pet.core.settings.AppAppearance.LIGHT, settings.load().appearance)
        reply.complete(AgentReply("Answer"))
        model.setAppearance(com.example.mochi_pet.core.settings.AppAppearance.SYSTEM)
        assertEquals(ChatPipelineStage.SPEAKING, model.pipelineState.value.stage)
        voice.speechCallbacks.single()(SpeechPlaybackResult.COMPLETED)
        assertEquals(2, voice.listenCount)
    }

    @Test fun `overlay save failure preserves enabled preference and serializes repeated clicks`() = kotlinx.coroutines.runBlocking {
        val base = com.example.mochi_pet.core.settings.DataStoreAgentSettingsRepository(
            com.example.mochi_pet.core.settings.SpeechPreferencesDataStore())
        val saving = CompletableDeferred<Unit>()
        var attempts = 0
        val settings = object : com.example.mochi_pet.core.settings.AgentSettingsRepository by base {
            override suspend fun setTaskOverlayEnabled(enabled: Boolean): com.example.mochi_pet.core.settings.AgentSettings {
                attempts++
                saving.await()
                throw java.io.IOException("Synthetic write failure")
            }
        }
        val model = MochiHomeViewModel(plannerStore = PlannerStoreFake(), agentSettingsRepository = settings,
            ioDispatcher = Dispatchers.Unconfined, mainDispatcher = Dispatchers.Unconfined)
        model.updateConversationDraft("Keep my draft")
        model.setTaskOverlayEnabled(false)
        model.setTaskOverlayEnabled(false)
        assertEquals(1, attempts)
        assertTrue(model.agentSettingsState.value.isSavingTaskOverlay)
        saving.complete(Unit)
        assertFalse(model.agentSettingsState.value.isSavingTaskOverlay)
        assertTrue(model.agentSettingsState.value.settings.taskOverlayEnabled)
        assertEquals("Could not save background task overlay settings.", model.agentSettingsState.value.feedback)
        assertEquals("Keep my draft", model.conversationState.value.draft)
    }

    @Test fun `appearance saves serialize clicks and restore previous choice on storage failure`() = kotlinx.coroutines.runBlocking {
        val base = com.example.mochi_pet.core.settings.DataStoreAgentSettingsRepository(
            com.example.mochi_pet.core.settings.SpeechPreferencesDataStore())
        val saving = CompletableDeferred<Unit>()
        val settings = object : com.example.mochi_pet.core.settings.AgentSettingsRepository by base {
            override suspend fun setAppearance(appearance: com.example.mochi_pet.core.settings.AppAppearance):
                com.example.mochi_pet.core.settings.AgentSettings {
                saving.await()
                throw java.io.IOException("Synthetic write failure")
            }
        }
        val model = MochiHomeViewModel(plannerStore = PlannerStoreFake(), agentSettingsRepository = settings,
            ioDispatcher = Dispatchers.Unconfined, mainDispatcher = Dispatchers.Unconfined)
        model.setAppearance(com.example.mochi_pet.core.settings.AppAppearance.LIGHT)
        assertTrue(model.agentSettingsState.value.isSavingAppearance)
        model.setAppearance(com.example.mochi_pet.core.settings.AppAppearance.SYSTEM)
        assertEquals(com.example.mochi_pet.core.settings.AppAppearance.LIGHT, model.agentSettingsState.value.settings.appearance)
        saving.complete(Unit)
        assertFalse(model.agentSettingsState.value.isSavingAppearance)
        assertEquals(com.example.mochi_pet.core.settings.AppAppearance.DARK, model.agentSettingsState.value.settings.appearance)
        assertEquals("Could not save appearance. The previous choice was restored.", model.agentSettingsState.value.feedback)
    }

    @Test fun `submission bridges listening and execution through queued without an idle gap`() =
        kotlinx.coroutines.runBlocking {
            val pipeline = ChatPipelinePresentation()
            val displayed = mutableListOf<ChatPipelineUiState>()
            val collector = launch(Dispatchers.Unconfined) { pipeline.state.collect { displayed += it } }
            pipeline.updateExecution(null, null)
            pipeline.updateLocal(ChatPipelineUiState(ChatPipelineStage.LISTENING))
            pipeline.submissionStarted()
            assertEquals(ChatPipelineUiState(ChatPipelineStage.QUEUED, "Submitting request"), pipeline.state.value)
            pipeline.submissionAccepted("next")
            pipeline.updateExecution(null, null)
            pipeline.updateLocal(ChatPipelineUiState())
            pipeline.updateExecution(null, null, pending = true, taskIds = setOf("next"))
            assertEquals(ChatPipelineUiState(ChatPipelineStage.QUEUED), pipeline.state.value)
            pipeline.updateExecution("next", null, pending = true, taskIds = setOf("next"))
            assertEquals(ChatPipelineStage.SKILLING, pipeline.state.value.stage)
            pipeline.updateExecution(null, null, taskIds = setOf("next"))
            assertEquals(listOf(ChatPipelineStage.IDLE, ChatPipelineStage.LISTENING, ChatPipelineStage.QUEUED,
                ChatPipelineStage.QUEUED, ChatPipelineStage.SKILLING, ChatPipelineStage.IDLE),
                displayed.map { it.stage })
            collector.cancel()
        }

    @Test fun `another submission does not replace active tool progress even when admission fails`() {
        val pipeline = ChatPipelinePresentation()
        val progress = com.example.mochi_pet.platform.channels.ConversationProgress(
            "running", com.example.mochi_pet.core.agent.AgentPipelineStage.TOOL, "Current tool")
        val tool = ChatPipelineUiState(ChatPipelineStage.TOOL, "Current tool")
        pipeline.updateExecution("running", progress)
        pipeline.submissionStarted()
        assertEquals(tool, pipeline.state.value)
        pipeline.submissionAccepted("waiting")
        assertEquals(tool, pipeline.state.value)
        pipeline.updateExecution("running", progress, pending = true, taskIds = setOf("running", "waiting"))
        pipeline.submissionStarted()
        pipeline.submissionFailed()
        assertEquals(tool, pipeline.state.value)
        pipeline.updateExecution(null, null, pending = true, taskIds = setOf("running", "waiting"))
        assertEquals(ChatPipelineStage.QUEUED, pipeline.state.value.stage)
    }

    @Test fun `voice takes priority over queued work and restores it until the last task terminates`() {
        for (voiceStage in listOf(ChatPipelineStage.LISTENING, ChatPipelineStage.SPEAKING)) {
            val pipeline = ChatPipelinePresentation()
            pipeline.updateLocal(ChatPipelineUiState(voiceStage))
            pipeline.updateExecution(null, null, pending = true, taskIds = setOf("waiting"))
            assertEquals(voiceStage, pipeline.state.value.stage)
            pipeline.updateLocal(ChatPipelineUiState())
            assertEquals(ChatPipelineStage.QUEUED, pipeline.state.value.stage)
            pipeline.updateExecution(null, null, taskIds = setOf("waiting"))
            assertEquals(ChatPipelineStage.IDLE, pipeline.state.value.stage)
        }
    }

    @Test fun `failed admission clears the submitting indicator without waiting for a receipt`() {
        val pipeline = ChatPipelinePresentation()
        pipeline.submissionStarted()
        pipeline.submissionFailed()
        assertEquals(ChatPipelineStage.IDLE, pipeline.state.value.stage)
        pipeline.submissionStarted()
        pipeline.submissionAccepted("retry")
        pipeline.updateExecution("retry", null, pending = true, taskIds = setOf("retry"))
        assertEquals(ChatPipelineStage.SKILLING, pipeline.state.value.stage)
    }

    @Test fun `local speech and listening restore the latest remote tool without another progress event`() =
        kotlinx.coroutines.runBlocking {
            for (voiceStage in listOf(ChatPipelineStage.SPEAKING, ChatPipelineStage.LISTENING)) {
                val pipeline = ChatPipelinePresentation()
                val displayed = mutableListOf<ChatPipelineUiState>()
                val collector = launch(Dispatchers.Unconfined) { pipeline.state.collect { displayed += it } }
                val voice = ChatPipelineUiState(voiceStage)
                pipeline.updateLocal(voice)
                pipeline.updateExecution("local-a", null)
                pipeline.updateExecution("remote-b", com.example.mochi_pet.platform.channels.ConversationProgress(
                    "remote-b", com.example.mochi_pet.core.agent.AgentPipelineStage.TOOL, "Long tool call"))
                assertEquals(voice, pipeline.state.value)
                assertEquals(listOf(ChatPipelineUiState(), voice), displayed)

                pipeline.updateLocal(ChatPipelineUiState())

                val tool = ChatPipelineUiState(ChatPipelineStage.TOOL, "Long tool call")
                assertEquals(tool, pipeline.state.value)
                assertEquals(listOf(ChatPipelineUiState(), voice, tool), displayed)
                collector.cancel()
            }
        }

    @Test fun `execution finishing during local speech returns to idle and ignores stale task progress`() {
        val pipeline = ChatPipelinePresentation()
        val progress = com.example.mochi_pet.platform.channels.ConversationProgress(
            "remote", com.example.mochi_pet.core.agent.AgentPipelineStage.TOOL, "Old tool")
        pipeline.updateExecution("remote", progress)
        pipeline.updateLocal(ChatPipelineUiState(ChatPipelineStage.SPEAKING))
        pipeline.updateExecution(null, progress)
        assertEquals(ChatPipelineStage.SPEAKING, pipeline.state.value.stage)
        pipeline.updateLocal(ChatPipelineUiState())
        assertEquals(ChatPipelineUiState(), pipeline.state.value)
        pipeline.updateExecution("next", progress)
        assertEquals(ChatPipelineUiState(ChatPipelineStage.SKILLING), pipeline.state.value)
    }

    @Test fun `channel runtime preserves typed pipeline stages and rejects progress from another task`() {
        com.example.mochi_pet.core.agent.AgentPipelineStage.entries.forEach { stage ->
            val progress = com.example.mochi_pet.platform.channels.ConversationProgress("current", stage, "Step detail")
            val state = conversationPipelineState("current", progress)
            assertEquals(ChatPipelineStage.valueOf(stage.name), state.stage)
            assertEquals("Step detail", state.detail)
            assertEquals(ChatPipelineUiState(ChatPipelineStage.SKILLING), conversationPipelineState("next", progress))
        }
        assertEquals(ChatPipelineUiState(ChatPipelineStage.SKILLING), conversationPipelineState("current", null))
    }

    @Test fun `automatic channel names reuse the first available number without classifying custom names`() {
        val locale = Locale.getDefault()
        try {
            Locale.setDefault(Locale.ENGLISH)
            val base = com.example.mochi_pet.core.channels.ChannelConnection("wx", "WeChat 1",
                com.example.mochi_pet.core.channels.ChannelKind.WECHAT, "fixture-bot", "fixture-owner")
            val connections = listOf(base, base.copy(id = "wx3", name = "WeChat 3"), base.copy(id = "custom", name = "Personal"))
            assertEquals("WeChat 2", defaultChannelName(base.kind, connections))
            assertEquals("WeChat 1", defaultChannelName(base.kind, connections.drop(1)))
            Locale.setDefault(Locale.SIMPLIFIED_CHINESE)
            assertEquals("微信 2", defaultChannelName(base.kind, listOf(base.copy(name = "微信 1"))))
        } finally { Locale.setDefault(locale) }
    }

    @Test fun `DingTalk failure opens a dismissible alert and retry clears the card error`() = kotlinx.coroutines.runBlocking {
        var connect: suspend () -> com.example.mochi_pet.core.tools.ToolCatalogSummary = {
            throw com.example.mochi_pet.core.mcp.McpAuthenticationException(com.example.mochi_pet.core.tools.DINGTALK_ORG_ACCESS)
        }
        val model = MochiHomeViewModel(plannerStore = PlannerStoreFake(), ioDispatcher = Dispatchers.Unconfined,
            toolCatalogRepository = dingTalkRepository { connect() })
        model.handleDingTalkAction(DingTalkUiAction.Connect)
        assertTrue(model.toolsState.value.showDingTalkConnectionError)
        assertEquals(com.example.mochi_pet.core.tools.DINGTALK_ORG_ACCESS, model.toolsState.value.dingTalkConnectionError)
        assertFalse(model.toolsState.value.connectingDingTalk)
        model.handleDingTalkAction(DingTalkUiAction.DismissConnectionError)
        assertFalse(model.toolsState.value.showDingTalkConnectionError)
        assertEquals(com.example.mochi_pet.core.tools.DINGTALK_ORG_ACCESS, model.toolsState.value.dingTalkConnectionError)
        val pending = CompletableDeferred<com.example.mochi_pet.core.tools.ToolCatalogSummary>()
        connect = { pending.await() }
        model.handleDingTalkAction(DingTalkUiAction.Connect)
        assertEquals(null, model.toolsState.value.dingTalkConnectionError)
        assertTrue(model.toolsState.value.connectingDingTalk)
        pending.complete(com.example.mochi_pet.core.tools.ToolCatalogSummary())
        assertFalse(model.toolsState.value.showDingTalkConnectionError)
        assertFalse(model.toolsState.value.connectingDingTalk)
        assertEquals(null, model.toolsState.value.dingTalkConnectionError)
    }

    @Test fun `cancelled DingTalk authorization cannot reopen an error alert from a late failure`() = kotlinx.coroutines.runBlocking {
        val pending = CompletableDeferred<Unit>()
        val model = MochiHomeViewModel(plannerStore = PlannerStoreFake(), ioDispatcher = Dispatchers.Unconfined,
            toolCatalogRepository = dingTalkRepository {
                withContext(NonCancellable) { pending.await() }
                throw IllegalStateException("Late fixture error")
            })
        model.handleDingTalkAction(DingTalkUiAction.Connect)
        model.handleDingTalkAction(DingTalkUiAction.Cancel)
        pending.complete(Unit)
        assertFalse(model.toolsState.value.showDingTalkConnectionError)
        assertEquals(null, model.toolsState.value.dingTalkConnectionError)
        assertEquals("DingTalk connection cancelled.", model.toolsState.value.feedback)
    }

    private fun dingTalkRepository(connect: suspend () -> com.example.mochi_pet.core.tools.ToolCatalogSummary):
        com.example.mochi_pet.core.tools.ToolCatalogRepository {
        val base = com.example.mochi_pet.core.tools.DataStoreToolCatalogRepository(
            com.example.mochi_pet.core.settings.SpeechPreferencesDataStore(),
            object : com.example.mochi_pet.core.settings.ApiKeyCipher {
                override fun encrypt(plaintext: String): com.example.mochi_pet.core.settings.EncryptedSecret = error("Not used")
                override fun decrypt(secret: com.example.mochi_pet.core.settings.EncryptedSecret): String = error("Not used")
            },
            com.example.mochi_pet.core.mcp.McpStreamableHttpClient(),
        )
        return object : com.example.mochi_pet.core.tools.ToolCatalogRepository by base {
            override suspend fun loadSummary() = com.example.mochi_pet.core.tools.ToolCatalogSummary()
            override suspend fun connectDingTalk(openAuthorization: suspend (String) -> Unit) = connect()
        }
    }

    @Test fun `guided connection saves and selects only after successful verification`() = kotlinx.coroutines.runBlocking {
        val response = CompletableDeferred<Unit>()
        var saved: com.example.mochi_pet.core.settings.ProviderProfileInput? = null
        val repository = object : ProviderSettingsRepository by ProviderSettingsRepositoryFake() {
            override suspend fun loadProfiles() = com.example.mochi_pet.core.settings.ProviderProfilesSummary()
            override suspend fun saveProfile(input: com.example.mochi_pet.core.settings.ProviderProfileInput):
                com.example.mochi_pet.core.settings.ProviderProfilesSummary {
                saved = input
                return ProviderSettingsRepositoryFake().loadProfiles()
            }
        }
        val model = MochiHomeViewModel(plannerStore = PlannerStoreFake(), providerSettingsRepository = repository,
            ioDispatcher = Dispatchers.Unconfined, providerConnectionCheck = { response.await() })
        model.handleProviderProfileAction(ProviderProfileAction.Connect(com.example.mochi_pet.core.settings.ProviderProfileInput(
            name = "Fixture", preset = com.example.mochi_pet.core.settings.ProviderPreset.CUSTOM,
            settings = ProviderSettingsInput(endpoint = "https://example.test/v1", model = "fixture", apiKeyReplacement = "synthetic"),
        )))
        assertEquals(null, saved)
        assertFalse(model.providerSettingsState.value.summary.isReady)
        response.complete(Unit)
        assertEquals(true, saved?.useAfterSave)
        assertTrue(model.providerSettingsState.value.summary.isReady)
        assertFalse(model.providerSettingsState.value.isSaving)
    }

    @Test fun `missing AI stays on Mochi and never starts voice or agent work while other pages remain reachable`() {
        val repository = object : ProviderSettingsRepository by ProviderSettingsRepositoryFake() {
            override suspend fun loadProfiles() = com.example.mochi_pet.core.settings.ProviderProfilesSummary()
        }
        val voice = VoiceRuntimeFake("Should not be transcribed")
        val model = MochiHomeViewModel(plannerStore = PlannerStoreFake(), providerSettingsRepository = repository,
            voiceRuntime = voice, ioDispatcher = Dispatchers.Unconfined,
            agentRunnerBuilder = { _, _, _ -> error("Unconfigured input must not create an Agent") })
        assertEquals(MochiSurface.Face, model.surface.value)
        model.startVoiceInput()
        model.sendConversation("Unconfigured request")
        assertFalse(model.voiceState.value.isListening)
        assertTrue(model.conversationState.value.messages.isEmpty())
        for (destination in listOf(MochiNavigationIntent.ShowTools, MochiNavigationIntent.ShowSkills, MochiNavigationIntent.ShowToday)) {
            model.navigate(destination)
            assertFalse(model.surface.value == MochiSurface.Settings)
        }
    }

    @Test fun `leaving setup cancels verification and late responses cannot save or activate a connection`() = kotlinx.coroutines.runBlocking {
        val response = CompletableDeferred<Unit>()
        var saves = 0
        val repository = object : ProviderSettingsRepository by ProviderSettingsRepositoryFake() {
            override suspend fun loadProfiles() = com.example.mochi_pet.core.settings.ProviderProfilesSummary()
            override suspend fun saveProfile(input: com.example.mochi_pet.core.settings.ProviderProfileInput):
                com.example.mochi_pet.core.settings.ProviderProfilesSummary {
                saves++
                return ProviderSettingsRepositoryFake().loadProfiles()
            }
        }
        val model = MochiHomeViewModel(plannerStore = PlannerStoreFake(), providerSettingsRepository = repository,
            ioDispatcher = Dispatchers.Unconfined,
            providerConnectionCheck = { withContext(NonCancellable) { response.await() } })
        model.handleProviderProfileAction(ProviderProfileAction.Connect(com.example.mochi_pet.core.settings.ProviderProfileInput(
            name = "Fixture", preset = com.example.mochi_pet.core.settings.ProviderPreset.CUSTOM,
            settings = ProviderSettingsInput(endpoint = "https://example.test/v1", model = "fixture", apiKeyReplacement = "synthetic"),
        )))
        assertTrue(model.providerSettingsState.value.isSaving)
        model.navigate(MochiNavigationIntent.ShowTools)
        response.complete(Unit)
        assertEquals(0, saves)
        assertFalse(model.providerSettingsState.value.isSaving)
        assertEquals(MochiSurface.Tools, model.surface.value)
    }

    @Test fun `cold startup restores the persisted mode without an Activity saved state`() = kotlinx.coroutines.runBlocking {
        val settings = com.example.mochi_pet.core.settings.DataStoreAgentSettingsRepository(
            com.example.mochi_pet.core.settings.SpeechPreferencesDataStore(),
        )
        fun create() = MochiHomeViewModel(
            plannerStore = PlannerStoreFake(), agentSettingsRepository = settings,
            ioDispatcher = Dispatchers.Unconfined, mainDispatcher = Dispatchers.Unconfined,
        )
        create().navigate(MochiNavigationIntent.ShowConversation)
        val restarted = create()
        restarted.onAppVisibilityChanged(true)
        assertEquals(MochiSurface.Conversation, restarted.surface.value)
        assertTrue(restarted.conversationState.value.quickEntry)
        restarted.navigate(MochiNavigationIntent.ShowTools)
        restarted.openMochi()
        assertFalse(restarted.conversationState.value.quickEntry)
        restarted.navigate(MochiNavigationIntent.ShowFace)
        val companion = create()
        assertEquals(MochiSurface.Face, companion.surface.value)
        assertFalse(companion.conversationState.value.quickEntry)
    }

    @Test fun `late mode loading does not override an incoming destination`() = kotlinx.coroutines.runBlocking {
        val base = com.example.mochi_pet.core.settings.DataStoreAgentSettingsRepository(
            com.example.mochi_pet.core.settings.SpeechPreferencesDataStore(),
        )
        base.setCompanionMode(false)
        val loaded = CompletableDeferred<Unit>()
        val settings = object : com.example.mochi_pet.core.settings.AgentSettingsRepository by base {
            override suspend fun load(): com.example.mochi_pet.core.settings.AgentSettings {
                loaded.await()
                return base.load()
            }
        }
        val viewModel = MochiHomeViewModel(
            plannerStore = PlannerStoreFake(), agentSettingsRepository = settings,
            ioDispatcher = Dispatchers.Unconfined, mainDispatcher = Dispatchers.Unconfined,
        )
        viewModel.navigate(MochiNavigationIntent.ShowTools)
        loaded.complete(Unit)
        assertEquals(MochiSurface.Tools, viewModel.surface.value)
        viewModel.openMochi()
        assertEquals(MochiSurface.Conversation, viewModel.surface.value)
        assertFalse(viewModel.conversationState.value.quickEntry)
    }

    @Test fun `mode writes stay ordered when a previous save is slow`() = kotlinx.coroutines.runBlocking {
        val base = com.example.mochi_pet.core.settings.DataStoreAgentSettingsRepository(
            com.example.mochi_pet.core.settings.SpeechPreferencesDataStore(),
        )
        val firstWrite = CompletableDeferred<Unit>()
        val settings = object : com.example.mochi_pet.core.settings.AgentSettingsRepository by base {
            override suspend fun setCompanionMode(companion: Boolean): com.example.mochi_pet.core.settings.AgentSettings {
                if (!companion) firstWrite.await()
                return base.setCompanionMode(companion)
            }
        }
        val viewModel = MochiHomeViewModel(
            plannerStore = PlannerStoreFake(), agentSettingsRepository = settings,
            ioDispatcher = Dispatchers.Unconfined, mainDispatcher = Dispatchers.Unconfined,
        )
        viewModel.navigate(MochiNavigationIntent.ShowConversation)
        viewModel.navigate(MochiNavigationIntent.ShowFace)
        firstWrite.complete(Unit)
        assertTrue(base.load().companionMode)
    }

    @Test fun `mode save failure keeps the current selection and reports the failure`() {
        val base = com.example.mochi_pet.core.settings.DataStoreAgentSettingsRepository(
            com.example.mochi_pet.core.settings.SpeechPreferencesDataStore(),
        )
        val settings = object : com.example.mochi_pet.core.settings.AgentSettingsRepository by base {
            override suspend fun setCompanionMode(companion: Boolean): com.example.mochi_pet.core.settings.AgentSettings {
                throw java.io.IOException("Synthetic storage failure")
            }
        }
        val viewModel = MochiHomeViewModel(
            plannerStore = PlannerStoreFake(), agentSettingsRepository = settings,
            ioDispatcher = Dispatchers.Unconfined, mainDispatcher = Dispatchers.Unconfined,
        )
        viewModel.navigate(MochiNavigationIntent.ShowConversation)
        assertEquals(MochiSurface.Conversation, viewModel.surface.value)
        assertTrue(viewModel.conversationState.value.errorMessage!!.contains("only to this session"))
    }

    @Test fun `only a fresh foreground entry into idle Chat centers the preserved draft`() {
        val viewModel = MochiHomeViewModel(
            plannerStore = PlannerStoreFake(),
            savedStateHandle = SavedStateHandle(mapOf("mochi_companion" to false)),
            ioDispatcher = Dispatchers.Unconfined, mainDispatcher = Dispatchers.Unconfined,
        )
        viewModel.updateConversationDraft("Keep draft")
        viewModel.onAppVisibilityChanged(true)
        assertTrue(viewModel.conversationState.value.quickEntry)
        viewModel.showConversationHistory()
        viewModel.onAppVisibilityChanged(true)
        assertFalse(viewModel.conversationState.value.quickEntry)
        viewModel.navigate(MochiNavigationIntent.ShowFace)
        viewModel.navigate(MochiNavigationIntent.ShowConversation)
        assertFalse(viewModel.conversationState.value.quickEntry)
        viewModel.onAppVisibilityChanged(false)
        viewModel.onAppVisibilityChanged(true)
        assertTrue(viewModel.conversationState.value.quickEntry)
        assertEquals("Keep draft", viewModel.conversationState.value.draft)
        viewModel.navigate(MochiNavigationIntent.ShowConversation)
        assertFalse(viewModel.conversationState.value.quickEntry)
        viewModel.onAppVisibilityChanged(false)
        viewModel.onAppVisibilityChanged(true, allowQuickEntry = false)
        assertFalse(viewModel.conversationState.value.quickEntry)
    }

    @Test fun `returning during an Agent reply stays normal after it finishes`() {
        val reply = CompletableDeferred<AgentReply>()
        val viewModel = MochiHomeViewModel(
            plannerStore = PlannerStoreFake(), providerSettingsRepository = ProviderSettingsRepositoryFake(),
            agentRunnerBuilder = { _, _, _ -> AgentRunner { reply.await() } },
            savedStateHandle = SavedStateHandle(mapOf("mochi_companion" to false)),
            ioDispatcher = Dispatchers.Unconfined, mainDispatcher = Dispatchers.Unconfined,
        )
        viewModel.onAppVisibilityChanged(true)
        assertTrue(viewModel.conversationState.value.quickEntry)
        viewModel.sendConversation("Question")
        assertFalse(viewModel.conversationState.value.quickEntry)
        viewModel.onAppVisibilityChanged(false)
        viewModel.onAppVisibilityChanged(true)
        assertFalse(viewModel.conversationState.value.quickEntry)
        reply.complete(AgentReply("Answer"))
        assertFalse(viewModel.conversationState.value.quickEntry)
        assertEquals("Answer", viewModel.conversationState.value.messages.last().text)
    }

    @Test fun `mute save failure stays explicit and unrelated settings preserve the session choice`() {
        val base = com.example.mochi_pet.core.settings.DataStoreAgentSettingsRepository(
            com.example.mochi_pet.core.settings.SpeechPreferencesDataStore(),
        )
        val settings = object : com.example.mochi_pet.core.settings.AgentSettingsRepository by base {
            override suspend fun setChatMuted(muted: Boolean): com.example.mochi_pet.core.settings.AgentSettings {
                throw java.io.IOException("Synthetic storage failure")
            }
        }
        val viewModel = MochiHomeViewModel(
            plannerStore = PlannerStoreFake(), agentSettingsRepository = settings,
            ioDispatcher = Dispatchers.Unconfined, mainDispatcher = Dispatchers.Unconfined,
        )
        viewModel.setChatMuted(true)
        assertTrue(viewModel.conversationState.value.errorMessage!!.contains("only to this session"))
        assertFalse(viewModel.agentSettingsState.value.isSavingChatMute)
        viewModel.setRecentConversationTurns(4)
        viewModel.setFocusStandby(false, 30)
        val saved = viewModel.agentSettingsState.value.settings
        assertTrue(saved.chatMuted)
        assertEquals(4, saved.recentConversationTurns)
        assertFalse(saved.focusStandbyEnabled)
    }

    @Test fun `muted Chat keeps text replies while Companion and unmuted Chat still speak`() {
        val preferences = com.example.mochi_pet.core.settings.DataStoreAgentSettingsRepository(
            com.example.mochi_pet.core.settings.SpeechPreferencesDataStore(),
        )
        val voice = VoiceRuntimeFake("")
        val viewModel = MochiHomeViewModel(
            plannerStore = PlannerStoreFake(), voiceRuntime = voice, agentSettingsRepository = preferences,
            providerSettingsRepository = ProviderSettingsRepositoryFake(),
            agentRunnerBuilder = { _, _, _ -> AgentRunner { AgentReply("Reply") } },
            ioDispatcher = Dispatchers.Unconfined, mainDispatcher = Dispatchers.Unconfined,
        )
        viewModel.navigate(MochiNavigationIntent.ShowConversation)
        viewModel.setChatMuted(true)
        viewModel.presentAppReport(com.example.mochi_pet.platform.channels.AppControlReport(
            MochiSurface.Face, focusMode = false, text = "Stopped", followUp = false, pendingReport = null,
        ))
        assertTrue(voice.spokenTexts.isEmpty())
        viewModel.navigate(MochiNavigationIntent.ShowConversation)
        viewModel.sendConversation("Chat question")
        assertTrue(voice.spokenTexts.isEmpty())
        assertEquals("Reply", viewModel.conversationState.value.messages.last().text)
        viewModel.navigate(MochiNavigationIntent.ShowFace)
        viewModel.sendConversation("Companion question")
        assertEquals(listOf("Reply"), voice.spokenTexts)
        viewModel.navigate(MochiNavigationIntent.ShowConversation)
        viewModel.setChatMuted(false)
        viewModel.sendConversation("Another chat question")
        assertEquals(listOf("Reply", "Reply"), voice.spokenTexts)
    }

    @Test fun `muting pending Chat reply survives Agent navigation and stopping playback leaves replies intact`() {
        val reply = CompletableDeferred<AgentReply>()
        val voice = VoiceRuntimeFake("", autoCompleteSpeech = false)
        val viewModel = MochiHomeViewModel(
            plannerStore = PlannerStoreFake(), voiceRuntime = voice,
            agentSettingsRepository = com.example.mochi_pet.core.settings.DataStoreAgentSettingsRepository(
                com.example.mochi_pet.core.settings.SpeechPreferencesDataStore(),
            ),
            providerSettingsRepository = ProviderSettingsRepositoryFake(),
            agentRunnerBuilder = { sink, _, _ -> AgentRunner {
                val result = reply.await()
                sink.apply(NavigationDecision(UiDirective("date_time"), MochiNavigationIntent.ShowDateTime))
                result
            } },
            ioDispatcher = Dispatchers.Unconfined, mainDispatcher = Dispatchers.Unconfined,
        )
        viewModel.navigate(MochiNavigationIntent.ShowConversation)
        viewModel.sendConversation("Pending")
        viewModel.setChatMuted(true)
        reply.complete(AgentReply("First"))
        assertTrue(voice.spokenTexts.isEmpty())
        viewModel.navigate(MochiNavigationIntent.ShowConversation)
        viewModel.setChatMuted(false)
        viewModel.sendConversation("Speak")
        assertEquals(listOf("First"), voice.spokenTexts)
        viewModel.navigate(MochiNavigationIntent.ShowConversation)
        val stops = voice.stopSpeakingCount
        viewModel.setChatMuted(true)
        assertEquals(stops + 1, voice.stopSpeakingCount)
        assertEquals(ChatPipelineStage.IDLE, viewModel.pipelineState.value.stage)
        voice.speechCallbacks.last()(SpeechPlaybackResult.COMPLETED)
        assertEquals(ChatPipelineStage.IDLE, viewModel.pipelineState.value.stage)
        assertEquals("First", viewModel.conversationState.value.messages.last().text)
        assertTrue(viewModel.agentSettingsState.value.settings.chatMuted)
    }

    @Test fun `Lab dictation stays in the addressed app and never overwrites the Chat draft`() {
        val voice = HoldingVoiceRuntimeFake()
        val viewModel = dictationViewModel(voice)
        viewModel.updateConversationDraft("Keep")
        viewModel.navigate(MochiNavigationIntent.ShowLab)
        viewModel.openLabDraft("water", "Change")
        viewModel.startDictation()
        voice.transcript!!.invoke("the layout")
        viewModel.finishDictation()
        assertEquals(LabDraft("water", "Change the layout"), viewModel.conversationState.value.labDraft)
        viewModel.startDictation()
        viewModel.dismissLabDraft()
        viewModel.openLabDraft(null)
        voice.transcript!!.invoke("late")
        assertEquals(LabDraft(null), viewModel.conversationState.value.labDraft)
        viewModel.navigate(MochiNavigationIntent.ShowToday)
        viewModel.openMochi()
        assertEquals(MochiSurface.Conversation, viewModel.surface.value)
        assertEquals("Keep", viewModel.conversationState.value.draft)
        assertEquals(null, viewModel.conversationState.value.labDraft)
        assertTrue(viewModel.conversationState.value.messages.isEmpty())
    }

    @Test fun `Lab sends creation and revision requests through the same Agent while preserving Companion mode`() {
        val viewModel = MochiHomeViewModel(
            plannerStore = PlannerStoreFake(), providerSettingsRepository = ProviderSettingsRepositoryFake(),
            agentRunnerBuilder = { _, _, _ -> AgentRunner { AgentReply("Reply") } },
            ioDispatcher = Dispatchers.Unconfined, mainDispatcher = Dispatchers.Unconfined,
        )
        viewModel.navigate(MochiNavigationIntent.ShowFace)
        viewModel.navigate(MochiNavigationIntent.ShowLab)
        viewModel.openLabDraft(null, "Water tracker")
        viewModel.submitLabDraft()
        assertEquals(null, viewModel.conversationState.value.labDraft)
        viewModel.openLabDraft("water")
        viewModel.updateLabDraft("Show ounces")
        viewModel.submitLabDraft()
        val messages = viewModel.conversationState.value.messages.map { it.text }
        assertTrue(messages.any { "create" in it && "Water tracker" in it })
        assertTrue(messages.any { "edit" in it && "water" in it && "Show ounces" in it })
        viewModel.navigate(MochiNavigationIntent.ShowToday)
        viewModel.openMochi()
        assertEquals(MochiSurface.Face, viewModel.surface.value)
    }

    @Test fun `dictation fills then appends to draft without invoking the Agent`() {
        val voice = HoldingVoiceRuntimeFake()
        val viewModel = dictationViewModel(voice)
        viewModel.startDictation()
        assertTrue(voice.manual)
        assertEquals(DictationPhase.RECORDING, viewModel.conversationState.value.dictation)
        assertEquals(ChatPipelineStage.IDLE, viewModel.pipelineState.value.stage)
        viewModel.finishDictation()
        assertEquals(DictationPhase.TRANSCRIBING, viewModel.conversationState.value.dictation)
        assertEquals(ChatPipelineStage.IDLE, viewModel.pipelineState.value.stage)
        assertEquals(1, voice.finishCount)
        voice.transcript!!.invoke(" first words ")
        assertEquals("first words", viewModel.conversationState.value.draft)
        viewModel.startDictation()
        voice.transcript!!.invoke("more words")
        assertEquals("first words", viewModel.conversationState.value.draft)
        viewModel.finishDictation()
        assertEquals("first words more words", viewModel.conversationState.value.draft)
        assertEquals(DictationPhase.IDLE, viewModel.conversationState.value.dictation)
        assertEquals(ChatPipelineStage.IDLE, viewModel.pipelineState.value.stage)
        assertTrue(viewModel.conversationState.value.messages.isEmpty())
        assertFalse(viewModel.conversationState.value.isSending)
    }

    @Test fun `dictation cancellation and navigation discard buffered and late transcripts`() {
        val voice = HoldingVoiceRuntimeFake()
        val viewModel = dictationViewModel(voice)
        viewModel.updateConversationDraft("Keep")
        viewModel.startDictation()
        val stale = voice.transcript!!
        stale("buffered")
        viewModel.cancelDictation()
        stale("late")
        assertEquals("Keep", viewModel.conversationState.value.draft)
        viewModel.startDictation()
        viewModel.finishDictation()
        viewModel.navigate(MochiNavigationIntent.ShowTools)
        voice.transcript!!.invoke("late navigation")
        assertEquals(DictationPhase.IDLE, viewModel.conversationState.value.dictation)
        assertEquals("Keep", viewModel.conversationState.value.draft)
        assertTrue(viewModel.conversationState.value.messages.isEmpty())
    }

    @Test fun `release before wake pause completes cannot start a late microphone session`() {
        val voice = HoldingVoiceRuntimeFake()
        val wake = WakeRuntimeFake().apply { holdPause = true }
        val viewModel = dictationViewModel(voice, wake)
        viewModel.startDictation()
        viewModel.finishDictation()
        wake.paused!!.invoke()
        assertEquals(null, voice.transcript)
        assertEquals(DictationPhase.IDLE, viewModel.conversationState.value.dictation)
    }

    @Test fun `recognition failure keeps the draft and invalidates late callbacks`() {
        val voice = HoldingVoiceRuntimeFake()
        val viewModel = dictationViewModel(voice)
        viewModel.updateConversationDraft("Keep")
        viewModel.startDictation()
        voice.noResult!!.invoke()
        voice.transcript!!.invoke("late")
        assertEquals("Keep", viewModel.conversationState.value.draft)
        assertEquals("No speech was detected", viewModel.conversationState.value.errorMessage)
        assertEquals(DictationPhase.IDLE, viewModel.conversationState.value.dictation)
    }

    @Test fun `Mochi restores its selected mode while other destinations close wake capture`() {
        val wake = WakeRuntimeFake()
        val viewModel = dictationViewModel(HoldingVoiceRuntimeFake(), wake)
        viewModel.navigate(MochiNavigationIntent.ShowTools)
        viewModel.openMochi()
        assertEquals(MochiSurface.Conversation, viewModel.surface.value)
        viewModel.navigate(MochiNavigationIntent.ShowFace)
        viewModel.setCompanionVisible(true)
        assertTrue(wake.allowed)
        viewModel.navigate(MochiNavigationIntent.ShowSettings)
        assertFalse(wake.allowed)
        viewModel.openMochi()
        assertEquals(MochiSurface.Face, viewModel.surface.value)
        assertFalse(wake.allowed)
    }

    private fun dictationViewModel(voice: HoldingVoiceRuntimeFake, wake: WakeRuntimeFake = WakeRuntimeFake()) =
        MochiHomeViewModel(
            plannerStore = PlannerStoreFake(), voiceRuntime = voice, wakeRuntime = wake,
            providerSettingsRepository = ProviderSettingsRepositoryFake(),
            agentRunnerBuilder = { _, _, _ -> error("Dictation must not build an Agent") },
            ioDispatcher = Dispatchers.Unconfined, mainDispatcher = Dispatchers.Unconfined,
        ).also { it.navigate(MochiNavigationIntent.ShowConversation) }

    @Test fun `extension install actions open the resolved APK and lookup failures show feedback`() {
        val requested = mutableListOf<ExtensionApk>()
        var fail = false
        val viewModel = MochiHomeViewModel(
            plannerStore = PlannerStoreFake(), ioDispatcher = Dispatchers.Unconfined, mainDispatcher = Dispatchers.Unconfined,
            extensionDownload = {
                requested += it
                if (fail) throw java.io.IOException("Synthetic lookup failure")
                ApkDownload("https://example.com/${it.name}.apk", it == ExtensionApk.AGENTLINK)
            },
        )
        viewModel.downloadExtension(ExtensionApk.MIJIA)
        assertEquals("https://example.com/MIJIA.apk", viewModel.toolsState.value.authorizationUrl)
        viewModel.onTermuxAction(TermuxUiAction.Install)
        assertEquals("https://example.com/TERMUX.apk", viewModel.toolsState.value.authorizationUrl)
        viewModel.onWebdavAction(WebdavUiAction.Install)
        assertEquals("https://example.com/WEBDAV.apk", viewModel.toolsState.value.authorizationUrl)
        viewModel.onHomeAssistantAction(HomeAssistantUiAction.Install)
        assertEquals("https://example.com/HOMEASSISTANT.apk", viewModel.toolsState.value.authorizationUrl)
        viewModel.onWorkBuddyAction(WorkBuddyAction.INSTALL)
        assertEquals("https://example.com/WORKBUDDY.apk", viewModel.toolsState.value.authorizationUrl)
        viewModel.downloadExtension(ExtensionApk.HEADSET)
        assertEquals("https://example.com/HEADSET.apk", viewModel.toolsState.value.authorizationUrl)
        viewModel.onAgentLinkAction(AgentLinkUiAction.Install)
        assertEquals("https://example.com/AGENTLINK.apk", viewModel.toolsState.value.authorizationUrl)
        assertTrue(viewModel.toolsState.value.feedback.orEmpty().contains("pre-release"))
        assertEquals(ExtensionApk.entries.toList(), requested)
        fail = true
        viewModel.downloadExtension(ExtensionApk.MIJIA)
        assertEquals(null, viewModel.toolsState.value.authorizationUrl)
        assertFalse(viewModel.toolsState.value.isDownloadingApk)
        assertEquals("APK download is unavailable. Check your connection and try again.", viewModel.toolsState.value.feedback)
    }

    @Test fun `superseded or navigated away APK lookups cannot launch a browser or clear newer progress`() {
        val first = CompletableDeferred<ApkDownload>()
        val second = CompletableDeferred<ApkDownload>()
        val viewModel = MochiHomeViewModel(
            plannerStore = PlannerStoreFake(), ioDispatcher = Dispatchers.Unconfined, mainDispatcher = Dispatchers.Unconfined,
            extensionDownload = { kind -> withContext(NonCancellable) {
                if (kind == ExtensionApk.MIJIA) first.await() else second.await()
            } },
        )
        viewModel.navigate(MochiNavigationIntent.ShowTools)
        viewModel.downloadExtension(ExtensionApk.MIJIA)
        viewModel.onTermuxAction(TermuxUiAction.Install)
        first.complete(ApkDownload("https://example.com/old.apk", false))
        assertEquals(null, viewModel.toolsState.value.authorizationUrl)
        assertTrue(viewModel.toolsState.value.isDownloadingApk)
        viewModel.navigate(MochiNavigationIntent.ShowFace)
        second.complete(ApkDownload("https://example.com/late.apk", false))
        assertEquals(null, viewModel.toolsState.value.authorizationUrl)
        assertFalse(viewModel.toolsState.value.isDownloadingApk)
    }

    @Test fun `focus navigation is idempotent and preserves the current Home view across an Agent turn`() {
        val saved = SavedStateHandle(mapOf("focus_mode" to true))
        val viewModel = MochiHomeViewModel(
            plannerStore = PlannerStoreFake(), providerSettingsRepository = ProviderSettingsRepositoryFake(),
            savedStateHandle = saved, ioDispatcher = Dispatchers.Unconfined, mainDispatcher = Dispatchers.Unconfined,
            agentRunnerBuilder = { sink, _, _ -> AgentRunner {
                sink.apply(NavigationDecision(UiDirective("date_time", focusMode = true), MochiNavigationIntent.SetFocusMode(true)))
                AgentReply("Done.")
            } },
        )
        assertTrue(viewModel.focusMode.value)
        viewModel.navigate(MochiNavigationIntent.ShowDateTime)
        viewModel.sendConversation("Enter focus mode")
        viewModel.navigate(MochiNavigationIntent.SetFocusMode(true))
        assertEquals(MochiSurface.DateTime, viewModel.surface.value)
        assertTrue(viewModel.focusMode.value)
        assertEquals(true, saved.get<Boolean>("focus_mode"))
        viewModel.navigate(MochiNavigationIntent.SetFocusMode(false))
        viewModel.navigate(MochiNavigationIntent.SetFocusMode(false))
        assertEquals(MochiSurface.DateTime, viewModel.surface.value)
        assertFalse(viewModel.focusMode.value)
        viewModel.setFocusMode(true)
        viewModel.navigate(MochiNavigationIntent.ShowSettings)
        assertFalse(viewModel.focusMode.value)
        viewModel.navigate(MochiNavigationIntent.SetFocusMode(false))
        assertEquals(MochiSurface.Settings, viewModel.surface.value)
        viewModel.navigate(MochiNavigationIntent.SetFocusMode(true))
        assertEquals(MochiSurface.Face, viewModel.surface.value)
        assertTrue(viewModel.focusMode.value)
    }

    @Test fun `choosing the current system phrase pins it and permits returning to system`() {
        val wake = WakeRuntimeFake()
        val viewModel = MochiHomeViewModel(
            plannerStore = PlannerStoreFake(), wakeRuntime = wake, ioDispatcher = Dispatchers.Unconfined,
        )
        viewModel.selectWakeKeyword(WakeKeyword.ENGLISH)
        assertEquals(WakeKeyword.ENGLISH, wake.state.value.keywordOverride)
        viewModel.selectWakeKeyword(null)
        assertEquals(null, wake.state.value.keywordOverride)
    }

    @Test fun `speech switching cancels voice interaction but leaves text Agent running`() = kotlinx.coroutines.runBlocking {
        for (voiceInput in listOf(false, true)) {
            val speech = com.example.mochi_pet.core.settings.DataStoreSpeechSettingsRepository(
                com.example.mochi_pet.core.settings.SpeechPreferencesDataStore(),
                com.example.mochi_pet.core.settings.SpeechFakeCipher(),
            )
            val profile = speech.saveProfile(com.example.mochi_pet.core.settings.SpeechProfileInput(
                name = "Other", settings = SpeechSettingsInput(SpeechProvider.AZURE,
                    azureEndpoint = "https://fixture.cognitiveservices.azure.com", azureApiKeyReplacement = "fixture-key"),
            )).profiles.last()
            val started = CompletableDeferred<Unit>()
            var stopped = false
            val viewModel = MochiHomeViewModel(
                plannerStore = PlannerStoreFake(), providerSettingsRepository = ProviderSettingsRepositoryFake(),
                speechSettingsRepository = speech, voiceRuntime = VoiceRuntimeFake("Synthetic voice request"),
                ioDispatcher = Dispatchers.Unconfined,
                agentRunnerBuilder = { _, _, _ -> AgentRunner {
                    started.complete(Unit)
                    try { awaitCancellation() } finally { stopped = true }
                } },
            )
            if (voiceInput) viewModel.startVoiceInput() else viewModel.sendConversation("Synthetic text request")
            started.await()
            viewModel.handleSpeechProfileAction(SpeechProfileAction.Activate(profile.id))
            assertEquals(voiceInput, stopped)
            assertEquals(!voiceInput, viewModel.conversationState.value.isSending)
            assertEquals(profile.id, viewModel.speechSettingsState.value.profiles.activeId)
            viewModel.cancelConversation()
        }
    }

    @Test
    fun `connection switch cancels foreground work and stops playback without error reply`() = kotlinx.coroutines.runBlocking {
        val runs = com.example.mochi_pet.core.settings.ProviderRunCoordinator()
        val settings = ProviderSettingsRepositoryFake()
        val repository = object : ProviderSettingsRepository by settings {
            override suspend fun activateProfile(id: String) =
                runs.change { cancel -> cancel(); settings.loadProfiles() }
        }
        val started = CompletableDeferred<Unit>()
        val stopped = CompletableDeferred<Unit>()
        val voice = VoiceRuntimeFake("")
        val viewModel = MochiHomeViewModel(
            plannerStore = PlannerStoreFake(), providerSettingsRepository = repository,
            providerRuns = runs, voiceRuntime = voice, ioDispatcher = Dispatchers.Unconfined,
            agentRunnerBuilder = { _, _, _ -> AgentRunner {
                started.complete(Unit)
                try { awaitCancellation() } finally { stopped.complete(Unit) }
            } },
        )
        viewModel.sendConversation("Synthetic pending request")
        started.await()
        voice.stopSpeakingCount = 0
        viewModel.handleProviderProfileAction(ProviderProfileAction.Activate("test"))
        kotlinx.coroutines.withTimeout(5_000) { stopped.await() }
        assertFalse(viewModel.conversationState.value.isSending)
        assertEquals(null, viewModel.conversationState.value.errorMessage)
        assertEquals("AI connection selected", viewModel.providerSettingsState.value.feedback)
        assertTrue(voice.stopSpeakingCount > 0)
    }

    @Test
    fun `profile load failure is shown without resetting storage`() {
        val repository = object : ProviderSettingsRepository by ProviderSettingsRepositoryFake() {
            override suspend fun loadProfiles(): com.example.mochi_pet.core.settings.ProviderProfilesSummary =
                throw IllegalStateException("synthetic storage failure")
        }
        val viewModel = MochiHomeViewModel(
            plannerStore = PlannerStoreFake(), providerSettingsRepository = repository,
            ioDispatcher = Dispatchers.Unconfined,
        )
        assertFalse(viewModel.providerSettingsState.value.isLoading)
        assertEquals(
            "AI connections could not be loaded. Stored settings have not been replaced.",
            viewModel.providerSettingsState.value.feedback,
        )
        assertTrue(viewModel.providerSettingsState.value.loadFailed)
        assertEquals(MochiSurface.Face, viewModel.surface.value)
    }

    @Test
    fun `text and voice cap model requests without changing stored provider timeout`() {
        for (voiceInput in listOf(false, true)) {
            val settings = ProviderSettingsRepositoryFake()
            val timeouts = mutableListOf<Long>()
            val viewModel = MochiHomeViewModel(
                plannerStore = PlannerStoreFake(),
                providerSettingsRepository = settings,
                agentRunnerBuilder = { _, _, _ ->
                    AgentRunner { request ->
                        timeouts += request.provider.timeoutSeconds
                        AgentReply("Done.")
                    }
                },
                voiceRuntime = VoiceRuntimeFake("Hello"),
                ioDispatcher = Dispatchers.Unconfined,
            )

            if (voiceInput) viewModel.startVoiceInput() else viewModel.sendConversation("Hello")

            assertEquals(listOf(30L), timeouts)
            kotlinx.coroutines.runBlocking {
                assertEquals(60L, settings.loadRuntimeConfig().timeoutSeconds)
            }
        }
    }

    @Test
    fun `wake passes all updates with the current request and clears only after successful reply playback`() {
        for (result in SpeechPlaybackResult.entries) {
            val tasks = (1..5).map { followed().copy(taskId = "$it", receipt = receipt().copy(taskId = "$it")) }
            val repository = ResultsFake(AgentLinkResultState(tasks, true,
                readableMachineIds = setOf("machine")))
            val voice = BriefingVoiceFake()
            val requests = mutableListOf<AgentRunRequest>()
            val viewModel = MochiHomeViewModel(
                plannerStore = PlannerStoreFake(), voiceRuntime = voice,
                providerSettingsRepository = ProviderSettingsRepositoryFake(),
                agentRunnerBuilder = { _, _, _ -> AgentRunner { request ->
                    requests += request
                    AgentReply("Your calendar is clear. All five remote tasks returned their results.")
                } },
                agentLinkResults = repository, ioDispatcher = Dispatchers.Unconfined, mainDispatcher = Dispatchers.Unconfined,
            )
            viewModel.startVoiceInput(acknowledgeWake = true)
            assertEquals(1, voice.listenCount)
            assertEquals(1, voice.acknowledgements)
            assertNull(voice.briefingResult)
            assertEquals(5, viewModel.conversationState.value.pendingRemoteReports.size)
            voice.onTranscript!!("Check my calendar")
            assertEquals("Check my calendar", requests.single().query)
            assertEquals(5, requests.single().pendingReport!!.tasks.size)
            assertEquals(0, voice.separateBriefings)
            voice.briefingResult!!(result)
            assertTrue(repository.state.value.tasks.all { it.unread })
            assertTrue(repository.state.value.tasks.all { it.pendingAnnouncement == (result != SpeechPlaybackResult.COMPLETED) })
            assertEquals(if (result == SpeechPlaybackResult.COMPLETED) 0 else 5,
                viewModel.conversationState.value.pendingRemoteReports.size)
            assertEquals(5, repository.state.value.tasks.size)
        }
    }

    @Test
    fun `explicit silence reports once and leaves later updates for the next wake`() {
        val task = followed().copy(receipt = receipt())
        val repository = ResultsFake(AgentLinkResultState(listOf(task), true, readableMachineIds = setOf("machine")))
        val voice = BriefingVoiceFake()
        val requests = mutableListOf<AgentRunRequest>()
        val model = MochiHomeViewModel(
            plannerStore = PlannerStoreFake(), voiceRuntime = voice,
            providerSettingsRepository = ProviderSettingsRepositoryFake(),
            agentRunnerBuilder = { _, _, _ -> AgentRunner { requests += it; AgentReply("Reported") } },
            agentLinkResults = repository, ioDispatcher = Dispatchers.Unconfined, mainDispatcher = Dispatchers.Unconfined,
        )
        model.startVoiceInput()
        val silence = checkNotNull(voice.onNoResult)
        silence()
        assertEquals(listOf(task), requests.single().pendingReport!!.tasks)
        kotlinx.coroutines.runBlocking { repository.receive(task.key, receipt().copy(revision = 2)) }
        voice.briefingResult!!(SpeechPlaybackResult.COMPLETED)
        silence()
        assertEquals(1, requests.size)
        assertEquals(1, voice.listenCount)
        assertEquals(ChatPipelineStage.IDLE, model.pipelineState.value.stage)
        assertEquals(2L, repository.state.value.pendingReports.single().revision)
    }

    @Test
    fun `post reply silence includes only fresh versions without waiting for playback acknowledgement`() {
        val first = followed().copy(receipt = receipt())
        val second = first.copy(taskId = "second", receipt = receipt().copy(taskId = "second"))
        val saved = ResultsFake(AgentLinkResultState(listOf(first, second), true, readableMachineIds = setOf("machine")))
        val writing = CompletableDeferred<Unit>()
        val repository = object : com.example.mochi_pet.core.agentlink.AgentLinkResultRepository by saved {
            override suspend fun acknowledge(
                versions: List<com.example.mochi_pet.core.agentlink.AgentLinkResultVersion>,
                viewed: Boolean,
                announced: Boolean,
            ) {
                writing.await()
                saved.acknowledge(versions, viewed, announced)
            }
        }
        val requests = mutableListOf<AgentRunRequest>()
        val voice = BriefingVoiceFake()
        val model = MochiHomeViewModel(
            plannerStore = PlannerStoreFake(), voiceRuntime = voice,
            providerSettingsRepository = ProviderSettingsRepositoryFake(),
            agentRunnerBuilder = { _, _, _ -> AgentRunner { requests += it; AgentReply("Answer") } },
            agentLinkResults = repository, ioDispatcher = Dispatchers.Unconfined, mainDispatcher = Dispatchers.Unconfined,
        )
        model.startVoiceInput()
        voice.onTranscript!!("My question")
        voice.briefingResult!!(SpeechPlaybackResult.COMPLETED)
        val newer = second.copy(receipt = second.receipt!!.copy(revision = 2))
        kotlinx.coroutines.runBlocking { saved.receive(second.key, newer.receipt!!) }
        val silence = checkNotNull(voice.onNoResult)
        silence()
        assertEquals(listOf(newer), requests[1].pendingReport!!.tasks)
        assertEquals(2, saved.state.value.pendingReports.size)
        voice.briefingResult!!(SpeechPlaybackResult.COMPLETED)
        silence()
        assertEquals(2, requests.size)
        assertEquals(2, voice.listenCount)
        writing.complete(Unit)
        assertTrue(saved.state.value.pendingReports.isEmpty())
    }

    @Test
    fun `only normal silence may trigger an update request in either listening window`() {
        for (afterReply in listOf(false, true)) for (exit in listOf("error", "cancel", "blank", "permission", "end")) {
            val repository = ResultsFake(AgentLinkResultState(canAnnounce = true, readableMachineIds = setOf("machine")))
            val voice = BriefingVoiceFake()
            var runs = 0
            val model = MochiHomeViewModel(
                plannerStore = PlannerStoreFake(), voiceRuntime = voice,
                providerSettingsRepository = ProviderSettingsRepositoryFake(),
                agentRunnerBuilder = { _, _, _ -> AgentRunner { runs++; AgentReply("Answer") } },
                agentLinkResults = repository, ioDispatcher = Dispatchers.Unconfined, mainDispatcher = Dispatchers.Unconfined,
            )
            model.startVoiceInput()
            if (afterReply) {
                voice.onTranscript!!("My question")
                voice.briefingResult!!(SpeechPlaybackResult.COMPLETED)
            }
            kotlinx.coroutines.runBlocking { repository.follow(followed().copy(receipt = receipt())) }
            val silence = checkNotNull(voice.onNoResult)
            when (exit) {
                "error" -> voice.state.value = VoiceRuntimeState(errorMessage = "Recognition failed")
                "cancel" -> model.stopVoiceInput()
                "blank" -> voice.onTranscript!!(" ")
                "permission" -> model.reportMicrophonePermissionDenied()
                "end" -> model.navigate(MochiNavigationIntent.EndVoiceSession)
            }
            silence()
            assertEquals(exit, if (afterReply) 1 else 0, runs)
            assertEquals(1, repository.state.value.pendingReports.size)
        }
    }

    @Test
    fun `second wake interrupts without clearing results and stale playback cannot acknowledge`() {
        val repository = ResultsFake(AgentLinkResultState(listOf(followed().copy(receipt = receipt())), true,
            readableMachineIds = setOf("machine")))
        val voice = BriefingVoiceFake()
        val viewModel = MochiHomeViewModel(
            plannerStore = PlannerStoreFake(), voiceRuntime = voice,
            providerSettingsRepository = ProviderSettingsRepositoryFake(),
            agentRunnerBuilder = { _, _, _ -> AgentRunner { AgentReply("Remote update") } },
            agentLinkResults = repository, ioDispatcher = Dispatchers.Unconfined, mainDispatcher = Dispatchers.Unconfined,
        )
        viewModel.startVoiceInput(acknowledgeWake = true)
        voice.onNoResult!!()
        val oldCallback = voice.briefingResult!!
        viewModel.startVoiceInput(acknowledgeWake = true)
        assertEquals(2, voice.listenCount)
        assertEquals(2, voice.acknowledgements)
        assertEquals(1, repository.state.value.tasks.size)
        assertTrue(repository.state.value.tasks.single().unread)
        oldCallback(SpeechPlaybackResult.COMPLETED)
        assertTrue(repository.state.value.tasks.single().pendingAnnouncement)
    }

    @Test
    fun `large backlog playback acknowledges only admitted versions without rerunning the agent`() {
        val tasks = (1..100).map {
            followed().copy(taskId = "$it", receipt = receipt().copy(taskId = "$it", resultText = "中文结果".repeat(500)))
        }
        val repository = ResultsFake(AgentLinkResultState(tasks, true, readableMachineIds = setOf("machine")))
        val voice = BriefingVoiceFake()
        val requests = mutableListOf<AgentRunRequest>()
        val snapshot = com.example.mochi_pet.core.agent.context.ContextSnapshot(
            limits = com.example.mochi_pet.core.agent.context.ModelLimits(context = 8192))
        var snapshots = 0
        val knowledge = object : com.example.mochi_pet.core.agent.context.ContextKnowledge {
            override suspend fun snapshot(provider: OpenAiProviderConfig) = snapshot.also { snapshots++ }
            override suspend fun observe(identity: String?, raw: Long, actual: Long) = Unit
            override suspend fun tighten(identity: String?, limits: com.example.mochi_pet.core.agent.context.ModelLimits) = Unit
        }
        val viewModel = MochiHomeViewModel(
            plannerStore = PlannerStoreFake(), voiceRuntime = voice,
            providerSettingsRepository = ProviderSettingsRepositoryFake(),
            agentRunnerBuilder = { _, _, _ -> AgentRunner {
                requests += it
                AgentReply("Selected updates reported; more updates remain pending.")
            } },
            agentLinkResults = repository, ioDispatcher = Dispatchers.Unconfined, mainDispatcher = Dispatchers.Unconfined,
            contextManagementProvider = { com.example.mochi_pet.core.agent.context.ContextManagement(knowledge) },
        )
        viewModel.startVoiceInput(acknowledgeWake = true)
        voice.onTranscript!!("Hello")
        kotlinx.coroutines.runBlocking {
            kotlinx.coroutines.withTimeout(10_000) {
                while (voice.briefingResult == null) kotlinx.coroutines.delay(1)
            }
        }
        val report = requests.single().pendingReport!!
        assertSame(snapshot, requests.single().contextSnapshot)
        assertEquals(1, snapshots)
        assertTrue(report.remainingCount > 0)
        assertEquals(100, repository.state.value.pendingReports.size)
        kotlinx.coroutines.runBlocking {
            val selected = report.tasks.first()
            repository.receive(selected.key, tasks.single { it.key == selected.key }.receipt!!.copy(revision = 2))
        }
        voice.briefingResult!!(SpeechPlaybackResult.COMPLETED)
        assertEquals(1, requests.size)
        assertEquals(report.remainingCount + 1, repository.state.value.pendingReports.size)
        val acknowledged = repository.state.value.tasks.filterNot { it.pendingAnnouncement }.map { it.key }.toSet()
        assertEquals(report.versions.drop(1).map { it.key }.toSet(), acknowledged)
    }

    @Test
    fun `new receipt during reply playback stays pending and current request runs without a separate briefing`() {
        val task = followed().copy(receipt = receipt())
        val repository = ResultsFake(AgentLinkResultState(listOf(task), true, readableMachineIds = setOf("machine")))
        val voice = BriefingVoiceFake()
        var runs = 0
        val viewModel = MochiHomeViewModel(
            plannerStore = PlannerStoreFake(), voiceRuntime = voice,
            providerSettingsRepository = ProviderSettingsRepositoryFake(),
            agentRunnerBuilder = { _, _, _ -> AgentRunner { runs++; AgentReply("Done") } },
            agentLinkResults = repository, ioDispatcher = Dispatchers.Unconfined, mainDispatcher = Dispatchers.Unconfined,
        )
        viewModel.startVoiceInput(acknowledgeWake = true)
        voice.onTranscript!!("Check my calendar")
        assertEquals(1, runs)
        kotlinx.coroutines.runBlocking {
            repository.receive(task.key, receipt().copy(revision = 2, state = "failed"))
            repository.follow(followed().copy(taskId = "new", receipt = receipt().copy(taskId = "new")))
        }
        voice.briefingResult!!(SpeechPlaybackResult.COMPLETED)
        assertEquals(1, runs)
        assertEquals(2, viewModel.conversationState.value.pendingRemoteReports.size)
        assertTrue(repository.state.value.tasks.all { it.pendingAnnouncement })
    }

    @Test
    fun `acknowledge all clears every pending item without deleting history or waiting for playback`() {
        val tasks = (1..5).map { followed().copy(taskId = "$it", receipt = receipt().copy(taskId = "$it")) }
        val repository = ResultsFake(AgentLinkResultState(tasks, true, readableMachineIds = setOf("machine")))
        val viewModel = MochiHomeViewModel(plannerStore = PlannerStoreFake(),
            agentLinkResults = repository, ioDispatcher = Dispatchers.Unconfined, mainDispatcher = Dispatchers.Unconfined)
        viewModel.acknowledgeAllRemoteUpdates()
        assertTrue(viewModel.conversationState.value.pendingRemoteReports.isEmpty())
        assertEquals(5, repository.state.value.tasks.size)
        assertTrue(repository.state.value.tasks.all { !it.pendingAnnouncement && !it.unread })
        kotlinx.coroutines.runBlocking {
            repository.receive(tasks.first().key, tasks.first().receipt!!.copy(revision = 2))
        }
        assertEquals(1, viewModel.conversationState.value.pendingRemoteReports.size)
    }

    @Test
    fun `failed whole-card acknowledgement preserves pending updates and reports storage failure`() {
        val task = followed().copy(receipt = receipt())
        val saved = ResultsFake(AgentLinkResultState(listOf(task), true, readableMachineIds = setOf("machine")))
        val repository = object : com.example.mochi_pet.core.agentlink.AgentLinkResultRepository by saved {
            override suspend fun acknowledge(
                versions: List<com.example.mochi_pet.core.agentlink.AgentLinkResultVersion>,
                viewed: Boolean,
                announced: Boolean,
            ) { throw java.io.IOException("Storage unavailable") }
        }
        val viewModel = MochiHomeViewModel(plannerStore = PlannerStoreFake(),
            agentLinkResults = repository, ioDispatcher = Dispatchers.Unconfined, mainDispatcher = Dispatchers.Unconfined)
        viewModel.acknowledgeAllRemoteUpdates()
        assertEquals(listOf(task), viewModel.conversationState.value.pendingRemoteReports)
        assertEquals("Remote update acknowledgement could not be saved. Please try again.",
            viewModel.conversationState.value.errorMessage)
    }

    @Test
    fun `revocation stops report playback preserves pending result and does not lose captured input`() {
        val repository = ResultsFake(AgentLinkResultState(listOf(followed().copy(receipt = receipt())), true,
            readableMachineIds = setOf("machine")))
        val voice = BriefingVoiceFake()
        var runs = 0
        val viewModel = MochiHomeViewModel(
            plannerStore = PlannerStoreFake(), voiceRuntime = voice,
            providerSettingsRepository = ProviderSettingsRepositoryFake(),
            agentRunnerBuilder = { _, _, _ -> AgentRunner { runs++; AgentReply("Done") } },
            agentLinkResults = repository, ioDispatcher = Dispatchers.Unconfined, mainDispatcher = Dispatchers.Unconfined,
        )
        viewModel.startVoiceInput()
        voice.onTranscript!!("Check my calendar")
        val callback = voice.briefingResult!!
        repository.availability(false, null, emptySet())
        assertEquals(1, runs)
        assertTrue(viewModel.conversationState.value.pendingRemoteReports.isEmpty())
        callback(SpeechPlaybackResult.COMPLETED)
        assertTrue(repository.state.value.tasks.single().pendingAnnouncement)
        assertEquals(1, runs)
    }

    @Test
    fun `voice preview uses draft ID without saving history or opening recognition`() {
        val voice = VoiceRuntimeFake("", autoCompleteSpeech = false)
        val speech = PreviewSpeechSettingsFake()
        val wake = WakeRuntimeFake()
        val viewModel = MochiHomeViewModel(
            plannerStore = PlannerStoreFake(),
            speechSettingsRepository = speech,
            voiceRuntime = voice,
            wakeRuntime = wake,
            ioDispatcher = Dispatchers.Unconfined,
        )
        viewModel.previewSpeechVoice(SpeechProvider.IFLYTEK, "x4_yezi")
        assertEquals(listOf("x4_yezi"), voice.previewVoiceIds)
        assertEquals(listOf(SpeechPurpose.PREVIEW), voice.speechPurposes)
        assertEquals(1, wake.pauseCount)
        assertEquals(0, wake.resumeCount)
        voice.speechCallbacks.single()(SpeechPlaybackResult.COMPLETED)
        assertEquals(1, wake.resumeCount)
        assertEquals(setOf("x4_yezi"), viewModel.speechVoiceState.value.previewedIds)
        assertEquals(0, speech.saveCount)
        assertEquals(0, voice.listenCount)
        assertTrue(viewModel.conversationState.value.messages.isEmpty())
    }

    @Test
    fun `old preview completion cannot finish a newer preview and navigation stops it`() {
        val voice = VoiceRuntimeFake("", autoCompleteSpeech = false)
        val wake = WakeRuntimeFake()
        val viewModel = MochiHomeViewModel(
            plannerStore = PlannerStoreFake(),
            speechSettingsRepository = PreviewSpeechSettingsFake(),
            voiceRuntime = voice,
            wakeRuntime = wake,
            ioDispatcher = Dispatchers.Unconfined,
        )
        viewModel.previewSpeechVoice(SpeechProvider.IFLYTEK, "x4_yezi")
        viewModel.previewSpeechVoice(SpeechProvider.IFLYTEK, "aisjiuxu")
        assertEquals(0, wake.resumeCount)
        val resumed = wake.resumeCount
        voice.speechCallbacks.first()(SpeechPlaybackResult.COMPLETED)
        assertEquals("aisjiuxu", viewModel.speechVoiceState.value.previewVoiceId)
        assertEquals(resumed, wake.resumeCount)
        viewModel.navigate(MochiNavigationIntent.ShowConversation)
        assertEquals(null, viewModel.speechVoiceState.value.previewVoiceId)
        assertTrue(voice.stopSpeakingCount >= 2)
        voice.speechCallbacks.last()(SpeechPlaybackResult.COMPLETED)
        assertTrue(viewModel.speechVoiceState.value.previewedIds.isEmpty())
    }

    @Test
    fun `preview failure exposes safe code and preserves disabled wake state`() {
        val voice = VoiceRuntimeFake("", autoCompleteSpeech = false)
        val wake = WakeRuntimeFake().apply { state.value = WakeRuntimeState() }
        val viewModel = MochiHomeViewModel(
            plannerStore = PlannerStoreFake(),
            speechSettingsRepository = PreviewSpeechSettingsFake(),
            voiceRuntime = voice,
            wakeRuntime = wake,
            ioDispatcher = Dispatchers.Unconfined,
        )
        viewModel.previewSpeechVoice(SpeechProvider.IFLYTEK, "x4_yezi")
        voice.state.value = voice.state.value.copy(errorMessage = "safe failure", diagnosticCode = "iflytek 11200")
        voice.speechCallbacks.single()(SpeechPlaybackResult.FAILED)
        assertEquals("iflytek 11200", viewModel.speechVoiceState.value.diagnosticCode)
        assertEquals("safe failure", viewModel.speechVoiceState.value.previewError)
        assertEquals(0, wake.pauseCount)
        assertEquals(0, wake.resumeCount)
        assertEquals(0, voice.listenCount)
    }

    @Test
    fun `late catalog response cannot replace the new provider catalog`() {
        val oldCatalog = CompletableDeferred<List<SpeechVoice>>()
        val azureVoice = SpeechVoice("en-US-JennyNeural", "Jenny", "en-US")
        val voice = VoiceRuntimeFake("").apply {
            voiceCatalogLoader = {
                if (it == SpeechProvider.IFLYTEK) withContext(NonCancellable) {
                    oldCatalog.await()
                } else {
                    listOf(azureVoice)
                }
            }
        }
        val viewModel = MochiHomeViewModel(
            plannerStore = PlannerStoreFake(),
            voiceRuntime = voice,
            ioDispatcher = Dispatchers.Unconfined,
        )
        viewModel.loadSpeechVoices(SpeechProvider.IFLYTEK)
        viewModel.loadSpeechVoices(SpeechProvider.AZURE)
        oldCatalog.complete(IFLYTEK_BASIC_VOICES)
        assertEquals(SpeechProvider.AZURE, viewModel.speechVoiceState.value.provider)
        assertEquals(listOf(azureVoice), viewModel.speechVoiceState.value.voices)
    }

    @Test
    fun `provider timeout appears as an error without adding assistant history`() {
        val viewModel = MochiHomeViewModel(
            plannerStore = PlannerStoreFake(),
            providerSettingsRepository = ProviderSettingsRepositoryFake(),
            agentRunnerBuilder = { _, _, _ ->
                AgentRunner {
                    throw ProviderNetworkException(
                        "Provider network request failed",
                        InterruptedIOException("timeout"),
                    )
                }
            },
            clock = fixedClock(),
            ioDispatcher = Dispatchers.Unconfined,
        )

        viewModel.sendConversation("Turn off the television")

        assertEquals(
            "The AI service timed out. Check your network and provider status.",
            viewModel.conversationState.value.errorMessage,
        )
        assertEquals(
            listOf("Turn off the television"),
            viewModel.conversationState.value.messages
                .map(ConversationMessage::text),
        )
        assertFalse(viewModel.conversationState.value.isSending)
        assertEquals(ChatPipelineStage.IDLE, viewModel.pipelineState.value.stage)
    }

    @Test
    fun `provider image permission reaches every foreground agent run`() {
        val permissions = mutableListOf<Boolean>()
        val viewModel = MochiHomeViewModel(
            plannerStore = PlannerStoreFake(),
            providerSettingsRepository = ProviderSettingsRepositoryFake(
                imageInputEnabled = true,
            ),
            agentRunnerBuilder = { _, _, _ ->
                AgentRunner { request ->
                    permissions += request.context.modelImageInputAllowed
                    AgentReply("Done")
                }
            },
            clock = fixedClock(),
            ioDispatcher = Dispatchers.Unconfined,
        )

        viewModel.sendConversation("Turn on camera motion detection")
        viewModel.sendConversation("Show the latest door camera event image")

        assertEquals(listOf(true, true), permissions)
    }

    @Test
    fun `show weather loads current conditions on Home`() {
        val weather = CurrentWeather(
            temperatureC = 29.0,
            apparentTemperatureC = 32.0,
            humidityPercent = 71,
            weatherCode = 1,
            observedAt = "2026-08-02T00:45",
            timezone = "Asia/Shanghai",
        )
        val viewModel = MochiHomeViewModel(
            plannerStore = PlannerStoreFake(),
            weatherRepository = WeatherRepository { weather },
            clock = fixedClock(),
            ioDispatcher = Dispatchers.Unconfined,
        )

        viewModel.navigate(MochiNavigationIntent.ShowWeather)

        assertEquals(MochiSurface.Weather, viewModel.surface.value)
        assertEquals(weather, viewModel.weatherState.value.weather)
        assertFalse(viewModel.weatherState.value.isLoading)
    }

    @Test
    fun `show today loads matching planner data`() {
        val date = LocalDate.of(2026, 7, 31)
        val event = calendarEvent()
        val todo = todo(date)
        val store = PlannerStoreFake(
            events = listOf(event),
            todos = listOf(todo),
        )
        val viewModel = MochiHomeViewModel(
            plannerStore = store,
            clock = Clock.fixed(
                Instant.parse("2026-07-31T10:00:00Z"),
                ZoneId.of("Asia/Shanghai"),
            ),
            ioDispatcher = Dispatchers.Unconfined,
        )

        viewModel.navigate(MochiNavigationIntent.ShowToday)

        assertFalse(viewModel.plannerState.value.isLoading)
        assertEquals(date, viewModel.plannerState.value.date)
        assertEquals(listOf(event), viewModel.plannerState.value.events)
        assertEquals(listOf(todo), viewModel.plannerState.value.todos)
        assertEquals(date, store.requestedTodoDate)
    }

    @Test
    fun `date changes retain the dated snapshot and ignore superseded loads`() {
        val date = LocalDate.now(fixedClock())
        val next = date.plusDays(1)
        val latest = date.plusDays(2)
        val firstTodo = todo(date).copy(id = "first")
        val nextTodo = todo(next).copy(id = "next")
        val latestTodo = todo(latest).copy(id = "latest")
        val pending = mapOf(next to CompletableDeferred<Unit>(), latest to CompletableDeferred<Unit>())
        val store = PlannerStoreFake(todos = listOf(firstTodo, nextTodo, latestTodo),
            beforeAgendaLoad = { pending[it]?.await() })
        val viewModel = MochiHomeViewModel(
            plannerStore = store, clock = fixedClock(),
            ioDispatcher = Dispatchers.Unconfined, mainDispatcher = Dispatchers.Unconfined,
        )
        viewModel.navigate(MochiNavigationIntent.ShowToday)
        val original = viewModel.plannerState.value
        viewModel.navigate(MochiNavigationIntent.ShowCalendarDay(next))
        assertEquals(original.copy(isLoading = true), viewModel.plannerState.value)
        viewModel.navigate(MochiNavigationIntent.ShowCalendarDay(latest))
        assertEquals(original.copy(isLoading = true), viewModel.plannerState.value)
        pending.getValue(latest).complete(Unit)
        assertEquals(latest, viewModel.plannerState.value.date)
        assertEquals(listOf(latestTodo), viewModel.plannerState.value.todos)
        assertFalse(viewModel.plannerState.value.isLoading)
        val completed = viewModel.plannerState.value
        pending.getValue(next).complete(Unit)
        assertEquals(completed, viewModel.plannerState.value)
    }

    @Test
    fun `failed date load retains the previous date and reports the failure`() {
        val date = LocalDate.now(fixedClock())
        val pending = CompletableDeferred<Unit>()
        val store = PlannerStoreFake(todos = listOf(todo(date)),
            beforeAgendaLoad = { if (it != date) pending.await() })
        val viewModel = MochiHomeViewModel(
            plannerStore = store, clock = fixedClock(),
            ioDispatcher = Dispatchers.Unconfined, mainDispatcher = Dispatchers.Unconfined,
        )
        viewModel.navigate(MochiNavigationIntent.ShowToday)
        val original = viewModel.plannerState.value
        viewModel.navigate(MochiNavigationIntent.ShowCalendarDay(date.plusDays(1)))
        pending.completeExceptionally(IllegalStateException("Synthetic planner read failure"))
        assertEquals(original.copy(errorMessage = "Synthetic planner read failure"), viewModel.plannerState.value)
    }

    @Test
    fun `agent reply is appended and navigation is applied`() {
        val store = PlannerStoreFake()
        val repository = ProviderSettingsRepositoryFake()
        val viewModel = MochiHomeViewModel(
            plannerStore = store,
            providerSettingsRepository = repository,
            agentRunnerBuilder = { sink, _, _ ->
                AgentRunner {
                    sink.apply(
                        NavigationDecision(
                            directive = UiDirective(surface = "today"),
                            intent = MochiNavigationIntent.ShowToday,
                        ),
                    )
                    AgentReply("Here is today.")
                }
            },
            clock = fixedClock(),
            ioDispatcher = Dispatchers.Unconfined,
            mainDispatcher = Dispatchers.Unconfined,
        )

        viewModel.sendConversation("What is planned today?")

        assertEquals(
            MochiSurface.Today,
            viewModel.surface.value,
        )
        assertEquals(
            "Here is today.",
            viewModel.conversationState.value.messages.last().text,
        )

    }

    @Test
    fun `companion card tool opens Home without attaching a card to final history`() {
        val card = CardPresentation(
            type = CardType.INSIGHT,
            placement = CardPlacement.HOME,
            title = "A useful insight",
            body = "Keep the next step small.",
        )
        val viewModel = MochiHomeViewModel(
            plannerStore = PlannerStoreFake(),
            providerSettingsRepository = ProviderSettingsRepositoryFake(),
            agentRunnerBuilder = { _, _, _ ->
                AgentRunner { request ->
                    assertTrue(requireNotNull(request.presentCard)(card))
                    AgentReply(reply = "Keep the next step small.")
                }
            },
            clock = fixedClock(),
            ioDispatcher = Dispatchers.Unconfined,
            mainDispatcher = Dispatchers.Unconfined,
        )

        viewModel.sendConversation("Give me one insight")

        assertEquals(MochiSurface.Card, viewModel.surface.value)
        assertEquals(card, viewModel.homeCard.value)
        assertEquals(
            null,
            viewModel.conversationState.value.messages.last().card,
        )
    }

    @Test
    fun `chat request has no card presenter and retains ordinary assistant text`() {
        val viewModel = MochiHomeViewModel(
            plannerStore = PlannerStoreFake(),
            providerSettingsRepository = ProviderSettingsRepositoryFake(),
            agentRunnerBuilder = { _, _, _ ->
                AgentRunner { request ->
                    assertEquals(null, request.presentCard)
                    AgentReply(reply = "Here is the research.")
                }
            },
            clock = fixedClock(),
            ioDispatcher = Dispatchers.Unconfined,
        )
        viewModel.navigate(MochiNavigationIntent.ShowConversation)

        viewModel.sendConversation("Research this")

        assertEquals(MochiSurface.Conversation, viewModel.surface.value)
        assertEquals(
            null,
            viewModel.conversationState.value.messages.last().card,
        )
    }

    @Test
    fun `switching away from companion rejects an in-flight card without changing the screen`() {
        val resume = kotlinx.coroutines.CompletableDeferred<Unit>()
        var displayed: Boolean? = null
        val viewModel = MochiHomeViewModel(
            plannerStore = PlannerStoreFake(),
            providerSettingsRepository = ProviderSettingsRepositoryFake(),
            agentRunnerBuilder = { _, _, _ ->
                AgentRunner { request ->
                    val presenter = requireNotNull(request.presentCard)
                    resume.await()
                    displayed = presenter(CardPresentation(type = CardType.INSIGHT,
                        placement = CardPlacement.HOME, title = "Late result", body = "Advice"))
                    AgentReply("Advice")
                }
            },
            clock = fixedClock(),
            ioDispatcher = Dispatchers.Unconfined,
            mainDispatcher = Dispatchers.Unconfined,
        )
        viewModel.sendConversation("Give me advice")
        viewModel.navigate(MochiNavigationIntent.ShowConversation)
        resume.complete(Unit)
        assertEquals(false, displayed)
        assertEquals(MochiSurface.Conversation, viewModel.surface.value)
        assertEquals(null, viewModel.homeCard.value)
    }

    @Test
    fun `closing a card before final does not redisplay it when final arrives`() {
        val finish = kotlinx.coroutines.CompletableDeferred<Unit>()
        val card = CardPresentation(
            type = CardType.INSIGHT,
            placement = CardPlacement.HOME,
            title = "One card",
            body = "Shared content.",
        )
        val viewModel = MochiHomeViewModel(
            plannerStore = PlannerStoreFake(),
            providerSettingsRepository = ProviderSettingsRepositoryFake(),
            agentRunnerBuilder = { _, _, _ ->
                AgentRunner { request ->
                    assertTrue(requireNotNull(request.presentCard)(card))
                    finish.await()
                    AgentReply("Final answer.")
                }
            },
            clock = fixedClock(),
            ioDispatcher = Dispatchers.Unconfined,
            mainDispatcher = Dispatchers.Unconfined,
        )
        viewModel.sendConversation("Show this")
        assertEquals(MochiSurface.Card, viewModel.surface.value)
        viewModel.performCardAction(
            card = card,
            action = CardAction(type = CardActionType.DISMISS, label = "Dismiss"),
        )
        finish.complete(Unit)
        assertEquals(MochiSurface.Face, viewModel.surface.value)
        assertEquals(null, viewModel.homeCard.value)
        assertEquals("Final answer.", viewModel.conversationState.value.messages.last().text)
    }

    @Test
    fun `dismissing Home card restores its text fallback`() {
        val card = CardPresentation(
            type = CardType.INSIGHT,
            placement = CardPlacement.HOME,
            title = "Temporary card",
            body = "Fallback answer.",
        )
        val viewModel = cardViewModel(card)
        viewModel.sendConversation("Show this")

        viewModel.performCardAction(
            card = card,
            action = CardAction(
                type = CardActionType.DISMISS,
                label = "Dismiss",
            ),
        )

        assertEquals(MochiSurface.Face, viewModel.surface.value)
        assertEquals(null, viewModel.homeCard.value)
        val message = viewModel.conversationState.value.messages.last()
        assertEquals("Fallback answer.", message.text)
        assertEquals(null, message.card)
    }

    @Test
    fun `completing todo updates every placement of the card`() {
        val todo = todo(LocalDate.of(2026, 7, 31))
        val action = CardAction(
            type = CardActionType.COMPLETE_TODO,
            label = "Complete",
            targetId = todo.id,
        )
        val card = CardPresentation(
            type = CardType.TODO_FOCUS,
            placement = CardPlacement.HOME,
            title = "Focus",
            hero = todo.content,
            items = listOf(CardItem(id = todo.id, title = todo.content)),
            actions = listOf(action),
        )
        val store = PlannerStoreFake(todos = listOf(todo))
        val viewModel = cardViewModel(card, store)
        viewModel.sendConversation("Show my focus")

        viewModel.performCardAction(card, action)

        assertEquals(listOf(todo.id), store.completedTodoIds)
        assertTrue(viewModel.homeCard.value?.items.orEmpty().isEmpty())
        assertTrue(viewModel.homeCard.value?.actions.orEmpty().isEmpty())
        val messageCard =
            viewModel.conversationState.value.messages.last().card
        assertTrue(messageCard?.items.orEmpty().isEmpty())
        assertTrue(messageCard?.actions.orEmpty().isEmpty())
    }

    @Test
    fun `new interaction cancels stale agent result`() {
        val viewModel = MochiHomeViewModel(
            plannerStore = PlannerStoreFake(),
            providerSettingsRepository = ProviderSettingsRepositoryFake(),
            agentRunnerBuilder = { _, _, _ ->
                AgentRunner { request ->
                    if (request.query == "first") {
                        awaitCancellation()
                    }
                    AgentReply("second reply")
                }
            },
            clock = fixedClock(),
            ioDispatcher = Dispatchers.Unconfined,
        )

        viewModel.sendConversation("first")
        viewModel.sendConversation("second")

        val state = viewModel.conversationState.value
        assertFalse(state.isSending)
        assertEquals(
            listOf("first", "second", "second reply"),
            state.messages.map(ConversationMessage::text),
        )
    }

    @Test
    fun `final voice transcript runs agent and speaks reply`() {
        val voiceRuntime = VoiceRuntimeFake("Show tomorrow")
        val wakeRuntime = WakeRuntimeFake()
        val viewModel = MochiHomeViewModel(
            plannerStore = PlannerStoreFake(),
            providerSettingsRepository = ProviderSettingsRepositoryFake(),
            agentRunnerBuilder = { _, _, _ ->
                AgentRunner { AgentReply("Opening tomorrow.") }
            },
            voiceRuntime = voiceRuntime,
            wakeRuntime = wakeRuntime,
            clock = fixedClock(),
            ioDispatcher = Dispatchers.Unconfined,
        )

        viewModel.startVoiceInput()

        assertEquals(
            listOf("Show tomorrow", "Opening tomorrow."),
            viewModel.conversationState.value.messages
                .map(ConversationMessage::text),
        )
        assertEquals("Opening tomorrow.", voiceRuntime.spokenText)
        assertEquals(
            listOf("Opening tomorrow."),
            voiceRuntime.spokenTexts,
        )
        assertEquals(2, voiceRuntime.listenCount)
        assertEquals(2, wakeRuntime.pauseCount)
        assertEquals(2, wakeRuntime.resumeCount)
        assertEquals(
            ChatPipelineStage.IDLE,
            viewModel.pipelineState.value.stage,
        )
    }

    @Test
    fun `voice exit finishes reply without follow up and stale requests cannot affect a new session`() {
        for (voiceInput in listOf(true, false)) {
            val voice = VoiceRuntimeFake("That's all", autoCompleteSpeech = false)
            val wake = WakeRuntimeFake()
            var oldSink: UiDirectiveSink? = null
            val viewModel = MochiHomeViewModel(
                plannerStore = PlannerStoreFake(),
                providerSettingsRepository = ProviderSettingsRepositoryFake(),
                voiceRuntime = voice,
                wakeRuntime = wake,
                clock = fixedClock(),
                ioDispatcher = Dispatchers.Unconfined,
                mainDispatcher = Dispatchers.Unconfined,
                agentRunnerBuilder = { sink, _, _ -> AgentRunner { request ->
                    if (request.query == "That's all") {
                        oldSink = sink
                        val tool = NavigateMochiUiTool(NavigationPolicy(), sink)
                        repeat(2) {
                            tool.execute(buildJsonObject {
                                put("operate", "end_voice_session")
                                put("reason", "explicit_ui_request")
                            }, request.context)
                        }
                        sink.apply(NavigationDecision(UiDirective("date_time"), MochiNavigationIntent.ShowDateTime))
                    }
                    AgentReply("Call me when you need me.")
                } },
            )
            viewModel.navigate(MochiNavigationIntent.ShowDateTime)
            viewModel.setFocusMode(true)
            if (voiceInput) viewModel.startVoiceInput() else viewModel.sendConversation("That's all")

            val firstListenCount = if (voiceInput) 1 else 0
            assertEquals(firstListenCount, voice.listenCount)
            assertEquals(ChatPipelineStage.SPEAKING, viewModel.pipelineState.value.stage)
            assertEquals("Call me when you need me.", voice.spokenText)
            assertEquals("Call me when you need me.", viewModel.conversationState.value.messages.last().text)
            assertEquals(MochiSurface.DateTime, viewModel.surface.value)
            assertTrue(viewModel.focusMode.value)
            val oldPlayback = voice.speechCallbacks.single()
            oldPlayback(SpeechPlaybackResult.COMPLETED)
            assertEquals(firstListenCount, voice.listenCount)
            assertEquals(ChatPipelineStage.IDLE, viewModel.pipelineState.value.stage)
            assertTrue(wake.resumeCount > 0)

            voice.transcripts.clear()
            voice.transcripts.addLast("Another request")
            viewModel.startVoiceInput(acknowledgeWake = voiceInput)
            if (voiceInput) voice.speechCallbacks.last()(SpeechPlaybackResult.COMPLETED)
            assertEquals(firstListenCount + 1, voice.listenCount)
            kotlinx.coroutines.runBlocking {
                checkNotNull(oldSink).apply(NavigationDecision(
                    UiDirective("end_voice_session", followUpListening = false),
                    MochiNavigationIntent.EndVoiceSession,
                ))
            }
            oldPlayback(SpeechPlaybackResult.COMPLETED)
            assertEquals(ChatPipelineStage.SPEAKING, viewModel.pipelineState.value.stage)
            voice.speechCallbacks.last()(SpeechPlaybackResult.COMPLETED)
            assertEquals(firstListenCount + 2, voice.listenCount)
            assertEquals(ChatPipelineStage.IDLE, viewModel.pipelineState.value.stage)
        }
    }

    @Test
    fun `failed synthesis preserves reply without opening follow up microphone`() {
        val voiceRuntime = VoiceRuntimeFake(
            "Turn off the television",
            speechResult = SpeechPlaybackResult.FAILED,
        )
        val wakeRuntime = WakeRuntimeFake()
        val viewModel = MochiHomeViewModel(
            plannerStore = PlannerStoreFake(),
            providerSettingsRepository = ProviderSettingsRepositoryFake(),
            agentRunnerBuilder = { _, _, _ ->
                AgentRunner { AgentReply("Done.") }
            },
            voiceRuntime = voiceRuntime,
            wakeRuntime = wakeRuntime,
            clock = fixedClock(),
            ioDispatcher = Dispatchers.Unconfined,
        )

        viewModel.startVoiceInput()

        assertEquals(1, voiceRuntime.listenCount)
        assertEquals("Done.", viewModel.conversationState.value.messages.last().text)
        assertEquals(ChatPipelineStage.IDLE, viewModel.pipelineState.value.stage)
        assertTrue(wakeRuntime.resumeCount > 0)
    }

    @Test
    fun `leaving during wake acknowledgement rejects old callbacks but permits a fresh wake`() {
        val voice = VoiceRuntimeFake("New request", autoCompleteSpeech = false)
        val viewModel = MochiHomeViewModel(
            plannerStore = PlannerStoreFake(),
            providerSettingsRepository = ProviderSettingsRepositoryFake(),
            agentRunnerBuilder = { _, _, _ -> AgentRunner { AgentReply("Done.") } },
            voiceRuntime = voice, wakeRuntime = WakeRuntimeFake(),
            ioDispatcher = Dispatchers.Unconfined, mainDispatcher = Dispatchers.Unconfined,
        )
        viewModel.setCompanionVisible(true)
        viewModel.startVoiceInput(acknowledgeWake = true)
        val oldAcknowledgement = voice.speechCallbacks.single()
        viewModel.setCompanionVisible(false)
        viewModel.setCompanionVisible(true)
        oldAcknowledgement(SpeechPlaybackResult.COMPLETED)
        assertEquals(0, voice.listenCount)
        assertTrue(viewModel.conversationState.value.messages.isEmpty())
        assertEquals(ChatPipelineStage.IDLE, viewModel.pipelineState.value.stage)

        viewModel.startVoiceInput(acknowledgeWake = true)
        oldAcknowledgement(SpeechPlaybackResult.COMPLETED)
        assertEquals(ChatPipelineStage.SPEAKING, viewModel.pipelineState.value.stage)
        voice.speechCallbacks.last()(SpeechPlaybackResult.COMPLETED)
        assertEquals(1, voice.listenCount)
        assertEquals(listOf("New request", "Done."), viewModel.conversationState.value.messages.map { it.text })
        voice.speechCallbacks.last()(SpeechPlaybackResult.COMPLETED)
        assertEquals(2, voice.listenCount)
    }

    @Test
    fun `leaving during initial wake pause rejects delayed acknowledgement and direct listening`() {
        for (acknowledgeWake in listOf(true, false)) {
            val voice = VoiceRuntimeFake("Must not send")
            val wake = WakeRuntimeFake().apply { holdPause = true }
            val viewModel = MochiHomeViewModel(
                plannerStore = PlannerStoreFake(), voiceRuntime = voice, wakeRuntime = wake,
                ioDispatcher = Dispatchers.Unconfined, mainDispatcher = Dispatchers.Unconfined,
            )
            viewModel.setCompanionVisible(true)
            viewModel.startVoiceInput(acknowledgeWake)
            val paused = checkNotNull(wake.paused)
            viewModel.navigate(MochiNavigationIntent.ShowConversation)
            viewModel.navigate(MochiNavigationIntent.ShowFace)
            viewModel.setCompanionVisible(true)
            paused()
            assertEquals(0, voice.listenCount)
            assertTrue(voice.spokenTexts.isEmpty())
            assertTrue(viewModel.conversationState.value.messages.isEmpty())
            assertEquals(ChatPipelineStage.IDLE, viewModel.pipelineState.value.stage)
        }
    }

    @Test
    fun `leaving during follow up pause rejects delayed listening without losing the reply`() {
        val voice = VoiceRuntimeFake("Question", autoCompleteSpeech = false)
        val wake = WakeRuntimeFake()
        val viewModel = MochiHomeViewModel(
            plannerStore = PlannerStoreFake(),
            providerSettingsRepository = ProviderSettingsRepositoryFake(),
            agentRunnerBuilder = { _, _, _ -> AgentRunner { AgentReply("Answer") } },
            voiceRuntime = voice, wakeRuntime = wake,
            ioDispatcher = Dispatchers.Unconfined, mainDispatcher = Dispatchers.Unconfined,
        )
        viewModel.setCompanionVisible(true)
        viewModel.startVoiceInput()
        wake.holdPause = true
        voice.speechCallbacks.single()(SpeechPlaybackResult.COMPLETED)
        val paused = checkNotNull(wake.paused)
        viewModel.navigate(MochiNavigationIntent.ShowSettings)
        viewModel.navigate(MochiNavigationIntent.ShowFace)
        viewModel.setCompanionVisible(true)
        paused()
        assertEquals(1, voice.listenCount)
        assertEquals(listOf("Answer"), voice.spokenTexts)
        assertEquals("Answer", viewModel.conversationState.value.messages.last().text)
        assertEquals(ChatPipelineStage.IDLE, viewModel.pipelineState.value.stage)
    }

    @Test
    fun `camera permission pause preserves follow up unless the app actually leaves the foreground`() {
        for (background in listOf(false, true)) {
            val reply = CompletableDeferred<AgentReply>()
            val voice = VoiceRuntimeFake("Take a photo", autoCompleteSpeech = false)
            val viewModel = MochiHomeViewModel(
                plannerStore = PlannerStoreFake(),
                providerSettingsRepository = ProviderSettingsRepositoryFake(),
                agentRunnerBuilder = { _, _, _ -> AgentRunner { reply.await() } },
                voiceRuntime = voice, wakeRuntime = WakeRuntimeFake(),
                ioDispatcher = Dispatchers.Unconfined, mainDispatcher = Dispatchers.Unconfined,
            )
            viewModel.setCompanionVisible(true)
            viewModel.startVoiceInput()
            viewModel.setCompanionVisible(false, endVoiceSession = false)
            if (background) viewModel.onAppVisibilityChanged(false)
            viewModel.setCompanionVisible(true)
            reply.complete(AgentReply("Photo captured"))
            assertEquals(listOf("Photo captured"), voice.spokenTexts)
            voice.speechCallbacks.single()(SpeechPlaybackResult.COMPLETED)
            assertEquals(if (background) 1 else 2, voice.listenCount)
        }
    }

    @Test
    fun `leaving during Agent work preserves its reply and playback but ends follow up listening`() {
        val reply = CompletableDeferred<AgentReply>()
        val voice = VoiceRuntimeFake("Question", autoCompleteSpeech = false)
        val viewModel = MochiHomeViewModel(
            plannerStore = PlannerStoreFake(),
            providerSettingsRepository = ProviderSettingsRepositoryFake(),
            agentRunnerBuilder = { _, _, _ -> AgentRunner { reply.await() } },
            voiceRuntime = voice, wakeRuntime = WakeRuntimeFake(),
            ioDispatcher = Dispatchers.Unconfined, mainDispatcher = Dispatchers.Unconfined,
        )
        viewModel.setCompanionVisible(true)
        viewModel.startVoiceInput()
        viewModel.setCompanionVisible(false)
        assertTrue(viewModel.conversationState.value.isSending)
        reply.complete(AgentReply("Completed in background"))
        assertFalse(viewModel.conversationState.value.isSending)
        assertEquals(listOf("Question", "Completed in background"), viewModel.conversationState.value.messages.map { it.text })
        assertEquals(listOf("Completed in background"), voice.spokenTexts)
        assertEquals(ChatPipelineStage.SPEAKING, viewModel.pipelineState.value.stage)
        voice.speechCallbacks.single()(SpeechPlaybackResult.COMPLETED)
        assertEquals(1, voice.listenCount)
        assertEquals(ChatPipelineStage.IDLE, viewModel.pipelineState.value.stage)
    }

    @Test
    fun `wake word acknowledgement is spoken but not added to history`() {
        val voiceRuntime = VoiceRuntimeFake("Turn on the light")
        val viewModel = MochiHomeViewModel(
            plannerStore = PlannerStoreFake(),
            providerSettingsRepository = ProviderSettingsRepositoryFake(),
            agentRunnerBuilder = { _, _, _ ->
                AgentRunner { AgentReply("Done.") }
            },
            voiceRuntime = voiceRuntime,
            wakeRuntime = WakeRuntimeFake(),
            clock = fixedClock(),
            ioDispatcher = Dispatchers.Unconfined,
        )

        viewModel.startVoiceInput(acknowledgeWake = true)

        assertEquals(
            listOf("嗯？", "Done."),
            voiceRuntime.spokenTexts,
        )
        assertEquals(
            listOf(SpeechPurpose.WAKE_ACKNOWLEDGEMENT, SpeechPurpose.REPLY),
            voiceRuntime.speechPurposes,
        )
        assertEquals(
            listOf("Turn on the light", "Done."),
            viewModel.conversationState.value.messages
                .map(ConversationMessage::text),
        )
    }

    @Test
    fun `wake input interrupts speaking and starts listening`() {
        val voiceRuntime = InterruptibleVoiceRuntimeFake()
        val wakeRuntime = WakeRuntimeFake()
        val viewModel = MochiHomeViewModel(
            plannerStore = PlannerStoreFake(),
            providerSettingsRepository = ProviderSettingsRepositoryFake(),
            agentRunnerBuilder = { _, _, _ ->
                AgentRunner { AgentReply("A long spoken reply") }
            },
            voiceRuntime = voiceRuntime,
            wakeRuntime = wakeRuntime,
            clock = fixedClock(),
            ioDispatcher = Dispatchers.Unconfined,
        )

        viewModel.sendConversation("Start talking")

        assertEquals(
            ChatPipelineStage.SPEAKING,
            viewModel.pipelineState.value.stage,
        )
        assertEquals(0, wakeRuntime.pauseCount)
        voiceRuntime.stopSpeakingCount = 0

        viewModel.startVoiceInput()

        assertEquals(1, voiceRuntime.stopSpeakingCount)
        assertEquals(1, wakeRuntime.pauseCount)
        assertEquals(
            ChatPipelineStage.LISTENING,
            viewModel.pipelineState.value.stage,
        )
    }

    @Test
    fun `stopping voice input immediately clears listening pipeline`() {
        val voiceRuntime = HoldingVoiceRuntimeFake()
        val wakeRuntime = WakeRuntimeFake()
        val viewModel = MochiHomeViewModel(
            plannerStore = PlannerStoreFake(),
            voiceRuntime = voiceRuntime,
            wakeRuntime = wakeRuntime,
            clock = fixedClock(),
            ioDispatcher = Dispatchers.Unconfined,
        )

        viewModel.startVoiceInput()
        assertEquals(
            ChatPipelineStage.LISTENING,
            viewModel.pipelineState.value.stage,
        )

        viewModel.stopVoiceInput()

        assertEquals(
            ChatPipelineStage.IDLE,
            viewModel.pipelineState.value.stage,
        )
        assertFalse(voiceRuntime.state.value.isListening)
        assertEquals(1, voiceRuntime.stopCount)
        assertEquals(1, wakeRuntime.resumeCount)
    }

    @Test
    fun `weather fallback respects voice session exit after agent failure`() {
        for (endVoiceSession in listOf(false, true)) {
            val voiceRuntime = VoiceRuntimeFake("How is the weather?")
            val wakeRuntime = WakeRuntimeFake()
            val weather = CurrentWeather(
                temperatureC = 29.0,
                apparentTemperatureC = 33.0,
                humidityPercent = 74,
                weatherCode = 2,
                observedAt = "2026-07-31T18:00",
                timezone = "Asia/Shanghai",
            )
            val viewModel = MochiHomeViewModel(
                plannerStore = PlannerStoreFake(),
                providerSettingsRepository = ProviderSettingsRepositoryFake(),
                agentRunnerBuilder = { sink, _, onWeatherLoaded ->
                    AgentRunner {
                        onWeatherLoaded(weather)
                        if (endVoiceSession) {
                            sink.apply(NavigationDecision(
                                UiDirective("end_voice_session", followUpListening = false),
                                MochiNavigationIntent.EndVoiceSession,
                            ))
                        }
                        error("Agent failed after weather tool")
                    }
                },
                voiceRuntime = voiceRuntime,
                wakeRuntime = wakeRuntime,
                clock = fixedClock(),
                ioDispatcher = Dispatchers.Unconfined,
                mainDispatcher = Dispatchers.Unconfined,
            )

            viewModel.startVoiceInput()

            assertTrue(voiceRuntime.spokenText?.contains("29") == true)
            assertTrue(voiceRuntime.spokenText?.contains("74") == true)
            assertEquals(if (endVoiceSession) 1 else 2, voiceRuntime.listenCount)
            assertEquals(null, viewModel.conversationState.value.errorMessage)
        }
    }

    @Test
    fun `today includes active todos carried from prior dates`() {
        val today = LocalDate.of(2026, 7, 31)
        val carried = todo(today.minusDays(1))
        val completedToday = todo(today).copy(
            id = "completed",
            status = TodoStatus.COMPLETED,
            completedAt = Instant.parse("2026-07-31T09:00:00Z"),
        )
        val future = todo(today.plusDays(1)).copy(id = "future")
        val viewModel = MochiHomeViewModel(
            plannerStore = PlannerStoreFake(
                todos = listOf(carried, completedToday, future),
            ),
            clock = fixedClock(),
            ioDispatcher = Dispatchers.Unconfined,
        )

        viewModel.navigate(MochiNavigationIntent.ShowToday)

        assertEquals(
            listOf(carried.id, completedToday.id),
            viewModel.plannerState.value.todos.map(MochiTodo::id),
        )
    }
}

private class PlannerStoreFake(
    private val events: List<CalendarEvent> = emptyList(),
    todos: List<MochiTodo> = emptyList(),
    private val beforeAgendaLoad: suspend (LocalDate) -> Unit = {},
) : com.example.mochi_pet.core.database.TestPlannerStore() {
    private val todos = todos.toMutableList()
    var requestedTodoDate: LocalDate? = null
    val completedTodoIds = mutableListOf<String>()

    override suspend fun listAgendaTodos(date: LocalDate, today: LocalDate): List<MochiTodo> {
        beforeAgendaLoad(date)
        return super.listAgendaTodos(date, today)
    }

    override suspend fun listCalendarEvents(
        rangeStart: Instant,
        rangeEnd: Instant,
    ): List<CalendarEvent> = events

    override suspend fun listTodosForDate(date: LocalDate): List<MochiTodo> {
        requestedTodoDate = date
        return todos.filter { it.scheduledDate == date }
    }

    override suspend fun listActiveTodosThroughDate(
        date: LocalDate,
    ): List<MochiTodo> =
        todos.filter {
            it.status == TodoStatus.ACTIVE &&
                it.scheduledDate != null &&
                it.scheduledDate <= date
        }

    override suspend fun createCalendarEvent(
        draft: CalendarEventDraft,
    ): CalendarEvent = unsupported()

    override suspend fun updateCalendarEvent(event: CalendarEvent, indefiniteRecurrence: Boolean): CalendarEvent =
        unsupported()

    override suspend fun getCalendarEvent(id: String): CalendarEvent? =
        unsupported()

    override suspend fun deleteCalendarEvent(id: String) = unsupported<Unit>()

    override suspend fun createTodo(draft: MochiTodoDraft): MochiTodo =
        unsupported()

    override suspend fun updateTodo(todo: MochiTodo): MochiTodo = unsupported()

    override suspend fun getTodo(id: String): MochiTodo? = unsupported()

    override suspend fun completeTodo(id: String, expectedRevision: Long?): MochiTodo {
        val index = todos.indexOfFirst { it.id == id }
        if (index < 0) {
            return unsupported()
        }
        completedTodoIds += id
        val completed = todos[index].copy(status = TodoStatus.COMPLETED)
        todos[index] = completed
        return completed
    }

    override suspend fun listUndatedTodos(status: TodoStatus): List<MochiTodo> =
        unsupported()

    override suspend fun listTodosByStatus(status: TodoStatus): List<MochiTodo> =
        unsupported()

    override suspend fun deleteTodo(id: String, expectedRevision: Long?) = unsupported<Unit>()

    private fun <T> unsupported(): T =
        throw UnsupportedOperationException("Not required by this test")
}

private class ProviderSettingsRepositoryFake(
    imageInputEnabled: Boolean = false,
) : ProviderSettingsRepository {
    private val summary = ProviderSettingsSummary(
        endpoint = "https://example.test/v1",
        model = "test-model",
        imageInputEnabled = imageInputEnabled,
        hasApiKey = true,
    )

    override suspend fun loadSummary(): ProviderSettingsSummary = summary

    override suspend fun loadProfiles() = com.example.mochi_pet.core.settings.ProviderProfilesSummary(
        listOf(com.example.mochi_pet.core.settings.ProviderProfileSummary(
            "test", "Test", com.example.mochi_pet.core.settings.ProviderPreset.CUSTOM, summary,
        )), "test",
    )
    override suspend fun saveProfile(input: com.example.mochi_pet.core.settings.ProviderProfileInput) = loadProfiles()
    override suspend fun activateProfile(id: String) = loadProfiles()
    override suspend fun deleteProfile(id: String) = loadProfiles()
    override suspend fun importProfiles(inputs: List<com.example.mochi_pet.core.settings.ProviderProfileInput>, activeIndex: Int) = loadProfiles()
    override suspend fun loadProfileRuntimeConfig(id: String) = loadRuntimeConfig()

    override suspend fun save(
        input: ProviderSettingsInput,
    ): ProviderSettingsSummary = summary

    override suspend fun clearApiKey(): ProviderSettingsSummary = summary

    override suspend fun loadRuntimeConfig(): OpenAiProviderConfig =
        OpenAiProviderConfig(
            endpoint = summary.endpoint,
            apiKey = "test-key",
            model = summary.model,
            imageInputEnabled = summary.imageInputEnabled,
        )
}

private fun fixedClock(): Clock =
    Clock.fixed(
        Instant.parse("2026-07-31T10:00:00Z"),
        ZoneId.of("Asia/Shanghai"),
    )

private fun cardViewModel(
    card: CardPresentation,
    plannerStore: PlannerStore = PlannerStoreFake(),
): MochiHomeViewModel =
    MochiHomeViewModel(
        plannerStore = plannerStore,
        providerSettingsRepository = ProviderSettingsRepositoryFake(),
        agentRunnerBuilder = { _, _, _ ->
            AgentRunner { request ->
                assertTrue(requireNotNull(request.presentCard)(card))
                AgentReply(reply = card.body ?: card.title)
            }
        },
        clock = fixedClock(),
        ioDispatcher = Dispatchers.Unconfined,
        mainDispatcher = Dispatchers.Unconfined,
    )

private class BriefingVoiceFake : VoiceRuntime {
    override val state = MutableStateFlow(VoiceRuntimeState())
    var listenCount = 0
    var acknowledgements = 0
    var separateBriefings = 0
    var briefingResult: ((SpeechPlaybackResult) -> Unit)? = null
    var onTranscript: ((String) -> Unit)? = null
    var onNoResult: (() -> Unit)? = null
    override fun startListening(onFinalTranscript: (String) -> Unit, onNoResult: () -> Unit, manualEndpoint: Boolean) {
        listenCount++
        onTranscript = onFinalTranscript
        this.onNoResult = onNoResult
    }
    override fun finishListening() = Unit
    override fun stopListening() = Unit
    override fun stopSpeaking() = Unit
    override fun speak(text: String, purpose: SpeechPurpose, previewVoiceId: String?, previewProfileId: String?, onCompleted: (SpeechPlaybackResult) -> Unit) {
        if (purpose == SpeechPurpose.WAKE_ACKNOWLEDGEMENT) {
            acknowledgements++
            onCompleted(SpeechPlaybackResult.COMPLETED)
        } else {
            if (purpose == SpeechPurpose.WAKE_BRIEFING) separateBriefings++
            briefingResult = onCompleted
        }
    }
}

internal class VoiceRuntimeFake(
    transcript: String,
    private val speechResult: SpeechPlaybackResult = SpeechPlaybackResult.COMPLETED,
    private val autoCompleteSpeech: Boolean = true,
) : VoiceRuntime {
    val transcripts = ArrayDeque(listOf(transcript))
    override val state = MutableStateFlow(
        VoiceRuntimeState(recognitionAvailable = true, ttsReady = true),
    )
    var spokenText: String? = null
    val spokenTexts = mutableListOf<String>()
    val speechPurposes = mutableListOf<SpeechPurpose>()
    val previewVoiceIds = mutableListOf<String?>()
    val speechCallbacks = mutableListOf<(SpeechPlaybackResult) -> Unit>()
    var stopSpeakingCount = 0
    var voiceCatalogLoader: suspend (SpeechProvider) -> List<SpeechVoice> = { IFLYTEK_BASIC_VOICES }

    override suspend fun availableVoices(provider: SpeechProvider, profileId: String?) = voiceCatalogLoader(provider)
    var listenCount = 0

    override fun startListening(
        onFinalTranscript: (String) -> Unit,
        onNoResult: () -> Unit,
        manualEndpoint: Boolean,
    ) {
        listenCount += 1
        val transcript = transcripts.removeFirstOrNull()
        if (transcript == null) {
            onNoResult()
        } else {
            onFinalTranscript(transcript)
        }
    }

    override fun stopListening() = Unit
    override fun finishListening() = Unit

    override fun speak(
        text: String,
        purpose: SpeechPurpose,
        previewVoiceId: String?,
        previewProfileId: String?,
        onCompleted: (SpeechPlaybackResult) -> Unit,
    ) {
        spokenText = text
        spokenTexts += text
        speechPurposes += purpose
        previewVoiceIds += previewVoiceId
        speechCallbacks += onCompleted
        if (autoCompleteSpeech) onCompleted(speechResult)
    }

    override fun stopSpeaking() { stopSpeakingCount += 1 }
}

private class PreviewSpeechSettingsFake : SpeechSettingsRepository by com.example.mochi_pet.core.settings.DataStoreSpeechSettingsRepository(
    com.example.mochi_pet.core.settings.SpeechPreferencesDataStore(),
    com.example.mochi_pet.core.settings.SpeechFakeCipher(),
) {
    var saveCount = 0
    override suspend fun loadSummary() = SpeechSettingsSummary(
        provider = SpeechProvider.IFLYTEK,
        iFlytekAppId = "test-app",
        hasIFlytekApiKey = true,
        hasIFlytekApiSecret = true,
        iFlytekVoice = "x4_xiaoyan",
    )
    override suspend fun save(input: SpeechSettingsInput): SpeechSettingsSummary {
        saveCount += 1
        return loadSummary()
    }
    override suspend fun loadRuntimeConfig() = SpeechRuntimeConfig.IFlytek("test-app", "test-key", "test-secret")
    override suspend fun loadProfiles() = com.example.mochi_pet.core.settings.SpeechProfilesSummary(
        listOf(com.example.mochi_pet.core.settings.SpeechProfileSummary("preview", "Preview", loadSummary())), "preview",
    )
}

private class HoldingVoiceRuntimeFake : VoiceRuntime {
    private val mutableState = MutableStateFlow(
        VoiceRuntimeState(recognitionAvailable = true, ttsReady = true),
    )
    override val state = mutableState
    var stopCount = 0
    var finishCount = 0
    var manual = false
    var transcript: ((String) -> Unit)? = null
    var noResult: (() -> Unit)? = null

    override fun startListening(
        onFinalTranscript: (String) -> Unit,
        onNoResult: () -> Unit,
        manualEndpoint: Boolean,
    ) {
        manual = manualEndpoint
        transcript = onFinalTranscript
        noResult = onNoResult
        mutableState.value = mutableState.value.copy(isListening = true)
    }

    override fun finishListening() { finishCount++ }

    override fun stopListening() {
        stopCount += 1
        mutableState.value = mutableState.value.copy(
            isListening = false,
            partialTranscript = "",
        )
    }

    override fun speak(
        text: String,
        purpose: SpeechPurpose,
        previewVoiceId: String?,
        previewProfileId: String?,
        onCompleted: (SpeechPlaybackResult) -> Unit,
    ) = onCompleted(SpeechPlaybackResult.COMPLETED)

    override fun stopSpeaking() = Unit
}

private class InterruptibleVoiceRuntimeFake : VoiceRuntime {
    override val state = MutableStateFlow(
        VoiceRuntimeState(recognitionAvailable = true, ttsReady = true),
    )
    var stopSpeakingCount = 0

    override fun startListening(
        onFinalTranscript: (String) -> Unit,
        onNoResult: () -> Unit,
        manualEndpoint: Boolean,
    ) {
        state.value = state.value.copy(isListening = true)
    }

    override fun stopListening() {
        state.value = state.value.copy(isListening = false)
    }

    override fun finishListening() = Unit

    override fun speak(
        text: String,
        purpose: SpeechPurpose,
        previewVoiceId: String?,
        previewProfileId: String?,
        onCompleted: (SpeechPlaybackResult) -> Unit,
    ) = Unit

    override fun stopSpeaking() {
        stopSpeakingCount += 1
    }
}

private class WakeRuntimeFake : WakeRuntime {
    override val state = MutableStateFlow(
        WakeRuntimeState(WakeCaptureStatus.LISTENING),
    )
    var pauseCount = 0
    var resumeCount = 0
    var allowed = false
    var holdPause = false
    var paused: (() -> Unit)? = null

    override fun setCaptureAllowed(allowed: Boolean) { this.allowed = allowed }

    override fun enable() = Unit

    override fun disable() = Unit

    override fun selectKeyword(keyword: WakeKeyword?) {
        state.value = state.value.copy(keyword = keyword ?: WakeKeyword.ENGLISH, keywordOverride = keyword)
    }

    override fun pause(onPaused: () -> Unit) {
        pauseCount += 1
        if (holdPause) paused = onPaused else onPaused()
    }

    override fun resume() {
        resumeCount += 1
    }
}

private fun calendarEvent(): CalendarEvent {
    val now = Instant.parse("2026-07-31T10:00:00Z")
    return CalendarEvent(
        id = "event_1",
        title = "Review",
        description = null,
        startAt = Instant.parse("2026-07-31T11:00:00Z"),
        endAt = Instant.parse("2026-07-31T12:00:00Z"),
        allDay = false,
        timezone = ZoneId.of("Asia/Shanghai"),
        recurrenceRule = null,
        location = null,
        reminderAt = null,
        createdAt = now,
        updatedAt = now,
    )
}

private fun todo(date: LocalDate): MochiTodo {
    val now = Instant.parse("2026-07-31T10:00:00Z")
    return MochiTodo(
        id = "todo_1",
        content = "Finish planner UI",
        status = TodoStatus.ACTIVE,
        priority = TodoPriority.NORMAL,
        scheduledDate = date,
        dueAt = null,
        reminderAt = null,
        completedAt = null,
        createdAt = now,
        updatedAt = now,
    )
}
