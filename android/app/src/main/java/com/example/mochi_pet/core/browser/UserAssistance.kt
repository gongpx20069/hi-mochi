package com.example.mochi_pet.core.browser

import java.util.UUID
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow

enum class AssistanceMode { SCREEN, COMPANION, EXTERNAL }

class AssistanceExpired(
    val question: String,
    val browser: Boolean,
    val options: List<String>,
) : CancellationException("User assistance expired")

data class UserAssistanceRequest(
    val id: String,
    val message: String,
    val browser: Boolean,
    val origin: String?,
    val options: List<String>,
    val mode: AssistanceMode = AssistanceMode.SCREEN,
    val taskId: String? = null,
    val browserEntered: Boolean = false,
)

data class UserAssistanceAnswer(val outcome: String, val answer: String = "")

class UserAssistanceCoordinator(
    private val timeoutMillis: Long = 10 * 60_000L,
    private val voiceTimeoutMillis: Long = 3 * 60_000L,
) {
    private val mutableRequest = MutableStateFlow<UserAssistanceRequest?>(null)
    val request = mutableRequest.asStateFlow()
    private class Pending {
        val response = CompletableDeferred<UserAssistanceAnswer>()
        val entered = CompletableDeferred<Unit>()
    }
    private var pending: Pending? = null

    suspend fun ask(
        message: String, browser: Boolean, origin: String?, options: List<String>,
        mode: AssistanceMode = AssistanceMode.SCREEN, taskId: String? = null,
    ): UserAssistanceAnswer = coroutineScope {
        require(message.isNotBlank() && message.length <= 1_000) { "Assistance message must contain 1-1000 characters." }
        require(options.size <= 4 && options.distinct().size == options.size && options.all { it.isNotBlank() && it.length <= 100 }) {
            "Use at most four distinct short choices."
        }
        val waiting = Pending()
        val request = UserAssistanceRequest(UUID.randomUUID().toString(), message, browser, origin, options, mode, taskId)
        synchronized(this@UserAssistanceCoordinator) {
            check(pending == null) { "A user assistance request is already pending." }
            pending = waiting
            mutableRequest.value = request
        }
        val timer = launch {
            val initial = if (mode == AssistanceMode.SCREEN) timeoutMillis else voiceTimeoutMillis
            if (!browser) {
                delay(initial)
            } else if (withTimeoutOrNull(initial) { waiting.entered.await() } != null) {
                delay(timeoutMillis)
            }
            waiting.response.complete(UserAssistanceAnswer("timed_out"))
        }
        try {
            waiting.response.await()
        } finally {
            timer.cancel()
            synchronized(this@UserAssistanceCoordinator) {
                if (pending === waiting) {
                    pending = null
                    mutableRequest.value = null
                }
            }
            waiting.response.cancel()
            waiting.entered.cancel()
        }
    }

    @Synchronized
    fun enterBrowser(id: String): Boolean {
        val current = mutableRequest.value ?: return false
        if (current.id != id || !current.browser || pending?.entered?.complete(Unit) != true) return false
        mutableRequest.value = current.copy(browserEntered = true)
        return true
    }

    @Synchronized
    fun respond(id: String, answer: UserAssistanceAnswer): Boolean {
        require(answer.outcome in setOf("completed", "cancelled"))
        if (mutableRequest.value?.id != id) return false
        return pending?.response?.complete(answer.copy(answer = truncateAnswer(answer.answer))) == true
    }

    @Synchronized
    fun cancel() {
        pending?.response?.cancel(CancellationException("User assistance cancelled"))
    }

    companion object {
        fun truncateAnswer(text: String): String = text.take(2_000).dropLastWhile { it.isHighSurrogate() }
    }
}
