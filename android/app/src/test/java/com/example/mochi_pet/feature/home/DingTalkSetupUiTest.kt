package com.example.mochi_pet.feature.home

import android.app.Application
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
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
        compose.onNodeWithText("聊天工具默认关闭，请分别启用所需工具和「钉钉聊天」Skill。发送前必须有您的明确指令，或确认收件人和消息内容，语音确认也可以。启用工具不等于授权发送。")
            .performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("取消").performClick()
        assertTrue(dismissed)
        assertTrue(actions.isEmpty())
    }
}
