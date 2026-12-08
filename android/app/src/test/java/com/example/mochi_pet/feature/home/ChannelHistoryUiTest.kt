package com.example.mochi_pet.feature.home

import android.app.Application
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import com.example.mochi_pet.core.channels.ChannelHistorySource
import com.example.mochi_pet.core.channels.ChannelConnection
import com.example.mochi_pet.core.channels.ChannelKind
import com.example.mochi_pet.core.channels.ChannelMessageContent
import com.example.mochi_pet.core.channels.ChannelMessageDetail
import com.example.mochi_pet.core.channels.ChannelMessageFilter
import com.example.mochi_pet.core.channels.ChannelMessagePage
import com.example.mochi_pet.core.channels.ChannelMessageSummary
import com.example.mochi_pet.core.channels.ConversationDeliveryStatus
import com.example.mochi_pet.core.channels.ConversationTaskStatus
import com.example.mochi_pet.core.channels.ConversationTaskSummary
import com.example.mochi_ui.MochiTheme
import java.time.LocalDate
import java.util.Locale
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class, qualifiers = "w320dp-h640dp")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ChannelHistoryUiTest {
    @get:Rule val compose = createComposeRule()
    private val locale = Locale.getDefault()
    private val message = ChannelMessageSummary("request", "task", "wx", "Original name", "WECHAT", 1, "Find coffee nearby", "FAILED")
    private val state = mutableStateOf(ChannelHistoryUiState(
        page = ChannelMessagePage(listOf(message)),
        sources = listOf(ChannelHistorySource("wx", "Original name", "WECHAT")),
    ))

    @Before fun english() { Locale.setDefault(Locale.ENGLISH) }
    @After fun restore() { Locale.setDefault(locale) }

    @Test fun `removed channel remains selectable and date clearing preserves the channel`() {
        val date = LocalDate.of(2026, 12, 7)
        state.value = state.value.copy(filter = ChannelMessageFilter(from = date, through = date))
        var changed: ChannelMessageFilter? = null
        render(onFilter = { changed = it; state.value = state.value.copy(filter = it) },
            connections = listOf(ChannelConnection("live", "Original name", ChannelKind.WECHAT, "fixture-bot", "fixture-owner")))
        compose.onNodeWithTag("channel-history-filter").performClick()
        compose.onNodeWithTag("channel-history-source-live").assertTextEquals("WeChat · Original name")
        compose.onNodeWithTag("channel-history-source-wx").assertTextContains("Removed channel", substring = true).performClick()
        assertEquals(ChannelMessageFilter("wx", date, date), changed)
        compose.onNodeWithText("All dates").performClick()
        assertEquals(ChannelMessageFilter("wx"), changed)
        compose.onNodeWithText("Find coffee nearby").assertIsDisplayed()
        compose.onNodeWithText("Next page").assertIsNotEnabled()
    }

    @Test fun `message preview opens full conversation and transport status stays in optional details`() {
        render(onSelect = {
            state.value = state.value.copy(selected = it, detail = ChannelMessageDetail(
                listOf(ChannelMessageContent("user", "Complete original request", 1),
                    ChannelMessageContent("assistant", "Complete answer", 2)), receipt(),
            ))
        })
        compose.onNodeWithTag("conversation-task-task").assertDoesNotExist()
        compose.onNodeWithTag("channel-message-request").performClick()
        compose.onNodeWithText("Complete original request").assertIsDisplayed()
        compose.waitUntil(10_000) {
            compose.onAllNodesWithText("Complete answer").fetchSemanticsNodes().isNotEmpty()
        }
        compose.onNodeWithText("Complete answer").assertIsDisplayed()
        compose.onNodeWithTag("conversation-task-task").assertDoesNotExist()
        compose.onNodeWithText("Execution and delivery details").performScrollTo().performClick()
        compose.onNodeWithTag("conversation-task-task").performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("Retry reply").assertDoesNotExist()
    }

    @Test fun `long conversation keeps exact stop reachable and partial unknown delivery never offers retry`() {
        var stopped: String? = null
        state.value = state.value.copy(selected = message, detail = ChannelMessageDetail(
            listOf(ChannelMessageContent("user", "Long original request\n".repeat(150), 1)),
            receipt().copy(status = ConversationTaskStatus.PAUSED, delivery = ConversationDeliveryStatus.NONE),
        ))
        render(onCancel = { stopped = it })
        compose.onNodeWithText("Stop").assertIsDisplayed().performClick()
        assertEquals("task", stopped)
        compose.onNodeWithText("Close").assertIsDisplayed()
        compose.runOnIdle {
            state.value = state.value.copy(detail = state.value.detail!!.copy(
                receipt = receipt().copy(delivery = ConversationDeliveryStatus.UNKNOWN, deliveryPartsSent = 1, deliveryPartsTotal = 3),
            ))
        }
        compose.onNodeWithText("Stop").assertDoesNotExist()
        compose.onNodeWithText("Retry reply").assertDoesNotExist()
    }

    private fun receipt() = ConversationTaskSummary("task", "wx", "Original name", 1,
        ConversationTaskStatus.COMPLETED, ConversationDeliveryStatus.SENT, null, "", 1, 1)

    private fun render(
        onFilter: (ChannelMessageFilter) -> Unit = {},
        onSelect: (ChannelMessageSummary) -> Unit = {},
        onCancel: (String) -> Unit = {},
        connections: List<ChannelConnection> = emptyList(),
    ) {
        compose.setContent { MochiTheme {
            ChannelHistorySurface(state.value, connections, {}, onFilter, onSelect,
                { state.value = state.value.copy(selected = null) }, {}, {}, {}, onCancel, {})
        } }
    }
}
