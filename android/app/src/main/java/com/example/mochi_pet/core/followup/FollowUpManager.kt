package com.example.mochi_pet.core.followup

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import com.example.mochi_pet.core.settings.ApiKeyCipher
import com.example.mochi_pet.core.settings.EncryptedSecret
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
import kotlinx.serialization.KSerializer
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject

@Serializable
data class FollowUpWatch<T>(
    val id: String,
    val target: T,
    val originalTask: String,
    val expiresAt: Long,
    val lastCheck: Long,
    val unavailable: Boolean = false,
) {
    override fun toString() = "FollowUpWatch($id)"
}

internal sealed interface Observation {
    data object Busy : Observation
    data object Waiting : Observation
    data object Unavailable : Observation
    data object Ambiguous : Observation
    class Match(val evidence: String) : Observation {
        init { require(evidence.isNotBlank() && evidence.length <= 1000) }
    }
}

internal enum class FollowUpOutcome { MATCHED, EXPIRED, DISABLED, UNAVAILABLE }

internal interface FollowUpObserver<T> {
    fun source(target: T): String
    val serializer: KSerializer<T>
    suspend fun enabled(source: String): Boolean
    suspend fun bind(source: String, arguments: JsonObject, deadline: Long): T
    suspend fun checkSubscription(source: String, targetId: String): JsonObject
    fun describe(target: T): JsonObject
    fun sameSubject(previous: T, target: T): Boolean
    fun canReuse(previous: T, target: T): Boolean
    suspend fun observe(target: T): Observation
    suspend fun dispatch(watch: FollowUpWatch<T>, outcome: FollowUpOutcome, evidence: String?)
}

class FollowUpManager<T> internal constructor(
    private val store: DataStore<Preferences>,
    private val cipher: ApiKeyCipher,
    internal val observer: FollowUpObserver<T>,
    private val schedule: suspend (Boolean) -> Unit,
    private val now: () -> Long = System::currentTimeMillis,
) {
    private val key = stringPreferencesKey("watches")
    private val codec = ListSerializer(FollowUpWatch.serializer(observer.serializer))
    private val changes = Mutex()
    private val checks = Mutex()
    private val active = MutableStateFlow<String?>(null)
    val checking = active.asStateFlow()
    val watches = store.data.map { prefs ->
        val encrypted = prefs[key] ?: return@map emptyList<FollowUpWatch<T>>()
        Json.decodeFromString(codec, cipher.decrypt(Json.decodeFromString<EncryptedSecret>(encrypted)))
    }

    private suspend fun save(items: List<FollowUpWatch<T>>) {
        store.edit {
            if (items.isEmpty()) it.remove(key)
            else it[key] = Json.encodeToString(cipher.encrypt(Json.encodeToString(codec, items)))
        }
        if (items.isEmpty()) schedule(false)
    }

    internal suspend fun reconcile() = changes.withLock { schedule(watches.first().isNotEmpty()) }

    internal suspend fun register(target: T, originalTask: String, expiresAt: Long): FollowUpWatch<T> = changes.withLock {
        check(observer.enabled(observer.source(target))) { "Enable follow-up and the required source tools first." }
        val items = watches.first()
        val existing = items.singleOrNull { observer.sameSubject(it.target, target) }
        if (existing != null) {
            check(existing.originalTask == originalTask && observer.canReuse(existing.target, target)) {
                "Already following this target. Stop the previous follow-up before replacing it."
            }
            return@withLock existing
        }
        check(items.size < 3) { "Three follow-ups are active. Stop one before adding another." }
        val time = now()
        check(expiresAt > time) { "The follow-up deadline has passed." }
        val watch = FollowUpWatch(UUID.randomUUID().toString(), target, originalTask, expiresAt, time)
        if (items.isEmpty()) schedule(true)
        save(items + watch)
        watch
    }

    suspend fun stop(id: String) = changes.withLock {
        val items = watches.first()
        check(items.any { it.id == id }) { "This follow-up is no longer active." }
        save(items.filterNot { it.id == id })
    }

    internal suspend fun forget(matches: (T) -> Boolean) = changes.withLock {
        val items = watches.first()
        val remaining = items.filterNot { matches(it.target) }
        if (remaining.size != items.size) save(remaining)
    }

    private suspend fun inspect(target: T): Observation {
        return try {
            withTimeoutOrNull(20_000) { observer.observe(target) } ?: Observation.Unavailable
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            android.util.Log.w("MochiFollowUp", "Source unavailable: ${error.javaClass.simpleName}")
            Observation.Unavailable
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
                val source = observer.source(watch.target)
                val observation = if (now() < watch.expiresAt && observer.enabled(source)) inspect(watch.target) else null
                if (observation == Observation.Busy && now() < watch.expiresAt) {
                    if (id != null) error("Source is busy. The follow-up is still active.")
                    continue
                }
                changes.withLock applyResult@{
                    val current = watches.first()
                    if (watch !in current) return@applyResult
                    val time = now()
                    val outcome = when {
                        time >= watch.expiresAt -> FollowUpOutcome.EXPIRED
                        observation == null || !observer.enabled(source) -> FollowUpOutcome.DISABLED
                        observation is Observation.Match -> FollowUpOutcome.MATCHED
                        observation == Observation.Waiting -> null
                        watch.unavailable || observation == Observation.Ambiguous -> FollowUpOutcome.UNAVAILABLE
                        else -> null
                    }
                    val remaining = current - watch
                    if (outcome == null) {
                        save(remaining + watch.copy(lastCheck = time, unavailable = observation != Observation.Waiting))
                    } else {
                        val evidence = if (observation is Observation.Match && outcome == FollowUpOutcome.MATCHED) observation.evidence else null
                        observer.dispatch(watch, outcome, evidence)
                        save(remaining)
                    }
                }
            } finally {
                active.value = null
            }
        }
    }
}
