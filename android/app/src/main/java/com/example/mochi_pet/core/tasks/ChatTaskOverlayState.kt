package com.example.mochi_pet.core.tasks

import com.example.mochi_pet.core.channels.ConversationTaskStatus
import com.example.mochi_pet.core.channels.ConversationTaskSummary

internal class ChatTaskOverlayState {
    private val tracked = mutableSetOf<String>()
    private val hidden = mutableSetOf<String>()

    fun track(id: String) { tracked += id }
    fun hide(id: String) { hidden += id }

    fun select(tasks: List<ConversationTaskSummary>, appVisible: Boolean): ConversationTaskSummary? {
        val current = tasks.filter { it.id in tracked && it.local && !it.replyEvent }
        if (appVisible) {
            val seen = current.filter { it.status !in unfinished }.map { it.id }.toSet()
            tracked.removeAll(seen)
            hidden.removeAll(seen)
            return null
        }
        return current.asSequence().filter { it.id !in hidden }.minWithOrNull(
            compareBy<ConversationTaskSummary> {
                when (it.status) {
                    ConversationTaskStatus.RUNNING, ConversationTaskStatus.PAUSING, ConversationTaskStatus.PAUSED -> 0
                    ConversationTaskStatus.QUEUED -> 1
                    else -> 2
                }
            }.thenByDescending { it.createdAt },
        )
    }

    companion object {
        val unfinished = setOf(ConversationTaskStatus.QUEUED, ConversationTaskStatus.RUNNING,
            ConversationTaskStatus.PAUSING, ConversationTaskStatus.PAUSED)
    }
}
