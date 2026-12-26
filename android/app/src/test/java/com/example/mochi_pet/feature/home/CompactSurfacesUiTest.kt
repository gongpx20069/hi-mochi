package com.example.mochi_pet.feature.home

import android.app.Application
import android.graphics.Bitmap
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.ViewRootForTest
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performImeAction
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.click
import androidx.compose.ui.test.swipeDown
import androidx.compose.ui.test.assertIsOn
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.TextLayoutResult
import com.example.mochi_pet.core.model.MochiSurface
import com.example.mochi_pet.core.lab.MiniAppStore
import com.example.mochi_pet.feature.lab.LabScreen
import com.example.mochi_pet.feature.lab.IconCrop
import com.example.mochi_pet.core.navigation.MochiNavigationIntent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.height
import androidx.compose.ui.unit.width
import com.example.mochi_pet.core.voice.VoiceRuntimeState
import com.example.mochi_pet.core.channels.ChannelConnection
import com.example.mochi_pet.core.channels.ChannelKind
import com.example.mochi_pet.core.channels.ConversationDeliveryStatus
import com.example.mochi_pet.core.channels.FileDeliverySummary
import kotlinx.coroutines.flow.MutableStateFlow
import com.example.mochi_ui.MochiTheme
import java.io.File
import java.util.Locale
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import androidx.compose.ui.test.assertTextContains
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
class CompactSurfacesUiTest {
    @get:Rule val compose = createComposeRule()
    private val locale = Locale.getDefault()
    private val state = mutableStateOf(ConversationUiState())
    private val voice = mutableStateOf(VoiceRuntimeState(recognitionAvailable = true))
    private val ready = mutableStateOf(true)
    private val muted = mutableStateOf(false)
    private val dark = mutableStateOf(true)
    private val sent = mutableListOf<String>()
    private var started = 0
    private var stopped = 0
    private var cancelled = 0
    private var dictationCancelled = 0

    @Before fun english() { Locale.setDefault(Locale.ENGLISH) }
    @After fun restore() { Locale.setDefault(locale) }

    @Test fun `HTML card keeps native summary and close outside the web viewport at large font size`() {
        val card = com.example.mochi_pet.core.presentation.CardPresentation(
            type = com.example.mochi_pet.core.presentation.CardType.INSIGHT,
            placement = com.example.mochi_pet.core.presentation.CardPlacement.HOME,
            title = "Visual result", body = "Native summary",
            html = com.example.mochi_pet.core.presentation.CardHtml.parse("<p>Visual content</p>"),
        )
        var restored = false
        compose.setContent {
            MochiTheme {
                CompositionLocalProvider(LocalDensity provides Density(1f, 1.8f)) {
                    HomePresentationSurface(
                        surface = MochiSurface.Card, pipelineState = ChatPipelineUiState(),
                        wakeState = com.example.mochi_pet.core.wake.WakeRuntimeState(),
                        focusMode = false, weatherState = WeatherUiState(), card = card,
                        cameraSnapshot = null,
                        onNavigate = { restored = it == MochiNavigationIntent.ShowFace },
                        onCardAction = { _, _ -> }, onDismissCameraSnapshot = {}, onFocus = {},
                    )
                }
            }
        }
        compose.onNodeWithText("Native summary").assertIsDisplayed()
        compose.onNodeWithContentDescription("Restore Mochi's face").assertIsDisplayed().performClick()
        assertTrue(restored)
    }

    @Test fun `changing chat appearance preserves draft source status and expanded task details`() {
        state.value = state.value.copy(queueEnabled = true, isSending = true,
            messages = listOf(ConversationMessage("user", ConversationRole.USER, "Request",
                java.time.Instant.EPOCH, taskId = "active")),
            tasks = listOf(ConversationTaskChip("active", "Local", "RUNNING", "NONE", "Current tool", true)))
        renderConversation()
        compose.onNodeWithTag("conversation-input").performTextInput("Keep this draft")
        compose.onNodeWithTag("message-task-active").performClick()
        compose.runOnIdle { dark.value = false }
        compose.onNodeWithTag("conversation-task-active").assertIsDisplayed()
        compose.onNodeWithText("Keep this draft").assertIsDisplayed()
        compose.onNodeWithText("Current tool").assertIsDisplayed()
        captureFixture("conversation-composer", "conversation-light-appearance.png")
        compose.runOnIdle { dark.value = true }
        compose.onNodeWithTag("conversation-task-active").assertIsDisplayed()
        assertEquals("Keep this draft", state.value.draft)
    }

    @Test fun `one channel starts at the top of a centered host and opens all message history`() {
        val connection = ChannelConnection("wx", "WeChat 1", ChannelKind.WECHAT, "fixture-bot", "fixture-owner")
        val opened = mutableListOf<String?>()
        compose.setContent { MochiTheme { androidx.compose.material3.Surface {
            Box(Modifier.fillMaxSize().padding(18.dp).testTag("channel-viewport"),
                contentAlignment = androidx.compose.ui.Alignment.Center) {
                ChannelsSurface(listOf(connection), emptyMap(), onAdd = {}, onEdit = {},
                    onRemove = {}, onEnabled = { _, _ -> }, onHistory = opened::add)
            }
        } } }
        val viewport = compose.onNodeWithTag("channel-viewport").getUnclippedBoundsInRoot()
        val list = compose.onNodeWithTag("channels-screen").getUnclippedBoundsInRoot()
        assertEquals(viewport.top, list.top)
        assertEquals(viewport.height, list.height)
        assertEquals(viewport.top, compose.onNodeWithTag("channel-header").getUnclippedBoundsInRoot().top)
        val cardTitle = compose.onNodeWithText("WeChat 1").assertIsDisplayed().getUnclippedBoundsInRoot()
        assertTrue(cardTitle.top < viewport.top + viewport.height / 2)
        captureFixture("channel-viewport", "channels-one-connection.png")
        compose.onNodeWithTag("channel-activity").performClick()
        assertEquals(listOf<String?>(null), opened)
    }

    @Test fun `channel records stay behind entry and survive removing every connection`() {
        val connection = ChannelConnection("wx", "WeChat 1", ChannelKind.WECHAT, "fixture-bot", "fixture-owner")
        val connections = mutableStateOf(listOf(connection))
        val opened = mutableListOf<String?>()
        compose.setContent { MochiTheme { androidx.compose.material3.Surface {
            ChannelsSurface(connections.value, emptyMap(), onAdd = {}, onEdit = {},
                onRemove = { connections.value = emptyList() }, onEnabled = { _, _ -> },
                onHistory = opened::add)
        } } }
        compose.onNodeWithTag("conversation-task-failed").assertDoesNotExist()
        compose.onNodeWithText("Remove").assertDoesNotExist()
        compose.onNodeWithTag("channel-activity-wx").assertDoesNotExist()
        compose.onNodeWithTag("channel-manage-wx").performClick()
        compose.onNodeWithTag("channel-activity-wx").performClick()
        assertEquals(listOf("wx"), opened)
        compose.onNodeWithTag("channel-manage-wx").performClick()
        compose.onNodeWithText("Remove").performClick()
        compose.onNodeWithText("Connect your first channel").assertIsDisplayed()
        compose.onNodeWithText("Removing connections does not delete conversation history.").performScrollTo().assertIsDisplayed()
        captureFixture("channels-screen", "channels-empty.png")
        compose.onNodeWithTag("channel-activity").performScrollTo().performClick()
        assertEquals(listOf("wx", null), opened)
    }

    @Test fun `live task progress stops overriding terminal multipart delivery details`() {
        val task = mutableStateOf(ConversationTaskChip("remote", "Channel", "RUNNING", "NONE", "Stored step"))
        compose.setContent { MochiTheme {
            ConversationTaskRow(task.value, {}, onRetry = {},
                progress = com.example.mochi_pet.platform.channels.ConversationProgress("remote",
                    com.example.mochi_pet.core.agent.AgentPipelineStage.TOOL, "Live detail"))
        } }
        compose.onNodeWithText("Live detail").assertIsDisplayed()
        compose.runOnIdle {
            task.value = task.value.copy(status = "COMPLETED", delivery = "UNKNOWN",
                step = "Check original chat", deliveryPartsSent = 1, deliveryPartsTotal = 3)
        }
        compose.onNodeWithText("Live detail").assertDoesNotExist()
        compose.onNodeWithText("Check original chat").assertIsDisplayed()
        compose.onNodeWithText("Confirmed reply parts: 1/3").assertIsDisplayed()
        compose.onNodeWithText("Retry reply").assertDoesNotExist()
    }

