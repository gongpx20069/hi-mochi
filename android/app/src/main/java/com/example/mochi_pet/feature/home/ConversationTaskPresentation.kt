package com.example.mochi_pet.feature.home

import com.example.mochi_pet.core.channels.ConversationTaskSummary
import com.example.mochi_pet.platform.channels.ConversationProgress
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.map

internal data class ConversationTaskCards(
    val cards: List<ConversationTaskChip>,
    val isSending: Boolean,
    val taskIds: Set<String>,
)

internal fun conversationTaskUpdates(
    tasks: Flow<List<ConversationTaskSummary>>,
    active: Flow<String?>,
    progress: Flow<ConversationProgress?>,
): Flow<Triple<ConversationTaskCards, String?, ConversationProgress?>> = combine(
    tasks.map { summaries ->
        val cards = summaries.map {
            ConversationTaskChip(it.id, if (it.local) "Local" else it.connectionName, it.status.name,
                it.delivery.name, it.error ?: it.step, it.local, it.connectionId,
                it.deliveryPartsSent, it.deliveryPartsTotal, it.requestPreview)
        }
        val unfinished = cards.filter { it.status in unfinishedConversationStatuses }
        ConversationTaskCards(unfinished +
            cards.filter { it.status !in unfinishedConversationStatuses && it.needsAttention }.takeLast(12),
            unfinished.isNotEmpty(), summaries.mapTo(mutableSetOf()) { it.id })
    },
    active,
    progress,
    ::Triple,
)

internal fun companionQueueTasks(tasks: List<ConversationTaskChip>): List<ConversationTaskChip> =
    tasks.filter { it.status in unfinishedConversationStatuses }.sortedBy {
        when {
            it.status == "RUNNING" || it.status == "PAUSING" -> 0
            it.sourceLocal -> 1
            it.status == "PAUSED" -> 2
            else -> 3
        }
    }
