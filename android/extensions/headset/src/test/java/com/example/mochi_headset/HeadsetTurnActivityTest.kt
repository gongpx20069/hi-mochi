package com.example.mochi_headset

import android.app.Application
import android.app.Instrumentation
import android.app.KeyguardManager
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.content.pm.ApplicationInfo
import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import android.content.pm.Signature
import android.content.res.Configuration
import android.os.Build
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.os.Looper
import com.google.common.collect.ImmutableList
import java.time.Duration
import java.util.concurrent.Executor
import org.robolectric.shadows.AudioDeviceInfoBuilder
import org.robolectric.util.ReflectionHelpers
import android.provider.Settings
import android.view.WindowManager
import android.view.Gravity
import androidx.test.core.app.ApplicationProvider
import com.example.mochi_extension.HeadsetContract
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.Implements
import org.robolectric.shadows.ShadowInstrumentation

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [26, 33, 35], application = Application::class)
class HeadsetTurnActivityTest {
    @Implements(Instrumentation::class)
    class NeverConnectingInstrumentation : ShadowInstrumentation() {
        companion object { var bound = 0; var unbound = 0 }
        override fun bindService(intent: Intent, flags: Int, executor: Executor?, connection: ServiceConnection): Boolean =
            bindService(intent, connection, flags)
        override fun bindService(intent: Intent, connection: ServiceConnection, flags: Int): Boolean { bound++; return true }
        override fun unbindService(connection: ServiceConnection) { unbound++ }
    }

    private val context: Context = ApplicationProvider.getApplicationContext()

    @Before
    @Suppress("DEPRECATION")
    fun setUp() {
        for (name in listOf(HeadsetContract.HOST, HeadsetContract.PACKAGE)) {
            val info = if (name == HeadsetContract.PACKAGE) {
                context.packageManager.getPackageInfo(name, PackageManager.GET_ACTIVITIES)
            } else PackageInfo()
            shadowOf(context.packageManager).installPackage(info.apply {
                packageName = name
                applicationInfo = (applicationInfo ?: ApplicationInfo()).apply { packageName = name }
                signatures = arrayOf(Signature("host".toByteArray()))
            })
        }
        val modern = Build.VERSION.SDK_INT >= 31
        Settings.Secure.putString(context.contentResolver, if (modern) "voice_interaction_service" else "assistant",
            "${HeadsetContract.PACKAGE}/com.example.mochi_headset.${if (modern) "HeadsetAssistant" else "LegacyAssistActivity"}")
        shadowOf(context.getSystemService(KeyguardManager::class.java)).setIsDeviceLocked(true)
    }

    @Test
    @Config(sdk = [33], shadows = [NeverConnectingInstrumentation::class])
    fun `connection timeout closes the keep-screen-on panel and releases its binding`() {
        NeverConnectingInstrumentation.unbound = 0
        NeverConnectingInstrumentation.bound = 0
        val output = AudioDeviceInfoBuilder.newBuilder().setType(AudioDeviceInfo.TYPE_BLUETOOTH_A2DP).build()
        val port = ReflectionHelpers.getField<Any>(output, "mPort")
        ReflectionHelpers.setField(ReflectionHelpers.getField<Any>(port, "mHandle"), "mId", 1)
        Robolectric.buildActivity(HeadsetTurnActivity::class.java).use { controller ->
            val activity = controller.create().get()
            shadowOf(activity.getSystemService(AudioManager::class.java))
                .setAudioDevicesForAttributes(headsetPlaybackAttributes(), ImmutableList.of(output))
            controller.start().resume().visible()
            shadowOf(Looper.getMainLooper()).idle()
            assertEquals(1, NeverConnectingInstrumentation.bound)
            assertFalse(activity.isFinishing)
            shadowOf(Looper.getMainLooper()).idleFor(Duration.ofSeconds(11))
            assertTrue(activity.isFinishing)
            assertEquals(1, NeverConnectingInstrumentation.unbound)
        }

    }

    @Test
    @Suppress("DEPRECATION")
    fun `voice window can appear over keyguard without unlocking or allowing screenshots`() {
        Robolectric.buildActivity(HeadsetTurnActivity::class.java).use { controller ->
            val activity = controller.create().get()
            assertTrue(activity.window.attributes.flags and WindowManager.LayoutParams.FLAG_SECURE != 0)
            if (Build.VERSION.SDK_INT >= 27) {
                assertTrue(shadowOf(activity).showWhenLocked)
                assertTrue(shadowOf(activity).turnScreenOn)
            } else {
                assertTrue(activity.window.attributes.flags and WindowManager.LayoutParams.FLAG_SHOW_WHEN_LOCKED != 0)
                assertTrue(activity.window.attributes.flags and WindowManager.LayoutParams.FLAG_TURN_SCREEN_ON != 0)
            }
            assertTrue(context.getSystemService(KeyguardManager::class.java).isDeviceLocked)
            assertEquals(Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL, activity.window.attributes.gravity)
            assertEquals(WindowManager.LayoutParams.WRAP_CONTENT, activity.window.attributes.height)
        }
    }

