package com.example.mochi_pet.platform.execution

import android.app.KeyguardManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.PowerManager
import android.provider.Settings
import android.view.WindowManager
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.content.ContextCompat
import com.example.mochi_pet.MainActivity
import com.example.mochi_pet.core.channels.ConversationTaskStatus
import com.example.mochi_pet.core.channels.ConversationDeliveryStatus
import com.example.mochi_pet.core.channels.ConversationTaskSummary
import com.example.mochi_pet.core.settings.AgentSettings
import com.example.mochi_pet.core.settings.AppLanguage
import com.example.mochi_pet.core.tasks.ChatTaskOverlayState
import com.example.mochi_pet.core.voice.VoiceRuntimeState
import com.example.mochi_pet.core.voice.SpeechPlaybackStage
import com.example.mochi_pet.feature.home.ChatPipelineStage
import com.example.mochi_pet.feature.home.TaskOverlayCapsule
import com.example.mochi_pet.feature.home.TaskOverlayTone
import com.example.mochi_pet.feature.home.TaskOverlayWindow
import com.example.mochi_pet.feature.home.displayText
import com.example.mochi_pet.feature.home.localizeUiText
import com.example.mochi_pet.feature.home.toUiStage
import com.example.mochi_pet.platform.channels.ConversationProgress
import com.example.mochi_pet.ui.theme.MochiTheme
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.flow.takeWhile
import kotlinx.coroutines.launch
import java.util.UUID

