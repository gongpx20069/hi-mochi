package com.example.mochi_pet.feature.home

import android.app.Application
import android.content.res.Configuration
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.OutlinedTextField
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.assertIsNotSelected
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.height
import com.example.mochi_pet.core.settings.AgentSettings
import com.example.mochi_pet.core.settings.AppAppearance
import com.example.mochi_pet.core.settings.AppLanguage
import com.example.mochi_ui.MochiTheme
import java.util.Locale
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.assertSame
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class, qualifiers = "w320dp-h640dp")
class AppearanceSettingsUiTest {
    @get:Rule val compose = createComposeRule()
    private val locale = Locale.getDefault()
    private val appearance = mutableStateOf(AppAppearance.DARK)
    private val configuration = mutableStateOf(Configuration().apply { uiMode = Configuration.UI_MODE_NIGHT_NO })
    private lateinit var colors: ColorScheme

    @After fun restoreLocale() { Locale.setDefault(locale) }

    @Test fun `compact language buttons scroll in one row and ignore repeated selection`() {
        Locale.setDefault(Locale.ENGLISH)
        val language = mutableStateOf(AppLanguage.SYSTEM)
        val fontScale = mutableStateOf(1f)
        var changes = 0
        compose.setContent {
            CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, fontScale.value)) {
                MochiTheme(darkTheme = appearance.value.isDark(false)) {
                    Surface(Modifier.fillMaxSize()) {
                        Column(Modifier.verticalScroll(rememberScrollState()).padding(16.dp)) {
                            AppLanguageSettings(language.value) { language.value = it; changes++ }
                        }
                    }
                }
            }
        }
        for (mode in listOf(AppAppearance.DARK, AppAppearance.LIGHT)) {
            compose.runOnIdle { appearance.value = mode }
            compose.onNodeWithText(
                "Chinese system languages use Chinese; all other system languages use English.",
            ).performScrollTo().assertIsDisplayed()
            for (scale in listOf(1f, 2f)) {
                compose.runOnIdle { fontScale.value = scale }
                var rowTop: androidx.compose.ui.unit.Dp? = null
                for (choice in listOf(AppLanguage.CHINESE, AppLanguage.ENGLISH, AppLanguage.SYSTEM)) {
                    val button = compose.onNodeWithTag("language-${choice.name}")
                    button.performScrollTo().assertIsDisplayed()
                        .assert(SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Button))
                        .performClick().assertIsSelected()
                    val top = button.getUnclippedBoundsInRoot().top
                    rowTop?.let { assertEquals("Language buttons must stay in one row", it, top) }
                    rowTop = top
                    assertEquals(choice, language.value)
                    val before = changes
                    button.performClick()
                    assertEquals("Selected language must not dispatch another change", before, changes)
                    if (scale == 1f) {
                        assertTrue("Language choices must stay compact", button.getUnclippedBoundsInRoot().height <= 56.dp)
                    }
                    AppLanguage.entries.filter { it != choice }.forEach {
                        compose.onNodeWithTag("language-${it.name}").assertIsNotSelected()
                    }
                }
            }
        }
    }

    @Test fun `locale updates translated labels without discarding drafts or restarting effects`() {
        Locale.setDefault(Locale.ENGLISH)
        configuration.value = Configuration(configuration.value).apply { setLocale(Locale.ENGLISH) }
        var retained: Any? = null
        var starts = 0
        compose.setContent {
            CompositionLocalProvider(LocalConfiguration provides configuration.value) {
                MochiLocalization {
                    MochiTheme {
                        val marker = remember { Any() }
                        val draft = remember { mutableStateOf("") }
                        SideEffect { retained = marker }
                        LaunchedEffect(Unit) { starts++ }
                        Column {
                            Text("App language")
                            PlainLocalizedLabel()
                            OutlinedTextField(draft.value, { draft.value = it }, Modifier.testTag("locale-draft"))
                        }
                    }
                }
            }
        }
        compose.onNodeWithTag("locale-draft").performTextInput("Retained draft")
        val before = retained
        for (locale in listOf(Locale.SIMPLIFIED_CHINESE, Locale.ENGLISH)) {
            compose.runOnIdle {
                Locale.setDefault(locale)
                configuration.value = Configuration(configuration.value).apply { setLocale(locale) }
            }
            compose.onNodeWithText(localizeUiText("App language", locale.language)).assertIsDisplayed()
            compose.onNodeWithText(localizeUiText("Appearance", locale.language)).assertIsDisplayed()
            compose.onNodeWithTag("locale-draft").assertTextContains("Retained draft")
            assertSame(before, retained)
            assertEquals(1, starts)
        }
    }

    @Test fun `large font settings select dark light and live system colors without overriding explicit choice`() {
        render(2f)
        compose.onNodeWithTag("appearance-DARK").assertIsSelected()
        compose.onNodeWithText("深色背景在 OLED 屏幕上有助于降低显示功耗。").assertIsDisplayed()
        assertTrue(colors.background.luminance() < .1f)
        compose.onNodeWithTag("appearance-LIGHT").performScrollTo().performClick().assertIsSelected()
        assertTrue(colors.background.luminance() > .8f)
        systemNight(true)
        assertTrue("Explicit light must ignore system dark", colors.background.luminance() > .8f)
        compose.onNodeWithTag("appearance-SYSTEM").performScrollTo().performClick().assertIsSelected()
        assertTrue(colors.background.luminance() < .1f)
        systemNight(false)
        assertTrue(colors.background.luminance() > .8f)
        assertEquals(AppAppearance.SYSTEM, appearance.value)
        compose.onNodeWithTag("appearance-DARK").performScrollTo().performClick().assertIsSelected()
        assertTrue("Explicit dark must ignore system light", colors.background.luminance() < .1f)
    }

    @Composable
    private fun PlainLocalizedLabel() {
        androidx.compose.material3.Text(localizeUiText("Appearance"))
    }

    @Test fun `both palettes keep body labels controls and error text readable`() {
        render()
        for (mode in listOf(AppAppearance.DARK, AppAppearance.LIGHT)) {
            compose.runOnIdle { appearance.value = mode }
            compose.waitForIdle()
            for ((foreground, background) in listOf(
                colors.onBackground to colors.background, colors.onSurface to colors.surface,
                colors.onSurfaceVariant to colors.surfaceVariant, colors.primary to colors.surface,
                colors.secondary to colors.surface, colors.error to colors.surface,
                colors.onPrimary to colors.primary, colors.onSecondaryContainer to colors.secondaryContainer,
            )) {
                val ratio = (maxOf(foreground.luminance(), background.luminance()) + .05f) /
                    (minOf(foreground.luminance(), background.luminance()) + .05f)
                assertTrue("$mode contrast $ratio for $foreground on $background", ratio >= 4.5f)
            }
        }
    }

    private fun systemNight(night: Boolean) {
        compose.runOnIdle {
            configuration.value = Configuration(configuration.value).apply {
                uiMode = if (night) Configuration.UI_MODE_NIGHT_YES else Configuration.UI_MODE_NIGHT_NO
            }
        }
        compose.waitForIdle()
    }

    private fun render(fontScale: Float = 1f) {
        Locale.setDefault(Locale.SIMPLIFIED_CHINESE)
        compose.setContent {
            CompositionLocalProvider(LocalConfiguration provides configuration.value,
                LocalDensity provides Density(LocalDensity.current.density, fontScale)) {
                MochiTheme(darkTheme = appearance.value.isDark(isSystemInDarkTheme())) {
                    val scheme = MaterialTheme.colorScheme
                    SideEffect { colors = scheme }
                    Surface(Modifier.fillMaxSize(), color = scheme.background) {
                        Column(Modifier.verticalScroll(rememberScrollState()).padding(16.dp)) {
                            AppearanceSettings(AgentSettingsUiState(
                                settings = AgentSettings(appearance = appearance.value), isLoading = false),
                                onSelect = { appearance.value = it })
                        }
                    }
                }
            }
        }
        compose.waitForIdle()
    }
}
