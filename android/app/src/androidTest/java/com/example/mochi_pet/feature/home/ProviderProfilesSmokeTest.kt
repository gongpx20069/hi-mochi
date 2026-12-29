package com.example.mochi_pet.feature.home

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.assertTopPositionInRootIsEqualTo
import androidx.compose.ui.test.assertHeightIsEqualTo
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.isDisplayed
import androidx.compose.ui.test.isEnabled
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.performTextClearance
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.swipeLeft
import androidx.compose.ui.test.swipeRight
import androidx.compose.ui.test.swipeDown
import androidx.compose.ui.geometry.Offset
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.OutlinedTextField
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.ViewRootForTest
import androidx.compose.ui.platform.testTag
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import com.example.mochi_pet.core.settings.AppLanguage
import androidx.activity.compose.setContent
import com.example.mochi_pet.core.voice.VoiceRuntimeState
import com.example.mochi_ui.MochiTheme
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.height
import androidx.compose.ui.unit.width
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.example.mochi_pet.MainActivity
import com.example.mochi_pet.MochiApplication
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.assertSame
import org.junit.Rule
import org.junit.After
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class ProviderProfilesSmokeTest {
    @get:Rule val compose = createAndroidComposeRule<MainActivity>()
    @org.junit.Before fun skipOptionalSetup() = compose.skipPermissionSetupIfShown()
    private var originalOrientation: Int? = null
    private var syntheticConnectionId: String? = null

    @Test fun languageChangesKeepActivityAndDraft() {
        val originalActivity = compose.activity
        val originalLanguage = compose.runOnUiThread { AppLanguage.current() }
        var remembered: Any? = null
        var effectStarts = 0
        var pauses = 0
        val observer = LifecycleEventObserver { _, event -> if (event == Lifecycle.Event.ON_PAUSE) pauses++ }
        compose.runOnUiThread {
            originalActivity.lifecycle.addObserver(observer)
            originalActivity.setContent {
                MochiLocalization {
                    MochiTheme {
                        val marker = remember { Any() }
                        var draft by remember { mutableStateOf("") }
                        val configuration = LocalConfiguration.current
                        var language by remember(configuration) { mutableStateOf(AppLanguage.current()) }
                        SideEffect { remembered = marker }
                        LaunchedEffect(Unit) { effectStarts++ }
                        Column(Modifier.verticalScroll(rememberScrollState()).padding(16.dp)) {
                            Text("Mochi settings")
                            OutlinedTextField(draft, { draft = it }, Modifier.testTag("locale-draft"))
                            AppLanguageSettings(language) {
                                it.apply(originalActivity)
                                language = it
                            }
                        }
                    }
                }
            }
        }
        try {
            compose.onNodeWithTag("locale-draft").performTextInput("Retained draft")
            hideKeyboard()
            val before = remembered
            for (choice in listOf(AppLanguage.CHINESE, AppLanguage.ENGLISH, AppLanguage.SYSTEM)) {
                val expected = when (choice) {
                    AppLanguage.CHINESE -> "zh"
                    AppLanguage.ENGLISH -> "en"
                    AppLanguage.SYSTEM -> AppLanguage.resolveContentLocale(
                        if (android.os.Build.VERSION.SDK_INT >= 33) {
                            originalActivity.getSystemService(android.app.LocaleManager::class.java).systemLocales[0]
                        } else android.content.res.Resources.getSystem().configuration.locales[0],
                    ).language
                }
                compose.onNodeWithTag("language-${choice.name}").performScrollTo().performClick()
                try {
                    compose.waitUntil(10_000) {
                        compose.runOnUiThread {
                            AppLanguage.current() == choice && AppLanguage.resolveContentLocale(
                                compose.activity.resources.configuration.locales[0],
                            ).language == expected
                        }
                    }
                } catch (error: androidx.compose.ui.test.ComposeTimeoutException) {
                    throw AssertionError("Locale $choice expected $expected; selected=${AppLanguage.current()}, " +
                        "resources=${compose.activity.resources.configuration.locales.toLanguageTags()}", error)
                }
                compose.waitForIdle()
                assertSame("Language change must not recreate MainActivity; changingConfigurations=0x" +
                    originalActivity.changingConfigurations.toString(16), originalActivity, compose.activity)
                assertSame("Language change must not replace remembered state", before, remembered)
                assertEquals("Language change must not restart screen effects", 1, effectStarts)
                assertEquals("Language change must not trigger voice pause gates", 0, pauses)
                compose.onNodeWithTag("language-${choice.name}").assertIsSelected()
                compose.onNodeWithText(localizeUiText("Mochi settings", expected)).performScrollTo().assertIsDisplayed()
                compose.onNodeWithTag("locale-draft").assertTextContains("Retained draft")
            }
        } finally {
            compose.runOnUiThread {
                originalActivity.lifecycle.removeObserver(observer)
                originalLanguage.apply(compose.activity)
            }
            compose.waitForIdle()
        }
    }

    private fun useConnectedLayout() {
        val app = compose.activity.application as MochiApplication
        val repository = app.providerSettingsRepository
        runBlocking(Dispatchers.IO) {
            val before = repository.loadProfiles()
            if (before.active?.settings?.isReady != true) {
                check(before.profiles.isEmpty()) { "Layout fixtures must not replace existing unselected connections" }
                val saved = repository.saveProfile(com.example.mochi_pet.core.settings.ProviderProfileInput(
                    name = "Synthetic layout fixture", preset = com.example.mochi_pet.core.settings.ProviderPreset.CUSTOM,
                    settings = com.example.mochi_pet.core.settings.ProviderSettingsInput(
                        endpoint = "http://127.0.0.1:9/v1", model = "layout-only", apiKeyReplacement = "synthetic-layout-key",
                    ),
                ))
                syntheticConnectionId = checkNotNull(saved.activeId)
            }
        }
        val model = compose.runOnUiThread {
            androidx.lifecycle.ViewModelProvider(compose.activity)[MochiHomeViewModel::class.java].also {
                it.handleProviderProfileAction(ProviderProfileAction.Reload)
            }
        }
        compose.waitUntil(10_000) {
            !model.providerSettingsState.value.isLoading && model.providerSettingsState.value.summary.isReady
        }
    }

    private fun usePortraitLayout() {
        compose.runOnUiThread {
            val activity = compose.activity
            originalOrientation = activity.requestedOrientation
            activity.requestedOrientation = android.content.pm.ActivityInfo.SCREEN_ORIENTATION_PORTRAIT
        }
        compose.waitUntil(10_000) {
            val activity = compose.activity
            activity.resources.configuration.orientation == android.content.res.Configuration.ORIENTATION_PORTRAIT &&
                activity.window.decorView.height > activity.window.decorView.width
        }
        compose.waitForIdle()
    }

    private fun hideKeyboard() {
        compose.waitForIdle()
        compose.runOnUiThread {
            androidx.core.view.WindowCompat.getInsetsController(compose.activity.window, compose.activity.window.decorView)
                .hide(androidx.core.view.WindowInsetsCompat.Type.ime())
        }
        compose.waitUntil(10_000) {
            compose.runOnUiThread {
                androidx.core.view.ViewCompat.getRootWindowInsets(compose.activity.window.decorView)
                    ?.isVisible(androidx.core.view.WindowInsetsCompat.Type.ime()) == false
            }
        }
        compose.waitForIdle()
    }

    @After fun restoreTestWindowState() {
        syntheticConnectionId?.let { id ->
            runBlocking(Dispatchers.IO) {
                (compose.activity.application as MochiApplication).providerSettingsRepository.deleteProfile(id)
            }
        }
        compose.runOnUiThread {
            compose.activity.window.clearFlags(android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
            originalOrientation?.let { compose.activity.requestedOrientation = it }
        }
        hideKeyboard()
    }

    private fun useOnboardingLayout() {
        compose.runOnUiThread {
            compose.activity.setContent {
                MochiTheme {
                    ProviderOnboarding(ProviderSettingsUiState(isLoading = false),
                        { check(it == ProviderProfileAction.CancelCheck) { "Preview must not change connections" } },
                        { error("Preview must not navigate to settings") })
                }
            }
        }
    }

    @Test fun onboardingRecommendationOpensLocalizedSetupWithoutSaving() {
        useOnboardingLayout()
        val chinese = java.util.Locale.getDefault().language == java.util.Locale.CHINESE.language
        val expected = if (chinese) com.example.mochi_pet.core.settings.ProviderPreset.MODELSCOPE
            else com.example.mochi_pet.core.settings.ProviderPreset.GROQ
        compose.onNodeWithTag("onboarding-recommended-provider").performScrollTo().performClick()
        compose.onNodeWithText(localizeUiText("${expected.title} setup")).performScrollTo().assertIsDisplayed()
        if (chinese) {
            compose.onNodeWithText(localizeUiText("Advanced connection settings")).performScrollTo().performClick()
        }
        compose.onNodeWithText(localizeUiText("API endpoint")).performScrollTo().assertTextContains(expected.endpoint)
        compose.onNodeWithText(localizeUiText("Verify and start")).assertIsNotEnabled()
        compose.onNodeWithText(localizeUiText("Cancel")).performClick()
        compose.onNodeWithTag("onboarding-recommended-provider").assertIsDisplayed()
    }

    @Test fun onboardingHelpClosesWithSystemBackWithoutChangingConnections() {
        useOnboardingLayout()
        repeat(3) {
            compose.onNodeWithTag("onboarding-help").performClick()
            val dialog = compose.onNodeWithTag("personal-agent-help").assertIsDisplayed()
            val view = (dialog.fetchSemanticsNode().root as ViewRootForTest).view
            compose.waitUntil(5_000) {
                compose.runOnUiThread { view.hasWindowFocus() && !view.isLayoutRequested }
            }
            // Espresso may pin the unfocused Activity root while the dialog owns focus.
            assertTrue(androidx.test.platform.app.InstrumentationRegistry.getInstrumentation()
                .uiAutomation.performGlobalAction(android.accessibilityservice.AccessibilityService.GLOBAL_ACTION_BACK))
            compose.waitUntil(5_000) {
                compose.onAllNodesWithTag("personal-agent-help").fetchSemanticsNodes().isEmpty()
            }
            dialog.assertDoesNotExist()
            compose.onNodeWithTag("onboarding-help").assertIsDisplayed()
        }
    }

    @Test fun holdGestureFinalizesAndCancelsWithoutRecordingOrSending() {
        val state = mutableStateOf(ConversationUiState(draft = "Existing draft", quickEntry = true))
        var started = 0
        var finished = 0
        var cancelled = 0
        compose.runOnUiThread {
            compose.activity.setContent {
                MochiTheme {
                    ConversationSurface(
                        state = state.value, providerReady = true, voiceState = VoiceRuntimeState(),
                        onShowHistory = { state.value = state.value.copy(quickEntry = false) },
                        onSend = { error("Gesture must not send") }, onCancel = {},
                        onDraftChange = { state.value = state.value.copy(draft = it) },
                        onStartDictation = { started++; state.value = state.value.copy(dictation = DictationPhase.RECORDING) },
                        onFinishDictation = { finished++; state.value = state.value.copy(dictation = DictationPhase.IDLE) },
                        onCancelDictation = { cancelled++; state.value = state.value.copy(dictation = DictationPhase.IDLE) },
                        onOpenSpeechSettings = {}, onCardAction = { _, _ -> }, onRemoteTask = {},
                    )
                }
            }
        }
        compose.onNodeWithTag("dictation-input").performTouchInput { longClick() }
        assertEquals(1, started)
        assertEquals(1, finished)
        assertTrue(state.value.quickEntry)
        compose.onNodeWithTag("dictation-input").performTouchInput {
            down(center)
            advanceEventTime(700)
            moveTo(Offset(-30f, center.y))
            up()
        }
        assertEquals(2, started)
        assertEquals(1, cancelled)
        assertEquals("Existing draft", state.value.draft)
        compose.onNodeWithTag("conversation-input").assertIsEnabled().performTextInput(" typed")
        assertTrue(state.value.draft.contains("typed"))
        hideKeyboard()
        compose.onNodeWithTag("conversation-layout").performTouchInput { swipeDown() }
        assertEquals(false, state.value.quickEntry)
    }

    @Test fun homeShortcutsReturnToBothModesWithoutChangingTheDraft() {
        useConnectedLayout()
        compose.onNode(hasText("Mochi") and hasClickAction()).performClick()
        compose.onNode(hasText(localizeUiText("Chat")) and hasClickAction()).performClick()
        compose.onNodeWithTag("conversation-input").performTextInput("Browser shortcut draft")
        hideKeyboard()
        compose.onNodeWithTag("mochi-planner").performClick()
        compose.onNodeWithTag("planner-back").performClick()
        compose.onNodeWithTag("mochi-browse").performClick()
        compose.onNodeWithTag("browser-search").assertIsDisplayed()
        compose.onNodeWithTag("browser-management-close").performClick()
        compose.onNodeWithTag("conversation-input").assertIsDisplayed()
        assertTrue(compose.onNodeWithTag("conversation-input").fetchSemanticsNode()
            .config[androidx.compose.ui.semantics.SemanticsProperties.EditableText].text.contains("Browser shortcut draft"))
        compose.onNodeWithTag("conversation-input").performTextClearance()
        hideKeyboard()
        compose.onNode(hasText(localizeUiText("Companion")) and hasClickAction()).performClick()
        compose.onNodeWithTag("mochi-planner").performClick()
        compose.onNodeWithTag("planner-back").performClick()
        compose.onNodeWithTag("mochi-browse").performClick()
        compose.onNodeWithTag("browser-management").assertIsDisplayed()
        compose.onNodeWithTag("browser-management-close").performClick()
        compose.onNode(hasText(localizeUiText("Companion")) and hasClickAction()).assertIsSelected()
    }

    @Test fun compactComposerAndCapabilityPagesRemainReachableWithoutSending() {
        useConnectedLayout()
        compose.runOnUiThread { compose.activity.window.addFlags(android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON) }
        val app = compose.activity.application as MochiApplication
        val before = runBlocking(Dispatchers.IO) { app.providerSettingsRepository.loadProfiles() }
        val wakeEnabled = app.wakeRuntime.shouldBeEnabled
        if (compose.onAllNodesWithText(localizeUiText("Settings")).fetchSemanticsNodes().isNotEmpty()) {
            compose.onNodeWithText(localizeUiText("Settings")).performClick()
        }
        compose.onNode(hasText("Mochi") and hasClickAction()).performClick()
        compose.onNode(hasText(localizeUiText("Chat")) and hasClickAction()).performClick()
        compose.waitUntil(10_000) {
            app.wakeRuntime.state.value.status in setOf(
                com.example.mochi_pet.core.wake.WakeCaptureStatus.PAUSED,
                com.example.mochi_pet.core.wake.WakeCaptureStatus.DISABLED,
                com.example.mochi_pet.core.wake.WakeCaptureStatus.ERROR,
            )
        }
        assertEquals(wakeEnabled, app.wakeRuntime.shouldBeEnabled)
        val composer = compose.onNodeWithTag("conversation-composer")
        val height = composer.getUnclippedBoundsInRoot().height
        val muted = runBlocking(Dispatchers.IO) { app.agentSettingsRepository.load().chatMuted }
        val speaker = compose.onNodeWithContentDescription(localizeUiText(
            if (muted) "Unmute chat replies" else "Mute chat replies",
        )).assertIsDisplayed().getUnclippedBoundsInRoot()
        assertTrue(speaker.bottom <= compose.onNodeWithTag("mochi-modes").getUnclippedBoundsInRoot().bottom)
        assertTrue(speaker.bottom < composer.getUnclippedBoundsInRoot().top)
        val input = compose.onNodeWithTag("conversation-input")
        hideKeyboard()
        val headerTags = listOf("mochi-planner", "mochi-browse", "mochi-tasks", "mochi-settings")
        val headerTops = headerTags.map { compose.onNodeWithTag(it).getUnclippedBoundsInRoot().top }
        input.performTextInput("Synthetic local draft. ".repeat(20))
        compose.waitUntil(10_000) {
            compose.runOnUiThread {
                androidx.core.view.ViewCompat.getRootWindowInsets(compose.activity.window.decorView)
                    ?.isVisible(androidx.core.view.WindowInsetsCompat.Type.ime()) == true
            }
        }
        compose.waitForIdle()
        headerTags.forEachIndexed { index, tag ->
            compose.onNodeWithTag(tag).assertIsDisplayed()
                .assertTopPositionInRootIsEqualTo(headerTops[index])
        }
        composer.assertHeightIsEqualTo(height)
        val send = compose.onNodeWithContentDescription(localizeUiText("Send"))
        send.assertIsDisplayed()
        assertTrue(send.getUnclippedBoundsInRoot().width >= 48.dp)
        compose.onNodeWithContentDescription(localizeUiText("Speak")).assertDoesNotExist()
        input.performTextClearance()
        send.assertIsNotEnabled()
        hideKeyboard()
        compose.onNode(hasText(localizeUiText("Skills")) and hasClickAction()).performClick()
        compose.onNodeWithText(localizeUiText("Installed")).assertIsSelected()
        compose.onNodeWithText(localizeUiText("Explore")).assertIsDisplayed()
        compose.onNode(hasText(localizeUiText("Tools")) and hasClickAction()).performClick()
        compose.waitUntil(10_000) {
            compose.onNodeWithText(localizeUiText("Choose what Mochi may call")).isDisplayed()
        }
        compose.onNodeWithText(localizeUiText("Choose what Mochi may call")).assertIsDisplayed()
        compose.onNode(hasText("Mochi") and hasClickAction()).performClick()
        compose.onNodeWithText(localizeUiText("Chat")).assertIsSelected()
        compose.onNodeWithTag("conversation-input").assertIsDisplayed()
        assertEquals(before, runBlocking(Dispatchers.IO) { app.providerSettingsRepository.loadProfiles() })
    }

    @Test fun savedConnectionsRemainReadableAndSettingsStartsWithSharing() {
        compose.runOnUiThread { compose.activity.window.addFlags(android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON) }
        val app = compose.activity.application as MochiApplication
        val repo = app.providerSettingsRepository
        val speech = app.speechSettingsRepository
        val speechBefore = runBlocking(Dispatchers.IO) {
            speech.loadProfiles().also { catalog ->
                if (catalog.active.settings.isReady) {
                    val config = speech.loadRuntimeConfig()
                    assertTrue("Stored speech credentials must decrypt", when (config) {
                        is com.example.mochi_pet.core.settings.SpeechRuntimeConfig.System -> true
                        is com.example.mochi_pet.core.settings.SpeechRuntimeConfig.IFlytek ->
                            config.apiKey.isNotBlank() && config.apiSecret.isNotBlank()
                        is com.example.mochi_pet.core.settings.SpeechRuntimeConfig.Azure -> config.apiKey.isNotBlank()
                        is com.example.mochi_pet.core.settings.SpeechRuntimeConfig.Doubao -> config.apiKey.isNotBlank()
                    })
                }
            }
        }
        val before = runBlocking(Dispatchers.IO) {
            repo.loadProfiles().also { catalog ->
                if (catalog.active?.settings?.isReady == true) {
                    assertTrue("Stored active credential must decrypt", repo.loadRuntimeConfig().apiKey.isNotBlank())
                }
            }
        }
        if (compose.onAllNodesWithText(localizeUiText("Settings")).fetchSemanticsNodes().isNotEmpty()) {
            compose.onNodeWithText(localizeUiText("Settings")).performClick()
        }
        compose.onNodeWithTag("settings-part-Share and import").assertIsDisplayed()
        compose.onNodeWithTag("settings-parts")
            .performScrollToNode(hasTestTag("settings-part-AI connections"))
        compose.onNodeWithText(localizeUiText("AI connections")).assertIsDisplayed()
        compose.onNodeWithTag("settings-parts")
            .performScrollToNode(hasTestTag("settings-part-Speech and wake"))
        compose.onNodeWithTag("settings-part-Speech and wake").performClick()
        val editSpeech = hasText(localizeUiText("Edit")) and
            hasAnyAncestor(hasTestTag("speech-profile-${speechBefore.activeId}"))
        compose.waitUntil(timeoutMillis = 10_000) {
            compose.onAllNodes(editSpeech and isEnabled()).fetchSemanticsNodes().isNotEmpty()
        }
        compose.onNodeWithTag("settings-parts").performScrollToNode(editSpeech)
        compose.onNode(editSpeech).assertIsDisplayed().assertIsEnabled().performClick()
        compose.waitUntil(timeoutMillis = 10_000) {
            compose.onNodeWithText(localizeUiText("Edit speech connection")).isDisplayed()
        }
        compose.onNodeWithText(localizeUiText("Edit speech connection")).assertIsDisplayed()
        compose.onNodeWithText(localizeUiText("Cancel")).performClick()
        assertEquals(before, runBlocking(Dispatchers.IO) { repo.loadProfiles() })
        assertEquals(speechBefore, runBlocking(Dispatchers.IO) { speech.loadProfiles() })
    }

    @Test fun agendaSwipesReplaceDifferentContentsWithoutMovingTheCalendar() {
        usePortraitLayout()
        val today = java.time.LocalDate.of(2026, 11, 30)
        val selected = mutableStateOf(today)
        val base = java.time.Instant.parse("2026-11-30T08:00:00Z")
        val event = com.example.mochi_pet.core.model.CalendarEvent("fixture", "Synthetic agenda event", null, base,
            null, false, java.time.ZoneOffset.UTC, null, null, null, base, base)
        val actions = PlannerUiActions(
            saveUser = { _, _, _, _ -> null }, completeUser = {}, deleteUser = { _, _, _ -> },
            saveTask = { _, _ -> }, results = { _, _ -> emptyList() },
            result = { error("Unexpected result request") }, showResults = {}, changes = kotlinx.coroutines.flow.emptyFlow(),
        )
        compose.runOnUiThread { compose.activity.setContent { MochiTheme {
            PlannerAgenda(selected.value, today, false, PlannerSurfaceState(date = selected.value,
                events = if (selected.value == today) listOf(event) else emptyList()),
                { selected.value = it }, {}, {}, actions, {}, {}, {}, { _, _ -> })
        } } }
        val filters = compose.onNodeWithTag("agenda-filters")
        val before = filters.getUnclippedBoundsInRoot()
        compose.onNodeWithText("Synthetic agenda event").assertIsDisplayed()
        compose.onNodeWithTag("planner-agenda").performTouchInput { swipeLeft() }
        assertEquals(today.plusDays(1), selected.value)
        compose.onNodeWithText(localizeUiText("No arrangements for this day")).assertIsDisplayed()
        assertEquals(before, filters.getUnclippedBoundsInRoot())
        compose.onNodeWithTag("planner-agenda").performTouchInput { swipeRight() }
        assertEquals(today, selected.value)
        compose.onNodeWithText("Synthetic agenda event").assertIsDisplayed()
        assertEquals(before, filters.getUnclippedBoundsInRoot())
    }

    @Test fun externalReturnCentersIdleChatButPauseAndInternalNavigationDoNot() {
        useConnectedLayout()
        usePortraitLayout()
        compose.runOnUiThread { compose.activity.window.addFlags(android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON) }
        if (compose.onAllNodesWithText(localizeUiText("Settings")).fetchSemanticsNodes().isNotEmpty()) {
            compose.onNodeWithText(localizeUiText("Settings")).performClick()
        }
        compose.onNode(hasText("Mochi") and hasClickAction()).performClick()
        compose.onNode(hasText(localizeUiText("Chat")) and hasClickAction()).performClick()
        fun historyAvailable() = compose.onAllNodes(hasTestTag("dictation-input")).fetchSemanticsNodes()
            .singleOrNull()?.config?.get(SemanticsActions.CustomActions)
            ?.any { it.label == localizeUiText("Show conversation history") } == true
        val model = compose.runOnUiThread {
            androidx.lifecycle.ViewModelProvider(compose.activity)[MochiHomeViewModel::class.java]
        }
        fun awaitCentralEntry() {
            try {
                compose.waitUntil(10_000) { historyAvailable() }
            } catch (error: androidx.compose.ui.test.ComposeTimeoutException) {
                val conversation = model.conversationState.value
                val updateDialog = compose.onAllNodesWithText(localizeUiText("Download APK")).fetchSemanticsNodes().isNotEmpty() ||
                    compose.onAllNodesWithText(localizeUiText("Open release")).fetchSemanticsNodes().isNotEmpty()
                throw AssertionError(
                    "Central entry unavailable: surface=${model.surface.value.javaClass.simpleName}, " +
                        "quick=${conversation.quickEntry}, sending=${conversation.isSending}, dictation=${conversation.dictation}, " +
                        "pipeline=${model.pipelineState.value.stage}, listening=${model.voiceState.value.isListening}, " +
                        "updateDialog=$updateDialog",
                    error,
                )
            }
        }
        assertEquals(false, historyAvailable())
        hideKeyboard()
        val bottom = compose.onNodeWithTag("conversation-composer").getUnclippedBoundsInRoot().top
        val initialLayout = compose.onNodeWithTag("conversation-layout").getUnclippedBoundsInRoot()
        compose.onNodeWithTag("conversation-input").performTextInput("Synthetic return draft")
        hideKeyboard()
        compose.activityRule.scenario.moveToState(androidx.lifecycle.Lifecycle.State.STARTED)
        compose.activityRule.scenario.moveToState(androidx.lifecycle.Lifecycle.State.RESUMED)
        assertEquals(false, historyAvailable())
        compose.activityRule.scenario.moveToState(androidx.lifecycle.Lifecycle.State.CREATED)
        compose.activityRule.scenario.moveToState(androidx.lifecycle.Lifecycle.State.RESUMED)
        awaitCentralEntry()
        val entry = compose.onNodeWithTag("conversation-composer").getUnclippedBoundsInRoot().top
        val entryLayout = compose.onNodeWithTag("conversation-layout").getUnclippedBoundsInRoot()
        assertTrue("Composer top: normal=$bottom, entry=$entry; layouts: normal=$initialLayout, entry=$entryLayout",
            entry < bottom)
        compose.activityRule.scenario.recreate()
        assertTrue(historyAvailable())
        compose.onNodeWithTag("conversation-layout").performTouchInput { swipeDown() }
        assertEquals(false, historyAvailable())
        assertEquals("Synthetic return draft", compose.onNodeWithTag("conversation-input").fetchSemanticsNode()
            .config[androidx.compose.ui.semantics.SemanticsProperties.EditableText].text)
        compose.activityRule.scenario.recreate()
        assertEquals(false, historyAvailable())
        compose.activityRule.scenario.moveToState(androidx.lifecycle.Lifecycle.State.CREATED)
        compose.activityRule.scenario.moveToState(androidx.lifecycle.Lifecycle.State.RESUMED)
        awaitCentralEntry()
        compose.onNodeWithText(localizeUiText("Tasks")).performClick()
        compose.onNodeWithText(localizeUiText("Close")).performClick()
        assertEquals(false, historyAvailable())
        compose.onNodeWithTag("conversation-input").performTextClearance()
        hideKeyboard()
        compose.activityRule.scenario.moveToState(androidx.lifecycle.Lifecycle.State.CREATED)
        compose.activityRule.scenario.moveToState(androidx.lifecycle.Lifecycle.State.RESUMED)
        compose.onNodeWithText(localizeUiText("Type, hold to talk, swipe down for history")).assertIsDisplayed()
        compose.onNodeWithTag("conversation-entry-logo").assertIsDisplayed()
        compose.onNodeWithTag("conversation-history-hint").assertDoesNotExist()
        compose.onNodeWithTag("conversation-layout").performTouchInput { swipeDown() }
        compose.onNodeWithText(localizeUiText("Type or hold to dictate")).assertIsDisplayed()
    }

    @Test fun chatMuteSurvivesActivityRecreationWithoutChangingOtherPreferences() {
        useConnectedLayout()
        val app = compose.activity.application as MochiApplication
        val repository = app.agentSettingsRepository
        val before = runBlocking(Dispatchers.IO) { repository.load() }
        fun openChat() {
            if (compose.onAllNodesWithText(localizeUiText("Settings")).fetchSemanticsNodes().isNotEmpty()) {
                compose.onNodeWithText(localizeUiText("Settings")).performClick()
            }
            compose.onNode(hasText("Mochi") and hasClickAction()).performClick()
            compose.waitUntil(10_000) {
                compose.onAllNodes(hasText(localizeUiText("Chat")) and hasClickAction()).fetchSemanticsNodes().isNotEmpty()
            }
            compose.onNode(hasText(localizeUiText("Chat")) and hasClickAction()).performClick()
        }
        try {
            openChat()
            val label = localizeUiText(if (before.chatMuted) "Unmute chat replies" else "Mute chat replies")
            compose.waitUntil(10_000) {
                compose.onAllNodes(hasContentDescription(label) and isEnabled()).fetchSemanticsNodes().isNotEmpty()
            }
            compose.onNodeWithContentDescription(label).performClick()
            compose.waitUntil(10_000) {
                runBlocking(Dispatchers.IO) { repository.load().chatMuted != before.chatMuted }
            }
            compose.activityRule.scenario.recreate()
            openChat()
            val restoredLabel = localizeUiText(if (before.chatMuted) "Mute chat replies" else "Unmute chat replies")
            compose.waitUntil(10_000) {
                compose.onNodeWithContentDescription(restoredLabel).isDisplayed()
            }
            assertEquals(before.copy(chatMuted = !before.chatMuted, companionMode = false), runBlocking(Dispatchers.IO) { repository.load() })
        } finally {
            runBlocking(Dispatchers.IO) {
                repository.setChatMuted(before.chatMuted)
                repository.setCompanionMode(before.companionMode)
            }
            compose.activityRule.scenario.recreate()
        }
    }
}
