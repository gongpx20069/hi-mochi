package com.example.mochi_pet.feature.home

import android.Manifest
import android.app.Activity
import android.app.Application
import android.content.Intent
import android.content.pm.PackageManager
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.compose.LocalActivity
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.core.app.ApplicationProvider
import com.example.mochi_pet.core.settings.AgentSettings
import com.example.mochi_pet.core.tools.AppControlProviderSummary
import com.example.mochi_pet.core.tools.BUILT_IN_TOOLS
import com.example.mochi_pet.core.tools.BuiltInToolSummary
import com.example.mochi_pet.core.tools.MediaProviderSummary
import com.example.mochi_pet.core.tools.ToolCatalogSummary
import com.example.mochi_pet.core.voice.VoiceInputTrigger
import com.example.mochi_ui.MochiTheme
import java.util.Locale
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.receiveAsFlow
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadows.ShadowSettings

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class, qualifiers = "w360dp-h800dp")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class PermissionSetupTest {
    @get:Rule val compose = createComposeRule()
    private val locale = Locale.getDefault()
    @After fun restoreLocale() { Locale.setDefault(locale) }

    @Test fun `cold start voice waits for settings then runs exactly once when no guide is needed`() {
        val events = Channel<VoiceInputTrigger>(Channel.BUFFERED)
        val triggers = events.receiveAsFlow()
        val setup = mutableStateOf<Boolean?>(null)
        val received = mutableListOf<VoiceInputTrigger>()
        events.trySend(VoiceInputTrigger.DIRECT)
        compose.setContent { PermissionAwareVoiceTriggers(triggers, setup.value, received::add) }
        compose.runOnIdle { assertTrue(received.isEmpty()); setup.value = false }
        compose.runOnIdle { assertEquals(listOf(VoiceInputTrigger.DIRECT), received) }
        compose.runOnIdle { assertEquals(1, received.size) }
        events.close()
    }

    @Test fun `a guide drops pending voice and closing it never starts recording`() {
        val events = Channel<VoiceInputTrigger>(Channel.BUFFERED)
        val triggers = events.receiveAsFlow()
        val setup = mutableStateOf<Boolean?>(null)
        val received = mutableListOf<VoiceInputTrigger>()
        events.trySend(VoiceInputTrigger.WAKE_WORD)
        compose.setContent { PermissionAwareVoiceTriggers(triggers, setup.value, received::add) }
        compose.runOnIdle { assertTrue(received.isEmpty()); setup.value = true }
        compose.runOnIdle { events.trySend(VoiceInputTrigger.DIRECT) }
        compose.runOnIdle { assertTrue(received.isEmpty()); setup.value = false }
        compose.runOnIdle { assertTrue(received.isEmpty()) }
        compose.runOnIdle { events.trySend(VoiceInputTrigger.DIRECT) }
        compose.runOnIdle { assertEquals(listOf(VoiceInputTrigger.DIRECT), received) }
        events.close()
    }

    @Test fun `existing users with basic grants are not prompted for optional capabilities`() {
        assertFalse(shouldOfferPermissionSetup(AgentSettings(), SetupPermission.entries) { it.basic })
        for (missing in SetupPermission.entries.filter { it.basic }) {
            assertTrue(shouldOfferPermissionSetup(AgentSettings(), SetupPermission.entries) { it != missing })
            assertFalse(shouldOfferPermissionSetup(AgentSettings(permissionSetupCompleted = true), SetupPermission.entries) { it != missing })
        }
        assertFalse(shouldOfferPermissionSetup(AgentSettings(),
            listOf(SetupPermission.NOTIFICATIONS, SetupPermission.MICROPHONE)) {
            it == SetupPermission.NOTIFICATIONS || it == SetupPermission.MICROPHONE
        })
    }

    @Test fun `guide follows actual tool switches without requesting workspace or unused permissions`() {
        val tools = BUILT_IN_TOOLS.map { BuiltInToolSummary(it.name, it.displayName, it.description, it.defaultEnabled) }
        val catalog = ToolCatalogSummary(
            builtInTools = tools,
            media = MediaProviderSummary(tools = tools.filter { it.name.startsWith("media_") }),
            appControl = AppControlProviderSummary(tools = tools.filter { it.name.startsWith("app_") }),
        )
        assertEquals(SetupPermission.entries.toSet(), setupPermissions(AgentSettings(), catalog).toSet())
        val disabled = catalog.copy(builtInTools = tools.map { it.copy(enabled = false) },
            media = catalog.media.copy(enabled = false), appControl = catalog.appControl.copy(enabled = false))
        assertEquals(listOf(SetupPermission.NOTIFICATIONS, SetupPermission.MICROPHONE),
            setupPermissions(AgentSettings(taskOverlayEnabled = false), disabled))
        val volumeOnly = disabled.copy(media = MediaProviderSummary(tools = tools.filter { it.name == "media_volume" }))
        assertFalse(SetupPermission.PLAYER in setupPermissions(AgentSettings(), volumeOnly))
    }

    @Test fun `short Chinese guide can be skipped without launching system permissions`() {
        Locale.setDefault(Locale.SIMPLIFIED_CHINESE)
        lateinit var activity: Activity
        val visible = mutableStateOf(true)
        compose.setContent {
            activity = requireNotNull(LocalActivity.current)
            MochiTheme {
                if (visible.value) PermissionSetupDialog(SetupPermission.entries) { visible.value = false }
            }
        }
        compose.onNodeWithText("权限与后台运行").assertIsDisplayed()
        compose.onNodeWithText("悬浮窗").assertIsDisplayed()
        compose.onNodeWithText("查询天气和附近地点。").assertIsDisplayed()
        compose.onNodeWithText("拍照识物。").assertIsDisplayed()
        compose.onNodeWithTag("permission-PLAYER").assertDoesNotExist()
        compose.onNodeWithTag("permission-background").assertDoesNotExist()
        compose.onNodeWithTag("permission-more").performScrollTo().performClick()
        compose.onNodeWithText("控制音乐播放。").performScrollTo().assertIsDisplayed()
        compose.onNodeWithTag("permission-background").performScrollTo().assertIsDisplayed()
        compose.onNodeWithTag("permission-more").performScrollTo().performClick()
        compose.onNodeWithTag("permission-PLAYER").assertDoesNotExist()
        compose.onNodeWithTag("permission-background").assertDoesNotExist()
        assertNull(shadowOf(activity).nextStartedActivity)
        compose.onNodeWithText("暂时跳过").performClick()
        compose.onNodeWithTag("permission-setup").assertDoesNotExist()
    }

    @Test fun `settings return refreshes real overlay grant and serializes requests`() {
        Locale.setDefault(Locale.ENGLISH)
        ShadowSettings.setCanDrawOverlays(false)
        lateinit var activity: ComponentActivity
        compose.setContent {
            activity = LocalActivity.current as ComponentActivity
            MochiTheme { PermissionSetupDialog(listOf(SetupPermission.OVERLAY), onDismiss = {}) }
        }
        repeat(2) { attempt ->
            compose.onNodeWithText("Enable").performClick()
            compose.onNodeWithText("Enable").assertIsNotEnabled()
            val started = shadowOf(activity).nextStartedActivityForResult
            assertEquals(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, started.intent.action)
            assertEquals("package:${activity.packageName}", started.intent.data.toString())
            compose.runOnIdle {
                ShadowSettings.setCanDrawOverlays(attempt == 1)
                activity.activityResultRegistry.dispatchResult(started.requestCode, Activity.RESULT_CANCELED, null)
            }
            compose.onNodeWithText(if (attempt == 1) "Allowed" else "Enable").assertIsDisplayed()
        }
    }

    @Test fun `microphone rejection does not start voice or mark permission allowed`() {
        Locale.setDefault(Locale.ENGLISH)
        lateinit var activity: ComponentActivity
        compose.setContent {
            activity = LocalActivity.current as ComponentActivity
            MochiTheme { PermissionSetupDialog(listOf(SetupPermission.MICROPHONE), onDismiss = {}) }
        }
        compose.onNodeWithText("Enable").performClick()
        val request = shadowOf(activity).lastRequestedPermission
        assertEquals(listOf(Manifest.permission.RECORD_AUDIO), request.requestedPermissions.toList())
        compose.runOnIdle {
            deliverPermissionResult(activity, false)
        }
        compose.onNodeWithText("Allowed").assertDoesNotExist()
        compose.onNodeWithText("Skip for now").performClick()
    }

    @Test fun `special permissions disclose their purpose before opening system settings`() {
        Locale.setDefault(Locale.ENGLISH)
        lateinit var activity: ComponentActivity
        compose.setContent {
            activity = LocalActivity.current as ComponentActivity
            MochiTheme { PermissionSetupDialog(listOf(SetupPermission.PLAYER, SetupPermission.APP_CONTROL), onDismiss = {}) }
        }
        compose.onNodeWithTag("permission-more").performClick()
        compose.onNode(hasText("Enable") and hasAnyAncestor(hasTestTag("permission-PLAYER"))).performClick()
        compose.onNodeWithText("Uses notification access for music, not message contents. Track details may reach your AI.").assertIsDisplayed()
        assertNull(shadowOf(activity).nextStartedActivity)
        compose.onNodeWithText("Open settings").performClick()
        val started = shadowOf(activity).nextStartedActivityForResult
        assertEquals(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS, started.intent.action)
        compose.runOnIdle { activity.activityResultRegistry.dispatchResult(started.requestCode, Activity.RESULT_CANCELED, null) }
        compose.onNode(hasText("Enable") and hasAnyAncestor(hasTestTag("permission-APP_CONTROL"))).performClick()
        compose.onNodeWithText("Uses accessibility for selected apps. Screen text may reach your AI.").assertIsDisplayed()
        compose.onNodeWithText("Open settings").performClick()
        assertEquals(Settings.ACTION_ACCESSIBILITY_SETTINGS, shadowOf(activity).nextStartedActivityForResult.intent.action)
    }

    @Test fun `notification location and camera request only their own runtime permission and refresh grants`() {
        Locale.setDefault(Locale.ENGLISH)
        val app = ApplicationProvider.getApplicationContext<Application>()
        val notifications = shadowOf(app.getSystemService(android.app.NotificationManager::class.java))
        notifications.setNotificationsEnabled(false)
        val names = mapOf(
            SetupPermission.NOTIFICATIONS to Manifest.permission.POST_NOTIFICATIONS,
            SetupPermission.LOCATION to Manifest.permission.ACCESS_COARSE_LOCATION,
            SetupPermission.CAMERA to Manifest.permission.CAMERA,
        )
        lateinit var activity: ComponentActivity
        compose.setContent {
            activity = LocalActivity.current as ComponentActivity
            MochiTheme { PermissionSetupDialog(names.keys.toList(), onDismiss = {}) }
        }
        for ((permission, name) in names) {
            compose.onNode(hasText("Enable") and hasAnyAncestor(hasTestTag("permission-${permission.name}"))).performClick()
            val request = shadowOf(activity).lastRequestedPermission
            assertEquals(listOf(name), request.requestedPermissions.toList())
            compose.runOnIdle {
                shadowOf(app).grantPermissions(name)
                if (permission == SetupPermission.NOTIFICATIONS) notifications.setNotificationsEnabled(true)
                assertTrue("Android grant for $name", setupPermissionGranted(activity, permission))
                deliverPermissionResult(activity, true)
            }
            compose.onNode(hasText("Allowed") and hasAnyAncestor(hasTestTag("permission-${permission.name}")))
                .performScrollTo().assertIsDisplayed()
        }
    }

    @Test @Config(sdk = [29]) fun `older Android already supports exact reminders and notification settings instead of runtime grant`() {
        val context = ApplicationProvider.getApplicationContext<Application>()
        assertTrue(setupPermissionGranted(context, SetupPermission.REMINDERS))
        assertEquals(Settings.ACTION_APP_NOTIFICATION_SETTINGS, setupPermissionIntent(context, SetupPermission.REMINDERS).action)
        Locale.setDefault(Locale.ENGLISH)
        shadowOf(context.getSystemService(android.app.NotificationManager::class.java)).setNotificationsEnabled(false)
        lateinit var activity: ComponentActivity
        compose.setContent {
            activity = LocalActivity.current as ComponentActivity
            MochiTheme { PermissionSetupDialog(listOf(SetupPermission.NOTIFICATIONS), onDismiss = {}) }
        }
        compose.onNodeWithText("Enable").performClick()
        assertEquals(Settings.ACTION_APP_NOTIFICATION_SETTINGS, shadowOf(activity).nextStartedActivityForResult.intent.action)
        assertNull(shadowOf(activity).lastRequestedPermission)
    }

    private fun deliverPermissionResult(activity: ComponentActivity, granted: Boolean) {
        val request = shadowOf(activity).lastRequestedPermission
        // Android's dispatcher also clears the guard against concurrent permission requests.
        shadowOf(activity).internalCallDispatchActivityResult("@android:requestPermissions:", request.requestCode, Activity.RESULT_OK,
            Intent().putExtra("android.content.pm.extra.REQUEST_PERMISSIONS_NAMES", request.requestedPermissions)
                .putExtra("android.content.pm.extra.REQUEST_PERMISSIONS_RESULTS",
                    intArrayOf(if (granted) PackageManager.PERMISSION_GRANTED else PackageManager.PERMISSION_DENIED)))
    }
}
