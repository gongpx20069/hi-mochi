package com.example.mochi_pet.feature.home

import com.example.mochi_pet.core.agent.AgentPipelineStage
import com.example.mochi_pet.core.channels.ConversationDeliveryStatus
import com.example.mochi_pet.core.channels.ConversationTaskStatus
import com.example.mochi_pet.core.channels.ConversationTaskSummary
import com.example.mochi_pet.platform.channels.ConversationProgress
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertSame
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class ConversationTaskPresentationTest {
    @Test fun `companion queue excludes terminal receipts and preserves local FIFO before paused remote work`() {
        fun task(id: String, status: String, local: Boolean = false) =
            ConversationTaskChip(id, "Source", status, "NONE", "", sourceLocal = local)
        val tasks = listOf(
            task("old-remote", "QUEUED"), task("paused", "PAUSED"),
            task("failed", "FAILED"), task("first-local", "QUEUED", true),
            task("running", "PAUSING"), task("second-local", "QUEUED", true),
            task("completed", "COMPLETED"), task("cancelled", "CANCELLED"),
            task("interrupted", "INTERRUPTED"), task("expired", "EXPIRED"),
        )
        assertEquals(listOf("running", "first-local", "second-local", "paused", "old-remote"),
            companionQueueTasks(tasks).map { it.id })
    }

    @Test fun `task preview reaches UI independently of the loaded conversation history`() = runTest {
        val receipt = ConversationTaskSummary("queued", null, "", 0, ConversationTaskStatus.QUEUED,
            ConversationDeliveryStatus.NONE, null, "", 0, 0, requestPreview = "Synthetic request")
        val update = conversationTaskUpdates(MutableStateFlow(listOf(receipt)),
            MutableStateFlow(null), MutableStateFlow(null)).first()
        assertEquals("Synthetic request", update.first.cards.single().requestPreview)
    }

    @Test fun `fast completed tasks clear queue handoff even when omitted from attention cards`() = runTest {
        for (completeBeforeAcceptance in listOf(true, false)) {
            val receipt = ConversationTaskSummary("fast", null, "", 0, ConversationTaskStatus.COMPLETED,
                ConversationDeliveryStatus.NONE, null, "", 0, 0)
            val tasks = MutableStateFlow(emptyList<ConversationTaskSummary>())
            val pipeline = ChatPipelinePresentation()
            val collector = backgroundScope.launch {
                conversationTaskUpdates(tasks, MutableStateFlow(null), MutableStateFlow(null))
                    .collect { (cards, active, progress) ->
                        pipeline.updateExecution(active, progress, cards.isSending, cards.taskIds)
                        assertEquals(emptyList<ConversationTaskChip>(), cards.cards)
                    }
            }
            runCurrent()
            pipeline.submissionStarted()
            if (!completeBeforeAcceptance) pipeline.submissionAccepted(receipt.id)
            tasks.value = listOf(receipt)
            runCurrent()
            if (completeBeforeAcceptance) pipeline.submissionAccepted(receipt.id)
            assertEquals(ChatPipelineStage.IDLE, pipeline.state.value.stage)
            collector.cancel()
        }
    }

    @Test fun `progress and active changes reuse history cards until receipts change`() = runTest {
        val receipt = ConversationTaskSummary("active", null, "", 0, ConversationTaskStatus.RUNNING,
            ConversationDeliveryStatus.NONE, null, "", 0, 0)
        val tasks = MutableStateFlow(listOf(receipt) + (1..12).map {
            receipt.copy(id = "failed-$it", status = ConversationTaskStatus.FAILED)
        })
        val active = MutableStateFlow<String?>("active")
        val progress = MutableStateFlow<ConversationProgress?>(null)
        val snapshots = mutableListOf<ConversationTaskCards>()
        val collector = backgroundScope.launch {
            conversationTaskUpdates(tasks, active, progress).collect { snapshots += it.first }
        }
        runCurrent()
        val initial = snapshots.last()
        repeat(1000) {
            progress.value = ConversationProgress("active", AgentPipelineStage.TOOL, "Progress $it")
            runCurrent()
            assertSame(initial, snapshots.last())
            assertSame(initial.cards, snapshots.last().cards)
        }
        active.value = null
        runCurrent()
        assertSame(initial, snapshots.last())
        tasks.value = tasks.value.map { if (it.id == "active") it.copy(step = "Persisted step") else it }
        runCurrent()
        assertNotSame(initial.cards, snapshots.last().cards)
        assertEquals("Persisted step", snapshots.last().cards.first().step)
        collector.cancel()
    }
}
