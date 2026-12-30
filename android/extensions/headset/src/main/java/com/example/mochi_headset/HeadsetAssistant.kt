package com.example.mochi_headset

import android.app.Activity
import android.app.KeyguardManager
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.media.AudioManager
import android.os.Bundle
import android.os.Build
import android.service.voice.VoiceInteractionService
import android.service.voice.VoiceInteractionSession
import android.service.voice.VoiceInteractionSessionService
import android.widget.Toast
import com.example.mochi_extension.HeadsetContract
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

class HeadsetAssistant : VoiceInteractionService() {
    private var entryUpdate: Job? = null
    override fun onReady() {
        super.onReady()
        setDisabledShowContext(VoiceInteractionSession.SHOW_WITH_ASSIST or VoiceInteractionSession.SHOW_WITH_SCREENSHOT)
        active = this
        entryUpdate?.cancel()
        entryUpdate = CoroutineScope(Dispatchers.Main.immediate).launch { refreshHostVoiceEntry(this@HeadsetAssistant) }
    }

    override fun onShutdown() {
        entryUpdate?.cancel()
        entryUpdate = null
        if (active === this) active = null
        super.onShutdown()
    }

    override fun onDestroy() {
        entryUpdate?.cancel()
        if (active === this) active = null
        super.onDestroy()
    }

    companion object {
        internal const val HEADSET_GESTURE = "headsetGesture"
        private var active: HeadsetAssistant? = null

        internal fun showHeadsetTurn(): Boolean {
            val service = active ?: return false
            service.showSession(Bundle().apply { putBoolean(HEADSET_GESTURE, true) }, 0)
            return true
        }
    }
}

class HeadsetSessionService : VoiceInteractionSessionService() {
    override fun onNewSession(args: Bundle?): VoiceInteractionSession =
        HeadsetVoiceSession(this)
}

class LegacyAssistActivity : BluetoothCommandActivity()

// Some Bluetooth stacks send VOICE_COMMAND instead of invoking the assistant session.
open class BluetoothCommandActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (savedInstanceState == null && acceptHeadsetGesture(this)) {
            if (Build.VERSION.SDK_INT >= 31 && !headsetKeyguardLocked(this)) {
                if (!HeadsetAssistant.showHeadsetTurn()) Toast.makeText(this, R.string.turn_failed, Toast.LENGTH_SHORT).show()
            } else launchHeadsetActivity(this) { startActivity(it) }
        }
        finish()
    }
}

internal object GestureTest {
    var onGesture: (() -> Unit)? = null
}

internal fun headsetKeyguardLocked(context: Context): Boolean =
    context.getSystemService(KeyguardManager::class.java).let { it.isKeyguardLocked || it.isDeviceLocked }

internal fun acceptHeadsetGesture(context: Context): Boolean {
    fun message(id: Int) = Toast.makeText(context, id, Toast.LENGTH_SHORT).show()
    if (!HeadsetContract.trusted(context)) {
        message(R.string.setup_required)
        return false
    }
    if (!HeadsetContract.selected(context)) {
        message(R.string.assistant_hint)
        return false
    }
    if (HeadsetContract.outputs(context.getSystemService(AudioManager::class.java)).isEmpty()) {
        message(R.string.connect)
        return false
    }
    GestureTest.onGesture?.let { it(); return false }
    return true
}

internal fun launchHeadsetActivity(context: Context, launch: (Intent) -> Unit) {
    try {
        launch(Intent().setComponent(HeadsetContract.turn).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    } catch (_: ActivityNotFoundException) {
        Toast.makeText(context, R.string.setup_required, Toast.LENGTH_SHORT).show()
    } catch (_: SecurityException) {
        Toast.makeText(context, R.string.setup_required, Toast.LENGTH_SHORT).show()
    }
}
