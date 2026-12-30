package com.example.mochi_extension

import android.media.AudioDeviceInfo
import org.junit.Assert.assertThrows
import org.junit.Test

class VoiceSessionOptionsTest {
    @Test fun `explicit cue output rejects invalid device identifiers`() {
        for (id in listOf(0, -1)) {
            assertThrows(IllegalArgumentException::class.java) {
                VoiceSessionOptions(1, listOf(AudioDeviceInfo.TYPE_BLUETOOTH_SCO), true, cueOutputDeviceId = id)
            }
        }
    }
}
