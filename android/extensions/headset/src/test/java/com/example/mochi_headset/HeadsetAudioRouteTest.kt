package com.example.mochi_headset

import android.app.Application
import android.content.Context
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.os.Looper
import androidx.test.core.app.ApplicationProvider
import com.google.common.collect.ImmutableList
import com.example.mochi_extension.VoiceSessionContract as Contract
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertFalse
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.Implementation
import org.robolectric.annotation.Implements
import org.robolectric.shadow.api.Shadow
import org.robolectric.shadows.AudioDeviceInfoBuilder
import org.robolectric.shadows.ShadowAudioManager
import org.robolectric.util.ReflectionHelpers

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33], application = Application::class)
class HeadsetAudioRouteTest {
    private val context: Context = ApplicationProvider.getApplicationContext()
    private val audio = context.getSystemService(AudioManager::class.java)
    private val playback = device(AudioDeviceInfo.TYPE_BLUETOOTH_A2DP, 1, "12:34:56:78:9A:BC")

    @Test
    @Config(shadows = [ConnectingAudioManager::class])
    fun `initial SCO setup beyond four seconds still acknowledges on the first turn`() = runTest {
        val microphone = device(AudioDeviceInfo.TYPE_BLUETOOTH_SCO, 2, "")
        configure(microphone)
        val manager = Shadow.extract<ConnectingAudioManager>(audio)
        val calls = mutableListOf<Int>()
        launch { delay(4_200); manager.connected = true }
        HeadsetAudioRoute(context) {}.use { route ->
            val voice = VoiceSession { operation, _ ->
                calls += operation
                if (operation == Contract.ACKNOWLEDGE) assertSame(microphone, audio.communicationDevice)
                ""
            }
            assertNull(runHeadsetTurn(voice, route) {})
            assertEquals(listOf(Contract.PREPARE, Contract.ACKNOWLEDGE, Contract.LISTEN), calls)
            assertTrue(testScheduler.currentTime in 4_200..4_300)
            assertNull(audio.communicationDevice)
        }
    }

    @Test
    @Config(shadows = [ConnectingAudioManager::class])
    fun `unready SCO still times out and releases without acknowledging`() = runTest {
        configure(device(AudioDeviceInfo.TYPE_BLUETOOTH_SCO, 2, ""))
        val calls = mutableListOf<Int>()
        HeadsetAudioRoute(context) {}.use { route ->
            val voice = VoiceSession { operation, _ -> calls += operation; "" }
            assertEquals(R.string.turn_microphone, runHeadsetTurn(voice, route) {})
            assertEquals(listOf(Contract.PREPARE), calls)
            assertEquals(10_000L, testScheduler.currentTime)
            Shadow.extract<ConnectingAudioManager>(audio).connected = true
            assertNull(audio.communicationDevice)
        }
    }

    @Test fun `zero address SCO connects and releases instead of rejecting the headset`() = runTest {
        val microphone = device(AudioDeviceInfo.TYPE_BLUETOOTH_SCO, 2, "00:00:00:00:00:00")
        configure(microphone)
        HeadsetAudioRoute(context) {}.use { route ->
            assertEquals(playback.id, route.options.outputDeviceId)
            assertEquals(microphone.id, route.options.cueOutputDeviceId)
            assertTrue(route.acquireInput())
            assertSame(microphone, audio.communicationDevice)
            route.releaseInput()
            assertNull(audio.communicationDevice)
            assertTrue(route.canPlay())
        }
    }

    @Test
    @Config(sdk = [26])
    @Suppress("DEPRECATION")
    fun `legacy Bluetooth selects SCO for cue without changing the reply output`() = runTest {
        shadowOf(context as Application).grantPermissions("${context.packageName}.DYNAMIC_RECEIVER_NOT_EXPORTED_PERMISSION")
        val communication = device(AudioDeviceInfo.TYPE_BLUETOOTH_SCO, 2, "12:34:56:78:9A:BC")
        shadowOf(audio).setOutputDevices(listOf(playback, communication))
        shadowOf(audio).setIsBluetoothScoAvailableOffCall(true)
        audio.isBluetoothScoOn = true
        HeadsetAudioRoute(context) {}.use { route ->
            assertEquals(playback.id, route.options.outputDeviceId)
            assertEquals(communication.id, route.options.cueOutputDeviceId)
            assertTrue(route.acquireInput())
            route.releaseInput()
            assertTrue(route.canPlay())
        }
    }

