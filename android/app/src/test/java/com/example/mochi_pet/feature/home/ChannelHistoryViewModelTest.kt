package com.example.mochi_pet.feature.home

import com.example.mochi_pet.core.channels.ChannelHistorySource
import com.example.mochi_pet.core.channels.ChannelMessageContent
import com.example.mochi_pet.core.channels.ChannelMessageCursor
import com.example.mochi_pet.core.channels.ChannelMessageDetail
import com.example.mochi_pet.core.channels.ChannelMessageFilter
import com.example.mochi_pet.core.channels.ChannelMessageHistory
import com.example.mochi_pet.core.channels.ChannelMessagePage
import com.example.mochi_pet.core.channels.ChannelMessageSummary
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class ChannelHistoryViewModelTest {
    @Test fun `filter changes reset cursor and cancel obsolete page and detail collectors`() = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        val repository = HistoryFake()
        val model = ChannelHistoryViewModel(repository)
        try {
            model.open("wx")
            advanceUntilIdle()
            val first = repository.pages.last()
            first.value = ChannelMessagePage(listOf(repository.message), hasNext = true)
            advanceUntilIdle()
            model.next()
            advanceUntilIdle()
            assertEquals(ChannelMessageCursor(1, "message"), repository.queries.last().second)
            assertEquals(0, first.subscriptionCount.value)
            model.select(repository.message)
            advanceUntilIdle()
            assertEquals(1, repository.details.subscriptionCount.value)
            model.filter(ChannelMessageFilter("feishu"))
            advanceUntilIdle()
            assertEquals(ChannelMessageFilter("feishu") to null, repository.queries.last())
            assertEquals(0, repository.details.subscriptionCount.value)
            first.value = ChannelMessagePage(listOf(repository.message.copy(preview = "Stale page")))
            repository.details.value = ChannelMessageDetail(listOf(ChannelMessageContent("user", "Stale detail", 1)), null)
            advanceUntilIdle()
            assertEquals(emptyList<ChannelMessageSummary>(), model.state.value.page.messages)
            assertNull(model.state.value.selected)
            assertNull(model.state.value.detail)
            model.close()
            advanceUntilIdle()
            assertEquals(0, repository.pages.last().subscriptionCount.value)
            assertEquals(0, repository.channels.subscriptionCount.value)
        } finally {
            model.close()
            Dispatchers.resetMain()
        }
    }

    private class HistoryFake : ChannelMessageHistory {
        val message = ChannelMessageSummary("message", "task", "wx", "Channel", "WECHAT", 1, "Request", "RUNNING")
        val channels = MutableStateFlow(emptyList<ChannelHistorySource>())
        val details = MutableStateFlow(ChannelMessageDetail(emptyList(), null))
        val pages = mutableListOf<MutableStateFlow<ChannelMessagePage>>()
        val queries = mutableListOf<Pair<ChannelMessageFilter, ChannelMessageCursor?>>()
        override fun sources() = channels
        override fun page(filter: ChannelMessageFilter, cursor: ChannelMessageCursor?): MutableStateFlow<ChannelMessagePage> {
            queries.add(filter to cursor)
            return MutableStateFlow(ChannelMessagePage()).also(pages::add)
        }
        override fun detail(message: ChannelMessageSummary) = details
    }
}
