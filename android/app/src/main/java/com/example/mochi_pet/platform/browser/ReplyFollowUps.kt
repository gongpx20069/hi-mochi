package com.example.mochi_pet.platform.browser

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import com.example.mochi_pet.core.settings.ApiKeyCipher
import com.example.mochi_pet.core.settings.EncryptedSecret
import okhttp3.HttpUrl.Companion.toHttpUrl
import java.util.UUID
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.jsonPrimitive

@Serializable
data class ReplyWatch(
    val id: String,
    val target: ReplyTarget,
    val originalTask: String,
    val expiresAt: Long,
    val lastCheck: Long,
    val unavailable: Boolean = false,
) {
    override fun toString() = "ReplyWatch($id)"
}

@Serializable
internal data class ReplyEvent(
    val originalTask: String,
    val url: String,
    val peer: String,
    val outcome: String,
    val preview: String?,
    val expiresAt: Long,
    val rule: PageRule? = null,
) {
    override fun toString() = "ReplyEvent($outcome)"
}

class ReplyFollowUps internal constructor(
    private val store: DataStore<Preferences>,
    private val cipher: ApiKeyCipher,
    private val enabled: suspend () -> Boolean,
    private val observe: suspend (ReplyTarget) -> JsonObject?,
    private val dispatch: suspend (String, ReplyEvent) -> Unit,
    private val schedule: suspend (Boolean) -> Unit,
    private val now: () -> Long = System::currentTimeMillis,
) {
    private val key = stringPreferencesKey("watches")
    private val changes = Mutex()
    private val checks = Mutex()
    private val active = MutableStateFlow<String?>(null)
    val checking = active.asStateFlow()
    val watches = store.data.map { prefs ->
        val encrypted = prefs[key] ?: return@map emptyList<ReplyWatch>()
        Json.decodeFromString<List<ReplyWatch>>(cipher.decrypt(Json.decodeFromString<EncryptedSecret>(encrypted)))
    }

    private suspend fun save(items: List<ReplyWatch>) {
        store.edit {
            if (items.isEmpty()) it.remove(key)
            else it[key] = Json.encodeToString(cipher.encrypt(Json.encodeToString(items)))
        }
        if (items.isEmpty()) schedule(false)
    }

    internal suspend fun reconcile() = changes.withLock { schedule(watches.first().isNotEmpty()) }

    internal suspend fun register(target: ReplyTarget, originalTask: String, expiresAt: Long): ReplyWatch = changes.withLock {
        check(enabled()) { "Enable Browser navigation, reading and web follow-up first." }
        val items = watches.first()
        val existing = items.singleOrNull {
            it.target.url == target.url && it.target.peer == target.peer && it.target.rule == target.rule
        }
        if (existing != null) {
            check(existing.originalTask == originalTask && (target.rule != null || existing.target == target)) {
                "Already following this target. Stop the previous follow-up before replacing it."
            }
            return@withLock existing
        }
        check(items.size < 3) { "Three follow-ups are active. Stop one before adding another." }
        val time = now()
        check(expiresAt > time) { "The follow-up deadline has passed." }
        val watch = ReplyWatch(UUID.randomUUID().toString(), target, originalTask, expiresAt, time)
        if (items.isEmpty()) schedule(true)
        save(items + watch)
        watch
    }

    suspend fun stop(id: String) = changes.withLock {
        val items = watches.first()
        check(items.any { it.id == id }) { "This follow-up is no longer active." }
        save(items.filterNot { it.id == id })
    }

    internal suspend fun forgetSite(site: String?) = changes.withLock {
        val items = watches.first()
        val remaining = items.filterNot {
            val host = it.target.url.toHttpUrl().host
            site == null || host == site || host.endsWith(".$site")
        }
        if (remaining.size != items.size) save(remaining)
    }

    private suspend fun inspect(target: ReplyTarget): JsonObject? {
        val unavailable = buildJsonObject { put("state", "unavailable") }
        return try {
            withTimeoutOrNull(20_000) {
                observe(target) ?: buildJsonObject { put("state", "busy") }
            } ?: unavailable
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            android.util.Log.w("MochiFollowUp", "Page unavailable: ${error.javaClass.simpleName}")
            unavailable
        }
    }

    suspend fun refresh(id: String? = null) = checks.withLock {
        val items = watches.first().sortedBy { it.lastCheck }
        if (id != null) check(items.any { it.id == id }) { "This follow-up is no longer active." }
        for (watch in items) {
            if (id != null && watch.id != id) continue
            if (id == null && now() < minOf(watch.lastCheck + 120_000, watch.expiresAt)) continue
            if (watch !in watches.first()) continue
            active.value = watch.id
            try {
                val observation = if (now() < watch.expiresAt && enabled()) inspect(watch.target) else null
                val state = observation?.get("state")?.jsonPrimitive?.content
                if (state == "busy") {
                    if (id != null) error("Browser is busy. The follow-up is still active.")
                    continue
                }
                changes.withLock applyResult@{
                    val current = watches.first()
                    if (watch !in current) return@applyResult
                    val time = now()
                    val preview = observation?.get("preview")?.jsonPrimitive?.content?.takeIf { it.isNotBlank() && it.length <= 1000 }
                    val outcome = when {
                        time >= watch.expiresAt -> "expired"
                        !enabled() -> "disabled"
                        state == "reply" && preview != null -> "reply"
                        state == "changed" && watch.target.rule != null && preview != null -> "changed"
                        state == "waiting" -> null
                        watch.unavailable || state == "ambiguous" -> "unavailable"
                        else -> null
                    }
                    val remaining = current - watch
                    if (outcome == null) {
                        save(remaining + watch.copy(lastCheck = time, unavailable = state != "waiting"))
                    } else {
                        dispatch(watch.id, ReplyEvent(watch.originalTask, watch.target.url, watch.target.peer,
                            outcome, preview.takeIf { outcome == "reply" || outcome == "changed" }, watch.expiresAt, watch.target.rule))
                        save(remaining)
                    }
                }
            } finally {
                active.value = null
            }
        }
    }
}
