package com.example.mochi_pet.feature.home

import com.example.mochi_pet.platform.channels.ConversationProgress
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow

internal class ChatPipelinePresentation {
    private var local = ChatPipelineUiState()
    private var execution: ChatPipelineUiState? = null
    private val mutableState = MutableStateFlow(local)
    val state = mutableState.asStateFlow()

    @Synchronized
    fun updateLocal(value: ChatPipelineUiState) {
        local = value
        publish()
    }

    @Synchronized
    fun updateExecution(active: String?, progress: ConversationProgress?) {
        execution = if (active == null) ChatPipelineUiState() else conversationPipelineState(active, progress)
        publish()
    }

    private fun publish() {
        mutableState.value = when (local.stage) {
            ChatPipelineStage.LISTENING, ChatPipelineStage.SPEAKING -> local
            else -> execution ?: local
        }
    }
}
