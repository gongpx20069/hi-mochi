package com.example.mochi_pet.core.followup

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import com.example.mochi_pet.core.settings.ApiKeyCipher
import com.example.mochi_pet.core.settings.EncryptedSecret
import java.util.UUID
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.Serializable
import kotlinx.serialization.KSerializer
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject

internal const val DEFAULT_INTERVAL_MINUTES = 30
internal const val DEFAULT_DURATION_MINUTES = 7 * 24 * 60
internal const val MAX_DURATION_MINUTES = 30 * 24 * 60
private val localTime = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss", java.util.Locale.ROOT)
internal fun followUpTime(millis: Long) = localTime.format(Instant.ofEpochMilli(millis).atZone(ZoneId.systemDefault()))

@Serializable
data class FollowUpRequest(val content: String, val time: Long, val installation: String? = null) {
    override fun toString() = "FollowUpRequest(<redacted>)"
}

@Serializable
data class FollowUpWatch<T>(
    val id: String,
    val target: T,
    val originalTask: String,
    val expiresAt: Long,
    val lastCheck: Long,
    val unavailable: Boolean = false,
    val intervalMinutes: Int = DEFAULT_INTERVAL_MINUTES,
    val context: String? = null,
    val request: FollowUpRequest? = null,
    val progress: JsonObject? = null,
    val retryAt: Long? = null,
) {
    val dueAt get() = minOf(maxOf(lastCheck + intervalMinutes * 60_000L, retryAt ?: 0L), expiresAt)
    override fun toString() = "FollowUpWatch($id)"
}

internal sealed interface Observation {
    data object Busy : Observation
    class RateLimited(val retryAt: Long) : Observation
    data object Waiting : Observation
    class Progress(val data: JsonObject) : Observation
    data object Unavailable : Observation
    data object Ambiguous : Observation
    class Match(val evidence: String) : Observation {
        init { require(evidence.isNotBlank() && evidence.length <= 4096) }
    }
}

internal enum class FollowUpOutcome { MATCHED, EXPIRED, DISABLED, UNAVAILABLE }

internal fun interface FollowUpRound<T> {
    suspend fun observe(watch: FollowUpWatch<T>, onProgress: (JsonObject?) -> Unit): Observation
}

internal interface FollowUpObserver<T> {
    fun source(target: T): String
    val serializer: KSerializer<List<FollowUpWatch<T>>>
    suspend fun enabled(source: String): Boolean
    suspend fun bind(source: String, arguments: JsonObject): T
    suspend fun checkSubscription(source: String, targetId: String): JsonObject
    fun describe(target: T): JsonObject
    fun sameSubject(previous: T, target: T): Boolean
    fun canReuse(previous: T, target: T): Boolean
    fun newRound(): FollowUpRound<T>
    suspend fun dispatch(watch: FollowUpWatch<T>, outcome: FollowUpOutcome, evidence: String?)
}

