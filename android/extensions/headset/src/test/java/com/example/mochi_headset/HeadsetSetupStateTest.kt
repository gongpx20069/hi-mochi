package com.example.mochi_headset

import org.junit.Assert.assertEquals
import org.junit.Test

class HeadsetSetupStateTest {
    @Test fun `next action follows real prerequisites including permissions`() {
        val disconnected = HeadsetSetupState(lockscreen = PermissionState.DENIED)
        assertEquals(SetupAction.CONNECT, disconnected.next)
        assertEquals(4, disconnected.missing)
        val connected = disconnected.copy(deviceName = "Headset")
        assertEquals(SetupAction.ASSISTANT, connected.next)
        val selected = connected.copy(selected = true)
        assertEquals(SetupAction.MICROPHONE, selected.next)
        val microphone = selected.copy(microphone = true)
        assertEquals(SetupAction.LOCKSCREEN, microphone.next)
        assertEquals(SetupAction.TEST, microphone.copy(lockscreen = PermissionState.GRANTED).next)
        assertEquals(0, microphone.copy(lockscreen = PermissionState.NOT_REQUIRED).missing)
    }
}
