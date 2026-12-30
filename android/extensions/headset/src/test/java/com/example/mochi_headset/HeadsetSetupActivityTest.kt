package com.example.mochi_headset

import android.Manifest
import android.app.AppOpsManager
import android.app.Application
import androidx.test.core.app.ApplicationProvider
import android.content.pm.ApplicationInfo
import android.content.pm.PackageInfo
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.os.Looper
import android.os.Process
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
import androidx.lifecycle.Lifecycle
import com.example.mochi_extension.HeadsetContract
import com.example.mochi_ui.MochiTheme
import com.google.common.collect.ImmutableList
import java.time.Duration
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.annotation.Implementation
import org.robolectric.annotation.Implements
import org.robolectric.shadows.AudioDeviceInfoBuilder
import org.robolectric.shadows.ShadowBuild

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33], qualifiers = "w360dp-h800dp")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class HeadsetSetupActivityTest {
    init {
        shadowOf(ApplicationProvider.getApplicationContext<Application>())
            .declareComponentUnbindable(com.example.mochi_extension.VoiceSessionContract.service)
    }
    @get:Rule val compose = createAndroidComposeRule<HeadsetSetupActivity>()
    private fun text(id: Int) = compose.activity.getString(id)

    @Test fun `setup accepts the shared launcher language instead of the device language`() {
        compose.runOnUiThread {
            compose.activity.intent.putExtra(com.example.mochi_extension.MochiExtensionProtocol.EXTRA_UI_LANGUAGE_TAG, "zh-CN")
        }
        compose.activityRule.scenario.recreate()
        compose.onNodeWithText("耳机助手").assertIsDisplayed()
        assertEquals("zh-CN", compose.activity.getSharedPreferences("headset", 0).getString("languageTag", null))
    }

    @Test
    @Config(qualifiers = "zh-rCN-w320dp-h640dp")
    fun `large text dashboard shows granted permissions and advances one next action`() {
        val state = mutableStateOf(HeadsetSetupState("Fixture headset", true, false, PermissionState.DENIED))
        var action: SetupAction? = null
        compose.runOnUiThread {
            compose.activity.setContent {
                MochiTheme {
                    CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, 2f)) {
                        HeadsetSetup(state.value, GestureTestState.IDLE, { action = it }, {}, {})
                    }
                }
            }
        }
        compose.onNodeWithText(text(R.string.host_microphone_denied)).performScrollTo().assertIsDisplayed()
        compose.onNodeWithText(text(R.string.microphone_action)).performClick()
        assertEquals(SetupAction.MICROPHONE, action)
        compose.runOnIdle { state.value = state.value.copy(microphone = true) }
        compose.onNodeWithText(text(R.string.host_microphone_granted)).performScrollTo().assertIsDisplayed()
        compose.onNodeWithText(text(R.string.lockscreen_action)).performClick()
        assertEquals(SetupAction.LOCKSCREEN, action)
        compose.runOnIdle { state.value = state.value.copy(lockscreen = PermissionState.GRANTED) }
        compose.onNodeWithText(text(R.string.granted)).performScrollTo().assertIsDisplayed()
        compose.onNodeWithText(text(R.string.setup_ready)).performScrollTo().assertIsDisplayed()
        compose.onNodeWithText(text(R.string.test_action)).assertIsDisplayed()
        compose.onNodeWithText(text(R.string.test_waiting)).assertDoesNotExist()
        compose.onNodeWithText(text(R.string.setup_help)).assertDoesNotExist()
    }

    @Test fun `unreadable OEM permission stays unknown rather than falsely ready or permanently blocked`() {
        var action: SetupAction? = null
        compose.runOnUiThread {
            compose.activity.setContent {
                MochiTheme {
                    HeadsetSetup(HeadsetSetupState("Fixture headset", true, true, PermissionState.UNKNOWN),
                        GestureTestState.IDLE, { action = it }, {}, {})
                }
            }
        }
        compose.onNodeWithText(text(R.string.permission_unknown)).performScrollTo().assertIsDisplayed()
        compose.onNodeWithText(text(R.string.setup_ready)).assertDoesNotExist()
        compose.onNodeWithText(text(R.string.lockscreen_unverified)).performScrollTo().assertIsDisplayed()
        compose.onNodeWithText(text(R.string.test_action)).performClick()
        assertEquals(SetupAction.TEST, action)
    }

    @Test
    @Config(shadows = [HeadsetAppOpsShadow::class])
    fun `returning from Xiaomi settings rechecks the extension grant and later revocation`() {
        ShadowBuild.setManufacturer("Xiaomi")
        HeadsetAppOpsShadow.mode = AppOpsManager.MODE_IGNORED
        compose.activityRule.scenario.recreate()
        compose.onNodeWithText(text(R.string.denied)).performScrollTo().performClick()
        val intent = shadowOf(compose.activity).nextStartedActivity
        assertEquals(LOCKSCREEN_SETTINGS, intent.action)
        assertEquals(HeadsetContract.PACKAGE, intent.getStringExtra("extra_pkgname"))
        resumeWithPermission(AppOpsManager.MODE_ALLOWED)
        compose.onNodeWithText(text(R.string.granted)).performScrollTo().assertIsDisplayed()
        compose.onNodeWithText(text(R.string.denied)).assertDoesNotExist()
        assertEquals(Process.myUid(), HeadsetAppOpsShadow.uid)
        assertEquals(HeadsetContract.PACKAGE, HeadsetAppOpsShadow.packageName)
        resumeWithPermission(AppOpsManager.MODE_IGNORED)
        compose.onNodeWithText(text(R.string.denied)).performScrollTo().assertIsDisplayed()
        resumeWithPermission(AppOpsManager.MODE_DEFAULT)
        compose.onNodeWithText(text(R.string.permission_unknown)).performScrollTo().assertIsDisplayed()
    }

    @Test fun `microphone row targets the host and remains visible after authorization`() {
        compose.onNodeWithText(text(R.string.microphone_permission)).performScrollTo().performClick()
        val intent = shadowOf(compose.activity).nextStartedActivity
        assertEquals(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, intent.action)
        assertEquals("package:${HeadsetContract.HOST}", intent.data.toString())
        compose.activityRule.scenario.moveToState(Lifecycle.State.CREATED)
        grantHostMicrophone()
        compose.activityRule.scenario.moveToState(Lifecycle.State.RESUMED)
        compose.onNodeWithText(text(R.string.host_microphone_granted)).performScrollTo().assertIsDisplayed()
    }

    @Test fun `gesture test requires an explicit start and times out without claiming success`() {
        readyActivity()
        compose.runOnIdle { GestureTest.onGesture?.invoke() }
        compose.onNodeWithText(text(R.string.success)).assertDoesNotExist()
        compose.onNodeWithText(text(R.string.test_action)).performClick()
        compose.onNodeWithText(text(R.string.test_waiting)).assertIsDisplayed()
        compose.onNodeWithText(text(R.string.cancel_test)).performClick()
        compose.onNodeWithText(text(R.string.test_waiting)).assertDoesNotExist()
        compose.onNodeWithText(text(R.string.test_action)).performClick()
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofSeconds(21))
        compose.onNodeWithText(text(R.string.test_timeout)).assertIsDisplayed()
        compose.runOnIdle { GestureTest.onGesture?.invoke() }
        compose.onNodeWithText(text(R.string.success)).assertDoesNotExist()
        compose.onNodeWithText(text(R.string.retry_test)).performClick()
        compose.runOnIdle { GestureTest.onGesture?.invoke() }
        compose.onNodeWithText(text(R.string.success)).assertIsDisplayed()
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofSeconds(21))
        compose.onNodeWithText(text(R.string.success)).assertIsDisplayed()
        assertEquals(null, shadowOf(compose.activity).nextStartedActivity)
        compose.onNodeWithText(text(R.string.start_using)).assertIsDisplayed()
    }

    private fun resumeWithPermission(mode: Int) {
        compose.activityRule.scenario.moveToState(Lifecycle.State.CREATED)
        HeadsetAppOpsShadow.mode = mode
        compose.activityRule.scenario.moveToState(Lifecycle.State.RESUMED)
    }

    private fun readyActivity() {
        compose.activityRule.scenario.moveToState(Lifecycle.State.CREATED)
        grantHostMicrophone()
        Settings.Secure.putString(compose.activity.contentResolver, "voice_interaction_service",
            "${HeadsetContract.PACKAGE}/com.example.mochi_headset.HeadsetAssistant")
        shadowOf(compose.activity.getSystemService(AudioManager::class.java)).setAudioDevicesForAttributes(
            headsetPlaybackAttributes(), ImmutableList.of(
                AudioDeviceInfoBuilder.newBuilder().setType(AudioDeviceInfo.TYPE_BLUETOOTH_A2DP).build(),
            ),
        )
        compose.activityRule.scenario.moveToState(Lifecycle.State.RESUMED)
    }

    private fun grantHostMicrophone() {
        shadowOf(compose.activity.packageManager).installPackage(PackageInfo().apply {
            packageName = HeadsetContract.HOST
            applicationInfo = ApplicationInfo().apply { packageName = HeadsetContract.HOST }
            requestedPermissions = arrayOf(Manifest.permission.RECORD_AUDIO)
            requestedPermissionsFlags = intArrayOf(PackageInfo.REQUESTED_PERMISSION_GRANTED)
        })
    }
}

@Implements(AppOpsManager::class)
class HeadsetAppOpsShadow {
    companion object {
        var mode = AppOpsManager.MODE_IGNORED
        var uid = -1
        var packageName = ""
    }
    @Implementation
    fun checkOpNoThrow(operation: Int, callerUid: Int, callerPackage: String): Int {
        assertEquals(10020, operation)
        uid = callerUid
        packageName = callerPackage
        return mode
    }
}
