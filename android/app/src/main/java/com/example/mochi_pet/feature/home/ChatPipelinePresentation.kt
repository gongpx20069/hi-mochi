package com.example.mochi_pet.feature.home

import com.example.mochi_pet.platform.channels.ConversationProgress
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow

internal class ChatPipelinePresentation {
    private var local = ChatPipelineUiState()
    private var execution: ChatPipelineUiState? = null
    private var submitting = false
    private var awaitingTask: String? = null
    private var knownTasks: Set<String> = emptySet()
    private val mutableState = MutableStateFlow(local)
    val state = mutableState.asStateFlow()

    @Synchronized
    fun updateLocal(value: ChatPipelineUiState) {
        local = value
        publish()
    }

    @Synchronized
    fun submissionStarted() {
        submitting = true
        local = ChatPipelineUiState()
        publish()
    }

    @Synchronized
    fun submissionAccepted(taskId: String) {
        submitting = false
        awaitingTask = taskId.takeUnless { it in knownTasks }
        publish()
    }

    @Synchronized
    fun submissionFailed() {
        submitting = false
        awaitingTask = null
        local = ChatPipelineUiState()
        publish()
    }

    @Synchronized
    fun updateExecution(active: String?, progress: ConversationProgress?, pending: Boolean = false, taskIds: Set<String> = emptySet()) {
        knownTasks = taskIds
        if (awaitingTask in knownTasks) awaitingTask = null
        execution = when {
            active != null -> conversationPipelineState(active, progress)
            pending -> ChatPipelineUiState(ChatPipelineStage.QUEUED)
            else -> ChatPipelineUiState()
        }
        publish()
    }

    private fun publish() {
        mutableState.value = when (local.stage) {
            ChatPipelineStage.LISTENING, ChatPipelineStage.SPEAKING -> local
            else -> when {
                execution?.isActive == true -> requireNotNull(execution)
                submitting -> ChatPipelineUiState(ChatPipelineStage.QUEUED, "Submitting request")
                awaitingTask != null -> ChatPipelineUiState(ChatPipelineStage.QUEUED)
                else -> execution ?: local
            }
        }
    }
}
