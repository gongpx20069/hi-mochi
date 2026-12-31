package com.example.mochi_pet.platform.voice

import com.example.mochi_extension.VoiceSessionContract as Contract
import com.example.mochi_pet.core.browser.AssistanceMode
import com.example.mochi_pet.core.browser.UserAssistanceAnswer
import com.example.mochi_pet.core.browser.UserAssistanceCoordinator
import com.example.mochi_pet.core.browser.UserAssistanceRequest
import com.example.mochi_pet.core.voice.SpeechPlaybackResult
import com.example.mochi_pet.core.voice.SpeechPurpose
import com.example.mochi_pet.core.voice.VoiceRuntime
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.selects.select
import kotlinx.coroutines.CoroutineStart
import kotlin.coroutines.resume

internal data class VoiceSessionResult(val status: Int = Contract.OK, val text: String = "")

internal class ExtensionVoiceSession(
    private val voice: VoiceRuntime,
    private val prepare: suspend () -> Int,
    private val reserve: () -> AutoCloseable,
    private val submit: suspend (String) -> String,
    private val reply: suspend (String) -> String?,
    private val dispose: () -> Unit,
    private val assistance: UserAssistanceCoordinator? = null,
    private val reportsReady: () -> Boolean = { false },
    private val onSpoken: suspend () -> Unit = {},
    private val expired: suspend (String) -> Boolean = { false },
) : AutoCloseable {
    private var expected = Contract.PREPARE
    private var reservation: AutoCloseable? = null
    private var closed = false
    private var question: UserAssistanceRequest? = null
    private var reportOnly = false

    private fun prompt(request: UserAssistanceRequest): VoiceSessionResult {
        question = request
        expected = Contract.PROMPT
        return VoiceSessionResult(if (request.browser) Contract.BROWSER else Contract.QUESTION,
            if (request.browser) "" else request.message)
    }

    private suspend fun next(id: String, previous: String? = null): VoiceSessionResult = coroutineScope {
        val answer = async { reply(id) }
        val request = assistance?.let { coordinator ->
            async { coordinator.request.first {
                it != null && it.taskId == id && it.mode == AssistanceMode.EXTERNAL && it.id != previous
            } }
        }
        try {
            select {
                answer.onAwait { text ->
                    if (!text.isNullOrBlank()) {
                        expected = Contract.SPEAK
                        VoiceSessionResult(text = text.take(Contract.MAX_TEXT_CHARS))
                    } else VoiceSessionResult(if (expired(id)) Contract.ENDED else Contract.FAILED)
                }
                request?.onAwait { prompt(checkNotNull(it)) }
            }
        } finally {
            answer.cancel()
            request?.cancel()
        }
    }

    suspend fun request(operation: Int, text: String): VoiceSessionResult {
        if (closed || operation != expected || text.length > Contract.MAX_TEXT_CHARS) {
            return VoiceSessionResult(Contract.FAILED)
        }
        // Consume each operation before suspending so a late callback cannot replay it.
        expected = -1
        val current = question
        val result = when (operation) {
            Contract.PREPARE -> {
                val status = prepare()
                if (status == Contract.OK) {
                    assistance?.request?.value?.takeIf { it.mode == AssistanceMode.EXTERNAL && it.taskId != null }
                        ?.let { return prompt(it) }
                    reservation = reserve()
                    expected = Contract.ACKNOWLEDGE
                }
                VoiceSessionResult(status)
            }
            Contract.ACKNOWLEDGE -> {
                expected = Contract.LISTEN
                play("嗯？", SpeechPurpose.WAKE_ACKNOWLEDGEMENT)
            }
            Contract.PROMPT -> {
                if (current == null) return VoiceSessionResult(Contract.FAILED)
                val playback = whilePending(current) {
                    if (current.browser && assistance?.request?.value?.browserEntered == true) VoiceSessionResult()
                    else play(if (current.browser) text else current.message,
                        if (current.browser) SpeechPurpose.REPLY else SpeechPurpose.INPUT_PROMPT)
                }
                expected = when {
                    playback.status == Contract.ASSISTANCE_RESOLVED -> Contract.CONTINUE
                    current.browser -> Contract.WAIT_FOR_BROWSER
                    else -> Contract.LISTEN
                }
                playback
            }
            Contract.WAIT_FOR_BROWSER -> {
                if (current?.browser != true) return VoiceSessionResult(Contract.FAILED)
                assistance?.request?.first { it?.id != current.id || it.browserEntered }
                expected = Contract.CONTINUE
                VoiceSessionResult()
            }
            Contract.RETRY_INPUT -> {
                val playback = whilePending(current) { play("", SpeechPurpose.RECOGNITION_RETRY) }
                expected = if (playback.status == Contract.ASSISTANCE_RESOLVED) Contract.CONTINUE else Contract.LISTEN
                playback
            }
            Contract.LISTEN -> {
                val transcript = whilePending(current) { listen() }
                expected = if (transcript.status == Contract.RECOGNITION_RETRYABLE) Contract.RETRY_INPUT
                    else if (current == null) Contract.REPLY else Contract.CONTINUE
                if (current == null && transcript.status in setOf(Contract.OK, Contract.RECOGNITION_RETRYABLE) &&
                    transcript.text.isBlank() && voice.state.value.errorMessage == null && reportsReady()) {
                    reportOnly = true
                    expected = Contract.REPLY
                    VoiceSessionResult(Contract.REPORT_READY)
                } else transcript
            }
            Contract.REPLY -> {
                if (text.isBlank() != reportOnly) return VoiceSessionResult(Contract.FAILED)
                val id = try {
                    submit(text)
                } finally {
                    reservation?.close()
                    reservation = null
                }
                next(id)
            }
            Contract.CONTINUE -> {
                val id = current?.taskId ?: return VoiceSessionResult(Contract.FAILED)
                if (!current.browser && text.isNotBlank()) {
                    assistance?.respond(current.id, UserAssistanceAnswer("completed", text))
                }
                question = null
                next(id, current.id)
            }
            Contract.SPEAK -> play(text, SpeechPurpose.REPLY).also {
                if (it.status == Contract.OK) onSpoken()
            }
            else -> VoiceSessionResult(Contract.FAILED)
        }
        if (closed || result.status == Contract.FAILED) expected = -1
        return result
    }

    private suspend fun whilePending(
        current: UserAssistanceRequest?,
        operation: suspend () -> VoiceSessionResult,
    ): VoiceSessionResult = coroutineScope {
        if (current != null && assistance?.request?.value?.id != current.id) {
            return@coroutineScope VoiceSessionResult(Contract.ASSISTANCE_RESOLVED)
        }
        val changed = if (current == null) null else async(start = CoroutineStart.UNDISPATCHED) {
            checkNotNull(assistance).request.first { it?.id != current.id }
        }
        val input = async { operation() }
        try {
            select {
                changed?.onAwait { VoiceSessionResult(Contract.ASSISTANCE_RESOLVED) }
                input.onAwait { it }
            }
        } finally {
            changed?.cancel()
            input.cancel()
        }
    }

    private suspend fun listen(): VoiceSessionResult =
        suspendCancellableCoroutine { continuation ->
            continuation.invokeOnCancellation { voice.stopListening() }
            voice.startListening(
                { if (continuation.isActive) continuation.resume(VoiceSessionResult(text = it.take(Contract.MAX_TEXT_CHARS))) },
                {
                    if (continuation.isActive) continuation.resume(
                        VoiceSessionResult(when {
                            voice.state.value.retryableRecognition -> Contract.RECOGNITION_RETRYABLE
                            voice.state.value.errorMessage == null -> Contract.OK
                            else -> Contract.FAILED
                        }),
                    )
                },
            )
        }

    private suspend fun play(text: String, purpose: SpeechPurpose): VoiceSessionResult =
        suspendCancellableCoroutine { continuation ->
            continuation.invokeOnCancellation { voice.stopSpeaking() }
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
