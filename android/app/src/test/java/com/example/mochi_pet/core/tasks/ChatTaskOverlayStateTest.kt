package com.example.mochi_pet.core.tasks

import com.example.mochi_pet.core.channels.ConversationDeliveryStatus
import com.example.mochi_pet.core.channels.ConversationTaskStatus
import com.example.mochi_pet.core.channels.ConversationTaskSummary
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ChatTaskOverlayStateTest {
    @Test fun `only admitted local chat tasks appear and a process restart cannot resurrect a badge`() {
        val state = ChatTaskOverlayState()
        val local = task("chat")
        val channel = task("remote").copy(connectionId = "channel")
        val replyEvent = task("follow-up").copy(replyEvent = true)
        val companion = task("companion")
        listOf(local, channel, replyEvent).forEach { state.track(it.id) }
        val tasks = listOf(channel, replyEvent, companion, local)
        assertNull(state.select(tasks, appVisible = true))
        assertEquals(local, state.select(tasks, appVisible = false))
        assertNull(ChatTaskOverlayState().select(tasks, appVisible = false))
    }

    @Test fun `running tasks precede completed badges and hiding one never cancels or hides another`() {
        val state = ChatTaskOverlayState()
        val ready = task("old").copy(status = ConversationTaskStatus.COMPLETED)
        val running = task("active")
        val queued = task("next").copy(status = ConversationTaskStatus.QUEUED)
        val tasks = listOf(ready, running, queued)
        tasks.forEach { state.track(it.id) }
        assertEquals(running, state.select(tasks, false))
        state.hide(running.id)
        assertEquals(queued, state.select(tasks, false))
        assertEquals(ConversationTaskStatus.RUNNING, running.status)
        state.hide(queued.id)
        assertEquals(ready, state.select(tasks, false))
        state.select(tasks, true)
        assertNull(state.select(tasks, false))
    }

    @Test fun `all terminal outcomes retain their real status until the user returns`() {
        for (status in listOf(ConversationTaskStatus.COMPLETED, ConversationTaskStatus.FAILED,
            ConversationTaskStatus.CANCELLED, ConversationTaskStatus.INTERRUPTED, ConversationTaskStatus.EXPIRED)) {
            val state = ChatTaskOverlayState()
            val task = task("chat").copy(status = status)
            state.track(task.id)
            assertEquals(status, state.select(listOf(task), false)?.status)
            state.select(listOf(task), true)
            assertFalse(state.isTracked(task.id))
            assertNull(state.select(listOf(task), false))
        }
    }

    @Test fun `hiding a terminal badge releases its tracking and hidden state`() {
        val state = ChatTaskOverlayState()
        val ready = task("chat").copy(status = ConversationTaskStatus.COMPLETED)
        assertTrue(state.track(ready.id))
        assertFalse(state.track(ready.id))
        state.hide(ready.id)
        assertNull(state.select(listOf(ready), false))
        assertFalse(state.isTracked(ready.id))
        state.track(ready.id)
        assertEquals(ready, state.select(listOf(ready), false))
    }

    private fun task(id: String) = ConversationTaskSummary(
        id, null, "", 1, ConversationTaskStatus.RUNNING, ConversationDeliveryStatus.NONE, null, "", 0, 0,
    )
}