class FollowUpManager<T> internal constructor(
    private val store: DataStore<Preferences>,
    private val cipher: ApiKeyCipher,
    internal val observer: FollowUpObserver<T>,
    private val schedule: suspend (Long?) -> Unit,
    internal val now: () -> Long = System::currentTimeMillis,
) {
    private val key = stringPreferencesKey("watches")
    private val codec = observer.serializer
    private val changes = Mutex()
    private val checks = Mutex()
    private val active = MutableStateFlow<String?>(null)
    val checking = active.asStateFlow()
    val watches = store.data.map { prefs ->
        val encrypted = prefs[key] ?: return@map emptyList<FollowUpWatch<T>>()
        Json.decodeFromString(codec, cipher.decrypt(Json.decodeFromString<EncryptedSecret>(encrypted)))
    }

    private suspend fun save(items: List<FollowUpWatch<T>>, previous: List<FollowUpWatch<T>>) {
        val next = items.minOfOrNull { it.dueAt }
        if (next != null && next != previous.minOfOrNull { it.dueAt }) schedule(next)
        store.edit {
            if (items.isEmpty()) it.remove(key)
            else it[key] = Json.encodeToString(cipher.encrypt(Json.encodeToString(codec, items)))
        }
        if (next == null) schedule(null)
    }

    internal suspend fun reconcile() = changes.withLock { schedule(watches.first().minOfOrNull { it.dueAt }) }

    internal suspend fun register(
        target: T,
        originalTask: String,
        expiresAt: Long,
        intervalMinutes: Int = DEFAULT_INTERVAL_MINUTES,
        context: String? = null,
        request: FollowUpRequest? = null,
    ): FollowUpWatch<T> = changes.withLock {
        check(observer.enabled(observer.source(target))) { "Enable follow-up and the required source tools first." }
        val items = watches.first()
        val existing = items.singleOrNull { observer.sameSubject(it.target, target) }
        if (existing != null) {
            check(existing.originalTask == originalTask && observer.canReuse(existing.target, target)) {
                "Already following this target. Stop the previous follow-up before replacing it."
            }
            return@withLock existing
        }
        check(items.size < 10) { "Ten follow-ups are active. Stop one before adding another." }
        val time = now()
        check(expiresAt > time) { "The follow-up deadline has passed." }
        val watch = FollowUpWatch(UUID.randomUUID().toString(), target, originalTask, expiresAt, time,
            intervalMinutes = intervalMinutes, context = context, request = request)
        save(items + watch, items)
        watch
    }

    suspend fun stop(id: String) = changes.withLock {
        val items = watches.first()
        check(items.any { it.id == id }) { "This follow-up is no longer active." }
        save(items.filterNot { it.id == id }, items)
    }

    internal suspend fun forgetInstallation(folder: String) = changes.withLock {
        val items = watches.first()
        val remaining = items.filterNot { it.request?.installation == folder }
        if (remaining.size != items.size) save(remaining, items)
    }

    internal suspend fun forget(matches: (T) -> Boolean) = changes.withLock {
        val items = watches.first()
        val remaining = items.filterNot { matches(it.target) }
        if (remaining.size != items.size) save(remaining, items)
    }

    private suspend fun inspect(round: FollowUpRound<T>, watch: FollowUpWatch<T>, onProgress: (JsonObject?) -> Unit): Observation {
        return try {
            withTimeoutOrNull(60_000) { round.observe(watch, onProgress) } ?: Observation.Unavailable
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            android.util.Log.w("MochiFollowUp", "Source unavailable: ${error.javaClass.simpleName}")
            Observation.Unavailable
        }
    }

    suspend fun refresh(id: String? = null) = checks.withLock {
        val items = watches.first().sortedBy { it.dueAt }
        if (id != null) check(items.any { it.id == id }) { "This follow-up is no longer active." }
        val round = observer.newRound()
        for (watch in items) {
            if (id != null && watch.id != id) continue
            if (id == null && now() < watch.dueAt) continue
            if (watch !in watches.first()) continue
            active.value = watch.id
            try {
                val source = observer.source(watch.target)
                var progress = watch.progress
                val observation = if (now() < watch.expiresAt && observer.enabled(source)) {
                    check(watch.retryAt == null || now() >= watch.retryAt) { "Source is rate limited. The follow-up is still active." }
                    inspect(round, watch) { progress = it }
                } else null
                val checked = if (progress == watch.progress) watch else watch.copy(progress = progress)
                changes.withLock applyResult@{
                    val current = watches.first()
                    if (watch !in current) return@applyResult
                    val time = now()
                    val remaining = current - watch
                    val outcome = when {
                        time >= watch.expiresAt -> FollowUpOutcome.EXPIRED
                        observation == null || !observer.enabled(source) -> FollowUpOutcome.DISABLED
                        observation == Observation.Busy -> {
                            if (checked !== watch) save(remaining + checked, current)
                            if (id != null) error("Source is busy. The follow-up is still active.")
                            return@applyResult
                        }
                        observation is Observation.RateLimited -> {
                            save(remaining + checked.copy(lastCheck = time, retryAt = observation.retryAt), current)
                            if (id != null) error("Source is rate limited. The follow-up is still active.")
                            return@applyResult
                        }
                        observation is Observation.Match -> FollowUpOutcome.MATCHED
                        observation == Observation.Waiting || observation is Observation.Progress -> null
                        watch.unavailable || observation == Observation.Ambiguous -> FollowUpOutcome.UNAVAILABLE
                        else -> null
                    }
                    if (outcome == null) {
                        save(remaining + checked.copy(lastCheck = time, unavailable = observation == Observation.Unavailable,
                            retryAt = null), current)
                    } else {
                        val evidence = if (observation is Observation.Match && outcome == FollowUpOutcome.MATCHED) observation.evidence else null
                        observer.dispatch(checked, outcome, evidence)
                        save(remaining, current)
                    }
                }
            } finally {
                active.value = null
            }
        }
    }
}
