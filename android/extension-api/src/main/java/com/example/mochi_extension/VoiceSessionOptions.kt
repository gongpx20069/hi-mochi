package com.example.mochi_extension

data class VoiceSessionOptions(
    val outputDeviceId: Int,
    val inputDeviceTypes: List<Int>,
    val pauseOtherAudio: Boolean,
    val cueOutputDeviceId: Int? = null,
) {
    init {
        require(outputDeviceId > 0)
        require(cueOutputDeviceId == null || cueOutputDeviceId > 0)
        require(inputDeviceTypes.isNotEmpty() && inputDeviceTypes.size <= 8 && inputDeviceTypes.all { it in 1..32 })
    }

    companion object { const val VERSION = 4 }
}
