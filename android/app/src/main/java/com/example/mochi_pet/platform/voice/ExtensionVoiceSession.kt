package com.example.mochi_pet.platform.voice

import com.example.mochi_extension.VoiceSessionContract as Contract
import com.example.mochi_pet.core.voice.SpeechPlaybackResult
import com.example.mochi_pet.core.voice.SpeechPurpose
import com.example.mochi_pet.core.voice.VoiceRuntime
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlin.coroutines.resume

internal data class VoiceSessionResult(val status: Int = Contract.OK, val text: String = "")

internal class ExtensionVoiceSession(
    private val voice: VoiceRuntime,
    private val prepare: suspend () -> Int,
    private val reserve: () -> AutoCloseable,
    private val submit: suspend (String) -> String,
    private val reply: suspend (String) -> String?,
    private val dispose: () -> Unit,
) : AutoCloseable {
    private var expected = Contract.PREPARE
    private var reservation: AutoCloseable? = null
    private var closed = false

    suspend fun request(operation: Int, text: String): VoiceSessionResult {
        if (closed || operation != expected || text.length > Contract.MAX_TEXT_CHARS) {
            return VoiceSessionResult(Contract.FAILED)
        }
        // Consume each operation before suspending so a late callback cannot replay it.
        expected = -1
        val result = when (operation) {
            Contract.PREPARE -> {
                val status = prepare()
                if (status == Contract.OK) reservation = reserve()
                VoiceSessionResult(status)
            }
            Contract.ACKNOWLEDGE -> play("嗯？", SpeechPurpose.WAKE_ACKNOWLEDGEMENT)
            Contract.LISTEN -> suspendCancellableCoroutine { continuation ->
                voice.startListening(
                    { if (continuation.isActive) continuation.resume(VoiceSessionResult(text = it.take(Contract.MAX_TEXT_CHARS))) },
                    {
                        if (continuation.isActive) continuation.resume(
                            VoiceSessionResult(if (voice.state.value.errorMessage == null) Contract.OK else Contract.FAILED),
                        )
                    },
                )
            }
            Contract.REPLY -> {
                if (text.isBlank()) return VoiceSessionResult(Contract.FAILED)
                val id = try {
                    submit(text)
                } finally {
                    reservation?.close()
                    reservation = null
                }
                reply(id)?.takeIf { it.isNotBlank() }?.let {
                    VoiceSessionResult(text = it.take(Contract.MAX_TEXT_CHARS))
                } ?: VoiceSessionResult(Contract.FAILED)
            }
            Contract.SPEAK -> play(text, SpeechPurpose.REPLY)
            else -> VoiceSessionResult(Contract.FAILED)
        }
        if (!closed && result.status == Contract.OK) expected = operation + 1
        return result
    }

    private suspend fun play(text: String, purpose: SpeechPurpose): VoiceSessionResult =
        suspendCancellableCoroutine { continuation ->
            voice.speak(text, purpose) {
                if (continuation.isActive) continuation.resume(
                    VoiceSessionResult(if (it == SpeechPlaybackResult.COMPLETED) Contract.OK else Contract.FAILED),
                )
            }
        }

    override fun close() {
        if (closed) return
        closed = true
        reservation?.close()
        reservation = null
        dispose()
    }
}