    @Test
    @Config(sdk = [33], shadows = [HeadsetVoiceSessionTest.Binding::class])
    fun `browser waiting survives phone takeover and a repeated lockscreen intent reconnects`() {
        val remote = HeadsetVoiceSessionTest.BrowserRemote()
        HeadsetVoiceSessionTest.Binding.remote = remote
        HeadsetVoiceSessionTest.Binding.bound = 0
        HeadsetVoiceSessionTest.Binding.unbound = 0
        val output = AudioDeviceInfoBuilder.newBuilder().setType(AudioDeviceInfo.TYPE_BLUETOOTH_A2DP).build()
        val port = ReflectionHelpers.getField<Any>(output, "mPort")
        ReflectionHelpers.setField(ReflectionHelpers.getField<Any>(port, "mHandle"), "mId", 1)
        Robolectric.buildActivity(HeadsetTurnActivity::class.java).use { controller ->
            val activity = controller.create().get()
            shadowOf(activity.getSystemService(AudioManager::class.java)).apply {
                setOutputDevices(listOf(output))
                setAudioDevicesForAttributes(headsetPlaybackAttributes(), ImmutableList.of(output))
            }
            controller.start().resume().visible()
            shadowOf(Looper.getMainLooper()).idle()
            assertEquals(1, HeadsetVoiceSessionTest.Binding.bound)
            controller.pause()
            assertFalse(activity.isFinishing)
            controller.newIntent(Intent(activity, HeadsetTurnActivity::class.java))
            controller.resume()
            shadowOf(Looper.getMainLooper()).idle()
            assertEquals(2, HeadsetVoiceSessionTest.Binding.bound)
            assertEquals(1, HeadsetVoiceSessionTest.Binding.unbound)
            assertFalse(activity.isFinishing)
        }
    }

    @Test fun `unselected extension cannot open a private voice window`() {
        Settings.Secure.putString(context.contentResolver, "voice_interaction_service", "")
        Settings.Secure.putString(context.contentResolver, "assistant", "")
        Robolectric.buildActivity(HeadsetTurnActivity::class.java).use { controller ->
            val activity = controller.create().get()
            assertTrue(activity.isFinishing)
            assertEquals(null, shadowOf(activity).lastRequestedPermission)
        }
    }

    @Test
    @Config(sdk = [33], shadows = [HeadsetVoiceSessionTest.Binding::class])
    fun `browser takeover and later lockscreen wake preserve the pending final reply`() {
        val remote = HeadsetVoiceSessionTest.BrowserRemote()
        HeadsetVoiceSessionTest.Binding.remote = remote
        HeadsetVoiceSessionTest.Binding.bound = 0
        HeadsetVoiceSessionTest.Binding.unbound = 0
        val output = AudioDeviceInfoBuilder.newBuilder().setType(AudioDeviceInfo.TYPE_BLUETOOTH_A2DP).build()
        val port = ReflectionHelpers.getField<Any>(output, "mPort")
        ReflectionHelpers.setField(ReflectionHelpers.getField<Any>(port, "mHandle"), "mId", 1)
        Robolectric.buildActivity(HeadsetTurnActivity::class.java).use { controller ->
            val activity = controller.create().get()
            shadowOf(activity.getSystemService(AudioManager::class.java)).apply {
                setOutputDevices(listOf(output))
                setAudioDevicesForAttributes(headsetPlaybackAttributes(), ImmutableList.of(output))
            }
            controller.start().resume().visible()
            shadowOf(Looper.getMainLooper()).idle()
            remote.enterBrowser()
            shadowOf(Looper.getMainLooper()).idle()
            controller.pause()
            assertFalse(activity.isFinishing)
            remote.completeBrowser()
            controller.newIntent(Intent(activity, HeadsetTurnActivity::class.java))
            controller.resume()
            shadowOf(Looper.getMainLooper()).idle()
            assertEquals(1, HeadsetVoiceSessionTest.Binding.bound)
            assertEquals(0, HeadsetVoiceSessionTest.Binding.unbound)
            remote.reply()
            shadowOf(Looper.getMainLooper()).idle()
            assertEquals(listOf("Original reply"), remote.spoken)
            assertEquals(1, HeadsetVoiceSessionTest.Binding.unbound)
            assertTrue(activity.isFinishing)
        }
    }

    @Test fun `rotation keeps the current voice window instead of recreating and ending it`() {
        Robolectric.buildActivity(HeadsetTurnActivity::class.java).use { controller ->
            val activity = controller.create().get()
            val configuration = Configuration(activity.resources.configuration).apply {
                orientation = if (orientation == Configuration.ORIENTATION_LANDSCAPE) {
                    Configuration.ORIENTATION_PORTRAIT
                } else {
                    Configuration.ORIENTATION_LANDSCAPE
                }
                val width = screenWidthDp
                screenWidthDp = screenHeightDp
                screenHeightDp = width
            }
            controller.configurationChange(configuration)
            assertSame(activity, controller.get())
            assertFalse(activity.isFinishing)
        }
    }
}
