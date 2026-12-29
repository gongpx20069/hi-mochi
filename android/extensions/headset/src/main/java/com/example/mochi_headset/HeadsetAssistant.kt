package com.example.mochi_headset

import android.app.Activity
import android.app.KeyguardManager
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.media.AudioManager
import android.os.Bundle
import android.service.voice.VoiceInteractionService
import android.service.voice.VoiceInteractionSession
import android.service.voice.VoiceInteractionSessionService
import android.widget.Toast
import com.example.mochi_extension.HeadsetContract

class HeadsetAssistant : VoiceInteractionService() {
    override fun onReady() {
        super.onReady()
        setDisabledShowContext(VoiceInteractionSession.SHOW_WITH_ASSIST or VoiceInteractionSession.SHOW_WITH_SCREENSHOT)
    }
}

class HeadsetSessionService : VoiceInteractionSessionService() {
    override fun onNewSession(args: Bundle?): VoiceInteractionSession =
        object : VoiceInteractionSession(this) {
            override fun onShow(args: Bundle?, showFlags: Int) {
                setUiEnabled(false)
                try {
                    if (showFlags and SHOW_SOURCE_APPLICATION == 0) {
                        dispatchAssistant(this@HeadsetSessionService) { startAssistantActivity(it) }
                    }
                } finally {
                    finish()
                }
            }
        }
}

class LegacyAssistActivity : BluetoothCommandActivity()

// Some Bluetooth stacks send VOICE_COMMAND instead of invoking the assistant session.
open class BluetoothCommandActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (savedInstanceState == null) dispatchAssistant(this) { startActivity(it) }
        finish()
    }
}

internal object GestureTest {
    var onGesture: (() -> Unit)? = null
}

private fun dispatchAssistant(context: Context, launch: (Intent) -> Unit) {
    fun message(id: Int) = Toast.makeText(context, id, Toast.LENGTH_SHORT).show()
    if (!HeadsetContract.trusted(context) || !HeadsetContract.selected(context)) {
        message(R.string.setup_required)
        return
    }
    if (context.getSystemService(KeyguardManager::class.java).isDeviceLocked) {
        message(R.string.unlock)
        return
    }
    if (HeadsetContract.outputs(context.getSystemService(AudioManager::class.java)).isEmpty()) {
        message(R.string.connect)
        return
    }
    GestureTest.onGesture?.let { it(); return }
    try {
        launch(Intent().setComponent(HeadsetContract.turn).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    } catch (_: ActivityNotFoundException) {
        message(R.string.setup_required)
    } catch (_: SecurityException) {
        message(R.string.setup_required)
    }
}