    @Test fun `channel setup defaults to WeChat and preserves a custom name across platforms`() {
        val existing = listOf(ChannelConnection("wx", "WeChat 1", ChannelKind.WECHAT, "fixture-bot", "fixture-owner"))
        compose.setContent { MochiTheme {
            ChannelEditorForm(null, existing, false, null, null, false, {}, { _, _ -> }, {}, {}, {})
        } }
        compose.onNodeWithText("WeChat").assertIsSelected()
        assertTrue(compose.onNodeWithText("WeChat").getUnclippedBoundsInRoot().left <
            compose.onNodeWithText("Feishu").getUnclippedBoundsInRoot().left)
        compose.onNodeWithTag("channel-name").assertDoesNotExist()
        compose.onNodeWithText("WeChat 2").assertIsDisplayed()
        captureFixture("channel-editor", "channels-add-platform.png")
        compose.onNodeWithText("Feishu").performClick()
        compose.onNodeWithText("Feishu 1").assertIsDisplayed()
        compose.onNodeWithTag("channel-edit-name").performClick()
        val name = compose.onNodeWithTag("channel-name")
        name.performTextReplacement("My connection")
        compose.onNodeWithText("DingTalk").performScrollTo().performClick()
        assertEquals("My connection", name.fetchSemanticsNode().config[SemanticsProperties.EditableText].text)
    }

