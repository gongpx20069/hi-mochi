package com.example.mochi_headset

import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.service.voice.VoiceInteractionSession
import android.widget.Toast
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch

internal class HeadsetVoiceSession(context: Context) : VoiceInteractionSession(context) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var turn: Job? = null
    private var ended = false

    override fun onPrepareShow(args: Bundle?, showFlags: Int) {
        setUiEnabled(false)
    }

    override fun onShow(args: Bundle?, showFlags: Int) {
        if (turn?.isActive == true) return
        ended = false
        val allowed = showFlags and SHOW_SOURCE_APPLICATION == 0 ||
            args?.getBoolean(HeadsetAssistant.HEADSET_GESTURE) == true
        if (!allowed || !acceptHeadsetGesture(context)) {
            end()
            return
        }
        if (headsetKeyguardLocked(context)) {
            launchHeadsetActivity(context) { startAssistantActivity(it) }
            end()
            return
        }
        turn = scope.launch {
            end(executeHeadsetTurn(context, {}) { end(R.string.turn_route) })
        }
    }

    // The host's existing task bubble owns unlocked presentation; app navigation is independent.
    override fun onTaskStarted(intent: Intent?, taskId: Int) = Unit
    override fun onTaskFinished(intent: Intent?, taskId: Int) = Unit

    override fun onHide() {
        turn?.cancel()
        turn = null
        super.onHide()
    }

    override fun onDestroy() {
        scope.cancel()
        super.onDestroy()
    }

    private fun end(message: Int? = null) {
        if (ended) return
        ended = true
        turn?.cancel()
        if (message != null) Toast.makeText(context, message, Toast.LENGTH_SHORT).show()
        finish()
    }
}
