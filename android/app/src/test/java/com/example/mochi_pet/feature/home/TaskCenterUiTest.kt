package com.example.mochi_pet.feature.home

import android.app.Application
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.platform.ViewRootForTest
import androidx.compose.ui.unit.Density
import com.example.mochi_pet.core.agent.tool.ToolResultEnvelope
import com.example.mochi_pet.core.diagnostics.CheckStatus
import com.example.mochi_pet.core.diagnostics.ConfigurationCheck
import com.example.mochi_pet.core.diagnostics.RepairTarget
import com.example.mochi_pet.core.diagnostics.TelemetryRecord
import com.example.mochi_pet.core.diagnostics.TelemetrySnapshot
import com.example.mochi_pet.core.diagnostics.TokenStatistics
import com.example.mochi_pet.core.agent.context.ContextSnapshot
import com.example.mochi_pet.core.agent.context.ModelLimits
import com.example.mochi_pet.core.extensions.TermuxTaskView
import com.example.mochi_pet.core.tasks.AgentTaskView
import com.example.mochi_pet.core.tasks.TaskStatus
import java.time.Instant
import java.io.File
import java.util.Locale
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import com.example.mochi_pet.ui.theme.MochiTheme

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class, qualifiers = "w320dp-h640dp")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class TaskCenterUiTest {
    @get:Rule val compose = createComposeRule()
    private val locale = Locale.getDefault()
    @Before fun english() { Locale.setDefault(Locale.ENGLISH) }
    @After fun restore() { Locale.setDefault(locale) }

    @Test fun `task card opens focused details and stopping a child clearly affects its parent`() {
        val child = AgentTaskView("child", "researcher", "schedule", "Researcher", TaskStatus.RUNNING, Instant.EPOCH)
        var stopped: AgentTaskView? = null
        render(TaskCenterUiState(), listOf(child), stop = { stopped = it })
        compose.onNodeWithText("Stop parent task").assertDoesNotExist()
        compose.onNodeWithTag("task-center-list").performScrollToNode(hasText("Researcher"))
        compose.onNodeWithTag("agent:child").performClick()
        compose.onNodeWithText("Stop parent task").assertIsDisplayed()
        compose.onNodeWithText("Stop parent task").performClick()
        assertEquals(child, stopped)
        compose.onNodeWithText("Close details").performClick()
        compose.onNodeWithText("Check setup").assertIsDisplayed()
    }

    @Test fun `large text diagnostics remain scrollable and repair is explicit`() {
        var repaired: RepairTarget? = null
        var closed = false
        val state = TaskCenterUiState(diagnosticsPage = true, diagnosticsStandalone = true, checks = listOf(ConfigurationCheck(
            "model", "LLM provider", CheckStatus.ATTENTION,
            "Save the endpoint, model and API key in Settings.",
            RepairTarget.MODEL,
        )))
        render(state, repair = { repaired = it }, close = { closed = true }, fontScale = 2f)
        compose.onNodeWithTag("configuration-check-list").performScrollToNode(hasText("Open related settings"))
        compose.onNodeWithText("Open related settings").performClick()
        assertEquals(RepairTarget.MODEL, repaired)
        compose.onNodeWithText("Back").performClick()
        assertTrue(closed)
    }

    @Test fun `Termux states never assume an unknown task completed`() {
        for ((remote, expected) in mapOf(
            "submitted" to TaskStatus.QUEUED, "running" to TaskStatus.RUNNING, "timed_out" to TaskStatus.FAILED,
            "stopped" to TaskStatus.CANCELLED, "unknown" to TaskStatus.UNKNOWN,
        )) {
            assertEquals(expected, termuxTaskStatus(TermuxTaskView("task", ToolResultEnvelope.success(
                buildJsonObject { put("state", remote) },
            ))))
        }

    }

    @Test fun `finished filter hides active cards without hiding the fixed setup entry`() {
        val agent = AgentTaskView("active", "main", "schedule", "Scheduled research", TaskStatus.RUNNING, Instant.EPOCH)
        render(TaskCenterUiState(), listOf(agent))
        compose.onNodeWithTag("task-center-list").performScrollToNode(hasText("Activity"))
        compose.onNodeWithTag("task-filter-HISTORY").performScrollTo().performClick()
        compose.onNodeWithTag("task-center-list").performScrollToNode(hasText("Nothing in this view"))
        compose.onNodeWithTag("agent:active").assertDoesNotExist()
        compose.onNodeWithText("Check setup").assertIsDisplayed()
    }

    @Test fun `long Shell output never scrolls Stop away at large font scale`() {
        val task = TermuxTaskView("long-output", ToolResultEnvelope.success(buildJsonObject {
            put("state", "running")
            put("stdout", "Diagnostic output line\n".repeat(150))
        }))
        render(TaskCenterUiState(), termux = listOf(task), fontScale = 2f)
        compose.onNodeWithTag("task-center-list").performScrollToNode(hasText("Shell task"))
        compose.onNodeWithTag("shell:long-output").performClick()
        compose.onNodeWithText("Stop").assertIsDisplayed()
        compose.onNodeWithText("Technical details").performScrollTo()
        compose.onNodeWithText("Stop").assertIsDisplayed()
        compose.onNodeWithText("Refresh output").assertIsDisplayed()
        compose.onNodeWithText("Close details").assertIsDisplayed()
    }

    @Test fun `dashboard visual fixture uses real Mochi theme and no user data`() {
        val child = AgentTaskView("fixture", "researcher", "schedule", "Researcher", TaskStatus.RUNNING,
            Instant.parse("2026-09-25T12:00:00Z"))
        val shell = TermuxTaskView("fixture-shell", ToolResultEnvelope.success(buildJsonObject {
            put("state", "succeeded")
            put("stdout", "Example completed")
        }))
        render(TaskCenterUiState(), listOf(child), listOf(shell))
        compose.onNodeWithText("Check setup").assertIsDisplayed()
        captureFixture("task-dashboard-fixture.png")
    }

    @Test fun `Chinese idle dashboard offers one clear starting action`() {
        Locale.setDefault(Locale.SIMPLIFIED_CHINESE)
        render(TaskCenterUiState())
        compose.onNodeWithText(localizeUiText("Check setup")).assertIsDisplayed()
        compose.onNodeWithTag("task-center-list").performScrollToNode(hasText(localizeUiText("Ask Mochi")))
        compose.onNodeWithText(localizeUiText("Ask Mochi")).assertIsDisplayed()
        compose.onNodeWithTag("task-center-list").performScrollToNode(hasText(localizeUiText("Standing by")))
        captureFixture("task-dashboard-zh-fixture.png")
    }

    @Test fun `provider failure details remain explicit and safe at large text`() {
        val failure = com.example.mochi_pet.core.diagnostics.providerFailure(
            com.example.mochi_pet.core.agent.llm.ProviderHttpException(429, "", errorCode = "insufficient_quota"))
        render(TaskCenterUiState(diagnosticsPage = true, checks = listOf(ConfigurationCheck(
            "model", "Fixture provider", CheckStatus.ATTENTION, "LLM provider check failed.",
            RepairTarget.MODEL, failure = failure, durationMillis = 200, stage = "Fixed-text model request",
        ))), fontScale = 2f)
        compose.onNodeWithTag("configuration-check-list").performScrollToNode(hasText("Error details"))
        compose.onNodeWithText("Error details").performClick()
        compose.onAllNodesWithText("insufficient_quota").onFirst().assertExists()
        compose.onNodeWithText("Close").assertIsDisplayed().performClick()
        compose.onNodeWithText("Back").assertIsDisplayed()
    }

    @Test fun `telemetry unknown capacity empty state and confirmed clear do not imply historical usage`() {
        var clears = 0
        render(TaskCenterUiState(diagnosticsPage = true, telemetry = DiagnosticsTelemetryState(
            snapshot = com.example.mochi_pet.core.diagnostics.TelemetrySnapshot(),
        )), clearTelemetry = { clears++ }, fontScale = 2f)
        compose.onNodeWithText("Usage and debugging").performClick()
        compose.onNodeWithTag("provider-telemetry-list").performScrollToNode(hasText("Not confirmed"))
        compose.onNodeWithText("Not confirmed").assertIsDisplayed()
        compose.onNodeWithTag("provider-telemetry-list").performScrollToNode(hasText("Clear debugging data"))
        compose.onNodeWithText("Clear debugging data").performClick()
        compose.onNodeWithText("Cancel").performClick()
        assertEquals(0, clears)
        compose.onNodeWithText("Clear debugging data").performClick()
        compose.onNodeWithText("Clear").performClick()
        assertEquals(1, clears)
        compose.onNodeWithText("Back").assertIsDisplayed()
    }

    @Test fun `telemetry loads on tab entry and explicit ten record page requests only`() {
        val state = mutableStateOf(TaskCenterUiState(diagnosticsPage = true))
        val offsets = mutableListOf<Int>()
        val records = (0..25).map { telemetryRecord("request-$it") }
        compose.setContent {
            MochiTheme {
                ProviderDiagnosticsPanel(state.value, {}, {}, {}, { _, _, _, offset ->
                    offsets += offset
                    state.value = state.value.copy(telemetry = DiagnosticsTelemetryState(offset = offset,
                        snapshot = TelemetrySnapshot(requests = 26, records = records.drop(offset).take(10),
                            hasNext = offset + 10 < records.size)))
                }, {}, Modifier.fillMaxSize())
            }
        }
        compose.waitForIdle()
        assertTrue(offsets.isEmpty())
        compose.onNodeWithText("Usage and debugging").performClick()
        compose.onNodeWithText("Usage and debugging").performClick()
        assertEquals(listOf(0), offsets)
        compose.onNodeWithTag("telemetry-request-request-9").assertDoesNotExist()
        compose.onNodeWithTag("provider-telemetry-list").performScrollToNode(hasTestTag("telemetry-request-request-9"))
        compose.onNodeWithTag("telemetry-request-request-9").assertIsDisplayed()
        assertEquals(listOf(0), offsets)
        compose.onNodeWithTag("provider-telemetry-list").performScrollToNode(hasText("Next page"))
        compose.onNodeWithText("Next page").performClick()
        assertEquals(listOf(0, 10), offsets)
        compose.onNodeWithTag("provider-telemetry-list").performScrollToNode(hasTestTag("telemetry-request-request-10"))
        compose.onNodeWithTag("telemetry-request-request-10").assertIsDisplayed()
        compose.onNodeWithTag("provider-telemetry-list").performScrollToNode(hasText("Previous page"))
        compose.onNodeWithText("Previous page").performClick()
        assertEquals(listOf(0, 10, 0), offsets)
    }

    @Test fun `stable and legacy failure reasons are localized with expandable traces while success hides them`() {
        Locale.setDefault(Locale.SIMPLIFIED_CHINESE)
        val failed = telemetryRecord("failed").copy(status = "failed", errorCode = "invalid_response",
            failureReason = "protocol.commentary_only",
            errorTrace = "ProviderProtocolException: Invalid Responses empty output\n    at fixture.Parser.decode(Parser.kt:42)",
            providerCode = "fixture_code")
        render(TaskCenterUiState(diagnosticsPage = true, telemetry = DiagnosticsTelemetryState(
            snapshot = TelemetrySnapshot(records = listOf(failed,
                failed.copy(id = "legacy", failureReason = "The response contained only progress commentary, with no final answer or tool call."),
                failed.copy(id = "success", status = "success"))),
        )), fontScale = 2f)
        compose.onNodeWithText(localizeUiText("Usage and debugging")).performClick()
        for (id in listOf("failed", "legacy")) {
            compose.onNodeWithTag("provider-telemetry-list").performScrollToNode(hasTestTag("telemetry-request-$id"))
            compose.onNodeWithTag("telemetry-request-$id").performClick()
            compose.onNodeWithText("具体失败原因").performScrollTo().assertIsDisplayed()
            compose.onNodeWithText("响应只有进度说明，没有最终回答或工具调用。").performScrollTo().assertIsDisplayed()
            compose.onNodeWithTag("request-error-trace").assertDoesNotExist()
            compose.onNodeWithText("异常堆栈").performScrollTo().performClick()
            compose.onNodeWithTag("request-error-trace").assertExists()
            compose.onNodeWithText(localizeUiText("Close")).assertIsDisplayed().performClick()
        }
        compose.onNodeWithTag("provider-telemetry-list").performScrollToNode(hasTestTag("telemetry-request-success"))
        compose.onNodeWithTag("telemetry-request-success").performClick()
        compose.onNodeWithText("具体失败原因").assertDoesNotExist()
        compose.onNodeWithText("异常堆栈").assertDoesNotExist()
        compose.onNodeWithTag("request-error-trace").assertDoesNotExist()
    }

    @Test fun `telemetry prototype keeps budget details behind action and totals side by side`() {
        val state = TaskCenterUiState(diagnosticsPage = true, telemetry = DiagnosticsTelemetryState(
            context = ContextSnapshot(limits = ModelLimits(context = 128000, source = "catalog"),
                outputLimitField = com.example.mochi_pet.core.agent.llm.OutputLimitField.MAX_COMPLETION_TOKENS),
            snapshot = TelemetrySnapshot(requests = 12, tasks = 2,
                requestInput = TokenStatistics(11, 14460000, 6025.0, 94000),
                requestOutput = TokenStatistics(10, 723000, 301.3, 8200),
                taskInput = TokenStatistics(1, average = 60000.0, maximum = 420000),
                taskOutput = TokenStatistics(1, average = 3000.0, maximum = 24000),
                records = listOf(telemetryRecord("summary").copy(purpose = "COMPACTION"))),
        ))
        render(state)
        compose.onNodeWithText("Usage and debugging").performClick()
        compose.onNodeWithText("Context window").assertDoesNotExist()
        compose.onNodeWithTag("provider-telemetry-list").performScrollToNode(hasText("How is the budget calculated?"))
        compose.onNodeWithText("How is the budget calculated?").performClick()
        compose.onNodeWithText("Context window").assertIsDisplayed()
        compose.onNodeWithText("Close").performClick()
        compose.onNodeWithTag("provider-telemetry-list").performScrollToNode(hasTestTag("telemetry-total-Reported input"))
        val input = compose.onNodeWithTag("telemetry-total-Reported input").fetchSemanticsNode().boundsInRoot
        val output = compose.onNodeWithTag("telemetry-total-Reported output").fetchSemanticsNode().boundsInRoot
        assertEquals(input.top, output.top, 0.1f)
        assertTrue(input.right <= output.left)
        captureFixture("telemetry-prototype-totals.png")
        compose.onNodeWithTag("provider-telemetry-list").performScrollToNode(hasTestTag("telemetry-request-summary"))
        compose.onNodeWithText("Response received · summary not committed").assertIsDisplayed()
        captureFixture("telemetry-prototype-requests.png")
    }

    @Test fun `Chinese telemetry totals and metric labels remain readable at double font size`() {
        Locale.setDefault(Locale.SIMPLIFIED_CHINESE)
        val state = TaskCenterUiState(diagnosticsPage = true, telemetry = DiagnosticsTelemetryState(
            snapshot = TelemetrySnapshot(requests = 12, requestInput = TokenStatistics(11, 14460000),
                requestOutput = TokenStatistics(10, 723000)),
        ))
        compose.setContent {
            MochiTheme {
                CompositionLocalProvider(LocalDensity provides Density(1f, 2f)) {
                    ProviderDiagnosticsPanel(state, {}, {}, {}, { _, _, _, _ -> }, {},
                        Modifier.fillMaxSize().testTag("task-dashboard"))
                }
            }
        }
        compose.onNodeWithText(localizeUiText("Usage and debugging")).performClick()
        compose.onNodeWithTag("provider-telemetry-list").performScrollToNode(hasTestTag("telemetry-total-Reported input"))
        compose.onNodeWithText("14.5M").assertIsDisplayed()
        val input = compose.onNodeWithTag("telemetry-total-Reported input").fetchSemanticsNode().boundsInRoot
        assertTrue(input.width > 250f)
        captureFixture("telemetry-prototype-zh-large.png")
        compose.onNodeWithTag("provider-telemetry-list").performScrollToNode(hasText(localizeUiText("Per-request maximum")))
        compose.onNodeWithText(localizeUiText("Per-request maximum")).assertIsDisplayed()
        compose.onNodeWithTag("provider-telemetry-list").performScrollToNode(hasText(localizeUiText("How are these numbers calculated?")))
        compose.onNodeWithText(localizeUiText("How are these numbers calculated?")).performClick()
        compose.onNodeWithTag("provider-telemetry-list").performScrollToNode(hasText(localizeUiText("Clear debugging data")))
        compose.onNodeWithText(localizeUiText("Clear debugging data")).assertIsDisplayed()
    }

    private fun telemetryRecord(id: String) = TelemetryRecord(
        id, "fixture-task", "main", "INFERENCE", 0, 1240, 8420, 624, null, null, 9180, null,
        "unknown", false, 0, null, null, "success", null, null,
    )

    private fun captureFixture(name: String) {
        val root = compose.onNodeWithTag("task-dashboard").fetchSemanticsNode().root
        val view = requireNotNull(root as? ViewRootForTest).view.rootView
        val bitmap = android.graphics.Bitmap.createBitmap(view.width, view.height, android.graphics.Bitmap.Config.ARGB_8888)
        compose.runOnUiThread { view.draw(android.graphics.Canvas(bitmap)) }
        val file = File("build/reports/$name")
        file.parentFile.mkdirs()
        file.outputStream().use { assertTrue(bitmap.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it)) }
    }

    private fun render(
        state: TaskCenterUiState,
        agents: List<AgentTaskView> = emptyList(),
        termux: List<TermuxTaskView> = emptyList(),
        stop: (AgentTaskView) -> Unit = {},
        repair: (RepairTarget) -> Unit = {},
        close: () -> Unit = {},
        fontScale: Float = 1f,
        clearTelemetry: () -> Unit = {},
    ) {
        compose.setContent {
            CompositionLocalProvider(LocalDensity provides Density(1f, fontScale)) {
                MochiTheme {
                    TaskCenterDialog(
                        state, agents, termux, close, {}, {}, {}, {}, repair, stop, {}, { _, _ -> }, {}, {}, {}, {}, { _, _ -> },
                        onClearTelemetry = clearTelemetry,
                    )
                }
            }
        }
    }
}
