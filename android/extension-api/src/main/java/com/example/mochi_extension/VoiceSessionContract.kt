package com.example.mochi_extension

import android.content.ComponentName

object VoiceSessionContract {
    val service = ComponentName(HeadsetContract.HOST, "${HeadsetContract.HOST}.platform.voice.VoiceSessionService")
    const val PREPARE = 0
    const val ACKNOWLEDGE = 1
    const val LISTEN = 2
    const val REPLY = 3
    const val SPEAK = 4
    const val ENTRY_CHANGED = 5
    const val OK = 0
    const val FAILED = 1
    const val MICROPHONE_PERMISSION = 2
    const val PROVIDER_REQUIRED = 3
    const val BUSY = 4
    const val TIMED_OUT = 5
    const val MAX_TEXT_CHARS = 32_768
}
