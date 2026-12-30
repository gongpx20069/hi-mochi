package com.example.mochi_pet.platform.voice

import android.media.AudioRouting
import android.os.Handler
import android.os.Looper
import kotlinx.coroutines.delay
import kotlinx.coroutines.withTimeoutOrNull

internal class PlaybackRouteGuard(
    private val routing: AudioRouting,
    private val deviceId: Int,
    private val mute: () -> Unit,
) : AutoCloseable {
    private var confirmed = false
    private var failed = false
    private var closed = false
    private val listener = AudioRouting.OnRoutingChangedListener {
        synchronized(this) {
            if (!closed && confirmed && routing.routedDevice?.id != deviceId) {
                failed = true
                mute()
            }
        }
    }

    init {
        mute()
        routing.addOnRoutingChangedListener(listener, Handler(Looper.getMainLooper()))
    }

    suspend fun confirm() {
        val available = withTimeoutOrNull(1_000) {
            while (routing.routedDevice == null) delay(10)
            true
        }
        if (available != true) throw SpeechSynthesisException(SynthesisFailure.PLAYBACK)
        synchronized(this) {
            checkRoute()
            confirmed = true
        }
    }

    @Synchronized
    fun checkRoute() {
        if (closed || failed || routing.routedDevice?.id != deviceId) {
            failed = true
            mute()
            throw SpeechSynthesisException(SynthesisFailure.PLAYBACK)
        }
    }

    @Synchronized
    fun unmute(action: () -> Unit) {
        checkRoute()
        action()
    }

    @Synchronized
    override fun close() {
        closed = true
        mute()
        routing.removeOnRoutingChangedListener(listener)
    }
}