    @Test fun `known different headset and ambiguous placeholder routes cannot open input`() = runTest {
        configure(device(AudioDeviceInfo.TYPE_BLUETOOTH_SCO, 2, "12:34:56:78:9A:BD"))
        HeadsetAudioRoute(context) {}.use { assertFalse(it.acquireInput()) }
        assertNull(audio.communicationDevice)
        configure(
            device(AudioDeviceInfo.TYPE_BLUETOOTH_SCO, 2, "00:00:00:00:00:00"),
            device(AudioDeviceInfo.TYPE_BLUETOOTH_SCO, 3, ""),
        )
        HeadsetAudioRoute(context) {}.use { assertFalse(it.acquireInput()) }
        assertNull(audio.communicationDevice)
    }

    @Test fun `wired input keeps cue and reply on the existing media output`() = runTest {
        val wired = device(AudioDeviceInfo.TYPE_WIRED_HEADSET, 4, "")
        shadowOf(audio).setAudioDevicesForAttributes(headsetPlaybackAttributes(), ImmutableList.of(wired))
        shadowOf(audio).setInputDevices(listOf(wired))
        HeadsetAudioRoute(context) {}.use { route ->
            assertEquals(wired.id, route.options.outputDeviceId)
            assertNull(route.options.cueOutputDeviceId)
            assertTrue(route.acquireInput())
            assertNull(audio.communicationDevice)
        }
    }

    @Test fun `waiting and pre-reply routing rejects disconnected and still-connected inactive outputs`() {
        for (type in listOf(AudioDeviceInfo.TYPE_WIRED_HEADSET, AudioDeviceInfo.TYPE_BLUETOOTH_A2DP)) {
            val output = device(type, 1, "")
            val manager = shadowOf(audio)
            manager.addOutputDevice(output, true)
            manager.setAudioDevicesForAttributes(headsetPlaybackAttributes(), ImmutableList.of(output))
            var lost = 0
            HeadsetAudioRoute(context) { lost++ }.use { route ->
                assertTrue(route.canPlay())
                manager.setAudioDevicesForAttributes(headsetPlaybackAttributes(),
                    ImmutableList.of(device(AudioDeviceInfo.TYPE_BUILTIN_SPEAKER, 3, "")))
                assertFalse(route.canPlay())
                manager.setAudioDevicesForAttributes(headsetPlaybackAttributes(), ImmutableList.of(output))
                manager.removeOutputDevice(output, true)
                shadowOf(Looper.getMainLooper()).idle()
                assertEquals(1, lost)
            }
        }
    }

    @Test fun `Bluetooth addresses compare without case sensitivity`() = runTest {
        val microphone = device(AudioDeviceInfo.TYPE_BLUETOOTH_SCO, 2, "12:34:56:78:9a:bc")
        configure(microphone)
        HeadsetAudioRoute(context) {}.use { assertTrue(it.acquireInput()) }
        assertNull(audio.communicationDevice)
    }

    private fun configure(vararg microphones: AudioDeviceInfo) {
        shadowOf(audio).setAudioDevicesForAttributes(headsetPlaybackAttributes(), ImmutableList.of(playback))
        shadowOf(audio).setAvailableCommunicationDevices(microphones.toList())
    }

    private fun device(type: Int, id: Int, address: String): AudioDeviceInfo {
        val device = AudioDeviceInfoBuilder.newBuilder().setType(type).build()
        val port = ReflectionHelpers.getField<Any>(device, "mPort")
        ReflectionHelpers.setField(port, "mAddress", address)
        ReflectionHelpers.setField(ReflectionHelpers.getField<Any>(port, "mHandle"), "mId", id)
        return device
    }

    @Implements(AudioManager::class)
    class ConnectingAudioManager : ShadowAudioManager() {
        var connected = false

        @Implementation(minSdk = 31)
        public override fun getCommunicationDevice(): AudioDeviceInfo? =
            if (connected) super.getCommunicationDevice() else null
    }
}
