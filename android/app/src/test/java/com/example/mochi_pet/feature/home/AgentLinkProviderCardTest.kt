package com.example.mochi_pet.feature.home

import android.app.Application
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Density
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.isToggleable
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.unit.dp
import com.example.mochi_pet.core.agentlink.AGENTLINK_TOOLS
import com.example.mochi_pet.core.agentlink.AgentLinkChatLink
import com.example.mochi_pet.core.agentlink.AgentLinkState
import com.example.mochi_pet.core.agentlink.AgentLinkUiAction
import com.example.mochi_pet.core.agentlink.AgentLinkResultState
import com.example.mochi_pet.core.agentlink.followed
import com.example.mochi_pet.core.agentlink.receipt
import java.util.Locale
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class AgentLinkProviderCardTest {
    @get:Rule
    val compose = createComposeRule()

    private val originalLocale = Locale.getDefault()

    @Before
    fun setLanguage() {
        Locale.setDefault(Locale.ENGLISH)
    }

    @After
    fun restoreLanguage() {
        Locale.setDefault(originalLocale)
    }

    @Test
    fun `tools start collapsed and expanded selection survives restoration`() {
        val actions = mutableListOf<AgentLinkUiAction>()
        val restorer = StateRestorationTester(compose)
        restorer.setContent {
            MaterialTheme {
                Column(Modifier.verticalScroll(rememberScrollState())) {
                    AgentLinkProviderCard(
                        state = AgentLinkState(
                            installed = true,
                            authorized = true,
                            enabled = true,
                            status = "connected",
                        ),
                        loading = false,
                        onAction = actions::add,
                    )
                }
            }
        }

        compose.onNodeWithText("agentlink_workspace").assertDoesNotExist()
        compose.onAllNodes(isToggleable()).assertCountEquals(1)
        compose.onNodeWithText("Show tools (3)").performClick()
        compose.onNodeWithText("AgentLink Workspaces").assertIsDisplayed()
        compose.onAllNodes(isToggleable()).assertCountEquals(4)
        compose.onAllNodes(isToggleable())[1].assertIsOn().performClick()
        assertEquals(
            listOf(AgentLinkUiAction.EnableTool("agentlink_workspace", false)),
            actions,
        )
        restorer.emulateSavedInstanceStateRestore()
        compose.onNodeWithText("Hide tools (3)").assertIsDisplayed()
        compose.onNodeWithText("Hide tools (3)").performClick()
        compose.onNodeWithText("agentlink_workspace").assertDoesNotExist()
    }

    @Test
    fun `narrow card preserves authorization and linked chat actions`() {
        val actions = mutableListOf<AgentLinkUiAction>()
        val link = AgentLinkChatLink("machine", "chat", "Test chat")
        val loading = mutableStateOf(false)
        compose.setContent {
            MaterialTheme {
                Column(
                    Modifier.width(240.dp)
                        .verticalScroll(rememberScrollState()),
                ) {
                    AgentLinkProviderCard(
                        state = AgentLinkState(
                            installed = true,
                            authorized = true,
                            status = "connected",
                            links = listOf(link),
                        ),
                        loading = loading.value,
                        onAction = actions::add,
                    )
                }
            }
        }

        compose.onNodeWithText("Connection settings").performScrollTo().performClick()
        val connect = compose.onNodeWithText("Connect/Open AgentLink")
        val refresh = compose.onNodeWithText("Refresh")
        connect.assertIsDisplayed().performClick()
        refresh.assertIsDisplayed().performClick()
        compose.onNodeWithText("Connection settings").performScrollTo().performClick()
        compose.onNodeWithText("Manage access").performScrollTo().performClick()
        compose.onNodeWithText("Connection settings").performScrollTo().performClick()
        compose.onNodeWithText("Revoke").performScrollTo().performClick()
        compose.onNodeWithText("Linked remote chats · refresh via tools").performScrollTo().performClick()
        compose.onNodeWithText("Test chat").performScrollTo().performClick()
        assertEquals(
            listOf(
                AgentLinkUiAction.Connect,
                AgentLinkUiAction.Refresh,
                AgentLinkUiAction.Manager,
                AgentLinkUiAction.Revoke,
                AgentLinkUiAction.OpenChat(link),
            ),
            actions,
        )
        compose.runOnIdle { loading.value = true }
        compose.onNodeWithText("Test chat").assertIsNotEnabled()
        compose.onNodeWithText("Show tools (3)").performScrollTo().performClick()
        compose.onAllNodes(isToggleable()).assertCountEquals(4)
        repeat(4) { compose.onAllNodes(isToggleable())[it].assertIsNotEnabled() }
    }

    @Test
    fun `disconnected card keeps setup available without a provider switch`() {
        compose.setContent {
            MaterialTheme {
                AgentLinkProviderCard(
                    state = AgentLinkState(),
                    loading = false,
                    onAction = {},
                )
            }
        }

        compose.onNodeWithText("Connect/Open AgentLink").assertIsNotEnabled()
        compose.onNodeWithText("Refresh").assertIsDisplayed()
        compose.onNodeWithText("Show tools (3)").assertIsDisplayed()
        compose.onNodeWithText("Manage access").assertDoesNotExist()
        compose.onAllNodes(isToggleable()).assertCountEquals(0)
    }

    @Test
    fun `refresh and setup share a compact row and wrap without losing touch targets`() {
        Locale.setDefault(Locale.SIMPLIFIED_CHINESE)
        val scale = mutableStateOf(1f)
        val actions = mutableListOf<AgentLinkUiAction>()
        compose.setContent {
            CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, scale.value)) {
                MaterialTheme {
                    Column(Modifier.width(320.dp).verticalScroll(rememberScrollState())) {
                        AgentLinkProviderCard(AgentLinkState(), false, actions::add)
                    }
                }
            }
        }
        for (fontScale in listOf(1f, 2f)) {
            compose.runOnIdle { scale.value = fontScale }
            val refresh = compose.onNodeWithText(localizeUiText("Refresh"))
            val guide = compose.onNodeWithText(localizeUiText("Desktop Bridge setup"))
            guide.performScrollTo()
            val first = refresh.getUnclippedBoundsInRoot()
            val second = guide.getUnclippedBoundsInRoot()
            assertTrue(first.bottom - first.top >= 48.dp && second.bottom - second.top >= 48.dp)
            assertTrue(first.right - first.left >= 48.dp && second.right - second.left >= 48.dp)
            if (fontScale == 1f) {
                assertEquals(first.top, second.top)
                assertTrue(second.left - first.right <= 8.dp)
            } else {
                assertTrue(second.left >= first.right || second.top >= first.bottom)
                if (second.top >= first.bottom) assertTrue(second.top - first.bottom <= 1.dp)
            }
            refresh.performScrollTo().performClick()
            guide.performScrollTo().performClick()
        }
        assertEquals(listOf(AgentLinkUiAction.Refresh, AgentLinkUiAction.SetupGuide,
            AgentLinkUiAction.Refresh, AgentLinkUiAction.SetupGuide), actions)
    }

    @Test
    fun `pending update surfaces share details and disappear after report without deleting history`() {
        val task = followed().copy(receipt = receipt())
        val results = mutableStateOf(AgentLinkResultState(listOf(task), true, readableMachineIds = setOf("machine")))
        val compact = mutableStateOf(true)
        compose.setContent {
            MaterialTheme {
                RemoteUpdates(results.value.pendingReports, onOpen = {}, onAcknowledge = {}, compact = compact.value)
            }
        }
        compose.onNodeWithText("Pending updates").assertIsDisplayed().performClick()
        compose.onNodeWithText("Remote answer").assertIsDisplayed()
        compose.onNodeWithText("Close").performClick()
        compose.runOnIdle { compact.value = false }
        compose.onNodeWithText("View updates (1)").assertIsDisplayed()
        compose.runOnIdle {
            results.value = results.value.copy(tasks = listOf(task.copy(announcedRevision = 1)))
        }
        compose.onNodeWithTag("remote-updates").assertDoesNotExist()
        assertEquals(1, results.value.tasks.size)
        assertTrue(results.value.tasks.single().unread)
        compose.runOnIdle {
            results.value = results.value.copy(tasks = listOf(task.copy(
                announcedRevision = 1, receipt = receipt().copy(revision = 2, state = "failed"))))
        }
        compose.onNodeWithTag("remote-updates").assertIsDisplayed()
    }

    @Test
    fun `narrow large font update card bounds previews and opens the original task`() {
        val tasks = (1..3).map {
            followed().copy(taskId = "$it", title = "Remote task $it",
                receipt = receipt().copy(taskId = "$it"))
        }
        val opened = mutableListOf<String>()
        compose.setContent {
            CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, 2f)) {
                MaterialTheme {
                    Column(Modifier.width(240.dp).verticalScroll(rememberScrollState())) {
                        RemoteUpdates(tasks, onOpen = { opened += it.taskId }, onAcknowledge = {}, compact = true)
                    }
                }
            }
        }
        compose.onNodeWithText("Remote task 3", substring = true).assertDoesNotExist()
        compose.onNodeWithText("View updates (3)").performScrollTo().performClick()
        compose.onAllNodesWithText("Open or continue in AgentLink")[0].performScrollTo().performClick()
        assertEquals(listOf("1"), opened)
    }

    @Test
    fun `card acknowledge action does not open details and includes hidden preview items`() {
        val tasks = (1..5).map { followed().copy(taskId = "$it", receipt = receipt().copy(taskId = "$it")) }
        var acknowledged = emptyList<String>()
        compose.setContent {
            MaterialTheme {
                RemoteUpdates(tasks, onOpen = {}, onAcknowledge = { acknowledged = tasks.map { it.key } })
            }
        }
        compose.onNodeWithTag("acknowledge-remote-updates").performClick()
        assertEquals(tasks.map { it.key }, acknowledged)
        compose.onNodeWithText("Remote answer").assertDoesNotExist()
        compose.onNodeWithText("Close").assertDoesNotExist()
    }

    @Test
    fun `tool labels cover the contract and follow shared localization`() {
        assertEquals(
            AGENTLINK_TOOLS,
            AGENTLINK_TOOL_DESCRIPTORS.map { it.name }.toSet(),
        )
        for (tool in AGENTLINK_TOOL_DESCRIPTORS) {
            assertNotEquals(tool.displayName, localizeUiText(tool.displayName, "zh"))
            assertNotEquals(tool.description, localizeUiText(tool.description, "zh"))
        }
        assertEquals(
            "连接/打开 AgentLink",
            localizeUiText("Connect/Open AgentLink", "zh"),
        )
    }
}
