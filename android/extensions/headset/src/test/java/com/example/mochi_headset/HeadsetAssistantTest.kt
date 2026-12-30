package com.example.mochi_headset

import android.app.KeyguardManager
import android.app.Application
import android.content.Context
import android.content.pm.ApplicationInfo
import android.content.pm.PackageInfo
import android.content.pm.Signature
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.provider.Settings
import androidx.test.core.app.ApplicationProvider
import com.example.mochi_extension.HeadsetContract
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.AudioDeviceInfoBuilder
import org.robolectric.shadows.ShadowToast

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33, 35])
class HeadsetAssistantTest {
    private val context: Context = ApplicationProvider.getApplicationContext()

    @Before
    @Suppress("DEPRECATION")
    fun setUp() {
        shadowOf(ApplicationProvider.getApplicationContext<Application>())
            .declareComponentUnbindable(com.example.mochi_extension.VoiceSessionContract.service)
        for (name in listOf(HeadsetContract.HOST, HeadsetContract.PACKAGE)) {
            shadowOf(context.packageManager).installPackage(PackageInfo().apply {
                packageName = name
                applicationInfo = ApplicationInfo().apply { packageName = name }
                signatures = arrayOf(Signature("host".toByteArray()))
            })
        }
        Settings.Secure.putString(context.contentResolver, "voice_interaction_service",
            "${HeadsetContract.PACKAGE}/com.example.mochi_headset.HeadsetAssistant")
        shadowOf(context.getSystemService(AudioManager::class.java)).setOutputDevices(
            listOf(AudioDeviceInfoBuilder.newBuilder().setType(AudioDeviceInfo.TYPE_BLUETOOTH_A2DP).build()),
        )
        shadowOf(context.getSystemService(KeyguardManager::class.java)).setIsDeviceLocked(true)
    }

    @After fun cleanUp() { GestureTest.onGesture = null }

    @Test fun `real assistant entry hands off while the device remains locked`() {
        Robolectric.buildActivity(BluetoothCommandActivity::class.java).use { controller ->
            val activity = controller.create().get()
            assertEquals(HeadsetContract.turn, shadowOf(activity).nextStartedActivity.component)
            assertEquals(true, context.getSystemService(KeyguardManager::class.java).isDeviceLocked)
        }
    }

    @Test fun `setup test confirms the gesture without opening a voice turn`() {
        var received = 0
        GestureTest.onGesture = { received++ }
        Robolectric.buildActivity(BluetoothCommandActivity::class.java).use { controller ->
            val activity = controller.create().get()
            assertEquals(1, received)
            assertNull(shadowOf(activity).nextStartedActivity)
        }
    }

    @Test fun `unlocked Bluetooth command requests the existing assistant session without opening an activity`() {
        shadowOf(context.getSystemService(KeyguardManager::class.java)).apply {
            setIsDeviceLocked(false)
            setKeyguardLocked(false)
        }
        val service = Robolectric.buildService(HeadsetAssistant::class.java).create()
        try {
            service.get().onReady()
            Robolectric.buildActivity(BluetoothCommandActivity::class.java).use { controller ->
                val activity = controller.create().get()
                assertNull(shadowOf(activity).nextStartedActivity)
                assertEquals(true, requireNotNull(shadowOf(service.get()).lastSessionBundle).getBoolean(HeadsetAssistant.HEADSET_GESTURE))
            }
        } finally { service.destroy() }
    }

    @Test fun `locked entry still requires the selected assistant and a headset`() {
        Settings.Secure.putString(context.contentResolver, "voice_interaction_service", "")
        Robolectric.buildActivity(BluetoothCommandActivity::class.java).use { controller ->
            assertNull(shadowOf(controller.create().get()).nextStartedActivity)
            assertEquals(context.getString(R.string.assistant_hint), ShadowToast.getTextOfLatestToast())
        }
        Settings.Secure.putString(context.contentResolver, "voice_interaction_service",
            "${HeadsetContract.PACKAGE}/com.example.mochi_headset.HeadsetAssistant")
        shadowOf(context.getSystemService(AudioManager::class.java)).setOutputDevices(emptyList())
        Robolectric.buildActivity(BluetoothCommandActivity::class.java).use { controller ->
            assertNull(shadowOf(controller.create().get()).nextStartedActivity)
        }
    }
}
