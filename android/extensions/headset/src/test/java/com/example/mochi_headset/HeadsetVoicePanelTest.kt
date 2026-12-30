package com.example.mochi_headset

import androidx.activity.compose.setContent
import android.app.Application
import androidx.test.core.app.ApplicationProvider
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.Density
import com.example.mochi_ui.MochiTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33], qualifiers = "zh-rCN-w360dp-h800dp")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class HeadsetVoicePanelTest {
    init {
        shadowOf(ApplicationProvider.getApplicationContext<Application>())
            .declareComponentUnbindable(com.example.mochi_extension.VoiceSessionContract.service)
    }
    @get:Rule val compose = createAndroidComposeRule<HeadsetSetupActivity>()

    @Test fun `large text panel stays compact at the bottom with an accessible close action`() {
        var closed = 0
        val status = mutableIntStateOf(R.string.turn_listening)
        compose.runOnUiThread {
            compose.activity.setContent {
                MochiTheme(darkTheme = false) {
                    CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, 2f)) {
                        HeadsetVoicePanel(status.intValue) { closed++ }
                    }
                }
            }
        }
        compose.onNodeWithText(compose.activity.getString(R.string.turn_listening)).assertIsDisplayed()
        val panel = compose.onNodeWithTag("headset-voice-panel").fetchSemanticsNode().boundsInRoot
        assertTrue(panel.height < compose.activity.resources.displayMetrics.heightPixels / 3)
        compose.runOnIdle { status.intValue = R.string.turn_thinking }
        compose.onNodeWithText(compose.activity.getString(R.string.turn_thinking)).assertIsDisplayed()
        compose.onNodeWithText(compose.activity.getString(R.string.turn_listening)).assertDoesNotExist()
        compose.onNodeWithContentDescription(compose.activity.getString(R.string.turn_end)).performClick()
        assertEquals(1, closed)
    }
}
