package com.example.mochi_pet.feature.home

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import com.example.mochi_pet.platform.voice.SynthesisFailure
import com.example.mochi_pet.core.tools.DINGTALK_RATE_LIMITED
import com.example.mochi_pet.core.tools.DINGTALK_REQUEST_FAILED
import com.example.mochi_pet.core.tools.DINGTALK_SERVICE_UNAVAILABLE
import org.junit.Test

class UiLocalizationTest {
    @Test
    fun `DingTalk transient failures advise waiting in Chinese rather than signing in`() {
        assertEquals("钉钉授权服务暂时不可用，请稍后重试。", localizeUiText(DINGTALK_SERVICE_UNAVAILABLE, "zh"))
        assertEquals("钉钉授权请求过于频繁，请稍候再试。", localizeUiText(DINGTALK_RATE_LIMITED, "zh"))
        assertEquals("钉钉授权请求失败，若持续发生，请检查账号及组织访问权限。", localizeUiText(DINGTALK_REQUEST_FAILED, "zh"))
    }

    @Test
    fun `synthesis settings and safe errors have Chinese translations`() {
        assertEquals(
            "同时用于语音合成",
            localizeUiText("Also use this provider for speech synthesis", "zh"),
        )
        SynthesisFailure.entries.forEach {
            assertNotEquals(it.message, localizeUiText(it.message, "zh"))
        }
    }

    @Test
    fun `Chinese locale translates known UI text`() {
        assertEquals("设置", localizeUiText("Settings", "zh"))
        assertEquals(
            "Mochi 正在思考",
            localizeUiText("Mochi is Thinking", "zh"),
        )
        assertEquals(
            "移除 Calendar？",
            localizeUiText("Remove Calendar?", "zh"),
        )
        assertEquals(
            "1200 次总安装 · 增长中",
            localizeUiText("1200 total installs · Growing", "zh"),
        )
        assertEquals(
            "共享 Providers",
            localizeUiText("Share Providers", "zh"),
        )
        assertEquals(
            "接收 Providers",
            localizeUiText("Receive Providers", "zh"),
        )
        assertEquals(
            "语音或文字",
            localizeUiText("Voice or text", "zh"),
        )
    }

    @Test
    fun `non-Chinese locale keeps English UI text`() {
        assertEquals("Settings", localizeUiText("Settings", "en"))
        assertEquals("Settings", localizeUiText("Settings", "fr"))
    }

    @Test
    fun `Mi Home extension tools follow app language`() {
        assertEquals("扩展", localizeUiText("Extensions", "zh"))
        assertEquals(
            "获取最新摄像头事件图片",
            localizeUiText("Get Latest Camera Event Image", "zh"),
        )
        assertEquals(
            "从一个已选择的摄像头获取最新可用的移动或门铃事件图片。",
            localizeUiText(
                "Retrieve the newest available motion or doorbell event " +
                    "image from one selected camera.",
                "zh",
            ),
        )
        assertEquals(
            "Xiaomi 1234 · 2 个家庭 · 3 个设备",
            localizeUiText(
                "Xiaomi 1234 · 2 homes · 3 devices",
                "zh",
            ),
        )
        assertEquals(
            "7 个已选设备",
            localizeUiText("7 selected devices", "zh"),
        )
        assertEquals(
            "最新事件 · 非实时画面",
            localizeUiText("LATEST EVENT · NOT LIVE", "zh"),
        )
        assertEquals(
            "事件：motion",
            localizeUiText("Event: motion", "zh"),
        )
        assertEquals(
            "已开启 Mochi 图像分析 · 仅限当前会话",
            localizeUiText(
                "Mochi image analysis on · current run only",
                "zh",
            ),
        )
        assertEquals(
            "多模态输入",
            localizeUiText("Multimodal input", "zh"),
        )
        assertEquals(
            "Get Latest Camera Event Image",
            localizeUiText("Get Latest Camera Event Image", "en"),
        )
    }

    @Test
    fun `Agent Browser uses the intelligent agent name and preserves English`() {
        assertEquals("智能体浏览器", localizeUiText("Agent Browser", "zh"))
        assertEquals("Agent Browser", localizeUiText("Agent Browser", "en"))
    }

    @Test
    fun `Skill Tool groups localize as aggregate prerequisites`() {
        assertEquals(
            "请先启用所需的工具组：腾讯文档 MCP、智能体浏览器",
            localizeUiText(
                "Enable required Tool groups first: " +
                    "Tencent Docs MCP, Agent Browser",
                "zh",
            ),
        )
    }
}
