package com.example.mochi_headset

import android.app.role.RoleManager
import android.os.Build
import android.provider.Settings
import androidx.activity.compose.setContent
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.unit.Density
import com.example.mochi_ui.MochiTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadows.ShadowBuild
import com.example.mochi_extension.HeadsetContract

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
        compose.runOnUiThread {
            activity.setContent {
                MochiTheme {
                    HeadsetSetup("Test headset", true, false, false,
                        { activity.startActivity(android.content.Intent(it)) }, {})
                }
            }
        }
        compose.onNodeWithText(activity.getString(R.string.try_gesture)).assertDoesNotExist()
        compose.onNodeWithText(activity.getString(R.string.choose)).performClick()
        assertEquals(Settings.ACTION_VOICE_INPUT_SETTINGS, shadowOf(activity).nextStartedActivity.action)
        compose.onNodeWithText(activity.getString(R.string.assistant_unset)).performScrollTo().assertIsDisplayed()
        assertFalse(activity.isFinishing)
        compose.onNodeWithText(activity.getString(R.string.choose)).performClick()
        assertEquals(Settings.ACTION_VOICE_INPUT_SETTINGS, shadowOf(activity).nextStartedActivity.action)
    }

    @Test
    @Config(sdk = [33], qualifiers = "zh-rCN-w320dp-h640dp")
    fun `compact Bluetooth guide hides help and only confirms a received signal`() {
        val activity = compose.activity
        val received = mutableStateOf(false)
        var exits = 0
        compose.runOnUiThread {
            activity.setContent {
                MochiTheme {
                    CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, 2f)) {
                        HeadsetSetup("Test headset", true, true, received.value, { error("Unexpected settings") }, { exits++ })
                    }
                }
            }
        }
        compose.onNodeWithText(activity.getString(R.string.bluetooth_hint)).performScrollTo().assertIsDisplayed()
        compose.onNodeWithText(activity.getString(R.string.try_gesture)).performScrollTo().assertIsDisplayed()
        compose.onNodeWithText(activity.getString(R.string.success)).assertDoesNotExist()
        compose.onNodeWithText(activity.getString(R.string.test_later)).assertIsDisplayed()
        compose.onNodeWithText(activity.getString(R.string.talk_hint)).assertDoesNotExist()
        compose.onNodeWithText(activity.getString(R.string.troubleshoot_hint)).assertDoesNotExist()
        compose.onNodeWithText(activity.getString(R.string.help)).performScrollTo().performClick()
        compose.onNodeWithText(activity.getString(R.string.troubleshoot_hint)).performScrollTo().assertIsDisplayed()
        compose.onNodeWithText(activity.getString(R.string.hide_help)).performScrollTo().performClick()
        compose.onNodeWithText(activity.getString(R.string.troubleshoot_hint)).assertDoesNotExist()
        compose.runOnIdle { received.value = true }
        compose.onNodeWithText(activity.getString(R.string.success)).performScrollTo().assertIsDisplayed()
        compose.onNodeWithText(activity.getString(R.string.try_gesture)).assertDoesNotExist()
        compose.onNodeWithText(activity.getString(R.string.talk_hint)).performScrollTo().assertIsDisplayed()
        compose.onNodeWithText(activity.getString(R.string.done)).performClick()
        assertEquals(1, exits)
        assertEquals(null, shadowOf(activity).nextStartedActivity)
    }

    @Test
    @Config(sdk = [33])
    fun `disconnected setup does not prescribe a wired gesture or claim test readiness`() {
        val activity = compose.activity
        var action: String? = null
        compose.runOnUiThread {
            activity.setContent {
                MochiTheme { HeadsetSetup(null, false, true, false, { action = it }, {}) }
            }
        }
        compose.onNodeWithText(activity.getString(R.string.wired_hint)).assertDoesNotExist()
        compose.onNodeWithText(activity.getString(R.string.try_gesture)).assertDoesNotExist()
        compose.onNodeWithText(activity.getString(R.string.change)).assertDoesNotExist()
        compose.onNodeWithText(activity.getString(R.string.bluetooth)).performClick()
        assertEquals(Settings.ACTION_BLUETOOTH_SETTINGS, action)
    }

    @Test
    @Config(sdk = [33])
    fun `Xiaomi lockscreen setup targets the extension rather than the host`() {
        ShadowBuild.setManufacturer("Xiaomi")
        compose.activityRule.scenario.recreate()
        val activity = compose.activity
        compose.onNodeWithText(activity.getString(R.string.lockscreen_hint)).performScrollTo().assertIsDisplayed()
        compose.onNodeWithText(activity.getString(R.string.permission_settings)).performScrollTo().performClick()
        val intent = shadowOf(activity).nextStartedActivity
        assertEquals(LOCKSCREEN_SETTINGS, intent.action)
        assertEquals("com.miui.securitycenter", intent.`package`)
        assertEquals(HeadsetContract.PACKAGE, intent.getStringExtra("extra_pkgname"))
    }

    @Test
    @Config(sdk = [33])
    fun `microphone setup targets the shared engine host without showing Xiaomi settings elsewhere`() {
        ShadowBuild.setManufacturer("Google")
        compose.activityRule.scenario.recreate()
        val activity = compose.activity
        compose.onNodeWithText(activity.getString(R.string.lockscreen_permission)).assertDoesNotExist()
        compose.onNodeWithText(activity.getString(R.string.allow_permission)).performScrollTo().performClick()
        val intent = shadowOf(activity).nextStartedActivity
        assertEquals(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, intent.action)
        assertEquals("package:${HeadsetContract.HOST}", intent.data.toString())
    }
}
