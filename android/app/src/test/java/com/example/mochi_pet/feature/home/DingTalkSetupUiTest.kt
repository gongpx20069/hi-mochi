package com.example.mochi_pet.feature.home

import android.app.Application
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import com.example.mochi_pet.core.mcp.DingTalkService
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

    @Test fun `document setup opens fixed marketplace and submits only after explicit connect`() {
        Locale.setDefault(Locale.ENGLISH)
        val actions = mutableListOf<DingTalkUiAction>()
        var dismissed = false
        compose.setContent {
            MochiTheme {
                DingTalkSetupDialog(DingTalkService.DOCUMENTS, { actions.add(it) }, { dismissed = true })
            }
        }
        compose.onNodeWithText("Connect").assertIsNotEnabled()
        compose.onNodeWithText("Open DingTalk MCP marketplace").performScrollTo().performClick()
        assertEquals(DingTalkUiAction.OpenMarketplace, actions.single())
        compose.onNodeWithText("DingTalk Streamable HTTP URL").performScrollTo()
            .performTextInput("https://mcp-gw.dingtalk.com/mserver/fixture?key=synthetic-key")
        assertEquals(1, actions.size)
        compose.onNodeWithText("Connect").performClick()
        val action = actions.last() as DingTalkUiAction.Connect
        assertEquals(DingTalkService.DOCUMENTS, action.service)
        assertTrue(action.credentialUrl.endsWith("key=synthetic-key"))
        assertFalse(action.toString().contains("synthetic-key"))
        assertTrue(dismissed)
    }

    @Test fun `Chinese chat setup explains explicit enablement and voice confirmation without authorizing`() {
        Locale.setDefault(Locale.SIMPLIFIED_CHINESE)
        var dismissed = false
        val actions = mutableListOf<DingTalkUiAction>()
        compose.setContent {
            MochiTheme { DingTalkSetupDialog(DingTalkService.CHAT, { actions.add(it) }, { dismissed = true }) }
        }
        compose.onNodeWithText("钉钉聊天 MCP").assertIsDisplayed()
        compose.onNodeWithText("请选择钉钉群聊。发现的工具全部默认关闭，请逐项检查并启用。会话列表、历史消息和发送能力取决于该服务实际开放的工具。")
            .performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("请在 Skills 中单独启用「钉钉聊天」。发送消息必须有您的明确指令，或确认收件人与消息内容，语音确认也可以。启用工具不等于授权发送。")
            .performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("取消").performClick()
        assertTrue(dismissed)
        assertTrue(actions.isEmpty())
    }
}
