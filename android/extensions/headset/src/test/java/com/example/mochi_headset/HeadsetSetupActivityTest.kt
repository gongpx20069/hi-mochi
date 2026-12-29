package com.example.mochi_headset

import android.app.role.RoleManager
import android.os.Build
import android.provider.Settings
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28, 29, 33, 35], qualifiers = "w360dp-h800dp")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class HeadsetSetupActivityTest {
    @get:Rule val compose = createAndroidComposeRule<HeadsetSetupActivity>()

    @Test fun `assistant selection opens settings even when the role is available`() {
        val activity = compose.activity
        if (Build.VERSION.SDK_INT >= 29) {
            shadowOf(activity.getSystemService(RoleManager::class.java)).addAvailableRole(RoleManager.ROLE_ASSISTANT)
        }

        compose.onNodeWithText(activity.getString(R.string.change)).performClick()
        assertEquals(Settings.ACTION_VOICE_INPUT_SETTINGS, shadowOf(activity).nextStartedActivity.action)
        compose.onNodeWithText(activity.getString(R.string.assistant_unset)).assertIsDisplayed()
        assertFalse(activity.isFinishing)
        compose.onNodeWithText(activity.getString(R.string.change)).performClick()
        assertEquals(Settings.ACTION_VOICE_INPUT_SETTINGS, shadowOf(activity).nextStartedActivity.action)
    }
}
