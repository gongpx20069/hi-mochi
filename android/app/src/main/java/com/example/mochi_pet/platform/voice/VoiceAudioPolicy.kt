package com.example.mochi_pet.platform.voice

internal data class VoiceAudioPolicy(
    val outputDeviceId: Int? = null,
    val inputDeviceTypes: Set<Int> = emptySet(),
    val pauseOtherAudio: Boolean = false,
    val enableBriefing: Boolean = true,
    val cueOutputDeviceId: Int? = null,
)
