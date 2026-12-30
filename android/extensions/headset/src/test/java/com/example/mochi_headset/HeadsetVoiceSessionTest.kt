package com.example.mochi_headset

import android.app.Application
import android.app.Instrumentation
import android.app.KeyguardManager
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.content.pm.ApplicationInfo
import android.content.pm.PackageInfo
import android.content.pm.Signature
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.os.Looper
import android.os.Bundle
import android.provider.Settings
import android.service.voice.VoiceInteractionSession
import androidx.test.core.app.ApplicationProvider
import com.example.mochi_extension.HeadsetContract
import com.google.common.collect.ImmutableList
import java.time.Duration
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.Implements
import org.robolectric.shadows.AudioDeviceInfoBuilder
import org.robolectric.shadows.ShadowInstrumentation
import org.robolectric.util.ReflectionHelpers
import org.robolectric.util.ReflectionHelpers.ClassParameter

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33, 35], application = Application::class, shadows = [HeadsetVoiceSessionTest.Binding::class])
class HeadsetVoiceSessionTest {
    @Implements(Instrumentation::class)
    class Binding : ShadowInstrumentation() {
        companion object { var bound = 0; var unbound = 0 }
        override fun bindService(intent: Intent, connection: ServiceConnection, flags: Int): Boolean { bound++; return true }
        override fun unbindService(connection: ServiceConnection) { unbound++ }
    }

    private val context: Context = ApplicationProvider.getApplicationContext()

    @Before
    @Suppress("DEPRECATION")
    fun setUp() {
        Binding.bound = 0
        Binding.unbound = 0
        for (name in listOf(HeadsetContract.HOST, HeadsetContract.PACKAGE)) {
            shadowOf(context.packageManager).installPackage(PackageInfo().apply {
                packageName = name
                applicationInfo = ApplicationInfo().apply { packageName = name }
                signatures = arrayOf(Signature("host".toByteArray()))
            })
        }
        Settings.Secure.putString(context.contentResolver, "voice_interaction_service",
            "${HeadsetContract.PACKAGE}/com.example.mochi_headset.HeadsetAssistant")
        val output = AudioDeviceInfoBuilder.newBuilder().setType(AudioDeviceInfo.TYPE_BLUETOOTH_A2DP).build()
        val port = ReflectionHelpers.getField<Any>(output, "mPort")
        ReflectionHelpers.setField(ReflectionHelpers.getField<Any>(port, "mHandle"), "mId", 1)
        shadowOf(context.getSystemService(AudioManager::class.java)).apply {
            setOutputDevices(listOf(output))
            setAudioDevicesForAttributes(headsetPlaybackAttributes(), ImmutableList.of(output))
        }
        shadowOf(context.getSystemService(KeyguardManager::class.java)).apply {
            setIsDeviceLocked(false)
            setKeyguardLocked(false)
        }
    }

    @Test fun `unlocked assistant adds no window and app navigation does not end the voice turn`() {
        withSession { session ->
            showGesture(session)
            shadowOf(Looper.getMainLooper()).idle()
            assertFalse(shadowOf(session).isUiEnabled)
            assertFalse(shadowOf(session).isWindowShowing)
            assertNull(shadowOf(session).lastAssistantActivityIntent)
            assertEquals(1, Binding.bound)
            session.onTaskStarted(Intent(), 42)
            session.onTaskFinished(Intent(), 42)
            assertFalse(shadowOf(session).isFinishing)
            assertEquals(0, Binding.unbound)
            session.onHide()
            shadowOf(Looper.getMainLooper()).idle()
            assertEquals(1, Binding.unbound)
        }
    }

    @Test fun `a locked gesture retains the private lockscreen activity without starting overlay audio`() {
        shadowOf(context.getSystemService(KeyguardManager::class.java)).setIsDeviceLocked(true)
        withSession { session ->
            showGesture(session)
            shadowOf(Looper.getMainLooper()).idle()
            assertFalse(shadowOf(session).isUiEnabled)
            assertEquals(HeadsetContract.turn, requireNotNull(shadowOf(session).lastAssistantActivityIntent).component)
            assertEquals(0, Binding.bound)
            assertTrue(shadowOf(session).isFinishing)
        }
    }

    @Test fun `unresponsive host closes the overlay and releases the binding`() {
        withSession { session ->
            showGesture(session)
            shadowOf(Looper.getMainLooper()).idle()
            assertEquals(1, Binding.bound)
            shadowOf(Looper.getMainLooper()).idleFor(Duration.ofSeconds(11))
            assertTrue(shadowOf(session).isFinishing)
            assertEquals(1, Binding.unbound)
        }
    }

    @Test fun `application initiated assistant requests cannot silently start recording`() {
        withSession { session ->
            session.show(null, VoiceInteractionSession.SHOW_SOURCE_APPLICATION)
            shadowOf(Looper.getMainLooper()).idle()
            assertEquals(0, Binding.bound)
            assertTrue(shadowOf(session).isFinishing)
        }
    }

    private fun withSession(block: (HeadsetVoiceSession) -> Unit) {
        val session = HeadsetVoiceSession(context)
        shadowOf(session).create()
        val outputs = context.getSystemService(AudioManager::class.java).getDevices(AudioManager.GET_DEVICES_OUTPUTS).toList()
        shadowOf(session.context.getSystemService(AudioManager::class.java)).apply {
            setOutputDevices(outputs)
            setAudioDevicesForAttributes(headsetPlaybackAttributes(), ImmutableList.copyOf(outputs))
        }
        val keyguard = context.getSystemService(KeyguardManager::class.java)
        shadowOf(session.context.getSystemService(KeyguardManager::class.java)).apply {
            setIsDeviceLocked(keyguard.isDeviceLocked)
            setKeyguardLocked(keyguard.isKeyguardLocked)
        }
        try { block(session) } finally {
            session.onDestroy()
            shadowOf(Looper.getMainLooper()).idle()
        }
    }

    private fun showGesture(session: HeadsetVoiceSession) {
        // Deliver the system callback; public show() is an application-initiated request.
        ReflectionHelpers.callInstanceMethod<Unit>(session, "doShow",
            ClassParameter.from(Bundle::class.java, null),
            ClassParameter.from(Int::class.javaPrimitiveType, VoiceInteractionSession.SHOW_SOURCE_ASSIST_GESTURE),
            ClassParameter.from(Class.forName("com.android.internal.app.IVoiceInteractionSessionShowCallback"), null))
    }
}
