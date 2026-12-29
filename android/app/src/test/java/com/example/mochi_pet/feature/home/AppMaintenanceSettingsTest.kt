package com.example.mochi_pet.feature.home

import android.app.Application
import android.graphics.Bitmap
import android.graphics.Canvas
import android.provider.Settings
import android.view.View
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.unit.Density
import androidx.test.core.app.ApplicationProvider
import com.example.mochi_pet.BuildConfig
import com.example.mochi_pet.core.journal.JournalSettings
import com.example.mochi_pet.feature.journal.JournalSettingsCard
import com.example.mochi_pet.core.update.AppUpdate
import com.example.mochi_pet.core.update.AppUpdateCheck
import com.example.mochi_ui.MochiTheme
import java.util.Locale
import kotlinx.coroutines.CompletableDeferred
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadows.ShadowSettings

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class, qualifiers = "w320dp-h640dp")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class AppMaintenanceSettingsTest {
    @get:Rule val compose = createComposeRule()
    private val locale = Locale.getDefault()
    @After fun restoreLocale() { Locale.setDefault(locale) }

    @Test fun `overlay and journal render the same card background in dark and light themes`() {
        Locale.setDefault(Locale.ENGLISH)
        ShadowSettings.setCanDrawOverlays(true)
        val dark = mutableStateOf(true)
        var expected = Color.Unspecified
        lateinit var view: View
        compose.setContent {
            view = LocalView.current
            MochiTheme(darkTheme = dark.value) {
                expected = MaterialTheme.colorScheme.surfaceContainer
                Column {
                    Box(Modifier.testTag("journal-settings")) {
                        JournalSettingsCard(JournalSettings(), false, null, onEnabled = {})
                    }
                    TaskOverlaySettings(AgentSettingsUiState(isLoading = false)) {}
                }
            }
        }
        for (night in listOf(true, false)) {
            compose.runOnIdle { dark.value = night }
            lateinit var bitmap: Bitmap
            compose.runOnIdle {
                bitmap = Bitmap.createBitmap(view.width, view.height, Bitmap.Config.ARGB_8888)
                view.draw(Canvas(bitmap))
            }
            for (tag in listOf("journal-settings", "task-overlay-settings")) {
                val bounds = compose.onNodeWithTag(tag).fetchSemanticsNode().boundsInRoot
                assertEquals(expected.toArgb(), bitmap.getPixel(bounds.left.toInt() + 8, bounds.center.y.toInt()))
            }
            bitmap.recycle()
            compose.onNodeWithText("Show a task avatar in the background. Tap to return; hold to hide.").assertIsDisplayed()
        }
    }

    @Test fun `manual update results are distinct and repeated checks are disabled while pending`() {
        Locale.setDefault(Locale.ENGLISH)
        var pending = CompletableDeferred<AppUpdateCheck>()
        var calls = 0
        var opened: AppUpdate? = null
        compose.setContent {
            MochiTheme {
                CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, 1.5f)) {
                    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
                        AppUpdateSettings(check = { calls++; pending.await() }, onUpdate = { opened = it })
                    }
                }
            }
        }
        compose.onNodeWithText("Current version: ${BuildConfig.VERSION_NAME}").assertIsDisplayed()
        compose.onNodeWithText("Copy version").performScrollTo().performClick()
        compose.onNodeWithText("Copied").assertIsDisplayed()
        val update = AppUpdate("9.0.0", "https://github.com/gongpx20069/hi-mochi/releases/tag/v9.0.0", "", null)
        val outcomes = listOf(
            AppUpdateCheck.Current to "You are using the latest version.",
            AppUpdateCheck.Unavailable to "Could not check for updates. Check your connection and try again.",
            AppUpdateCheck.MirrorPending to "An update is available, but the download source is not ready. Try again later.",
            AppUpdateCheck.Available(update) to "New version: 9.0.0",
        )
        outcomes.forEachIndexed { index, (outcome, message) ->
            pending = CompletableDeferred()
            compose.onNodeWithText("Check for updates").performScrollTo().performClick()
            compose.onNodeWithText("Checking for updates...").assertIsNotEnabled()
            assertEquals(index + 1, calls)
            compose.runOnIdle { pending.complete(outcome) }
            compose.onNodeWithText(message).performScrollTo().assertIsDisplayed()
        }
        compose.onNodeWithText("View update").performScrollTo().performClick()
        assertEquals(update, opened)
    }

    @Test fun `enabled overlay discloses missing Android permission and only an explicit button opens settings`() {
        Locale.setDefault(Locale.SIMPLIFIED_CHINESE)
        ShadowSettings.setCanDrawOverlays(false)
        var enabled: Boolean? = null
        val app = ApplicationProvider.getApplicationContext<Application>()
        compose.setContent {
            MochiTheme { TaskOverlaySettings(AgentSettingsUiState(isLoading = false)) { enabled = it } }
        }
        compose.onNodeWithText("后台任务悬浮窗").assertIsDisplayed()
        compose.onNodeWithText("后台显示任务头像，点击返回，长按隐藏。").assertIsDisplayed()
        compose.onNodeWithText("未授权时使用任务通知。").assertIsDisplayed()
        compose.onNodeWithTag("task-overlay-switch").assertIsOn().performClick()
        assertEquals(false, enabled)
        compose.onNodeWithText("允许显示在其他应用上层").performClick()
        val intent = shadowOf(app).nextStartedActivity
        assertEquals(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, intent.action)
        assertEquals("package:${app.packageName}", intent.data.toString())
    }

    @Test fun `compact capsule keeps accessible return and long press hide actions separate`() {
        Locale.setDefault(Locale.ENGLISH)
        var returned = 0
        var hidden = 0
        val title = mutableStateOf<String?>("Reply ready")
        compose.setContent {
            MochiTheme {
                TaskOverlayCapsule(ChatPipelineStage.IDLE, TaskOverlayTone.COMPLETE, title.value, null,
                    onClick = { returned++ }, onDrag = { _, _ -> }, onDragEnd = {},
                    clickLabel = "Return to chat", onHide = { hidden++ })
            }
        }
        compose.onNodeWithText("Reply ready").assertIsDisplayed()
        compose.runOnIdle { title.value = null }
        compose.onNodeWithText("Reply ready").assertDoesNotExist()
        compose.onNodeWithContentDescription("Return to chat").performClick()
        assertEquals(1, returned)
        assertEquals(0, hidden)
        compose.onNodeWithContentDescription("Return to chat")
            .performSemanticsAction(SemanticsActions.OnLongClick) { it() }
        assertEquals(1, hidden)
        assertEquals(1, returned)
    }
}
