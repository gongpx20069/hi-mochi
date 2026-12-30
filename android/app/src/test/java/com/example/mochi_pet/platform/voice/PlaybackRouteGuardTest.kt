package com.example.mochi_pet.platform.voice

import android.media.AudioDeviceInfo
import android.media.AudioRouting
import android.os.Handler
import kotlinx.coroutines.test.runTest
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.shadows.AudioDeviceInfoBuilder
import org.robolectric.util.ReflectionHelpers

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [26, 33], application = android.app.Application::class)
class PlaybackRouteGuardTest {
    @Test fun `unconfirmed and wrong outputs never unmute`() = runTest {
        for (device in listOf(null, device(AudioDeviceInfo.TYPE_BUILTIN_SPEAKER, 2))) {
            val routing = Route(device)
            var muted = false
            PlaybackRouteGuard(routing, 1) { muted = true }.use { guard ->
                assertTrue(muted)
                try { guard.confirm(); fail("Unknown or different route was accepted") }
                catch (_: SpeechSynthesisException) { }
                assertThrows(SpeechSynthesisException::class.java) { guard.unmute { muted = false } }
                assertTrue(muted)
            }
            assertNull(routing.listener)
        }
    }

    @Test fun `disconnect or output switch mutes both wired and Bluetooth playback and cannot revive it`() = runTest {
        for (type in listOf(AudioDeviceInfo.TYPE_BLUETOOTH_A2DP, AudioDeviceInfo.TYPE_WIRED_HEADSET)) {
            for (replacement in listOf(null, device(AudioDeviceInfo.TYPE_BUILTIN_SPEAKER, 2))) {
                val original = device(type, 1)
                val routing = Route(original)
                var muted = true
                PlaybackRouteGuard(routing, 1) { muted = true }.use { guard ->
                    guard.confirm()
                    guard.unmute { muted = false }
                    assertFalse(muted)
                    routing.current = replacement
                    routing.listener!!.onRoutingChanged(routing)
                    assertTrue(muted)
                    routing.current = original
                    assertThrows(SpeechSynthesisException::class.java) { guard.checkRoute() }
                }
                assertNull(routing.listener)
            }
        }
    }

    @Test fun `route change before playback and without callback fails closed`() = runTest {
        val routing = Route(device(AudioDeviceInfo.TYPE_WIRED_HEADSET, 1))
        var muted = true
        PlaybackRouteGuard(routing, 1) { muted = true }.use { guard ->
            guard.confirm()
            routing.current = device(AudioDeviceInfo.TYPE_BUILTIN_SPEAKER, 2)
            assertThrows(SpeechSynthesisException::class.java) { guard.unmute { muted = false } }
            assertTrue(muted)
        }
    }

    private class Route(var current: AudioDeviceInfo?) : AudioRouting {
        var listener: AudioRouting.OnRoutingChangedListener? = null
        override fun getRoutedDevice() = current
        override fun getPreferredDevice(): AudioDeviceInfo? = null
        override fun setPreferredDevice(device: AudioDeviceInfo?) = false
        override fun addOnRoutingChangedListener(listener: AudioRouting.OnRoutingChangedListener, handler: Handler?) { this.listener = listener }
        override fun removeOnRoutingChangedListener(listener: AudioRouting.OnRoutingChangedListener) { this.listener = null }
    }

    private fun device(type: Int, id: Int): AudioDeviceInfo {
        val device = AudioDeviceInfoBuilder.newBuilder().setType(type).build()
        val port = ReflectionHelpers.getField<Any>(device, "mPort")
        ReflectionHelpers.setField(ReflectionHelpers.getField<Any>(port, "mHandle"), "mId", id)
        return device
    }
}