internal class ChatTaskOverlayController(
    private val app: Context,
    private val observeTask: (String) -> Flow<ConversationTaskSummary?>,
    preferences: Flow<AgentSettings>,
    progress: Flow<ConversationProgress?>,
) : AutoCloseable {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val state = ChatTaskOverlayState()
    private val tasks = MutableStateFlow<Map<String, ConversationTaskSummary>>(emptyMap())
    private val revision = MutableStateFlow(0L)
    private var visible = false
    private var controlVisible = false
    private var blockedId: String? = null
    private var selected by mutableStateOf<ConversationTaskSummary?>(null)
    private var settings by mutableStateOf(AgentSettings())
    private var stage by mutableStateOf(ChatPipelineStage.THINKING)
    private var language by mutableStateOf(AppLanguage.resolveContentLocale().language)
    private var hint by mutableStateOf(true)
    private var hintJob: Job? = null
    private var hintKey: Pair<String, ConversationTaskStatus>? = null
    private var voiceSession: VoiceSession? = null
    private val window = TaskOverlayWindow(app, WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY) {
        blockedId = selected?.id
        invalidate()
    }
    private val receiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) { invalidate() }
    }

    init {
        ContextCompat.registerReceiver(app, receiver, IntentFilter(Intent.ACTION_SCREEN_OFF).apply {
            addAction(Intent.ACTION_USER_PRESENT)
            addAction(Intent.ACTION_SCREEN_ON)
            addAction(Intent.ACTION_LOCALE_CHANGED)
            addAction(AppLanguage.ACTION_APP_LANGUAGE_CHANGED)
        }, ContextCompat.RECEIVER_NOT_EXPORTED)
        scope.launch {
            combine(tasks, preferences.catch {
                emit(AgentSettings(taskOverlayEnabled = false))
            }, progress, revision) { currentTasks, currentSettings, currentProgress, _ ->
                Triple(currentTasks, currentSettings, currentProgress)
            }.collect { (currentTasks, currentSettings, currentProgress) ->
                settings = currentSettings
                val voice = voiceSession
                val candidates = currentTasks.values.toList() + listOfNotNull(voice?.input(currentTasks))
                val current = state.select(candidates, visible)
                val voiceStage = voice?.stage?.takeIf { current?.id == voice.id }
                selected = if (voiceStage != null) current?.copy(status = ConversationTaskStatus.RUNNING) else current
                tasks.value = tasks.value.filterKeys(state::isTracked)
                stage = voiceStage ?: currentProgress?.takeIf { it.taskId == selected?.id }?.stage?.toUiStage()
                    ?: ChatPipelineStage.THINKING
                render()
            }
        }
    }

    fun voiceSession(): VoiceSession {
        voiceSession?.close()
        return VoiceSession().also { voiceSession = it }
    }

    inner class VoiceSession internal constructor() : AutoCloseable {
        private val inputId = UUID.randomUUID().toString()
        private val createdAt = System.currentTimeMillis()
        private var taskId: String? = null
        private var pendingInput = false
        private var closed = false
        private var hidden = false
        internal val id get() = if (pendingInput) inputId else taskId ?: inputId
        internal var stage: ChatPipelineStage? = null
            private set

        init { state.track(inputId) }

        fun update(value: VoiceRuntimeState) {
            if (closed) return
            stage = when {
                value.isListening -> ChatPipelineStage.LISTENING
                value.playbackStage != SpeechPlaybackStage.IDLE -> ChatPipelineStage.SPEAKING
                else -> null
            }
            if (taskId == null && stage != null) pendingInput = true
            invalidate()
        }

        fun submitted(id: String) {
            if (closed) return
            taskId = id
            if (hidden) state.hide(id)
            track(id)
            invalidate()
        }

        internal fun input(currentTasks: Map<String, ConversationTaskSummary>): ConversationTaskSummary? {
            if (taskId?.let { it in currentTasks } == true) {
                pendingInput = false
                state.forget(inputId)
            }
            return if (!pendingInput) null else ConversationTaskSummary(
                inputId, null, "", createdAt, ConversationTaskStatus.RUNNING,
                ConversationDeliveryStatus.NONE, null, "", 0, 0,
            )
        }

        internal fun hide() { hidden = true }

        override fun close() {
            if (closed) return
            closed = true
            state.forget(inputId)
            if (voiceSession === this) voiceSession = null
            invalidate()
        }
    }

    fun track(id: String) = scope.launch {
        if (!state.track(id)) return@launch
        observeTask(id).onEach { task ->
            if (task == null) {
                state.forget(id)
                tasks.value -= id
            } else {
                tasks.value += id to task
            }
            invalidate()
        }.takeWhile { it != null && it.status in ChatTaskOverlayState.unfinished }
            .catch {
                state.forget(id)
                tasks.value -= id
                invalidate()
            }.collect()
    }
    fun setAppVisible(value: Boolean) {
        visible = value
        if (value) blockedId = null
        invalidate()
    }
    fun setControlVisible(value: Boolean) {
        controlVisible = value
        if (value) window.dismiss()
        invalidate()
    }

    private fun invalidate() { revision.value += 1 }

    private fun render() {
        language = AppLanguage.resolveContentLocale().language
        val task = selected
        val unlocked = app.getSystemService(PowerManager::class.java).isInteractive &&
            !app.getSystemService(KeyguardManager::class.java).isKeyguardLocked
        if (task == null || visible || controlVisible || !unlocked || !settings.taskOverlayEnabled ||
            !Settings.canDrawOverlays(app) || blockedId == task.id
        ) {
            hintJob?.cancel()
            hintKey = null
            window.dismiss()
            return
        }
        val key = task.id to task.status
        if (hintKey != key) {
            hintKey = key
            hint = true
            hintJob?.cancel()
            hintJob = scope.launch {
                delay(if (task.status in ChatTaskOverlayState.unfinished) 3_000 else 4_000)
                hint = false
            }
        }
        val shown = window.show {
            val current = selected
            if (current != null) MochiTheme(settings.appearance.isDark(isSystemInDarkTheme())) {
                val tone = when (current.status) {
                    ConversationTaskStatus.COMPLETED -> TaskOverlayTone.COMPLETE
                    ConversationTaskStatus.PAUSING, ConversationTaskStatus.PAUSED -> TaskOverlayTone.PAUSED
                    in ChatTaskOverlayState.unfinished -> TaskOverlayTone.RUNNING
                    else -> TaskOverlayTone.FAILED
                }
                val label = when (current.status) {
                    ConversationTaskStatus.COMPLETED -> "Reply ready"
                    ConversationTaskStatus.QUEUED -> "Queued"
                    ConversationTaskStatus.PAUSING, ConversationTaskStatus.PAUSED -> "Paused"
                    ConversationTaskStatus.RUNNING -> stage.displayText()
                    else -> "Task not completed"
                }
                TaskOverlayCapsule(
                    stage = if (tone == TaskOverlayTone.RUNNING) stage else ChatPipelineStage.IDLE,
                    tone = tone,
                    title = if (hint) localizeUiText(label, language) else null,
                    subtitle = if (hint) localizeUiText("Tap to return to chat", language) else null,
                    onClick = ::returnToChat,
                    onHide = {
                        state.hide(current.id)
                        voiceSession?.takeIf { it.id == current.id }?.hide()
                        invalidate()
                    },
                    onDrag = window::drag,
                    onDragEnd = window::snap,
                    clickLabel = localizeUiText(label, language) + ". " + localizeUiText("Tap to return to chat", language),
                )
            }
        }
        if (!shown) {
            blockedId = task.id
            hintJob?.cancel()
        }
    }

    fun returnToChat() {
        try {
            app.startActivity(Intent(app, MainActivity::class.java)
                .setAction(MochiForegroundService.ACTION_OPEN_CONVERSATION)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP))
            window.dismiss()
        } catch (_: android.content.ActivityNotFoundException) {
            // The existing execution notification remains available.
        } catch (_: SecurityException) {
            // OEM background-launch restrictions do not cancel the task.
        }
    }

    override fun close() {
        voiceSession?.close()
        app.unregisterReceiver(receiver)
        window.dismiss()
        scope.cancel()
    }
}
