package com.example.mochi_pet.feature.home

import android.Manifest
import android.app.Application
import android.graphics.Bitmap
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.State
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.platform.ViewRootForTest
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.platform.UriHandler
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToIndex
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.unit.Density
import com.example.mochi_pet.core.settings.ProviderPreset
import com.example.mochi_pet.core.model.MochiSurface
import com.example.mochi_pet.core.agent.llm.ApiProtocol
import com.example.mochi_pet.core.settings.ProviderProfileInput
import com.example.mochi_pet.core.settings.ProviderProfileSummary
import com.example.mochi_pet.core.settings.ProviderProfilesSummary
import com.example.mochi_pet.core.settings.ProviderSettingsSummary
import com.example.mochi_pet.core.settings.ProviderShareSelection
import com.example.mochi_pet.core.settings.SpeechProfileSummary
import com.example.mochi_pet.core.settings.SpeechProfilesSummary
import com.example.mochi_pet.core.settings.SpeechSettingsSummary
import com.example.mochi_pet.core.settings.SpeechProvider
import com.example.mochi_pet.core.wake.WakeRuntimeState
import com.example.mochi_pet.core.wake.WakeKeyword
import com.example.mochi_pet.core.wake.WakeCaptureStatus
import java.util.Locale
import java.io.File
import com.example.mochi_ui.MochiTheme
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class, qualifiers = "w320dp-h640dp")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ProviderProfilesUiTest {
    @get:Rule val compose = createComposeRule()
    private val locale = Locale.getDefault()
    @After fun restore() { Locale.setDefault(locale) }
    private val first = profile("first", "First")
    private val second = profile("second", "Second")

    @Test fun `about is last with the installed version and overlay follows the journal inside conversation`() {
        Locale.setDefault(Locale.SIMPLIFIED_CHINESE)
        render(agent = mutableStateOf(AgentSettingsUiState(isLoading = false)))
        compose.onNodeWithTag("task-overlay-switch").assertDoesNotExist()
        compose.onNodeWithTag("settings-parts").performScrollToIndex(SettingsPart.entries.lastIndex)
        val display = compose.onNodeWithTag("settings-part-Display and language").getUnclippedBoundsInRoot()
        val about = compose.onNodeWithTag("settings-part-About and updates").getUnclippedBoundsInRoot()
        assertTrue(about.top > display.top)
        compose.onNodeWithText("关于与更新（${com.example.mochi_pet.BuildConfig.VERSION_NAME}）").assertIsDisplayed()
        openPart("About and updates")
        compose.onNodeWithText("检查更新").performScrollTo().assertIsDisplayed()
        openPart("Conversation and persona")
        compose.onNodeWithText("检查更新").assertDoesNotExist()
        compose.onNodeWithTag("settings-parts").performScrollToNode(hasText("每日小记"))
        val journal = compose.onNodeWithText("每日小记").getUnclippedBoundsInRoot()
        val overlay = compose.onNodeWithText("后台任务悬浮窗").getUnclippedBoundsInRoot()
        assertTrue(overlay.top > journal.top)
        compose.onNodeWithTag("task-overlay-switch").performScrollTo().assertIsDisplayed()
    }

    @Test fun `display group applies appearance without collapsing or hiding language and standby`() {
        Locale.setDefault(Locale.SIMPLIFIED_CHINESE)
        val agent = mutableStateOf(AgentSettingsUiState(isLoading = false))
        render(agent = agent, appearance = { agent.value = agent.value.copy(
            settings = agent.value.settings.copy(appearance = it)) })
        openPart("Display and language")
        compose.onNodeWithTag("appearance-DARK").performScrollTo().assertIsSelected()
        compose.onNodeWithTag("appearance-LIGHT").performScrollTo().performClick().assertIsSelected()
        assertEquals(com.example.mochi_pet.core.settings.AppAppearance.LIGHT, agent.value.settings.appearance)
        capture("settings-parts", "settings-display-light.png")
        compose.onNodeWithTag("settings-parts").performScrollToNode(hasText("应用语言"))
        compose.onNodeWithText("应用语言").assertIsDisplayed()
        compose.onNodeWithTag("language-SYSTEM").performScrollTo().assertIsSelected()
        compose.onNodeWithTag("language-CHINESE").performScrollTo().assertIsDisplayed()
        compose.onNodeWithTag("language-ENGLISH").performScrollTo().assertIsDisplayed()
        compose.onNodeWithTag("settings-parts").performScrollToNode(hasText("低功耗待机"))
        compose.onNodeWithText("低功耗待机").assertIsDisplayed()
        assertTrue(agent.value.settings.focusStandbyEnabled)
    }

    @Test fun `OpenAI endpoint is filled and selecting Kimi replaces it before saving`() {
        Locale.setDefault(Locale.ENGLISH)
        var saved: ProviderProfileInput? = null
        compose.setContent {
            MaterialTheme {
                ProviderConnectionDialog(null, ProviderSettingsUiState(isLoading = false), {}, { saved = it })
            }
        }
        compose.onNodeWithText("API endpoint").performScrollTo().assertTextContains("https://api.openai.com/v1")
        compose.onNodeWithText("Advanced connection settings").performScrollTo().performClick()
        compose.onNodeWithTag("provider-api-protocol").performScrollTo().assertTextContains("Responses")
        compose.onNode(hasText("OpenAI") and !hasSetTextAction()).performScrollTo().performClick()
        compose.onNodeWithText("Kimi").performScrollTo().performClick()
        compose.onNodeWithText("API endpoint").performScrollTo().assertTextContains("https://api.moonshot.cn/v1")
        compose.onNodeWithText("Model name").performScrollTo().performTextInput("fixture-model")
        compose.onNodeWithText("API key").performScrollTo().performTextInput("synthetic-key")
        compose.onNodeWithText("Save connection").performClick()
        assertEquals(ProviderPreset.KIMI, saved!!.preset)
        assertEquals(ApiProtocol.CHAT_COMPLETIONS, saved!!.settings.apiProtocol)
        assertEquals("https://api.moonshot.cn/v1", saved!!.settings.endpoint)
    }

    @Test fun `saved connection keeps chat until protocol is explicitly changed without replacing its key`() {
        Locale.setDefault(Locale.ENGLISH)
        var saved: ProviderProfileInput? = null
        compose.setContent {
            MaterialTheme { ProviderConnectionDialog(first, ProviderSettingsUiState(isLoading = false), {}, { saved = it }) }
        }
        compose.onNodeWithText("Advanced connection settings").performScrollTo().performClick()
        compose.onNodeWithTag("provider-api-protocol").performScrollTo().assertTextContains("Chat Completions").performClick()
        compose.onNodeWithText("Responses").performClick()
        compose.onNodeWithText("Save connection").performClick()
        assertEquals(ApiProtocol.RESPONSES, saved!!.settings.apiProtocol)
        assertEquals("", saved!!.settings.apiKeyReplacement)
        assertEquals(first.settings.model, saved!!.settings.model)
    }

    @Test fun `Groq preset saves official chat endpoint and displays quota guidance`() {
        Locale.setDefault(Locale.ENGLISH)
        var saved: ProviderProfileInput? = null
        val opened = mutableListOf<String>()
        renderEditor(onSave = { saved = it }, onOpenUri = opened::add)
        compose.onNode(hasText("OpenAI") and !hasSetTextAction()).performScrollTo().performClick()
        compose.onNodeWithText("Groq").performScrollTo().performClick()
        compose.onNodeWithText("API endpoint").performScrollTo().assertTextContains("https://api.groq.com/openai/v1")
        compose.onNodeWithText(
            "Free-tier requests and tokens are limited. Check reset times in Groq Console; Mochi does not retry quota errors, switch providers, or upgrade billing automatically.",
        ).performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("Model name").performScrollTo().performTextInput("fixture-tool-model")
        compose.onNodeWithText("API key").performScrollTo().performTextInput("synthetic-groq-key")
        for ((label, url) in listOf(
            "Register / sign in to Groq" to "https://console.groq.com/",
            "Create Groq API key" to "https://console.groq.com/keys",
            "Browse Groq models" to "https://console.groq.com/docs/models",
            "Check Groq limits" to "https://console.groq.com/settings/limits",
        )) {
            compose.onNodeWithText(label).performScrollTo().performClick()
            assertEquals(url, opened.last())
        }
        compose.onNodeWithText("Save connection").performClick()
        assertEquals(ProviderPreset.GROQ, saved!!.preset)
        assertEquals(ApiProtocol.CHAT_COMPLETIONS, saved!!.settings.apiProtocol)
        assertEquals("https://api.groq.com/openai/v1", saved!!.settings.endpoint)
        assertEquals("synthetic-groq-key", saved!!.settings.apiKeyReplacement)
    }

    @Test fun `Chinese ModelScope setup includes binding help and saves an explicitly selected recommended model`() {
        Locale.setDefault(Locale.SIMPLIFIED_CHINESE)
        var saved: ProviderProfileInput? = null
        val opened = mutableListOf<String>()
        renderEditor(onSave = { saved = it }, onOpenUri = opened::add)
        compose.onNode(hasText("OpenAI") and !hasSetTextAction()).performScrollTo().performClick()
        compose.onNodeWithText("魔搭 ModelScope").performScrollTo().performClick()
        compose.onNodeWithText("API 端点").assertDoesNotExist()
        compose.onNodeWithText("打开官方 API 指南").assertDoesNotExist()
        compose.onNodeWithText("模型名称").assertDoesNotExist()
        compose.onNodeWithText("1. 注册或登录魔搭，在右上角头像菜单中绑定阿里云账号。").performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("2. 获取该魔搭账号的 Access Token，并粘贴到下方。").performScrollTo().assertIsDisplayed()
        compose.onNodeWithText(
            "3. 从下方选择推荐模型；不满意可选「自定义模型」，到模型库复制支持 API 和工具调用的完整模型 ID。",
        ).performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("魔搭 Access Token").performScrollTo().performTextInput("synthetic-modelscope-token")
        compose.onNodeWithText("保存连接").assertIsNotEnabled()
        compose.onNodeWithTag("modelscope-model-picker").performScrollTo().performClick()
        compose.onNodeWithText("Qwen3.8-Flash-Next（推荐）").performClick()
        for ((label, url) in listOf(
            "注册 / 登录魔搭" to "https://www.modelscope.cn/",
            "绑定阿里云账号（官方教程）" to "https://www.modelscope.cn/docs/accounts/aliyun-binding-and-authorization",
            "创建魔搭 Access Token" to "https://modelscope.cn/my/myaccesstoken",
            "查看魔搭模型" to "https://www.modelscope.cn/models",
        )) {
            compose.onNodeWithText(label).performScrollTo().performClick()
            assertEquals(url, opened.last())
        }
        compose.onNodeWithText("保存连接").performClick()
        assertEquals(ProviderPreset.MODELSCOPE, saved!!.preset)
        assertEquals(ApiProtocol.CHAT_COMPLETIONS, saved!!.settings.apiProtocol)
        assertEquals("https://api-inference.modelscope.cn/v1", saved!!.settings.endpoint)
        assertEquals("synthetic-modelscope-token", saved!!.settings.apiKeyReplacement)
        assertEquals("Qwen/Qwen3.8-Flash-Next", saved!!.settings.model)
    }

    @Test fun `ModelScope documentation links preserve an existing custom endpoint model and key`() {
        Locale.setDefault(Locale.ENGLISH)
        var saved: ProviderProfileInput? = null
        val opened = mutableListOf<String>()
        val profile = first.copy(preset = ProviderPreset.MODELSCOPE, settings = first.settings.copy(
            providerType = ProviderPreset.MODELSCOPE.protocol,
            endpoint = "https://example.com/existing/v1",
            model = "fixture/existing-model",
        ))
        renderEditor(profile = profile, onSave = { saved = it }, onOpenUri = opened::add)
        compose.onNodeWithTag("modelscope-model-picker").performScrollTo().assertTextContains("Custom model")
        compose.onNodeWithText("Model name").performScrollTo().assertTextContains(profile.settings.model)
        compose.onNodeWithText("Alibaba Cloud binding guide").performScrollTo().performClick()
        assertEquals(
            "https://www.modelscope.cn/docs/accounts/aliyun-binding-and-authorization",
            opened.single(),
        )
        compose.onNodeWithText("Save connection").performClick()
        assertEquals(ProviderPreset.MODELSCOPE, saved!!.preset)
        assertEquals(profile.settings.endpoint, saved!!.settings.endpoint)
        assertEquals(profile.settings.model, saved!!.settings.model)
        assertEquals(profile.settings.apiProtocol, saved!!.settings.apiProtocol)
        assertEquals("", saved!!.settings.apiKeyReplacement)
    }

    @Test fun `ModelScope suggestions save full IDs without changing other settings and retain the custom draft`() {
        Locale.setDefault(Locale.ENGLISH)
        var saved: ProviderProfileInput? = null
        val profile = first.copy(preset = ProviderPreset.MODELSCOPE, settings = first.settings.copy(
            providerType = ProviderPreset.MODELSCOPE.protocol,
            endpoint = "https://example.com/existing/v1",
            model = "fixture/existing-model",
            apiProtocol = ApiProtocol.RESPONSES,
            timeoutSeconds = 95,
            imageInputEnabled = true,
        ))
        renderEditor(profile = profile, onSave = { saved = it }, onOpenUri = {})
        compose.onNodeWithText("Model name").performScrollTo().performTextReplacement("fixture/custom-edited")
        for (id in listOf("Qwen/Qwen3.8-Flash-Next", "deepseek-ai/DeepSeek-V4.1-Flash", "ZhipuAI/GLM-5.2")) {
            compose.onNodeWithTag("modelscope-model-picker").performScrollTo().performClick()
            compose.onNodeWithTag("modelscope-model-$id").performScrollTo().performClick()
            compose.onNodeWithText("Model name").assertDoesNotExist()
            compose.onNodeWithText("Save connection").performClick()
            assertEquals(id, saved!!.settings.model)
            assertEquals(profile.settings.endpoint, saved!!.settings.endpoint)
            assertEquals(profile.settings.apiProtocol, saved!!.settings.apiProtocol)
            assertEquals(profile.settings.timeoutSeconds, saved!!.settings.timeoutSeconds)
            assertEquals(profile.settings.imageInputEnabled, saved!!.settings.imageInputEnabled)
            assertEquals("", saved!!.settings.apiKeyReplacement)
        }
        compose.onNodeWithTag("modelscope-model-picker").performScrollTo().performClick()
        compose.onNodeWithTag("modelscope-model-custom").performScrollTo().performClick()
        compose.onNodeWithText("Model name").performScrollTo().assertTextContains("fixture/custom-edited")
        compose.onNodeWithText("Save connection").performClick()
        assertEquals("fixture/custom-edited", saved!!.settings.model)
        compose.onNodeWithText("Advanced connection settings").performScrollTo().performClick()
        compose.onNodeWithText("API endpoint").performScrollTo().assertTextContains(profile.settings.endpoint)
        compose.onNodeWithText("Restore official endpoint").performScrollTo().performClick()
        compose.onNodeWithText("API endpoint").performScrollTo().assertTextContains(ProviderPreset.MODELSCOPE.endpoint)
    }

    @Test fun `saved ModelScope suggestion stays selected and a new custom model requires input`() {
        Locale.setDefault(Locale.ENGLISH)
        var saved: ProviderProfileInput? = null
        val profile = first.copy(preset = ProviderPreset.MODELSCOPE, settings = first.settings.copy(
            providerType = ProviderPreset.MODELSCOPE.protocol,
            model = "ZhipuAI/GLM-5.2",
        ))
        renderEditor(profile = profile, onSave = { saved = it }, onOpenUri = {})
        compose.onNodeWithTag("modelscope-model-picker").performScrollTo().assertTextContains("GLM-5.2")
        compose.onNodeWithText("Model name").assertDoesNotExist()
        compose.onNodeWithText("Save connection").performClick()
        assertEquals(profile.settings.model, saved!!.settings.model)
        compose.onNodeWithTag("modelscope-model-picker").performScrollTo().performClick()
        compose.onNodeWithTag("modelscope-model-custom").performScrollTo().performClick()
        compose.onNodeWithText("Save connection").assertIsNotEnabled()
        compose.onNodeWithText("Model name").performScrollTo().performTextInput("fixture/new-model")
        compose.onNodeWithText("Save connection").performClick()
        assertEquals("fixture/new-model", saved!!.settings.model)
    }

    @Test fun `Agnes keeps saved configuration and opens current model documentation`() {
        Locale.setDefault(Locale.ENGLISH)
        var saved: ProviderProfileInput? = null
        val opened = mutableListOf<String>()
        val agnes = first.copy(preset = ProviderPreset.AGNES, settings = first.settings.copy(
            providerType = ProviderPreset.AGNES.protocol, endpoint = ProviderPreset.AGNES.endpoint,
            model = "saved-agnes-model",
        ))
        renderEditor(profile = agnes, onSave = { saved = it }, onOpenUri = opened::add)
        compose.onNodeWithText("Current Agnes model guide").performScrollTo().performClick()
        assertEquals("https://wiki.agnes-ai.com/en/docs/agnes-30-flash", opened.last())
        compose.onNodeWithText("Open official API guide").performScrollTo().performClick()
        assertEquals("https://wiki.agnes-ai.com/en/docs/overview", opened.last())
        compose.onNodeWithText("Save connection").performClick()
        assertEquals("saved-agnes-model", saved!!.settings.model)
        assertEquals("", saved!!.settings.apiKeyReplacement)
        assertEquals(agnes.id, saved!!.id)
    }

    @Test fun `unavailable browser shows a safe error without losing entered connection data`() {
        Locale.setDefault(Locale.ENGLISH)
        var saved: ProviderProfileInput? = null
        renderEditor(onSave = { saved = it }, onOpenUri = { throw IllegalArgumentException("fixture") })
        compose.onNode(hasText("OpenAI") and !hasSetTextAction()).performScrollTo().performClick()
        compose.onNodeWithText("Groq").performScrollTo().performClick()
        compose.onNodeWithText("Model name").performScrollTo().performTextInput("fixture-model")
        compose.onNodeWithText("API key").performScrollTo().performTextInput("synthetic-key")
        compose.onNodeWithText("Create Groq API key").performScrollTo().performClick()
        compose.onNodeWithText("Could not open the official page. Install or enable a browser and try again.")
            .performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("Save connection").performClick()
        assertEquals("fixture-model", saved!!.settings.model)
        assertEquals("synthetic-key", saved!!.settings.apiKeyReplacement)
    }

    private fun renderEditor(
        profile: ProviderProfileSummary? = null,
        onSave: (ProviderProfileInput) -> Unit,
        onOpenUri: (String) -> Unit,
    ) {
        val uriHandler = object : UriHandler {
            override fun openUri(uri: String) { onOpenUri(uri) }
        }
        compose.setContent {
            MaterialTheme {
                CompositionLocalProvider(LocalUriHandler provides uriHandler) {
                    ProviderConnectionDialog(profile, ProviderSettingsUiState(isLoading = false), {}, onSave)
                }
            }
        }
    }

    @Test fun `share import is first and all Settings parts remain reachable at large font`() {
        Locale.setDefault(Locale.ENGLISH)
        render(fontScale = 1.5f)
        compose.onNodeWithTag("settings-parts").performScrollToIndex(0)
        compose.onNodeWithTag("settings-part-Share and import").assertIsDisplayed()
        for (title in listOf("AI connections", "Speech and wake", "Conversation and persona", "Display and language")) {
            compose.onNodeWithTag("settings-parts").performScrollToNode(hasTestTag("settings-part-$title"))
            compose.onNodeWithTag("settings-part-$title").assertIsDisplayed()
        }
    }

    @Test fun `share selection starts with active profile and permits multiple saved accounts`() {
        Locale.setDefault(Locale.ENGLISH)
        var selection: ProviderShareSelection? = null
        render(share = { selection = it })
        openPart("Share and import")
        compose.onNodeWithTag("settings-parts").performScrollToNode(hasText("Share Providers"))
        compose.onNodeWithText("Share Providers").performClick()
        compose.onNode(hasText("Second") and hasClickAction()).performScrollTo().performClick()
        compose.onNodeWithText("Share selected").performClick()
        assertEquals(setOf("first", "second"), selection!!.llmProfileIds)
    }

    @Test fun `Chinese Settings shows localized section heading first`() {
        Locale.setDefault(Locale.SIMPLIFIED_CHINESE)
        render()
        compose.onNodeWithText("分享与导入").assertIsDisplayed()
        compose.onNodeWithTag("settings-parts").performScrollToNode(hasTestTag("settings-part-AI connections"))
        compose.onNodeWithText("AI 连接（OpenAI）").assertIsDisplayed()
    }

    @Test
    @Config(sdk = [37])
    fun `Android 17 offers explicit local network permission and recovery at large font`() {
        Locale.setDefault(Locale.ENGLISH)
        shadowOf(RuntimeEnvironment.getApplication()).denyPermissions(Manifest.permission.ACCESS_LOCAL_NETWORK)
        render(fontScale = 1.5f)
        openPart("AI connections")
        compose.onNodeWithTag("settings-parts").performScrollToNode(hasText("Allow local network access"))
        compose.onNodeWithText("Allow local network access").performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("Local network access is off. Allow it before connecting to a local server.")
            .performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("Open app permissions").performScrollTo().assertIsDisplayed()
    }

    @Test
    @Config(sdk = [37])
    fun `Android 17 settings reflect an existing local network grant`() {
        Locale.setDefault(Locale.ENGLISH)
        shadowOf(RuntimeEnvironment.getApplication()).grantPermissions(Manifest.permission.ACCESS_LOCAL_NETWORK)
        render()
        openPart("AI connections")
        compose.onNodeWithTag("settings-parts").performScrollToNode(hasText("Local network access is allowed."))
        compose.onNodeWithText("Local network access is allowed.").performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("Allow local network access").assertDoesNotExist()
    }

    @Test fun `speech shares select the active account by default and permit a second account`() {
        Locale.setDefault(Locale.ENGLISH)
        var selection: ProviderShareSelection? = null
        val summary = SpeechSettingsSummary(provider = SpeechProvider.AZURE,
            azureEndpoint = "https://fixture.cognitiveservices.azure.com", hasAzureApiKey = true)
        val profiles = SpeechProfilesSummary(listOf(
            SpeechProfileSummary("voice-one", "Voice One", summary),
            SpeechProfileSummary("voice-two", "Voice Two", summary),
        ), "voice-one")
        render(speechProfiles = profiles, share = { selection = it })
        openPart("Share and import")
        compose.onNodeWithTag("settings-parts").performScrollToNode(hasText("Share Providers"))
        compose.onNodeWithText("Share Providers").performClick()
        compose.onNode(hasText("Voice Two") and hasClickAction()).performScrollTo().performClick()
        compose.onNodeWithText("Share selected").performClick()
        assertEquals(setOf("voice-one", "voice-two"), selection!!.speechProfileIds)
    }

    @Test fun `wake phrase selection is visible in speech settings without enabling disabled capture`() {
        Locale.setDefault(Locale.ENGLISH)
        val wake = mutableStateOf(WakeRuntimeState())
        render(fontScale = 1.5f, wake = wake, selectKeyword = {
            wake.value = wake.value.copy(keyword = it ?: WakeKeyword.ENGLISH, keywordOverride = it)
        })
        openPart("Speech and wake")
        compose.onNodeWithTag("settings-parts").performScrollToNode(hasText("Follow system"))
        compose.onNodeWithText("Follow system").performScrollTo().assertIsSelected()
        compose.onNodeWithTag("settings-parts").performScrollToNode(hasText("Chinese · 老莫老莫"))
        compose.onNodeWithText("Chinese · 老莫老莫").performScrollTo().performClick().assertIsSelected()
        compose.onNodeWithText("Say 老莫老莫 hands-free").performScrollTo().assertIsDisplayed()
        assertEquals(WakeCaptureStatus.DISABLED, wake.value.status)
        compose.onNodeWithText("English · Hi Mochi").performScrollTo().performClick().assertIsSelected()
        assertEquals(WakeKeyword.ENGLISH, wake.value.keyword)
        compose.onNodeWithText("Follow system").performScrollTo().performClick().assertIsSelected()
        assertEquals(null, wake.value.keywordOverride)
        assertEquals(WakeCaptureStatus.DISABLED, wake.value.status)
    }

    @Test
    @Config(sdk = [35, 37])
    fun `managed recall opens settings directly at journal card`() {
        Locale.setDefault(Locale.ENGLISH)
        render(focusJournal = true)
        compose.onNodeWithText("Daily journal").assertIsDisplayed()
        compose.onNodeWithText("Also manages Memory Recall for journals and saved conversations.").assertIsDisplayed()
    }

    @Test fun `settings groups start collapsed and opening a second group closes the first`() {
        Locale.setDefault(Locale.ENGLISH)
        render()
        compose.onNodeWithText("Share Providers").assertDoesNotExist()
        compose.onNodeWithText("Add AI connection").assertDoesNotExist()
        openPart("Share and import")
        compose.onNodeWithTag("settings-parts").performScrollToNode(hasText("Share Providers"))
        compose.onNodeWithText("Share Providers").assertIsDisplayed()
        openPart("AI connections")
        compose.onNodeWithText("Share Providers").assertDoesNotExist()
        compose.onNodeWithTag("settings-parts").performScrollToNode(hasText("Add AI connection"))
        compose.onNodeWithText("Add AI connection").assertIsDisplayed()
    }

    @Test fun `English onboarding recommends Groq without hiding other providers or import`() {
        Locale.setDefault(Locale.ENGLISH)
        var target: SettingsPart? = null
        compose.setContent { MaterialTheme {
            ProviderOnboarding(ProviderSettingsUiState(isLoading = false), {}, { target = it })
        } }
        compose.onNodeWithText("Connect Groq").performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("Connect ModelScope").assertDoesNotExist()
        compose.onNodeWithText("Import existing connections").performScrollTo().performClick()
        assertEquals(SettingsPart.SHARE, target)
        compose.onNodeWithText("Use another AI service").performScrollTo().performClick()
        compose.onNodeWithText("Azure OpenAI").performScrollTo().performClick()
        compose.onNodeWithText("Azure resource endpoint").performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("Verify and start").assertIsNotEnabled()
    }

    @Test fun `Simplified Chinese onboarding opens ModelScope setup`() {
        assertRecommendedSetup(Locale.SIMPLIFIED_CHINESE, ProviderPreset.MODELSCOPE)
    }

    @Test fun `Traditional Chinese onboarding opens ModelScope setup`() {
        assertRecommendedSetup(Locale.TRADITIONAL_CHINESE, ProviderPreset.MODELSCOPE)
    }

    @Test fun `English onboarding opens Groq setup`() {
        assertRecommendedSetup(Locale.ENGLISH, ProviderPreset.GROQ)
    }

    @Test fun `other non-Chinese languages open Groq setup`() {
        assertRecommendedSetup(Locale.JAPANESE, ProviderPreset.GROQ)
    }

    private fun assertRecommendedSetup(locale: Locale, expected: ProviderPreset) {
        Locale.setDefault(locale)
        val actions = mutableListOf<ProviderProfileAction>()
        compose.setContent {
            MochiTheme {
                ProviderOnboarding(ProviderSettingsUiState(isLoading = false), actions::add, {})
            }
        }
        val label = if (expected == ProviderPreset.MODELSCOPE) "Connect ModelScope" else "Connect Groq"
        val other = if (expected == ProviderPreset.MODELSCOPE) "Connect Groq" else "Connect ModelScope"
        compose.onNodeWithTag("onboarding-recommended-provider")
            .performScrollTo().assertIsDisplayed().assertTextContains(localizeUiText(label))
        compose.onNodeWithText(localizeUiText(other)).assertDoesNotExist()
        compose.onNodeWithTag("onboarding-recommended-provider").performClick()
        compose.onNodeWithText(localizeUiText("${expected.title} setup")).performScrollTo().assertIsDisplayed()
        if (expected == ProviderPreset.MODELSCOPE) {
            compose.onNodeWithText(localizeUiText("Advanced connection settings")).performScrollTo().performClick()
        }
        compose.onNodeWithText(localizeUiText("API endpoint")).performScrollTo().assertTextContains(expected.endpoint)
        compose.onNodeWithText(localizeUiText("Verify and start")).assertIsNotEnabled()
        compose.onNodeWithText(localizeUiText("Cancel")).performClick()
        assertTrue(actions.all { it == ProviderProfileAction.CancelCheck })
    }

    @Test
    @Config(qualifiers = "w390dp-h844dp")
    fun `onboarding keeps mascot proportions and primary action visible in the actual app shell`() {
        Locale.setDefault(Locale.SIMPLIFIED_CHINESE)
        val scale = mutableStateOf(1f)
        compose.setContent {
            MochiTheme {
                CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, scale.value)) {
                    Column(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
                        MochiTopBar(MochiSurface.Face, {}, {}, {})
                        Box(Modifier.weight(1f)) {
                            ProviderOnboarding(ProviderSettingsUiState(isLoading = false), {}, {})
                        }
                        NavigationBar(MochiSurface.Face, {}, {}, Modifier.testTag("onboarding-navigation"))
                    }
                }
            }
        }
        val mascot = compose.onNodeWithTag("onboarding-character").getUnclippedBoundsInRoot()
        assertEquals(280f / 240f, (mascot.right - mascot.left).value / (mascot.bottom - mascot.top).value, .01f)
        val action = compose.onNodeWithTag("onboarding-recommended-provider").assertIsDisplayed().getUnclippedBoundsInRoot()
        val page = compose.onNodeWithTag("provider-onboarding").getUnclippedBoundsInRoot()
        assertTrue(action.bottom <= page.bottom)
        val help = compose.onNodeWithTag("onboarding-help").assertIsDisplayed().getUnclippedBoundsInRoot()
        assertTrue(help.left < mascot.left && help.top < mascot.top)
        assertTrue((help.bottom - help.top).value >= 48f)
        val introLayouts = mutableListOf<TextLayoutResult>()
        compose.onNodeWithTag("onboarding-intro")
            .assertTextContains("聊聊天，查资料，办事情\n从你选择的AI服务开始")
            .performSemanticsAction(SemanticsActions.GetTextLayoutResult) { it(introLayouts) }
        assertEquals(2, introLayouts.single().lineCount)
        capture("provider-onboarding", "provider-onboarding-refined.png")
        compose.onNodeWithTag("onboarding-help").performClick()
        compose.onNodeWithText("你的个人 AI 助手").assertIsDisplayed()
        capture("personal-agent-help", "provider-onboarding-help.png")
        compose.onNodeWithText(localizeUiText("Got it")).assertIsDisplayed().performClick()
        compose.onNodeWithTag("personal-agent-help").assertDoesNotExist()
        compose.runOnIdle { scale.value = 2f }
        compose.onNodeWithTag("onboarding-recommended-provider").performScrollTo().assertIsDisplayed()
        compose.onNodeWithText(localizeUiText("Use another AI service")).performScrollTo().assertIsDisplayed()
        compose.onNodeWithText(localizeUiText("Import existing connections")).performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("密钥加密保存在本地").performScrollTo().assertIsDisplayed()
    }

    @Test fun `onboarding help stays local and dismissible with saved connections and large text`() {
        Locale.setDefault(Locale.ENGLISH)
        val actions = mutableListOf<ProviderProfileAction>()
        val settings = mutableListOf<SettingsPart>()
        val restorer = StateRestorationTester(compose)
        restorer.setContent {
            MochiTheme {
                CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, 2f)) {
                    ProviderOnboarding(ProviderSettingsUiState(isLoading = false,
                        profiles = ProviderProfilesSummary(listOf(first), null)), actions::add, settings::add)
                }
            }
        }
        compose.onNodeWithTag("onboarding-recommended-provider").assertDoesNotExist()
        compose.onNodeWithTag("onboarding-help").performClick()
        restorer.emulateSavedInstanceStateRestore()
        compose.onNodeWithTag("personal-agent-help").assertIsDisplayed()
        compose.onNodeWithText("Connecting AI means choosing Mochi's model").performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("Got it").assertIsDisplayed().performClick()
        compose.onNodeWithTag("personal-agent-help").assertDoesNotExist()
        compose.onNodeWithTag("onboarding-help").performClick()
        compose.onNodeWithContentDescription("Close").assertIsDisplayed().performClick()
        compose.onNodeWithTag("personal-agent-help").assertDoesNotExist()
        assertTrue(actions.all { it == ProviderProfileAction.CancelCheck })
        assertTrue(settings.isEmpty())
    }

    @Test fun `collapsed headings show only the selected provider and never mark failed or incomplete settings ready`() {
        Locale.setDefault(Locale.SIMPLIFIED_CHINESE)
        val provider = mutableStateOf(ProviderSettingsUiState(summary = first.settings, isLoading = false,
            profiles = ProviderProfilesSummary(listOf(first, second), first.id)))
        val speech = mutableStateOf(SpeechSettingsUiState(isLoading = false))
        render(provider = provider, speechUi = speech)
        fun status(part: SettingsPart, value: String) {
            compose.onNodeWithTag("settings-part-${part.title}")
                .assert(SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, value))
        }
        compose.onNodeWithText("AI 连接（OpenAI）").assertIsDisplayed()
        status(SettingsPart.AI, "已收起 · 已配置")
        compose.onNodeWithText("语音与唤醒（Android 默认）").assertIsDisplayed()
        compose.onNodeWithText("推荐").assertIsDisplayed()
        status(SettingsPart.SPEECH, "已收起")
        capture("settings-parts", "provider-settings-refined.png")
        val cloud = SpeechProfileSummary("cloud", "Fixture", SpeechSettingsSummary(
            provider = SpeechProvider.IFLYTEK, iFlytekAppId = "fixture",
            hasIFlytekApiKey = true, hasIFlytekApiSecret = true))
        speech.value = SpeechSettingsUiState(summary = cloud.settings, isLoading = false,
            profiles = SpeechProfilesSummary(listOf(cloud), cloud.id))
        compose.onNodeWithText("语音与唤醒（讯飞语音）").assertIsDisplayed()
        status(SettingsPart.SPEECH, "已收起 · 已配置")
        val incomplete = first.copy(settings = first.settings.copy(hasApiKey = false))
        provider.value = provider.value.copy(summary = incomplete.settings,
            profiles = ProviderProfilesSummary(listOf(incomplete, second), first.id))
        status(SettingsPart.AI, "已收起")
        provider.value = provider.value.copy(profiles = ProviderProfilesSummary(listOf(first, second), null))
        compose.onNodeWithText("AI 连接（OpenAI）").assertDoesNotExist()
        status(SettingsPart.AI, "已收起")
        provider.value = provider.value.copy(loadFailed = true)
        speech.value = speech.value.copy(loadFailed = true)
        status(SettingsPart.AI, "已收起 · 连接配置读取失败")
        status(SettingsPart.SPEECH, "已收起 · 连接配置读取失败")
        compose.onNodeWithText("语音与唤醒（讯飞语音）").assertDoesNotExist()
    }

    @Test fun `failed profile loading offers retry rather than a fresh registration`() {
        Locale.setDefault(Locale.ENGLISH)
        var action: ProviderProfileAction? = null
        compose.setContent { MaterialTheme {
            ProviderOnboarding(ProviderSettingsUiState(isLoading = false, loadFailed = true), { action = it }, {})
        } }
        compose.onNodeWithTag("onboarding-recommended-provider").assertDoesNotExist()
        compose.onNodeWithText("Retry").performClick()
        assertEquals(ProviderProfileAction.Reload, action)
    }

    private fun openPart(title: String) {
        compose.onNodeWithTag("settings-parts").performScrollToNode(hasTestTag("settings-part-$title"))
        compose.onNodeWithTag("settings-part-$title").performClick()
    }

    private fun capture(tag: String, name: String) {
        val root = compose.onNodeWithTag(tag).fetchSemanticsNode().root as ViewRootForTest
        val bitmap = Bitmap.createBitmap(root.view.width, root.view.height, Bitmap.Config.ARGB_8888)
        compose.runOnUiThread { root.view.draw(android.graphics.Canvas(bitmap)) }
        val file = File("build/reports/$name")
        file.parentFile.mkdirs()
        file.outputStream().use { assertTrue(bitmap.compress(Bitmap.CompressFormat.PNG, 100, it)) }
        bitmap.recycle()
    }

    private fun render(
        fontScale: Float = 1f,
        share: (ProviderShareSelection) -> Unit = {},
        speechProfiles: SpeechProfilesSummary = SpeechProfilesSummary(),
        wake: State<WakeRuntimeState> = mutableStateOf(WakeRuntimeState()),
        selectKeyword: (WakeKeyword?) -> Unit = {},
        focusJournal: Boolean = false,
        provider: State<ProviderSettingsUiState> = mutableStateOf(ProviderSettingsUiState(
            summary = first.settings, isLoading = false, profiles = ProviderProfilesSummary(listOf(first, second), first.id))),
        speechUi: State<SpeechSettingsUiState>? = null,
        agent: State<AgentSettingsUiState> = mutableStateOf(AgentSettingsUiState()),
        appearance: (com.example.mochi_pet.core.settings.AppAppearance) -> Unit = {},
    ) {
        compose.setContent {
            MochiTheme(darkTheme = agent.value.settings.appearance.isDark(false)) {
                CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, fontScale)) {
                    ProviderSettingsSurface(
                        focusJournalSettings = focusJournal,
                        journalSettings = {
                            com.example.mochi_pet.feature.journal.JournalSettingsCard(
                                com.example.mochi_pet.core.journal.JournalSettings(), false, null, onEnabled = {},
                            )
                        },
                        state = provider.value,
                        speechState = speechUi?.value ?: SpeechSettingsUiState(summary = speechProfiles.active.settings,
                            profiles = speechProfiles, isLoading = false),
                        providerShareState = ProviderShareUiState(), toolsState = ToolsUiState(),
                        agentSettingsState = agent.value, personaState = PersonaUiState(),
                        onSetAppearance = appearance,
                        aboutSettings = {
                            AppUpdateSettings({ com.example.mochi_pet.core.update.AppUpdateCheck.Current }, {})
                        },
                        wakeState = wake.value, wakeFeedback = null, onSelectWakeKeyword = selectKeyword,
                        onEnableWake = {}, onDisableWake = {}, onProviderAction = {}, onSpeechAction = {},
                        onCreateProviderShareLink = share, onReceiveProviderShareLink = {},
                        onSetRecentConversationTurns = {}, onSetFocusStandby = { _, _ -> },
                        onSavePersona = { _, _, _ -> },
                    )
                }
            }
        }
    }

    private fun profile(id: String, name: String) = ProviderProfileSummary(
        id, name, ProviderPreset.OPENAI,
        ProviderSettingsSummary(providerType = ProviderPreset.OPENAI.protocol,
            endpoint = ProviderPreset.OPENAI.endpoint, model = "fixture-model", hasApiKey = true),
    )
}
