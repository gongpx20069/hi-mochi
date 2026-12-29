package com.example.mochi_pet.feature.home

import android.app.Application
import android.graphics.Bitmap
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.ViewRootForTest
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.isDialog
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToIndex
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeLeft
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import com.example.mochi_pet.core.wake.WakeCaptureStatus
import com.example.mochi_pet.core.wake.WakeKeyword
import com.example.mochi_pet.core.wake.WakeRuntimeState
import com.example.mochi_pet.ui.theme.MochiTheme
import java.io.File
import java.util.Locale
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class, qualifiers = "w360dp-h640dp")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class CompanionFaceTest {
    @get:Rule val compose = createComposeRule()
    private val originalLocale = Locale.getDefault()
    private val wake = mutableStateOf(WakeRuntimeState(WakeCaptureStatus.LISTENING, keyword = WakeKeyword.CHINESE))
    private val pipeline = mutableStateOf(ChatPipelineUiState())
    private val focused = mutableStateOf(false)
    private val dark = mutableStateOf(true)
    private val conversation = mutableStateOf(ConversationUiState())
    private val stopped = mutableListOf<String>()

    @After fun restoreLocale() { Locale.setDefault(originalLocale) }

    @Test fun `terminal overlay avatars remain still across animation frames`() {
        val tone = mutableStateOf(TaskOverlayTone.RUNNING)
        compose.mainClock.autoAdvance = false
        compose.setContent {
            MochiTheme {
                TaskOverlayCapsule(
                    stage = if (tone.value == TaskOverlayTone.RUNNING) ChatPipelineStage.THINKING else ChatPipelineStage.IDLE,
                    tone = tone.value, title = null, subtitle = null, onClick = {},
                    onDrag = { _, _ -> }, onDragEnd = {}, clickLabel = "Synthetic task",
                )
            }
        }
        fun frame(): Bitmap {
            val node = compose.onNodeWithContentDescription("Synthetic task").fetchSemanticsNode()
            val view = requireNotNull(node.root as? ViewRootForTest).view
            val bitmap = Bitmap.createBitmap(view.width, view.height, Bitmap.Config.ARGB_8888)
            compose.runOnUiThread { view.draw(android.graphics.Canvas(bitmap)) }
            return bitmap
        }
        compose.mainClock.advanceTimeBy(1_000)
        val running = frame()
        compose.mainClock.advanceTimeBy(1_000)
        val moving = frame()
        assertFalse(running.sameAs(moving))
        running.recycle()
        moving.recycle()
        for (terminal in listOf(TaskOverlayTone.COMPLETE, TaskOverlayTone.FAILED)) {
            compose.runOnUiThread { tone.value = terminal }
            compose.mainClock.advanceTimeByFrame()
            compose.waitForIdle()
            compose.mainClock.advanceTimeBy(1_000)
            val first = frame()
            compose.mainClock.advanceTimeBy(1_000)
            val later = frame()
            assertTrue("$terminal avatar must be still", first.sameAs(later))
            first.recycle()
            later.recycle()
        }
    }

    @Test fun `light appearance preserves companion geometry and every pipeline stage`() {
        dark.value = false
        render(Locale.CHINESE)
        checkGeometry()
        saveFixture("companion-light-appearance.png")
        checkStablePosition()
    }

    @Test fun `Chinese invitation overlaps crown not eyes and keeps only the fullscreen action`() {
        render(Locale.CHINESE)
        compose.onNodeWithText("叫我 老莫老莫").assertIsDisplayed()
        compose.onNodeWithText("与 Mochi 对话").assertDoesNotExist()
        compose.onNodeWithText("查看今天").assertDoesNotExist()
        compose.onNodeWithText("很高兴见到你").assertDoesNotExist()
        checkGeometry()
        saveFixture("companion-native-portrait.png")
        val entryBounds = compose.onNodeWithTag("companion-fullscreen").fetchSemanticsNode().boundsInRoot
        compose.onNodeWithTag("fullscreen-expand-icon", useUnmergedTree = true).assertIsDisplayed()
        compose.onNodeWithText("全屏显示").performClick()
        compose.onNodeWithTag("companion-fullscreen").assertDoesNotExist()
        compose.onNodeWithText("叫我 老莫老莫").assertIsDisplayed()
        compose.onNodeWithText("退出全屏").assertIsDisplayed()
        compose.onNodeWithTag("fullscreen-collapse-icon", useUnmergedTree = true).assertIsDisplayed()
        val exitBounds = compose.onNodeWithTag("companion-exit-fullscreen").fetchSemanticsNode().boundsInRoot
        assertEquals("Both controls use the same height", entryBounds.height, exitBounds.height, .1f)
        assertEquals("Both controls use the same width", entryBounds.width, exitBounds.width, .1f)
        checkGeometry()
        saveFixture("companion-native-fullscreen.png")
        compose.onNodeWithText("退出全屏").performClick()
        compose.onNodeWithText("全屏显示").assertIsDisplayed()
    }

    @Test fun `invitation uses resolved keyword rather than UI language or manual override`() {
        render()
        compose.onNodeWithText("Say \u201c老莫老莫\u201d").assertIsDisplayed()
        compose.runOnIdle {
            wake.value = wake.value.copy(keyword = WakeKeyword.ENGLISH, keywordOverride = WakeKeyword.CHINESE)
        }
        compose.onNodeWithText("Say \u201cHi Mochi\u201d").assertIsDisplayed()
        compose.onNodeWithText("Say \u201c老莫老莫\u201d").assertDoesNotExist()
    }

    @Test fun `queued submission copy is localized and transitions to waiting without hiding the header`() {
        render(Locale.CHINESE)
        compose.runOnIdle { pipeline.value = ChatPipelineUiState(ChatPipelineStage.QUEUED, "Submitting request") }
        compose.onNodeWithText("排队中").assertIsDisplayed()
        compose.onNodeWithText("正在提交请求").assertIsDisplayed()
        compose.onNodeWithTag("companion-bubble").assertDoesNotExist()
        compose.runOnIdle { pipeline.value = ChatPipelineUiState(ChatPipelineStage.QUEUED) }
        compose.onNodeWithText("排队中").assertIsDisplayed()
        compose.onNodeWithText("等待开始或恢复执行。").assertIsDisplayed()
        compose.onNodeWithTag("chat-pipeline-track").assertIsDisplayed()
        compose.runOnIdle { pipeline.value = ChatPipelineUiState(ChatPipelineStage.SKILLING) }
        compose.onNodeWithText("选择技能").assertIsDisplayed()
    }

    @Test fun `wake bubble disappears on detection and all active stages retain original pipeline feedback`() {
        render(Locale.CHINESE)
        saveFixture("companion-stage-idle.png")
        val idleCharacter = compose.onNodeWithTag("companion-character").fetchSemanticsNode().boundsInRoot
        for (status in listOf(WakeCaptureStatus.PAUSED, WakeCaptureStatus.DISABLED, WakeCaptureStatus.STARTING, WakeCaptureStatus.ERROR)) {
            compose.runOnIdle { wake.value = wake.value.copy(status = status, errorMessage = "Synthetic failure") }
            compose.onNodeWithTag("companion-bubble").assertDoesNotExist()
            compose.onNodeWithText("叫我 老莫老莫").assertDoesNotExist()
            compose.onNodeWithText("Synthetic failure").assertDoesNotExist()
            val character = compose.onNodeWithTag("companion-character").fetchSemanticsNode().boundsInRoot
            assertTrue("Hiding the bubble must not move the character", kotlin.math.abs(character.center.y - idleCharacter.center.y) < 2f)
        }
        compose.runOnIdle { wake.value = wake.value.copy(status = WakeCaptureStatus.LISTENING, errorMessage = null) }
        for (stage in ChatPipelineStage.entries.filter { it != ChatPipelineStage.IDLE }) {
            compose.runOnIdle { pipeline.value = ChatPipelineUiState(stage) }
            compose.onNodeWithText(localizeUiText(stage.displayText())).assertIsDisplayed()
            compose.onNodeWithTag("chat-pipeline-track").assertIsDisplayed()
            compose.onNodeWithTag("companion-bubble").assertDoesNotExist()
            compose.onNodeWithTag("companion-fullscreen").assertIsDisplayed()
            saveFixture("companion-stage-${stage.name.lowercase()}.png")
        }
        compose.runOnIdle { pipeline.value = ChatPipelineUiState(ChatPipelineStage.LISTENING, "Synthetic partial transcript") }
        compose.onNodeWithText(localizeUiText("Listening")).assertIsDisplayed()
        compose.onNodeWithText("Synthetic partial transcript").assertIsDisplayed()
        compose.runOnIdle { pipeline.value = ChatPipelineUiState() }
        compose.onNodeWithText("叫我 老莫老莫").assertIsDisplayed()
        compose.onNodeWithTag("chat-pipeline").assertDoesNotExist()
    }

    @Test
    fun `task overlays preserve mascot position during entry voice handoff and exit`() {
        render()
        for (fullscreen in listOf(false, true)) {
            compose.runOnIdle { focused.value = fullscreen }
            val initial = compose.onNodeWithTag("companion-character").fetchSemanticsNode().boundsInRoot.center
            compose.mainClock.autoAdvance = false
            for (stage in listOf(ChatPipelineStage.TOOL, ChatPipelineStage.LISTENING, ChatPipelineStage.SPEAKING, ChatPipelineStage.IDLE)) {
                compose.runOnIdle {
                    pipeline.value = ChatPipelineUiState(stage)
                    conversation.value = if (stage == ChatPipelineStage.IDLE) ConversationUiState() else ConversationUiState(
                        tasks = listOf(queueTask("running", "RUNNING"), queueTask("waiting", "QUEUED")),
                    )
                }
                repeat(8) {
                    compose.mainClock.advanceTimeBy(40)
                    val center = compose.onNodeWithTag("companion-character").fetchSemanticsNode().boundsInRoot.center
                    assertEquals("Queue animation moved Mochi vertically", initial.y, center.y, 1f)
                    assertEquals("Queue animation moved Mochi horizontally", initial.x, center.x, 1f)
                }
                if (stage != ChatPipelineStage.IDLE) {
                    compose.onNodeWithTag("companion-task-queue").assertIsDisplayed()
                    compose.onNodeWithTag("companion-activity-dot", useUnmergedTree = true).assertIsDisplayed()
                    compose.onNodeWithTag("chat-pipeline").assertIsDisplayed()
                    val center = compose.onNodeWithTag("companion-character").fetchSemanticsNode().boundsInRoot.center
                    assertEquals(initial.y, center.y, 1f)
                    if (!fullscreen) {
                        val button = compose.onNodeWithTag("companion-fullscreen").fetchSemanticsNode().boundsInRoot
                        val queue = compose.onNodeWithTag("companion-task-queue").fetchSemanticsNode().boundsInRoot
                        assertTrue("Queue must not cover fullscreen control", button.bottom <= queue.top)
                    }
                }
            }
            compose.mainClock.autoAdvance = true
            compose.onNodeWithTag("companion-task-queue").assertDoesNotExist()
        }
    }

    @Test
    @Config(qualifiers = "w320dp-h640dp")
    fun `queue scrolls in one row with large text and stops only the confirmed selected task`() {
        conversation.value = ConversationUiState(tasks = listOf(
            queueTask("active", "RUNNING"), queueTask("local", "QUEUED"), queueTask("paused", "PAUSED"),
            queueTask("failed", "FAILED"),
        ))
        pipeline.value = ChatPipelineUiState(ChatPipelineStage.TOOL)
        render(fontScale = 2f)
        compose.onNodeWithText("Tasks 3").assertDoesNotExist()
        compose.onNodeWithTag("companion-task-failed").assertDoesNotExist()
        compose.onAllNodesWithTag("companion-activity-dot", useUnmergedTree = true).assertCountEquals(1)
        val pinned = compose.onNodeWithTag("companion-task-active").fetchSemanticsNode().boundsInRoot
        compose.onNodeWithTag("companion-queue-items").performScrollToIndex(1)
        compose.onNodeWithTag("companion-task-active").assertIsDisplayed()
        assertEquals(pinned, compose.onNodeWithTag("companion-task-active").fetchSemanticsNode().boundsInRoot)
        compose.onNodeWithTag("companion-task-paused").assertIsDisplayed().performClick()
        compose.onNode(hasText("Paused request") and hasAnyAncestor(isDialog())).assertIsDisplayed()
        compose.onNodeWithText("Stop").performClick()
        assertTrue(stopped.isEmpty())
        compose.onNodeWithText("Cancel").performClick()
        assertTrue(stopped.isEmpty())
        compose.onNodeWithText("Stop").performClick()
        compose.onNodeWithText("Stop").performClick()
        assertEquals(listOf("paused"), stopped)
        compose.runOnIdle {
            conversation.value = ConversationUiState(tasks = listOf(
                queueTask("local", "RUNNING"), queueTask("paused", "PAUSED"),
            ))
        }
        compose.onNodeWithTag("companion-task-local").assertIsDisplayed()
        assertEquals(pinned.left, compose.onNodeWithTag("companion-task-local").fetchSemanticsNode().boundsInRoot.left, .1f)
        compose.onAllNodesWithTag("companion-activity-dot", useUnmergedTree = true).assertCountEquals(1)
        compose.runOnIdle {
            conversation.value = ConversationUiState(tasks = listOf(queueTask("paused", "PAUSED")))
        }
        compose.onNodeWithTag("companion-queue-items").assertIsDisplayed()
        compose.onAllNodesWithTag("companion-activity-dot", useUnmergedTree = true).assertCountEquals(0)
        compose.runOnIdle {
            conversation.value = ConversationUiState(tasks = listOf(queueTask("failed", "FAILED")))
        }
        compose.onNodeWithTag("companion-task-queue").assertDoesNotExist()
        compose.onNodeWithTag("chat-pipeline").assertIsDisplayed()
    }

    @Test
    @Config(qualifiers = "w320dp-h640dp")
    fun `waiting cards snap fully inside pager while current task and mascot stay fixed`() {
        val current = queueTask("active", "RUNNING")
        val first = queueTask("first", "QUEUED")
        val second = queueTask("second", "QUEUED")
        conversation.value = ConversationUiState(tasks = listOf(current, first, second))
        pipeline.value = ChatPipelineUiState(ChatPipelineStage.TOOL)
        render(fontScale = 2f)
        val pinned = compose.onNodeWithTag("companion-task-active").getUnclippedBoundsInRoot()
        val face = compose.onNodeWithTag("companion-character").fetchSemanticsNode().boundsInRoot.center
        val queueBounds = compose.onNodeWithTag("companion-task-queue").getUnclippedBoundsInRoot()
        val queueHeight = queueBounds.bottom - queueBounds.top
        fun assertWholeCard(id: String) {
            val viewport = compose.onNodeWithTag("companion-queue-items").getUnclippedBoundsInRoot()
            val card = compose.onNodeWithTag("companion-task-$id").getUnclippedBoundsInRoot()
            assertEquals(viewport.left.value, card.left.value, .5f)
            assertEquals(viewport.right.value, card.right.value, .5f)
            assertTrue("Waiting cards must not extend behind the pinned task", card.left > pinned.right)
            assertEquals(pinned, compose.onNodeWithTag("companion-task-active").getUnclippedBoundsInRoot())
            val queue = compose.onNodeWithTag("companion-task-queue").getUnclippedBoundsInRoot()
            assertEquals(queueHeight, queue.bottom - queue.top)
            assertEquals(face.y, compose.onNodeWithTag("companion-character").fetchSemanticsNode().boundsInRoot.center.y, 1f)
        }
        assertWholeCard("first")
        compose.onNodeWithTag("companion-queue-pages").assertIsDisplayed()
        compose.onNodeWithTag("companion-queue-items").performTouchInput { swipeLeft(durationMillis = 300) }
        compose.waitForIdle()
        assertWholeCard("second")
        compose.runOnIdle { conversation.value = ConversationUiState(tasks = listOf(current, second)) }
        assertWholeCard("second")
        compose.onNodeWithTag("companion-queue-pages").assertDoesNotExist()
        compose.runOnIdle { conversation.value = ConversationUiState(tasks = listOf(current)) }
        compose.onNodeWithTag("companion-queue-items").assertDoesNotExist()
        val queue = compose.onNodeWithTag("companion-task-queue").getUnclippedBoundsInRoot()
        assertEquals(queueHeight, queue.bottom - queue.top)
    }

    @Test
    @Config(qualifiers = "w320dp-h640dp")
    fun `automatic browser stays above task queue at normal and compact viewport heights`() {
        val viewportHeight = mutableStateOf(520.dp)
        conversation.value = ConversationUiState(tasks = listOf(
            queueTask("browser", "RUNNING"), queueTask("local", "QUEUED"),
        ))
        Locale.setDefault(Locale.ENGLISH)
        compose.setContent {
            CompositionLocalProvider(LocalDensity provides Density(1f, 2f)) {
                MochiTheme {
                    Box(Modifier.fillMaxWidth().height(viewportHeight.value).testTag("browser-frame")) {
                        CompanionBrowserFrame(conversation.value, stopped::add) {
                            Box(Modifier.fillMaxSize().testTag("browser-viewport"))
                        }
                    }
                }
            }
        }
        for (height in listOf(520.dp, 280.dp)) {
            compose.runOnIdle { viewportHeight.value = height }
            compose.onNodeWithTag("companion-task-browser").assertIsDisplayed()
            compose.onNodeWithTag("companion-task-local").assertIsDisplayed()
            val browser = compose.onNodeWithTag("browser-viewport").fetchSemanticsNode().boundsInRoot
            val queue = compose.onNodeWithTag("companion-task-queue").fetchSemanticsNode().boundsInRoot
            val frame = compose.onNodeWithTag("browser-frame").fetchSemanticsNode().boundsInRoot
            assertTrue("Queue cannot cover web content or controls", browser.bottom <= queue.top)
            assertTrue("Browser must retain usable height", browser.height > 100f)
            assertTrue("Queue must fit its host", queue.bottom <= frame.bottom)
        }
        compose.runOnIdle { conversation.value = ConversationUiState() }
        compose.onNodeWithTag("companion-task-queue").assertDoesNotExist()
        compose.onNodeWithTag("browser-viewport").assertIsDisplayed()
    }

    private fun queueTask(id: String, status: String) = ConversationTaskChip(
        id, if (id == "local") "Local" else "WeChat", status, "NONE", "",
        sourceLocal = id == "local", requestPreview = if (id == "paused") "Paused request" else "Request $id",
    )

    @Test
    fun `pipeline appearance and changing details keep mascot anchored in normal and fullscreen modes`() {
        render()
        checkStablePosition()
        compose.runOnIdle { focused.value = true }
        checkStablePosition()
    }

    @Test
    @Config(qualifiers = "w320dp-h640dp")
    fun `large fonts keep popup stage and transcript changes independent of mascot position`() {
        render(fontScale = 2f)
        checkStablePosition()
        compose.runOnIdle { focused.value = true }
        checkStablePosition()
    }

    @Test
    @Config(qualifiers = "w320dp-h640dp")
    fun `narrow screens wrap enlarged text without obscuring eyes or hiding fullscreen`() {
        render(fontScale = 2f)
        checkGeometry()
        compose.onNodeWithText("Full screen").assertIsDisplayed()
        saveFixture("companion-native-large-font.png")
    }

    @Test
    @Config(qualifiers = "w568dp-h320dp-land")
    fun `landscape keeps bubble and entry reachable with large text`() {
        render(fontScale = 2f)
        compose.onNodeWithTag("companion-bubble-text").performScrollTo().assertIsDisplayed()
        checkTextLayout()
        compose.onNodeWithText("Full screen").performScrollTo().assertIsDisplayed().performClick()
        compose.onNodeWithTag("companion-bubble-text").performScrollTo().assertIsDisplayed()
        checkTextLayout()
        saveFixture("companion-native-landscape.png")
        compose.runOnIdle { pipeline.value = ChatPipelineUiState(ChatPipelineStage.SPEAKING, "Synthetic reply detail") }
        compose.onNodeWithTag("chat-pipeline-track").performScrollTo().assertIsDisplayed()
        compose.onNodeWithTag("companion-bubble").assertDoesNotExist()
        compose.onNodeWithTag("companion-character").performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("Exit full screen").assertIsDisplayed()
    }

    private fun render(locale: Locale = Locale.ENGLISH, fontScale: Float = 1f) {
        Locale.setDefault(locale)
        compose.setContent {
            CompositionLocalProvider(LocalDensity provides Density(1f, fontScale)) {
                MochiTheme(darkTheme = dark.value) {
                    Box(Modifier.fillMaxSize().background(if (dark.value) Color(0xFF1C1B1E) else Color(0xFFF5EEE7))) {
                        if (focused.value) {
                            CompanionFocusFrame(pipeline.value, { focused.value = false },
                                taskQueue = { CompanionTaskQueue(conversation.value, stopped::add) }) {
                                MochiFace(pipeline.value, wake.value, true, {})
                            }
                        } else {
                            CompanionPipelineOverlay(pipeline.value,
                                taskQueue = { CompanionTaskQueue(conversation.value, stopped::add) }) {
                                MochiFace(pipeline.value, wake.value, false, { focused.value = true })
                            }
                        }
                    }
                }
            }
        }
    }

    private fun checkStablePosition() {
        val initialFace = compose.onNodeWithTag("companion-face").fetchSemanticsNode().boundsInRoot
        val initialCenter = compose.onNodeWithTag("companion-character").fetchSemanticsNode().boundsInRoot.center
        for (stage in ChatPipelineStage.entries) {
            for (detail in listOf(null, "Short transcript", "A synthetic long transcript that wraps across multiple lines. ".repeat(3))) {
                compose.runOnIdle { pipeline.value = ChatPipelineUiState(stage, detail) }
                val face = compose.onNodeWithTag("companion-face").fetchSemanticsNode().boundsInRoot
                val center = compose.onNodeWithTag("companion-character").fetchSemanticsNode().boundsInRoot.center
                assertEquals("Face viewport changed at $stage", initialFace, face)
                assertEquals("Mascot moved vertically at $stage", initialCenter.y, center.y, 1f)
                assertEquals("Mascot moved horizontally at $stage", initialCenter.x, center.x, 1f)
                if (stage != ChatPipelineStage.IDLE) {
                    val popup = compose.onNodeWithTag("companion-pipeline-overlay").fetchSemanticsNode().boundsInRoot
                    assertEquals("Popup must overlay rather than reserve layout space", face.top, popup.top, 1f)
                    assertTrue("Popup must remain in the upper third", popup.height <= face.height / 3 + 1f)
                }
            }
        }
        compose.runOnIdle { pipeline.value = ChatPipelineUiState() }
        val restoredCenter = compose.onNodeWithTag("companion-character").fetchSemanticsNode().boundsInRoot.center
        assertEquals("Returning to idle moved mascot", initialCenter.y, restoredCenter.y, 1f)
        compose.onNodeWithTag("chat-pipeline").assertDoesNotExist()
    }

    private fun checkGeometry() {
        val face = compose.onNodeWithTag("companion-face").fetchSemanticsNode().boundsInRoot
        val bubble = compose.onNodeWithTag("companion-bubble").fetchSemanticsNode().boundsInRoot
        val character = compose.onNodeWithTag("companion-character").fetchSemanticsNode().boundsInRoot
        assertTrue("Bubble must overlap the crown", bubble.bottom > character.top + character.height * 31f / 240f)
        assertTrue("Bubble must not obscure the eyes", bubble.bottom < character.top + character.height * 80f / 240f)
        for (bounds in listOf(bubble, character)) {
            assertTrue("Content must fit", bounds.left >= face.left && bounds.right <= face.right &&
                bounds.top >= face.top && bounds.bottom <= face.bottom)
        }
        checkTextLayout()
    }

    private fun checkTextLayout() {
        val layouts = mutableListOf<TextLayoutResult>()
        compose.onNodeWithTag("companion-bubble-text").performSemanticsAction(SemanticsActions.GetTextLayoutResult) { it(layouts) }
        assertTrue("The complete phrase must remain readable", layouts.isNotEmpty() && layouts.none { it.hasVisualOverflow })
    }

    private fun saveFixture(name: String) {
        val node = compose.onNodeWithTag("companion-face").fetchSemanticsNode()
        val view = requireNotNull(node.root as? ViewRootForTest).view
        val bitmap = Bitmap.createBitmap(view.width, view.height, Bitmap.Config.ARGB_8888)
        compose.runOnUiThread { view.draw(android.graphics.Canvas(bitmap)) }
        val file = File("build/reports/$name")
        requireNotNull(file.parentFile).mkdirs()
        file.outputStream().use { assertTrue(bitmap.compress(Bitmap.CompressFormat.PNG, 100, it)) }
        bitmap.recycle()
    }
}