    @Test fun `channel setup keeps consent and QR action reachable at double Chinese font size`() {
        Locale.setDefault(Locale.SIMPLIFIED_CHINESE)
        var loginName: String? = null
        compose.setContent { MochiTheme {
            CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, 2f)) {
                ChannelEditorForm(null, emptyList(), false, null, null, false, {},
                    { name, _ -> loginName = name }, {}, {}, {})
            }
        } }
        compose.onNodeWithTag("channel-setup-next").performScrollTo().assertIsNotEnabled()
        compose.onNodeWithContentDescription("共享历史").performScrollTo().performClick()
        compose.onNodeWithTag("channel-setup-next").performScrollTo().assertIsEnabled()
        captureFixture("channel-editor", "channels-add-large-text.png")
        compose.onNodeWithTag("channel-setup-next").performClick()
        assertEquals("微信 1", loginName)
    }

    @Test fun `platform credentials appear only after consent and do not cross platforms`() {
        var saved: com.example.mochi_pet.core.channels.ChannelDraft? = null
        compose.setContent { MochiTheme {
            ChannelEditorForm(null, emptyList(), false, null, null, false,
                { saved = it }, { _, _ -> error("Only WeChat requests QR login") }, {}, {}, {})
        } }
        compose.onNodeWithText("Feishu").performClick()
        compose.onNodeWithTag("channel-app-id").assertDoesNotExist()
        compose.onNodeWithTag("channel-setup-next").performScrollTo().assertIsNotEnabled()
        compose.onNodeWithContentDescription("Shared history").performScrollTo().performClick()
        compose.onNodeWithTag("channel-setup-next").performScrollTo().performClick()
        compose.onNodeWithTag("channel-save").performScrollTo().assertIsNotEnabled()
        compose.onNodeWithTag("channel-app-id").performScrollTo().performTextInput("fixture-app")
        compose.onNodeWithTag("channel-secret").performScrollTo().performTextInput("fixture-credential")
        compose.onNodeWithTag("channel-owner").performScrollTo().performTextInput("fixture-owner")
        compose.onNodeWithTag("channel-save").performScrollTo().assertIsEnabled()
        compose.onNodeWithTag("channel-setup-back").performScrollTo().performClick()
        compose.onNodeWithText("DingTalk").performScrollTo().performClick()
        compose.onNodeWithTag("channel-setup-next").performScrollTo().performClick()
        listOf("channel-app-id", "channel-secret", "channel-owner").forEach { tag ->
            assertEquals("", compose.onNodeWithTag(tag).performScrollTo().fetchSemanticsNode()
                .config[SemanticsProperties.EditableText].text)
        }
        compose.onNodeWithTag("channel-app-id").performScrollTo().performTextInput("fixture-dingtalk")
        compose.onNodeWithTag("channel-secret").performScrollTo().performTextInput("fixture-credential")
        compose.onNodeWithTag("channel-owner").performScrollTo().performTextInput("fixture-owner")
        compose.onNodeWithTag("channel-save").performScrollTo().performClick()
        assertEquals(ChannelKind.DINGTALK, saved?.kind)
        assertEquals("DingTalk 1", saved?.name)
        assertEquals("fixture-dingtalk", saved?.appId)
    }

    @Test fun `QR step keeps errors visible and back cancels login without saving`() {
        var logins = 0
        var cancellations = 0
        var dismissals = 0
        val feedback = mutableStateOf<String?>(null)
        compose.setContent { MochiTheme {
            ChannelEditorForm(null, emptyList(), false, feedback.value, null, false,
                { error("QR login persists through the ViewModel, not the credential form") },
                { _, _ -> logins++ }, {}, { cancellations++ }, { dismissals++ })
        } }
        compose.onNodeWithContentDescription("Shared history").performScrollTo().performClick()
        compose.onNodeWithTag("channel-setup-next").performScrollTo().performClick()
        assertEquals(1, logins)
        compose.onNodeWithTag("channel-setup-next").assertDoesNotExist()
        compose.runOnIdle { feedback.value = "Login expired. Start again." }
        compose.onNodeWithText("Login expired. Start again.").performScrollTo().assertIsDisplayed()
        assertEquals(0, dismissals)
        compose.onNodeWithTag("channel-setup-back").performScrollTo().performClick()
        assertEquals(1, cancellations)
        compose.onNodeWithTag("channel-generated-name").assertIsDisplayed()
        compose.onNodeWithTag("channel-setup-next").performScrollTo().assertIsEnabled()
    }

    @Test fun `platform marks and management sheet preserve receiving and original account`() {
        val connections = mutableStateOf(channelPlatforms.map { kind ->
            ChannelConnection(kind.name, channelPlatformLabel(kind.name) + " 1", kind, "fixture-account", "fixture-owner")
        })
        var adds = 0
        var history: String? = null
        compose.setContent { MochiTheme { androidx.compose.material3.Surface {
            ChannelsSurface(connections.value, emptyMap(), onAdd = { adds++ }, onEdit = {},
                onRemove = {}, onEnabled = { id, enabled ->
                    connections.value = connections.value.map { if (it.id == id) it.copy(enabled = enabled) else it }
                }, onHistory = { history = it })
        } } }
        channelPlatforms.forEach { kind ->
            compose.onNodeWithTag("channel-mark-${kind.name}", useUnmergedTree = true).performScrollTo().assertIsDisplayed()
        }
        captureFixture("channels-screen", "channels-platform-marks.png")
        compose.onNodeWithTag("channel-add").performScrollTo().performClick()
        assertEquals(1, adds)
        compose.onNodeWithTag("channel-manage-WECHAT").performScrollTo().performClick()
        compose.onNodeWithText("Manage connection").assertIsDisplayed()
        compose.onNodeWithText("fixture-account").assertIsDisplayed()
        compose.onNode(hasTestTag("channel-receive-WECHAT") and hasAnyAncestor(hasTestTag("channel-management")))
            .performScrollTo().performClick()
        assertTrue(connections.value.first().enabled)
        compose.onNodeWithText("fixture-account").assertIsDisplayed()
        captureFixture("channel-activity-WECHAT", "channels-manage.png")
        compose.onNodeWithTag("channel-activity-WECHAT").performScrollTo().performClick()
        assertEquals("WECHAT", history)
    }

    @Test fun `editing a WeChat name saves without a new QR login`() {
        val connection = ChannelConnection("wx", "Custom name", ChannelKind.WECHAT, "fixture-bot", "fixture-owner")
        var saved: com.example.mochi_pet.core.channels.ChannelDraft? = null
        compose.setContent { MochiTheme {
            ChannelEditorForm(connection, listOf(connection), false, null, null, false,
                { saved = it }, { _, _ -> error("Rename must not log in") }, {}, {}, {})
        } }
        compose.onNodeWithTag("channel-name").performTextReplacement("New name")
        compose.onNodeWithText("Save").performScrollTo().performClick()
        assertEquals("New name", saved?.name)
        assertEquals("wx", saved?.id)
        assertEquals("", saved?.secret)
        assertEquals("fixture-owner", saved?.ownerId)
    }

    @Test fun `task details open only from message status and retain exact stop without stacked notices`() {
        val failed = ConversationTaskChip("failed", "WeChat 1", "FAILED", "NONE", "Task failed", connectionId = "wx")
        val active = failed.copy(id = "active", status = "PAUSED")
        state.value = state.value.copy(tasks = listOf(failed, active),
            messages = listOf(
                ConversationMessage("user", ConversationRole.USER, "A request", java.time.Instant.EPOCH, taskId = failed.id),
                ConversationMessage("next", ConversationRole.USER, "Another request", java.time.Instant.EPOCH, taskId = active.id),
            ))
        val stopped = mutableListOf<String>()
        renderConversation(onCancelTask = stopped::add)
        compose.onNodeWithTag("conversation-task-failed").assertDoesNotExist()
        compose.onNodeWithTag("conversation-task-active").assertDoesNotExist()
        compose.onNodeWithTag("message-task-failed").performScrollTo().performClick()
        compose.onNodeWithTag("conversation-task-failed").performScrollTo().assertIsDisplayed()
        compose.onNodeWithTag("message-task-failed").performScrollTo().performClick()
        compose.onNodeWithTag("conversation-task-failed").assertDoesNotExist()
        compose.onNodeWithTag("message-task-active").performScrollTo().performClick()
        compose.onNodeWithText("Stop").performScrollTo().performClick()
        assertEquals(listOf("active"), stopped)
        assertEquals(listOf(failed, active), state.value.tasks)
        assertTrue(sent.isEmpty())
    }

    @Test fun `connection named Local is not translated into a source classification`() {
        Locale.setDefault(Locale.SIMPLIFIED_CHINESE)
        compose.setContent { MochiTheme {
            ConversationTaskRow(ConversationTaskChip("remote", "Local", "QUEUED", "NONE", ""), {})
        } }
        compose.onNodeWithText("Local").assertIsDisplayed()
        compose.onNodeWithText("本机").assertDoesNotExist()
    }

    @Test fun `queued mode keeps composer enabled while another task runs and shows source tag`() {
        state.value = state.value.copy(
            queueEnabled = true, isSending = true,
            messages = listOf(ConversationMessage("channel-message", ConversationRole.USER, "External request",
                java.time.Instant.EPOCH, sourceName = "Custom name", sourcePlatform = "FEISHU",
                sourceConnectionId = "connection-a", taskId = "task-a")),
        )
        renderConversation()
        compose.onNodeWithText("Feishu · Custom name").assertIsDisplayed()
        compose.onNodeWithTag("conversation-input").assertIsEnabled().performTextInput("Local priority")
        compose.onNodeWithContentDescription("Send").performClick()
        assertEquals(listOf("Local priority"), sent)
        assertEquals(0, cancelled)
    }

    @Test fun `local channel and scheduled source tags align with their own user and assistant bubbles`() {
        renderConversation()
        for ((connection, runId) in listOf(null to null, "channel" to null, null to "scheduled-run")) {
            compose.runOnIdle {
                state.value = state.value.copy(messages = listOf(
                    ConversationMessage("user", ConversationRole.USER, "Request", java.time.Instant.EPOCH,
                        taskId = if (runId == null) "task" else null, sourceConnectionId = connection,
                        sourceName = "Bot", sourcePlatform = "WECHAT", sourceRunId = runId),
                    ConversationMessage("assistant", ConversationRole.ASSISTANT, "Reply", java.time.Instant.EPOCH,
                        taskId = if (runId == null) "task" else null, sourceConnectionId = connection,
                        sourceName = "Bot", sourcePlatform = "WECHAT", sourceRunId = runId),
                ))
            }
            compose.waitUntil(10_000) {
                compose.onAllNodesWithText("Reply").fetchSemanticsNodes().isNotEmpty()
            }
            val userTag = compose.onNodeWithTag("message-source-user").assertIsDisplayed().getUnclippedBoundsInRoot()
            val userBody = compose.onNodeWithTag("message-body-user").assertIsDisplayed().getUnclippedBoundsInRoot()
            val replyTag = compose.onNodeWithTag("message-source-assistant").assertIsDisplayed().getUnclippedBoundsInRoot()
            val replyBody = compose.onNodeWithTag("message-body-assistant").assertIsDisplayed().getUnclippedBoundsInRoot()
            assertEquals(userBody.right, userTag.right)
            assertEquals(replyBody.left, replyTag.left)
            assertTrue(userTag.bottom <= userBody.top)
            assertTrue(replyTag.bottom <= replyBody.top)
            compose.onAllNodesWithText(when {
                connection != null -> "WeChat · Bot"
                runId != null -> "Local · Scheduled task"
                else -> "Local"
            }).assertCountEquals(2)
        }
    }

    @Test fun `message status stays compact and opens details at normal font size`() = assertCompactMessageStatus(1f)

    @Test fun `message status stays compact and opens details at large font size`() = assertCompactMessageStatus(2f)

    private fun assertCompactMessageStatus(fontScale: Float) {
        Locale.setDefault(Locale.SIMPLIFIED_CHINESE)
        renderConversation(fontScale = fontScale)
        for (connection in listOf(null, "channel")) {
            compose.runOnIdle {
                state.value = state.value.copy(
                    messages = listOf(ConversationMessage("user", ConversationRole.USER, "Request",
                        java.time.Instant.EPOCH, taskId = "task", sourceConnectionId = connection,
                        sourceName = "Bot", sourcePlatform = "FEISHU")),
                    tasks = listOf(ConversationTaskChip("task", "Bot", "RUNNING", "NONE", "",
                        sourceLocal = connection == null, connectionId = connection)),
                )
            }
            val source = compose.onNodeWithText(if (connection == null) "本机" else "飞书 · Bot", useUnmergedTree = true)
            val status = compose.onNodeWithText("执行中", useUnmergedTree = true)
            source.assertIsDisplayed()
            status.assertIsDisplayed()
            val sourceLayouts = mutableListOf<TextLayoutResult>()
            val statusLayouts = mutableListOf<TextLayoutResult>()
            source.performSemanticsAction(SemanticsActions.GetTextLayoutResult) { it(sourceLayouts) }
            status.performSemanticsAction(SemanticsActions.GetTextLayoutResult) { it(statusLayouts) }
            val sourceLayout = sourceLayouts.single()
            val statusLayout = statusLayouts.single()
            assertEquals(sourceLayout.layoutInput.style.fontSize, statusLayout.layoutInput.style.fontSize)
            assertEquals(source.fetchSemanticsNode().boundsInRoot.top + sourceLayout.firstBaseline,
                status.fetchSemanticsNode().boundsInRoot.top + statusLayout.firstBaseline, 1f)
            val sourceBounds = compose.onNodeWithTag("message-source-user").getUnclippedBoundsInRoot()
            val statusBounds = compose.onNodeWithTag("message-task-task").getUnclippedBoundsInRoot()
            assertEquals(sourceBounds.top, statusBounds.top)
            assertEquals(sourceBounds.height, statusBounds.height)
            assertTrue(sourceLayout.layoutInput.style.color != statusLayout.layoutInput.style.color)
            compose.onNodeWithTag("message-task-task").performClick()
            compose.onNodeWithTag("conversation-task-task").assertIsDisplayed()
            compose.onNodeWithTag("message-task-task").performClick()
            compose.onNodeWithTag("conversation-task-task").assertDoesNotExist()
            val bodyTop = compose.onNodeWithTag("message-body-user").getUnclippedBoundsInRoot().top
            compose.runOnIdle { state.value = state.value.copy(tasks = emptyList()) }
            assertEquals(bodyTop, compose.onNodeWithTag("message-body-user").getUnclippedBoundsInRoot().top)
        }
    }

    @Test fun `queued local request explains browser ownership without changing remote progress`() {
        state.value = state.value.copy(
            messages = listOf(ConversationMessage("user", ConversationRole.USER, "Request",
                java.time.Instant.EPOCH, taskId = "local")),
            tasks = listOf(ConversationTaskChip("local", "Local", "QUEUED", "NONE", "", sourceLocal = true)),
            taskProgress = com.example.mochi_pet.platform.channels.ConversationProgress(
                "remote", com.example.mochi_pet.core.agent.AgentPipelineStage.SUBAGENT, "Researching",
                "Waiting for the browser operation before yielding."),
        )
        renderConversation()
        compose.onNodeWithTag("message-task-local").performClick()
        compose.onNodeWithText("Waiting for the browser operation before yielding.").assertIsDisplayed()
    }

    @Test fun `scheduled source tags are localized and legacy messages remain untagged`() {
        Locale.setDefault(Locale.SIMPLIFIED_CHINESE)
        state.value = state.value.copy(messages = listOf(
            ConversationMessage("user", ConversationRole.USER, "Scheduled request", java.time.Instant.EPOCH,
                sourceRunId = "scheduled-run"),
            ConversationMessage("assistant", ConversationRole.ASSISTANT, "Scheduled reply", java.time.Instant.EPOCH,
                sourceRunId = "scheduled-run"),
        ))
        renderConversation()
        compose.onAllNodesWithText("本机 · 定时任务").assertCountEquals(2)
        compose.runOnIdle {
            state.value = state.value.copy(messages = state.value.messages.map { it.copy(sourceRunId = null) })
        }
        compose.onNodeWithTag("message-source-user").assertDoesNotExist()
        compose.onNodeWithTag("message-source-assistant").assertDoesNotExist()
    }

    @Test fun `assistant bubbles render Markdown while user text stays literal`() {
        state.value = state.value.copy(messages = listOf(
            ConversationMessage("user", ConversationRole.USER, "**Literal user**", java.time.Instant.EPOCH),
            ConversationMessage("assistant", ConversationRole.ASSISTANT, "**Rendered reply**", java.time.Instant.EPOCH),
        ))
        renderConversation()
        compose.waitUntil(10_000) {
            compose.onAllNodesWithText("Rendered reply").fetchSemanticsNodes().isNotEmpty()
        }
        compose.onNodeWithText("**Literal user**").assertIsDisplayed()
        compose.onNodeWithText("Rendered reply").assertIsDisplayed()
        compose.onNodeWithText("**Rendered reply**").assertDoesNotExist()
    }

    @Test fun `composer stays one row for long drafts and both send actions clear once`() {
        renderConversation()
        val composer = compose.onNodeWithTag("conversation-composer")
        val input = compose.onNodeWithTag("conversation-input")
        val originalHeight = composer.getUnclippedBoundsInRoot().height
        assertTrue(originalHeight <= 60.dp)
        compose.onNodeWithTag("conversation-header").assertDoesNotExist()
        compose.onNodeWithText("Type or hold to dictate").assertIsDisplayed()
        val longDraft = "A long message that stays on one line. ".repeat(20)
        input.performTextInput(longDraft)
        assertEquals(originalHeight, composer.getUnclippedBoundsInRoot().height)
        compose.onNodeWithContentDescription("Send").performClick()
        assertEquals("", input.fetchSemanticsNode().config[SemanticsProperties.EditableText].text)
        input.performTextInput("Keyboard message")
        input.performImeAction()
        input.performImeAction()
        assertEquals(listOf(longDraft, "Keyboard message"), sent)
        compose.onNodeWithContentDescription("Send").assertIsNotEnabled()
        captureFixture("conversation-composer", "compact-conversation.png")
    }

    @Test fun `central entry reveals history with a moving composer without recreating the text field`() {
        state.value = state.value.copy(quickEntry = true, draft = "Keep draft", messages = listOf(
            ConversationMessage("previous", ConversationRole.ASSISTANT, "Previous conversation", java.time.Instant.EPOCH),
        ))
        renderConversation()
        compose.onNodeWithText("Previous conversation").assertDoesNotExist()
        val composer = compose.onNodeWithTag("conversation-composer")
        val layout = compose.onNodeWithTag("conversation-layout")
        val before = composer.getUnclippedBoundsInRoot()
        val logo = compose.onNodeWithTag("conversation-entry-logo").assertIsDisplayed().getUnclippedBoundsInRoot()
        assertTrue(logo.bottom < before.top)
        assertTrue(before.bottom < layout.getUnclippedBoundsInRoot().bottom - 100.dp)
        captureFixture("conversation-layout", "central-entry-mark.png")
        val inputId = compose.onNodeWithTag("conversation-input").fetchSemanticsNode().id
        compose.mainClock.autoAdvance = false
        val showHistory = compose.onNodeWithTag("dictation-input").fetchSemanticsNode()
            .config[SemanticsActions.CustomActions].single { it.label == "Show conversation history" }
        compose.runOnUiThread { assertTrue(showHistory.action()) }
        compose.mainClock.advanceTimeByFrame()
        compose.waitForIdle()
        compose.mainClock.advanceTimeBy(140)
        compose.waitForIdle()
        val middle = composer.getUnclippedBoundsInRoot().top
        compose.mainClock.advanceTimeBy(600)
        compose.waitForIdle()
        val after = composer.getUnclippedBoundsInRoot().top
        assertTrue("Composer positions: ${before.top}, $middle, $after; quick=${state.value.quickEntry}",
            middle > before.top && middle < after)
        // Advancing animation time does not await Markdown parsing on its worker dispatcher.
        compose.mainClock.autoAdvance = true
        compose.waitUntil(10_000) {
            compose.onAllNodesWithText("Previous conversation").fetchSemanticsNodes().isNotEmpty()
        }
        compose.onNodeWithText("Previous conversation").assertIsDisplayed()
        compose.onNodeWithTag("conversation-history-hint").assertDoesNotExist()
        compose.onNodeWithTag("conversation-entry-logo").assertDoesNotExist()
        assertEquals(inputId, compose.onNodeWithTag("conversation-input").fetchSemanticsNode().id)
        assertEquals("Keep draft", state.value.draft)
        assertTrue(sent.isEmpty())
    }

    @Test fun `central entry sends explicitly and long press still only transcribes`() {
        state.value = state.value.copy(quickEntry = true, draft = "Draft")
        renderConversation()
        compose.onNodeWithTag("dictation-input").performTouchInput { longClick() }
        assertEquals(1, started)
        assertEquals(1, stopped)
        assertTrue(state.value.quickEntry)
        assertTrue(sent.isEmpty())
        compose.onNodeWithContentDescription("Cancel dictation").performClick()
        compose.onNodeWithContentDescription("Send").performClick()
        assertEquals(listOf("Draft"), sent)
        assertEquals(false, state.value.quickEntry)
        compose.runOnIdle { state.value = state.value.copy(quickEntry = true) }
        compose.onNodeWithText("Type, hold to talk, swipe down for history").assertIsDisplayed()
        compose.onNodeWithTag("conversation-history-hint").assertDoesNotExist()
        compose.onNodeWithTag("conversation-layout").performTouchInput { swipeDown() }
        assertEquals(false, state.value.quickEntry)
        compose.onNodeWithText("Type or hold to dictate").assertIsDisplayed()
        compose.onNodeWithText("Type, hold to talk, swipe down for history").assertDoesNotExist()
        assertEquals(listOf("Draft"), sent)
    }

    @Test fun `moving before a long press does not start recording`() {
        state.value = state.value.copy(quickEntry = true)
        renderConversation()
        compose.onNodeWithTag("dictation-input").performTouchInput {
            down(center)
            advanceEventTime(100)
            moveTo(center + Offset(0f, 20f))
            advanceEventTime(700)
            up()
        }
        assertEquals(0, started)
        assertTrue(sent.isEmpty())
    }

    @Test fun `connection block separates connecting from management at large font scale`() {
        val connected = mutableStateOf(false)
        var connects = 0
        var disconnects = 0
        compose.setContent {
            CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, 2f)) { MochiTheme {
                ToolConnectionRow(
                    hasConnection = connected.value, connectLabel = "Connect Feishu",
                    detail = if (connected.value) "Connected" else "Authorization required",
                    enabled = true, tag = "test-connection",
                    onConnect = { connects++; connected.value = true },
                ) { close ->
                    CapabilityAction({ close(); disconnects++; connected.value = false }) { Text("Disconnect") }
                }
            } }
        }
        compose.onNodeWithText("Disconnect").assertDoesNotExist()
        compose.onNodeWithText("Connect Feishu").performClick()
        assertEquals(1, connects)
        compose.onNodeWithTag("test-connection").performClick()
        compose.onNodeWithText("Disconnect").assertIsDisplayed()
        compose.onNodeWithText("Close").performClick()
        assertEquals(0, disconnects)
        compose.onNodeWithTag("test-connection").performClick()
        compose.onNodeWithText("Disconnect").performClick()
        assertEquals(1, disconnects)
        compose.onNodeWithText("Connect Feishu").assertIsDisplayed()
    }

    @Test fun `holding an existing draft records and release finalizes without sending`() {
        renderConversation()
        compose.onNodeWithTag("conversation-input").performTextInput("Keep draft")
        compose.onNodeWithTag("dictation-input").performTouchInput { longClick() }
        assertEquals(1, started)
        assertEquals(1, stopped)
        assertEquals("Keep draft", state.value.draft)
        compose.onNodeWithTag("conversation-input").assertIsNotEnabled()
        compose.onNodeWithText("Transcribing...").assertIsDisplayed()
        compose.onNodeWithContentDescription("Speak").assertDoesNotExist()
        compose.onNodeWithContentDescription("Cancel dictation").performClick()
        assertEquals(1, dictationCancelled)
        compose.runOnIdle {
            state.value = state.value.copy(isSending = true)
        }
        compose.onNodeWithContentDescription("Cancel").assertIsEnabled().performClick()
        assertEquals(1, cancelled)
        assertTrue(sent.isEmpty())
    }

    @Test fun `moving outside the held field cancels and preserves the draft`() {
        state.value = state.value.copy(draft = "Existing text")
        renderConversation()
        compose.onNodeWithTag("dictation-input").performTouchInput {
            down(center)
            advanceEventTime(700)
            moveTo(Offset(-30f, center.y))
            up()
        }
        assertEquals(1, started)
        assertEquals(1, dictationCancelled)
        assertEquals(0, stopped)
        assertEquals("Existing text", state.value.draft)
        assertTrue(sent.isEmpty())
    }

    @Test fun `unconfigured provider blocks sending without losing the editable draft`() {
        ready.value = false
        renderConversation()
        compose.onNodeWithTag("conversation-input").performTextInput("Keep this draft")
        compose.onNodeWithTag("conversation-input").performImeAction()
        compose.onNodeWithContentDescription("Send").assertIsNotEnabled()
        assertTrue(sent.isEmpty())
        compose.runOnIdle {
            ready.value = true
        }
        compose.onNodeWithContentDescription("Send").performClick()
        assertEquals(listOf("Keep this draft"), sent)
    }

    @Test fun `Chinese large text keeps hint and send target reachable on narrow screens`() {
        Locale.setDefault(Locale.SIMPLIFIED_CHINESE)
        renderConversation(fontScale = 1.5f)
        compose.onNodeWithText("点击输入，长按说话").assertIsDisplayed()
        compose.onNodeWithTag("conversation-input").performTextInput("这是一条界面测试消息")
        val send = compose.onNodeWithContentDescription("发送").assertIsDisplayed().getUnclippedBoundsInRoot()
        assertTrue(send.width >= 48.dp && send.height >= 48.dp)
        assertTrue(compose.onNodeWithTag("conversation-input").getUnclippedBoundsInRoot().width >= 100.dp)
        captureFixture("conversation-composer", "compact-conversation-zh-large.png")
    }

    @Test fun `chat mute is a separate accessible action and never sends the draft`() {
        renderConversation()
        compose.onNodeWithTag("conversation-input").performTextInput("Keep draft")
        val toggle = compose.onNodeWithContentDescription("Mute chat replies")
        assertTrue(toggle.getUnclippedBoundsInRoot().width >= 48.dp)
        val speaker = toggle.getUnclippedBoundsInRoot()
        val modes = compose.onNodeWithTag("mochi-modes").getUnclippedBoundsInRoot()
        assertTrue(speaker.top >= modes.top && speaker.bottom <= modes.bottom)
        assertTrue(speaker.bottom < compose.onNodeWithTag("conversation-composer").getUnclippedBoundsInRoot().top)
        toggle.performClick()
        assertTrue(muted.value)
        compose.onNodeWithContentDescription("Unmute chat replies").performClick()
        assertEquals(false, muted.value)
        assertEquals("Keep draft", state.value.draft)
        assertTrue(sent.isEmpty())
    }

    @Test fun `compact Skill tabs retain selection and explore update actions`() {
        Locale.setDefault(Locale.SIMPLIFIED_CHINESE)
        var popular = 0
        var updates = 0
        renderSkills(onLoadPopular = { popular++ }, onCheckUpdates = { updates++ })
        val installed = compose.onNodeWithText(localizeUiText("Installed"))
        installed.assertIsSelected()
        assertTrue(installed.getUnclippedBoundsInRoot().height >= 48.dp)
        assertTrue(installed.getUnclippedBoundsInRoot().width < 140.dp)
        val updateBounds = compose.onNodeWithText(localizeUiText("Check for updates")).getUnclippedBoundsInRoot()
        val tabBounds = installed.getUnclippedBoundsInRoot()
        assertTrue(updateBounds.top < tabBounds.bottom && updateBounds.bottom > tabBounds.top)
        compose.onNodeWithText(localizeUiText("Check for updates")).performClick()
        assertEquals(1, updates)
        compose.onNodeWithText(localizeUiText("Explore")).performClick().assertIsSelected()
        compose.onNodeWithText(localizeUiText("Search skills.sh")).assertIsDisplayed()
        assertEquals(1, popular)
        installed.performClick().assertIsSelected()
        compose.onNodeWithText(localizeUiText("Check for updates")).assertIsDisplayed()
    }

    @Test fun `compact controls preserve full touch targets and disabled behavior`() {
        val checked = mutableStateOf(false)
        val enabled = mutableStateOf(true)
        var actions = 0
        compose.setContent { MochiTheme { Column {
            CapabilitySwitch(checked.value, { checked.value = it }, Modifier.testTag("switch"), enabled.value)
            CapabilityAction({ actions++ }, Modifier.testTag("action"), enabled.value) { Text("View") }
        } } }
        val toggle = compose.onNodeWithTag("switch")
        val action = compose.onNodeWithTag("action")
        listOf(toggle, action).forEach {
            val bounds = it.getUnclippedBoundsInRoot()
            assertTrue(bounds.width >= 48.dp && bounds.height >= 48.dp)
            it.performTouchInput { click(Offset(2f, center.y)) }
        }
        toggle.assertIsOn()
        assertEquals(1, actions)
        compose.runOnIdle { enabled.value = false }
        toggle.assertIsNotEnabled().performTouchInput { click() }
        action.assertIsNotEnabled().performTouchInput { click() }
        toggle.assertIsOn()
        assertEquals(1, actions)
    }

    @Test fun `mode group wraps at large text while Chat mute stays separate and Companion has no mute action`() {
        val companion = mutableStateOf(false)
        compose.setContent { MochiTheme {
            CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, 2f)) {
                MochiModeSwitch(
                    companion.value, { companion.value = it == MochiNavigationIntent.ShowFace },
                    muted.value, true, { muted.value = it },
                )
            }
        } }
        val chat = compose.onNodeWithText("Chat").assertIsDisplayed().assertIsSelected()
        val companionTab = compose.onNodeWithText("Companion").assertIsDisplayed()
        val bounds = compose.onNodeWithTag("mochi-modes").getUnclippedBoundsInRoot()
        val speaker = compose.onNodeWithContentDescription("Mute chat replies").assertIsDisplayed()
        listOf(chat, companionTab).forEach {
            val tab = it.getUnclippedBoundsInRoot()
            assertTrue(tab.height >= 48.dp && tab.width >= 48.dp)
            assertTrue(tab.right <= speaker.getUnclippedBoundsInRoot().left)
        }
        speaker.performClick()
        companionTab.performClick().assertIsSelected()
        compose.onNodeWithContentDescription("Unmute chat replies").assertDoesNotExist()
        assertEquals(bounds, compose.onNodeWithTag("mochi-modes").getUnclippedBoundsInRoot())
        chat.performClick().assertIsSelected()
        compose.onNodeWithContentDescription("Unmute chat replies").assertIsDisplayed()
        assertTrue(muted.value)
    }

    @Test fun `global header keeps the same compact identity across destinations`() {
        val surface = mutableStateOf<MochiSurface>(MochiSurface.Conversation)
        compose.setContent { MochiTheme {
            MochiTopBar(surface.value, {}, {})
        } }
        val header = compose.onNodeWithTag("mochi-header")
        val bounds = header.getUnclippedBoundsInRoot()
        listOf(MochiSurface.Face, MochiSurface.Today, MochiSurface.Skills, MochiSurface.Tools).forEach {
            compose.runOnIdle { surface.value = it }
            compose.onNodeWithText("Mochi").assertIsDisplayed()
            assertEquals(bounds, header.getUnclippedBoundsInRoot())
        }
        compose.onNodeWithText("Chat").assertDoesNotExist()
        compose.onNodeWithText("Companion").assertDoesNotExist()
    }

    @Test fun `planner and browser belong to both Mochi modes and planner offers a return action`() {
        val surface = mutableStateOf<MochiSurface>(MochiSurface.Conversation)
        var browsed = 0
        var planned = 0
        var returned = 0
        var tasks = 0
        var settings = 0
        compose.setContent { MochiTheme {
            MochiTopBar(surface.value, { tasks++ }, { settings++ }, { browsed++ }, { planned++ }, { returned++ })
        } }
        listOf(MochiSurface.Conversation, MochiSurface.Face).forEach {
            compose.runOnIdle { surface.value = it }
            val browse = compose.onNodeWithTag("mochi-browse").assertIsDisplayed()
            val bounds = browse.getUnclippedBoundsInRoot()
            assertTrue(bounds.width >= 48.dp && bounds.height >= 48.dp)
            browse.performClick()
            compose.onNodeWithTag("mochi-planner").assertIsDisplayed().performClick()
            compose.onNodeWithText("Tasks").assertIsDisplayed().performClick()
            compose.onNodeWithText("Settings").assertIsDisplayed().performClick()
        }
        assertEquals(2, browsed)
        assertEquals(2, planned)
        assertEquals(2, tasks)
        assertEquals(2, settings)
        captureFixture("mochi-header", "navigation-header.png")
        listOf(MochiSurface.Today, MochiSurface.Lab, MochiSurface.Skills, MochiSurface.Tools, MochiSurface.Settings).forEach {
            compose.runOnIdle { surface.value = it }
            compose.onNodeWithTag("mochi-browse").assertDoesNotExist()
            compose.onNodeWithTag("mochi-planner").assertDoesNotExist()
            if (it == MochiSurface.Today) compose.onNodeWithTag("planner-back").assertIsDisplayed().performClick()
            else compose.onNodeWithTag("planner-back").assertDoesNotExist()
        }
        assertEquals(1, returned)
        compose.onNodeWithText("Done").assertIsDisplayed().performClick()
        assertEquals(3, settings)
    }

    @Test fun `header icon actions retain full labels and touch targets at large font`() {
        val fontScale = mutableStateOf(1f)
        compose.setContent { MochiTheme {
            CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, fontScale.value)) {
                Column(Modifier.padding(horizontal = 16.dp)) {
                    MochiTopBar(MochiSurface.Conversation, {}, {}, {})
                }
            }
        } }
        listOf(1f, 2f).forEach { scale ->
            compose.runOnIdle { fontScale.value = scale }
            val header = compose.onNodeWithTag("mochi-header").getUnclippedBoundsInRoot()
            var previousRight = header.left
            var previousBottom = header.top
            listOf("Planner" to "mochi-planner", "Browse" to "mochi-browse", "Tasks" to "mochi-tasks",
                "Settings" to "mochi-settings").forEach { (label, tag) ->
                val action = compose.onNodeWithTag(tag).assertIsDisplayed().getUnclippedBoundsInRoot()
                assertTrue(action.width >= 48.dp && action.height >= 48.dp)
                if (action.top >= previousBottom) previousRight = header.left
                assertTrue(action.left >= previousRight && action.right <= header.right)
                previousRight = action.right
                previousBottom = action.bottom
                val layouts = mutableListOf<TextLayoutResult>()
                compose.onNodeWithText(label).performSemanticsAction(SemanticsActions.GetTextLayoutResult) { it(layouts) }
                val layout = layouts.single()
                // Cached paragraph width can exceed the text box; check the actual line bounds.
                assertTrue("$label must remain fully visible at $scale", layout.lineCount == 1 &&
                    !layout.multiParagraph.didExceedMaxLines && layout.getLineLeft(0) >= 0f &&
                    layout.getLineRight(0) <= layout.size.width && layout.getLineBottom(0) <= layout.size.height)
            }
            compose.onNodeWithText("Mochi").assertIsDisplayed()
        }
        captureFixture("mochi-header", "navigation-header-large-text.png")
    }

    @Test fun `Lab composer transcribes on release and waits for send without using the chat draft`() {
        val directory = File("build/lab-ui-${java.util.UUID.randomUUID()}")
        val store = MiniAppStore(File(directory, "workspace"), File(directory, "private"))
        state.value = ConversationUiState(draft = "Keep this", labDraft = LabDraft(null))
        compose.setContent { MochiTheme {
            LabScreen(store, false, {}, state.value, onOpen = { _, _ -> },
                onChange = { state.value = state.value.copy(labDraft = LabDraft(null, it)) },
                onDismiss = {}, onSend = { sent += requireNotNull(state.value.labDraft).text },
                onStartDictation = { started++ },
                onFinishDictation = { state.value = state.value.copy(labDraft = LabDraft(null, "Water")) },
                onCancelDictation = {})
        } }
        compose.onNodeWithContentDescription("Send").assertIsNotEnabled()
        compose.onNodeWithTag("dictation-input").performTouchInput { longClick() }
        compose.onNodeWithTag("lab-request").assertTextContains("Water")
        assertEquals(1, started)
        assertTrue(sent.isEmpty())
        compose.onNodeWithContentDescription("Send").performClick()
        assertEquals(listOf("Water"), sent)
        assertEquals("Keep this", state.value.draft)
    }

    @Test fun `Lab icon zoom and pan clamp the saved square to the photo`() {
        val image = Bitmap.createBitmap(600, 300, Bitmap.Config.ARGB_8888)
        assertEquals(android.graphics.Rect(150, 0, 450, 300), IconCrop().bounds(image))
        val crop = IconCrop().adjust(image, 2f, Offset(-10f, 10f))
        assertEquals(android.graphics.Rect(450, 0, 600, 150), crop.bounds(image))
        val png = crop.encode(image).png
        val result = android.graphics.BitmapFactory.decodeByteArray(png, 0, png.size)
        assertEquals(192, result.width)
        assertEquals(192, result.height)
    }

    @Test fun `Lab offers fullscreen directly and edits the selected app from the menu`() {
        val directory = File("build/lab-ui-${java.util.UUID.randomUUID()}")
        val root = File(directory, "workspace")
        val store = MiniAppStore(root, File(directory, "private"))
        val requests = mutableListOf<LabDraft>()
        try {
            compose.setContent { MochiTheme {
                LabScreen(store, false, {}, state.value,
                    onOpen = { id, text -> requests += LabDraft(id, text) },
                    onChange = {}, onDismiss = {}, onSend = {}, onStartDictation = {},
                    onFinishDictation = {}, onCancelDictation = {})
            } }
            compose.onNodeWithText("Track my daily water intake").performClick()
            val file = File(root, "water/index.html")
            val html = "<p>Water</p>"
            store.writeDraft(file, html.encodeToByteArray())
            kotlinx.coroutines.runBlocking {
                val preview = store.preview("water")
                store.reject(preview.id, preview.revision, "Mini App failed to load.")
            }
            compose.onNodeWithText("Mini App failed to load.").assertIsDisplayed()
            compose.onNodeWithContentDescription("Full screen").assertIsNotEnabled()
            kotlinx.coroutines.runBlocking {
                val png = IconCrop().encode(Bitmap.createBitmap(100, 200, Bitmap.Config.ARGB_8888))
                store.rename("water", "Water", "W", png)
            }
            compose.onNodeWithContentDescription("More options").performClick()
            compose.onNodeWithText("Name and icon").performClick()
            compose.onNodeWithText("Choose image").assertIsDisplayed()
            compose.onNodeWithText("Use emoji").performClick()
            compose.onNodeWithText("Icon or emoji").assertIsDisplayed()
            compose.onNodeWithText("Save").performClick()
            compose.waitUntil { store.apps.value.single().iconFile == null }
            compose.onNodeWithContentDescription("More options").performClick()
            compose.onNodeWithText("Edit with Mochi").performClick()
            compose.onNodeWithTag("lab-add").performClick()
            assertEquals(listOf(LabDraft(null, "Track my daily water intake"), LabDraft("water"), LabDraft(null)), requests)
            compose.onNodeWithContentDescription("Hide mini apps").performClick()
            compose.waitUntil { !store.railVisible.value }
            compose.onNodeWithTag("lab-add").assertDoesNotExist()
            compose.onNodeWithContentDescription("More options").performClick()
            compose.onNodeWithText("Delete").performClick()
            compose.waitUntil { compose.onAllNodes(hasTestTag("lab-delete-size")).fetchSemanticsNodes().isNotEmpty() }
            compose.onNodeWithTag("lab-delete-size").assertIsDisplayed()
            compose.onNodeWithText("Cancel").performClick()
            assertEquals("water", store.apps.value.single().id)
        } finally {
            directory.deleteRecursively()
        }
    }

    @Test fun `icon navigation retains labels selected state and all five destinations`() {
        val surface = mutableStateOf<MochiSurface>(MochiSurface.Conversation)
        val destinations = mutableListOf<MochiNavigationIntent>()
        var opened = 0
        compose.setContent { MochiTheme {
            Column(Modifier.padding(horizontal = 16.dp).testTag("navigation-host")) {
                Box(Modifier.fillMaxWidth().height(24.dp).testTag("navigation-content"))
                Spacer(Modifier.height(12.dp))
                NavigationBar(surface.value, { destinations += it }, { opened++ }, Modifier.testTag("bottom-navigation"))
            }
        } }
        compose.onNodeWithText("Mochi").assertIsSelected().performClick()
        var previousRight = 0.dp
        listOf("Lab", "Channels", "Mochi", "Skills", "Tools").forEach {
            val tab = compose.onNodeWithText(it).assertIsDisplayed()
            val bounds = tab.getUnclippedBoundsInRoot()
            assertTrue(bounds.width >= 48.dp && bounds.height >= 48.dp)
            assertTrue("Default navigation must remain compact", bounds.height <= 64.dp)
            assertTrue("Navigation must keep Mochi in the middle", bounds.left >= previousRight)
            previousRight = bounds.right
            if (it != "Mochi") tab.performClick()
        }
        compose.onNodeWithTag("mochi-navigation-mark", useUnmergedTree = true).assertIsDisplayed()
        val circle = compose.onNodeWithTag("mochi-navigation-circle", useUnmergedTree = true).getUnclippedBoundsInRoot()
        val background = compose.onNodeWithTag("navigation-bar-background").getUnclippedBoundsInRoot()
        val navigation = compose.onNodeWithTag("bottom-navigation").getUnclippedBoundsInRoot()
        assertEquals(44.dp, circle.width)
        assertEquals(56.dp, background.height)
        assertEquals(56.dp, navigation.height)
        assertEquals(8.dp, background.top - circle.top)
        assertEquals(8.dp, navigation.top - circle.top)
        val content = compose.onNodeWithTag("navigation-content").getUnclippedBoundsInRoot()
        assertEquals(12.dp, navigation.top - content.bottom)
        assertTrue(circle.top >= content.bottom)
        val centerLabel = compose.onNodeWithTag("navigation-label-Mochi", useUnmergedTree = true).getUnclippedBoundsInRoot()
        assertEquals(2.dp, centerLabel.top - circle.bottom)
        listOf("Skills", "Tools", "Lab", "Channels").forEach { label ->
            val icon = compose.onNodeWithTag("navigation-icon-$label", useUnmergedTree = true).getUnclippedBoundsInRoot()
            val text = compose.onNodeWithTag("navigation-label-$label", useUnmergedTree = true).getUnclippedBoundsInRoot()
            assertEquals(4.dp, text.top - icon.bottom)
            assertEquals(centerLabel.top, text.top)
        }
        assertEquals(36.dp, compose.onNodeWithTag("mochi-navigation-mark", useUnmergedTree = true).getUnclippedBoundsInRoot().width)
        compose.onNodeWithTag("mochi-navigation-circle", useUnmergedTree = true).performTouchInput {
            click(Offset(center.x, 1f))
        }
        assertEquals(2, opened)
        val host = compose.onNodeWithTag("navigation-host").getUnclippedBoundsInRoot()
        compose.onNodeWithTag("navigation-host").performTouchInput {
            click(Offset(24.dp.toPx(), (navigation.top - host.top - 4.dp).toPx()))
        }
        assertEquals(listOf(MochiNavigationIntent.ShowLab, MochiNavigationIntent.ShowChannels,
            MochiNavigationIntent.ShowSkills, MochiNavigationIntent.ShowTools), destinations)
        listOf(MochiSurface.Lab to "Lab", MochiSurface.Skills to "Skills", MochiSurface.Tools to "Tools",
            MochiSurface.Channels to "Channels").forEach { (target, label) ->
            compose.runOnIdle { surface.value = target }
            compose.onNodeWithText(label).assertIsSelected()
        }
        captureFixture("bottom-navigation", "compact-bottom-navigation.png")
    }

    @Test fun `centered navigation wraps all labels at double font size on a compact screen`() {
        compose.setContent { MochiTheme {
            CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, 2f)) {
                Column(Modifier.padding(horizontal = 16.dp)) {
                    Spacer(Modifier.height(32.dp))
                    NavigationBar(MochiSurface.Conversation, {}, {}, Modifier.testTag("bottom-navigation"))
                }
            }
        } }
        val bar = compose.onNodeWithTag("bottom-navigation").getUnclippedBoundsInRoot()
        captureFixture("bottom-navigation", "centered-navigation-large-text.png")
        listOf("Lab", "Channels", "Mochi", "Skills", "Tools").forEach { label ->
            val node = compose.onNodeWithText(label).assertIsDisplayed()
            val bounds = node.getUnclippedBoundsInRoot()
            assertTrue(bounds.width >= 48.dp && bounds.height >= 48.dp)
            assertTrue(bounds.left >= bar.left && bounds.right <= bar.right)
            val layouts = mutableListOf<TextLayoutResult>()
            node.performSemanticsAction(SemanticsActions.GetTextLayoutResult) { it(layouts) }
            val layout = layouts.single()
            assertTrue(!layout.multiParagraph.didExceedMaxLines)
            for (line in 0 until layout.lineCount) {
                assertTrue("$label line $line must not clip: right=${layout.getLineRight(line)}, " +
                    "bottom=${layout.getLineBottom(line)}, size=${layout.size}", layout.getLineRight(line) <= layout.size.width &&
                    layout.getLineBottom(line) <= layout.size.height)
            }
        }
    }

    @Test fun `long Skill action wraps below tabs at large font without hiding controls`() {
        var updates = 0
        renderSkills(fontScale = 1.5f, onCheckUpdates = { updates++ })
        val installed = compose.onNodeWithText("Installed").assertIsDisplayed().getUnclippedBoundsInRoot()
        compose.onNodeWithText("Explore").assertIsDisplayed()
        val update = compose.onNodeWithText("Check for updates").assertIsDisplayed()
        assertTrue(update.getUnclippedBoundsInRoot().top >= installed.bottom)
        update.performClick()
        assertEquals(1, updates)
    }

    private fun renderSkills(
        fontScale: Float = 1f,
        onLoadPopular: () -> Unit = {},
        onCheckUpdates: () -> Unit = {},
    ) {
        compose.setContent {
            MochiTheme {
                CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, fontScale)) {
                    SkillsSurface(
                        state = SkillsUiState(isLoading = false),
                        onSearch = {}, onLoadPopular = onLoadPopular, onPreview = {}, onClearPreview = {},
                        onInstall = {}, onEdit = { _, _ -> }, onSetEnabled = { _, _ -> }, onDelete = {},
                        onCheckUpdates = onCheckUpdates, onApplyUpdate = {},
                    )
                }
            }
        }
    }

    @Test fun `image-only sends retain draft until admission and history offers explicit reattachment`() {
        val reused = mutableListOf<String>()
        val image = com.example.mochi_pet.platform.images.ChatImage("image", 160, 100, 1200)
        val actions = ConversationImageActions({}, {}, {
            state.value = state.value.copy(draftImage = null)
        }, reused::add, { _, _ -> Bitmap.createBitmap(160, 100, Bitmap.Config.ARGB_8888) })
        state.value = ConversationUiState(queueEnabled = true, draftImage = image,
            messages = listOf(ConversationMessage("old", ConversationRole.USER, "[Image]", java.time.Instant.EPOCH,
                imageId = "old-image")))
        renderConversation(imageActions = actions)
        val attachedBounds = compose.onNodeWithTag("conversation-composer").getUnclippedBoundsInRoot()
        val imageBounds = compose.onNodeWithTag("conversation-draft-image").getUnclippedBoundsInRoot()
        val inputBounds = compose.onNodeWithTag("conversation-input").getUnclippedBoundsInRoot()
        assertTrue(imageBounds.top >= attachedBounds.top && imageBounds.bottom <= inputBounds.top)
        assertTrue(imageBounds.left >= attachedBounds.left && imageBounds.right <= attachedBounds.right)
        captureFixture("conversation-composer", "conversation-image-composer.png")
        compose.onNodeWithContentDescription("Send").assertIsEnabled().performClick()
        assertEquals(listOf(""), sent)
        assertEquals(image, state.value.draftImage)
        compose.onNodeWithText("Remove image").performClick()
        assertTrue(compose.onNodeWithTag("conversation-composer").getUnclippedBoundsInRoot().height < attachedBounds.height)
        compose.onNodeWithContentDescription("Send").assertIsNotEnabled()
        compose.onNodeWithTag("image-old-image").performClick()
        compose.onNodeWithText("Attach again").performClick()
        assertEquals(listOf("old-image"), reused)
        assertEquals(listOf(""), sent)
    }

    @Test fun `image processing disables send without discarding text`() {
        state.value = ConversationUiState(draft = "Keep this", preparingImage = true)
        renderConversation()
        compose.onNodeWithContentDescription("Send").assertIsNotEnabled()
        compose.onNodeWithText("Keep this").assertIsDisplayed()
        compose.onNodeWithText("Preparing image").assertIsDisplayed()
    }

    @Test fun `file upload extends the existing image dropdown and draft removal preserves image`() {
        val file = com.example.mochi_pet.platform.files.ChatFile("file",
            com.example.mochi_pet.core.files.WorkspaceFile("/workspace/inbox/files/id/report.html",
                "report.html", "text/html", 12, "version"), "report.html", "picker", 0)
        val image = com.example.mochi_pet.platform.images.ChatImage("image", 160, 100, 1200)
        val fileActions = ConversationFileActions({}, {
            state.value = state.value.copy(draftFile = null)
        }, { file }, { _, _ -> }, { android.content.Intent() })
        val actions = ConversationImageActions({}, {}, {}, {},
            { _, _ -> Bitmap.createBitmap(160, 100, Bitmap.Config.ARGB_8888) }, fileActions)
        state.value = ConversationUiState(queueEnabled = true, draftImage = image, draftFile = file)
        renderConversation(imageActions = actions)
        compose.onNodeWithContentDescription("Send").assertIsEnabled().performClick()
        assertEquals(listOf(""), sent)
        assertEquals(file, state.value.draftFile)
        compose.onNodeWithText("Remove file").performClick()
        assertEquals(image, state.value.draftImage)
        compose.onNodeWithTag("attach-image").performClick()
        for (label in listOf("Choose image", "Rear camera", "Front camera", "Upload file")) {
            compose.onNodeWithText(label).assertIsDisplayed()
        }
    }

    @Test fun `file delivery tag updates independently of local source and wraps at large text size`() {
        val file = com.example.mochi_pet.platform.files.ChatFile("file",
            com.example.mochi_pet.core.files.WorkspaceFile("/workspace/result.html",
                "result.html", "text/html", 12, "version"), "result.html", "generated", 0)
        val delivery = MutableStateFlow<FileDeliverySummary?>(null)
        val files = ConversationFileActions({}, {}, { file }, { _, _ -> }, { android.content.Intent() }, { delivery })
        val actions = ConversationImageActions({}, {}, {}, {},
            { _, _ -> Bitmap.createBitmap(1, 1, Bitmap.Config.ARGB_8888) }, files)
        state.value = ConversationUiState(queueEnabled = true, messages = listOf(
            ConversationMessage("result", ConversationRole.ASSISTANT, "result.html",
                java.time.Instant.EPOCH, taskId = "local-task", fileId = "file"),
        ))
        renderConversation(fontScale = 1.5f, imageActions = actions)
        compose.onNodeWithTag("file-delivery-file").assertDoesNotExist()
        val labels = mapOf(
            ConversationDeliveryStatus.PENDING to "Preparing file delivery",
            ConversationDeliveryStatus.SENDING to "Sending file",
            ConversationDeliveryStatus.SENT to "File sent",
            ConversationDeliveryStatus.FAILED to "File send failed",
            ConversationDeliveryStatus.UNKNOWN to "File send result unknown",
        )
        for ((status, label) in labels) {
            compose.runOnIdle { delivery.value = FileDeliverySummary("wx", "WeChat 1", "WECHAT", status) }
            compose.onNode(hasText("Local") and hasAnyAncestor(hasTestTag("message-source-result"))).assertIsDisplayed()
            compose.onNodeWithText("Send to WeChat · WeChat 1: $label")
                .assertIsDisplayed()
            val layouts = mutableListOf<TextLayoutResult>()
            compose.onNodeWithText("Send to WeChat · WeChat 1: $label")
                .performSemanticsAction(SemanticsActions.GetTextLayoutResult) { it(layouts) }
            assertTrue(layouts.isNotEmpty() && layouts.none { it.hasVisualOverflow })
            compose.onNodeWithText("Retry reply").assertDoesNotExist()
        }
        captureFixture("file-delivery-file", "file-delivery-tag-dark.png")
        compose.runOnIdle { dark.value = false }
        compose.onNodeWithTag("file-delivery-file").assertIsDisplayed()
        captureFixture("file-delivery-file", "file-delivery-tag-light.png")
        compose.runOnIdle {
            state.value = state.value.copy(messages = state.value.messages.map {
                it.copy(sourceConnectionId = "wx", sourceName = "WeChat 1", sourcePlatform = "WECHAT")
            })
        }
        compose.onNodeWithTag("file-delivery-file").assertDoesNotExist()
        compose.onNodeWithText("WeChat · WeChat 1").assertIsDisplayed()
        compose.runOnIdle {
            delivery.value = delivery.value!!.copy(connectionId = "another-wx")
        }
        compose.onNodeWithTag("file-delivery-file").assertIsDisplayed()
        compose.onNodeWithText("WeChat · WeChat 1").assertIsDisplayed()
        compose.runOnIdle { delivery.value = null }
        compose.onNodeWithTag("file-delivery-file").assertDoesNotExist()
        compose.onNodeWithText("WeChat · WeChat 1").assertIsDisplayed()
    }

    @Test fun `delivery observation failure is visible without inventing success`() {
        val actions = ConversationFileActions({}, {}, { error("unused") }, { _, _ -> }, { android.content.Intent() },
            { kotlinx.coroutines.flow.flow { throw java.io.IOException("fixture") } })
        compose.setContent { MochiTheme { FileDeliveryTag("broken", actions) } }
        compose.onNodeWithText("Could not load file delivery status.").assertIsDisplayed()
    }

    private fun renderConversation(fontScale: Float = 1f, onCancelTask: (String) -> Unit = {},
        imageActions: ConversationImageActions? = null) {
        compose.setContent {
            MochiTheme(darkTheme = dark.value) {
                CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, fontScale)) {
                    Column(Modifier.background(androidx.compose.material3.MaterialTheme.colorScheme.background)) {
                        MochiModeSwitch(false, {}, muted.value, true, { muted.value = it })
                        ConversationSurface(
                            state = state.value, providerReady = ready.value, voiceState = voice.value, onSend = sent::add,
                            onShowHistory = { state.value = state.value.copy(quickEntry = false) },
                            onCancel = { cancelled++ },
                            onCancelTask = onCancelTask,
                            imageActions = imageActions,
                            onDraftChange = { state.value = state.value.copy(draft = it) },
                            onStartDictation = { started++; state.value = state.value.copy(dictation = DictationPhase.RECORDING) },
                            onFinishDictation = { stopped++; state.value = state.value.copy(dictation = DictationPhase.TRANSCRIBING) },
                            onCancelDictation = { dictationCancelled++; state.value = state.value.copy(dictation = DictationPhase.IDLE) },
                            onOpenSpeechSettings = {}, onCardAction = { _, _ -> }, onRemoteTask = {},
                        )
                    }
                }
            }
        }
    }

    private fun captureFixture(tag: String, name: String) {
        val root = compose.onNodeWithTag(tag).fetchSemanticsNode().root as ViewRootForTest
        val bitmap = Bitmap.createBitmap(root.view.width, root.view.height, Bitmap.Config.ARGB_8888)
        compose.runOnUiThread { root.view.draw(android.graphics.Canvas(bitmap)) }
        val file = File("build/reports/$name")
        file.parentFile?.mkdirs()
        file.outputStream().use { assertTrue(bitmap.compress(Bitmap.CompressFormat.PNG, 100, it)) }
        bitmap.recycle()
    }
}
