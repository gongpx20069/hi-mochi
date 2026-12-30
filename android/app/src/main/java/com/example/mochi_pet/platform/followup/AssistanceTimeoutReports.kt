package com.example.mochi_pet.platform.followup

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import com.example.mochi_pet.core.agent.PendingUpdate
import com.example.mochi_pet.core.agent.UpdateVersion
import com.example.mochi_pet.core.settings.ApiKeyCipher
import com.example.mochi_pet.core.settings.EncryptedSecret
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.retryWhen
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

internal class AssistanceTimeoutReports(
    private val store: DataStore<Preferences>,
    private val cipher: ApiKeyCipher,
    private val now: () -> Long = System::currentTimeMillis,
) {
    @Serializable
    private data class Timeout(
        override val key: String,
        override val title: String,
        override val result: String,
        override val updatedAt: Long,
    ) : PendingUpdate {
        override val source get() = "assistance_timeout"
        override val state get() = "expired"
        override val revision get() = updatedAt
    }

    val pending: Flow<List<PendingUpdate>> = store.data.map { it[RECORDS] }
        .distinctUntilChanged()
        .map { decode(it) }
        .retryWhen { failure, attempt ->
            if (failure !is Exception || failure is CancellationException) return@retryWhen false
            // A temporarily unavailable Keystore must not block unrelated reports.
            if (attempt == 0L) emit(emptyList())
            delay(30_000)
            true
        }

    suspend fun record(taskId: String, query: String, question: String, browser: Boolean) {
        require(taskId.isNotBlank())
        val key = PREFIX + taskId
        val title = summary(query, 80) ?: if (browser) "Browser task" else "Task requiring clarification"
        // Browser handoff text can quote the page. Keep only the kind of blocker.
        val issue = when {
            !browser -> summary(question, 160) ?: "User clarification is still needed."
            verification.containsMatchIn(question) -> "Browser verification is still needed."
            login.containsMatchIn(question) -> "Website sign-in is still needed."
            else -> "The browser step still needs user assistance."
        }
        val result = "User assistance timed out. Unresolved: $issue"
        modify { current ->
            val previous = current.find { it.key == key }
            if (previous?.title == title && previous.result == result) return@modify current
            val revision = maxOf(now(), (previous?.revision ?: 0L) + 1)
            listOf(Timeout(key, title, result, revision)) + current.filterNot { it.key == key }
        }
    }

    suspend fun acknowledge(versions: List<UpdateVersion>) {
        val targets = versions.toSet()
        modify { current -> current.filterNot { it.version in targets } }
    }

    private suspend fun modify(transform: (List<Timeout>) -> List<Timeout>) {
        store.edit { preferences ->
            val current = decode(preferences[RECORDS])
            val next = transform(current)
            if (next == current) return@edit
            if (next.isEmpty()) preferences.remove(RECORDS)
            else preferences[RECORDS] = Json.encodeToString(cipher.encrypt(Json.encodeToString(next)))
        }
    }

    private fun decode(value: String?): List<Timeout> {
        if (value == null) return emptyList()
        return Json.decodeFromString(cipher.decrypt(Json.decodeFromString<EncryptedSecret>(value)))
    }

    private fun summary(text: String, limit: Int): String? {
        if (text.isBlank() || sensitive.containsMatchIn(text)) return null
        return text.trim().replace(whitespace, " ").take(limit).dropLastWhile { it.isHighSurrogate() }
    }

    companion object {
        const val PREFIX = "assistance_timeout:"
        private val RECORDS = stringPreferencesKey("encrypted_assistance_timeouts")
        private val whitespace = Regex("\\s+")
        private val verification = Regex("verify|verification|captcha|验证|校验", RegexOption.IGNORE_CASE)
        private val login = Regex("log\\s*in|sign[ -]?in|登录|登陆", RegexOption.IGNORE_CASE)
        private val sensitive = Regex(
            """password|passwd|passcode|secret|token|cookie|authorization|bearer|api[ _-]?key|credential|\b(?:pin|otp|pwd)\b|""" +
                """verification code|session[ _-]?id|密码|口令|验证码|密钥|令牌|凭据|授权码|动态码|://|www\.|@|[<>]|\d{4,}|[a-z0-9_-]{24,}""",
            RegexOption.IGNORE_CASE,
        )
    }
}
