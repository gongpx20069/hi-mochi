package com.example.mochi_pet.feature.home

import android.app.Application
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.example.mochi_pet.core.mcp.DINGTALK_MCP_ORIGIN
import com.example.mochi_pet.core.mcp.DINGTALK_SERVER_ID
import com.example.mochi_pet.core.tools.DINGTALK_ORG_ACCESS
import com.example.mochi_pet.core.tools.McpAuthMode
import com.example.mochi_pet.core.tools.McpServerSummary
import com.example.mochi_pet.core.tools.ToolCatalogSummary
import com.example.mochi_pet.ui.theme.MochiTheme
import java.util.Locale
import org.junit.After
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class, qualifiers = "w320dp-h640dp")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class DingTalkSetupUiTest {
    @get:Rule val compose = createComposeRule()
    private val locale = Locale.getDefault()
    @After fun restore() { Locale.setDefault(locale) }

    @Test fun `connection failure is announced and remains on the card after dismissing`() {
        Locale.setDefault(Locale.SIMPLIFIED_CHINESE)
        var state by mutableStateOf(ToolsUiState(
            catalog = ToolCatalogSummary(servers = listOf(McpServerSummary(
                DINGTALK_SERVER_ID, "DingTalk", DINGTALK_MCP_ORIGIN, true, false, false, McpAuthMode.OAUTH, emptyList(),
            ))),
            isLoading = false, dingTalkConnectionError = DINGTALK_ORG_ACCESS, showDingTalkConnectionError = true,
        ))
        compose.setContent {
            MochiTheme {
                ToolsSurface(
                    state = state,
                    onSetBuiltInEnabled = { _, _ -> }, onConnectNotion = {}, onDisconnectNotion = {}, onFeishuAction = {},
                    onDingTalkAction = {
                        assertEquals(DingTalkUiAction.DismissConnectionError, it)
                        state = state.copy(showDingTalkConnectionError = false)
                    },
                    onOpenTencentDocsTokenPage = {}, onConfigureTencentDocs = {}, onDisconnectTencentDocs = {},
                    onOpenAmapConsole = {}, onConfigureAmap = { _, _ -> }, onDisconnectAmap = {}, onSetAmapEnabled = {},
                    onSetAgentBrowserEnabled = {}, onSetMediaEnabled = {}, onManageBrowser = {}, onAgentLinkAction = {},
                    onInstallExtension = {}, onConfigureMijia = {}, onDisconnectMijia = {},
                    onSetMijiaEnabled = {}, onSetMijiaToolEnabled = { _, _ -> }, onTermuxAction = {}, onWebdavAction = {},
                    onHomeAssistantAction = {},
                    onWorkBuddyAction = {},
                    onAddServer = {}, restActions = RestApiActions({}, { _, _, _ -> error("Not used") }),
                    onRemoveServer = {}, onSetServerEnabled = { _, _ -> }, onSetToolEnabled = { _, _, _ -> },
                )
            }
        }
        compose.onNodeWithText("钉钉连接失败").assertIsDisplayed()
        compose.onNodeWithText("组织尚未授权此次钉钉 Workspace 访问，请联系管理员开启 CLI 权限。").assertIsDisplayed()
        compose.onNodeWithText("关闭").performClick()
        compose.onNodeWithText("钉钉连接失败").assertDoesNotExist()
        compose.onNodeWithTag("tools-list").performScrollToNode(hasTestTag("mcp-error-dingtalk"))
        compose.onNodeWithTag("mcp-error-dingtalk").assertIsDisplayed()
        compose.onNodeWithText("需要授权").assertDoesNotExist()
        compose.runOnIdle { state = state.copy(dingTalkConnectionError = null) }
        compose.onNodeWithTag("mcp-error-dingtalk").assertDoesNotExist()
        compose.onNodeWithText("钉钉连接失败").assertDoesNotExist()
    }

    @Test fun `unified setup opens guide and signs in only after explicit connect`() {
        Locale.setDefault(Locale.ENGLISH)
        val actions = mutableListOf<DingTalkUiAction>()
        var dismissed = false
        compose.setContent {
            MochiTheme {
                DingTalkSetupDialog({ actions.add(it) }, { dismissed = true })
            }
        }
        assertTrue(actions.isEmpty())
        compose.onNodeWithText("Open DingTalk Workspace guide").performScrollTo().performClick()
        assertEquals(DingTalkUiAction.OpenGuide, actions.single())
        assertEquals(1, actions.size)
        compose.onNodeWithText("Connect DingTalk").performClick()
        assertEquals(DingTalkUiAction.Connect, actions.last())
        assertTrue(dismissed)
    }

    @Test fun `Chinese chat setup explains explicit enablement and voice confirmation without authorizing`() {
        Locale.setDefault(Locale.SIMPLIFIED_CHINESE)
        var dismissed = false
        val actions = mutableListOf<DingTalkUiAction>()
        compose.setContent {
            MochiTheme { DingTalkSetupDialog({ actions.add(it) }, { dismissed = true }) }
        }
        compose.onNodeWithText("钉钉").assertIsDisplayed()
        compose.onNodeWithText("本版支持文档工具、会话列表、普通聊天记录和以本人身份发送文字消息，暂不支持加密消息和后台实时收消息。")
            .performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("聊天工具默认关闭，请分别启用所需工具和「钉钉工作助手」Skill。发送前必须有您的明确指令，或确认收件人和消息内容，语音确认也可以。启用工具不等于授权发送。")
            .performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("取消").performClick()
        assertTrue(dismissed)
        assertTrue(actions.isEmpty())
    }
}
