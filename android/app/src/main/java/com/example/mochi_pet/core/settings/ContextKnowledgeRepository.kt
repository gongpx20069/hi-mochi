package com.example.mochi_pet.core.settings

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import com.example.mochi_pet.core.agent.context.ContextKnowledge
import com.example.mochi_pet.core.agent.context.ContextSnapshot
import com.example.mochi_pet.core.agent.context.ModelLimits
import com.example.mochi_pet.core.agent.context.UsageCalibration
import com.example.mochi_pet.core.agent.llm.catalogProvider
import com.example.mochi_pet.core.agent.llm.outputLimitField
import com.example.mochi_pet.core.agent.llm.OpenAiProviderConfig
import java.io.IOException
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.job
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.longOrNull
import okhttp3.Call
import okhttp3.Callback
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response

class ContextKnowledgeRepository(
    private val store: DataStore<Preferences>,
    private val bundledCatalog: () -> String,
    private val scope: CoroutineScope,
    private val report: (String) -> Unit,
    private val clock: () -> Long = System::currentTimeMillis,
    client: OkHttpClient = OkHttpClient(),
) : ContextKnowledge {
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }
    private val gate = Mutex()
    private val stateGate = Mutex()
    private var cached: State? = null
    private val dirty = Channel<Unit>(Channel.CONFLATED)
    private val refreshing = mutableSetOf<String>()
    private var bundled: Map<String, ModelLimits>? = null
    private val http = client.newBuilder().callTimeout(10, TimeUnit.SECONDS)
        .followRedirects(false).followSslRedirects(false).build()

    init {
        scope.launch(Dispatchers.IO) {
            for (ignored in dirty) {
                val state = stateGate.withLock { cached } ?: continue
                try {
                    store.edit { it[KEY] = json.encodeToString(State.serializer(), state) }
                } catch (error: IOException) {
                    report("Context metadata cache write failed: ${error.javaClass.simpleName}")
                }
            }
        }
    }

    override suspend fun snapshot(provider: OpenAiProviderConfig): ContextSnapshot = readSnapshot(provider, true)
    override suspend fun cachedSnapshot(provider: OpenAiProviderConfig): ContextSnapshot = readSnapshot(provider, false)

    private suspend fun readSnapshot(provider: OpenAiProviderConfig, refreshAllowed: Boolean): ContextSnapshot {
        val owner = currentCoroutineContext().job
        return withContext(Dispatchers.IO) {
            val identity = provider.contextIdentity
            val providerId = catalogProvider(provider)
            val catalogKey = providerId?.let { "$it/${provider.model.trim()}" }
            val state = stateGate.withLock { cached ?: read().also { cached = it } }
            val entry = identity?.let { state.connections[it] }
            val local = gate.withLock {
                bundled ?: json.decodeFromString<Map<String, ModelLimits>>(bundledCatalog())
                    .mapValues { it.value.validated() }.also { bundled = it }
            }
            val catalogLimits = catalogKey?.let { state.catalog[it] ?: local[it] } ?: ModelLimits()
            val reported = entry?.limits ?: ModelLimits()
            val limits = if (reported.context != null || reported.input != null) {
                reported.copy(output = reported.output ?: catalogLimits.output)
            } else catalogLimits.tighten(reported)
            val result = ContextSnapshot(
                identity, limits, entry?.calibration ?: UsageCalibration(),
                provider.outputLimitField(),
                when {
                    providerId == null && limits.context == null && limits.input == null -> "discovery-unavailable"
                    entry?.refreshFailed == true -> "refresh-failed"
                    entry != null && entry.refreshedAt > 0 && clock() - entry.refreshedAt < DAY_MS -> "fresh"
                    limits.source != "unknown" -> "stale"
                    else -> "unknown"
                },
                entry?.takeIf { clock() - it.successAt in 0..MAX_SUCCESS_AGE }?.maxSuccessRaw ?: 0,
            )
            if (refreshAllowed && providerId != null && identity != null &&
                clock() - (entry?.attemptedAt ?: 0) >= DAY_MS
            ) refresh(provider, providerId, identity, owner)
            result
        }
    }

    override suspend fun observe(identity: String?, raw: Long, actual: Long) {
        if (identity == null) return
        update { state ->
            val old = state.connections[identity] ?: Entry()
            state.copy(connections = state.connections + (identity to old.copy(
                calibration = old.calibration.observe(raw, actual), touchedAt = clock(),
            )))
        }
    }

    override suspend fun successful(identity: String?, raw: Long) {
        if (identity == null || raw !in 1..16_777_216) return
        update { state ->
            val old = state.connections[identity] ?: Entry()
            val previous = old.takeIf { clock() - it.successAt in 0..MAX_SUCCESS_AGE }?.maxSuccessRaw ?: 0
            if (raw <= previous) state else state.copy(connections = state.connections + (identity to old.copy(
                maxSuccessRaw = raw, successAt = clock(), touchedAt = clock(),
            )))
        }
    }

    override suspend fun tighten(identity: String?, limits: ModelLimits) {
        if (identity == null) return
        limits.validated()
        update { state ->
            val old = state.connections[identity] ?: Entry()
            state.copy(connections = state.connections + (identity to old.copy(
                limits = old.limits.tighten(limits), touchedAt = clock(),
            )))
        }
    }

    private fun refresh(provider: OpenAiProviderConfig, providerId: String, identity: String, owner: Job) {
        if (!synchronized(refreshing) { refreshing.add(identity) }) return
        val refresh = scope.launch(Dispatchers.IO) {
            try {
                var limits = ModelLimits()
                if (providerId == "groq") {
                    val url = "https://api.groq.com/openai/v1/models".toHttpUrlOrNull()!!
                        .newBuilder().addPathSegment(provider.model.trim()).build()
                    val model = fetch(Request.Builder().url(url)
                        .header("Authorization", "Bearer ${provider.apiKey}").build())
                    limits = ModelLimits(
                        context = model.number("context_window"),
                        output = model.number("max_completion_tokens")?.toInt(),
                        source = "provider",
                    ).validated()
                    tighten(identity, limits)
                }
                val catalog = fetch(Request.Builder()
                    .url("https://models.dev/experimental/v2.0/providers/$providerId.json").build())
                val models = catalog["models"] as? JsonObject ?: throw IOException("Invalid catalog schema")
                val selected = (models[provider.model.trim()] as? JsonObject)?.get("limit") as? JsonObject
                val catalogLimits = selected?.let {
                    ModelLimits(it.number("context"), it.number("input"), it.number("output")?.toInt(), "catalog")
                        .validated()
                }
                currentCoroutineContext().ensureActive()
                update { state ->
                    val old = state.connections[identity] ?: Entry()
                    state.copy(
                        catalog = if (catalogLimits == null) state.catalog else
                            state.catalog + ("$providerId/${provider.model.trim()}" to catalogLimits),
                        connections = state.connections + (identity to old.copy(
                            limits = old.limits.tighten(limits), refreshedAt = clock(), touchedAt = clock(),
                            attemptedAt = clock(), refreshFailed = false,
                        )),
                    )
                }
            } catch (error: CancellationException) {
                throw error
            } catch (error: IOException) {
                failedRefresh(identity, error.javaClass.simpleName)
            } catch (error: IllegalArgumentException) {
                failedRefresh(identity, error.javaClass.simpleName)
            } finally {
                synchronized(refreshing) { refreshing.remove(identity) }
            }
        }
        val registration = owner.invokeOnCompletion { refresh.cancel() }
        refresh.invokeOnCompletion {
            synchronized(refreshing) { refreshing.remove(identity) }
            registration.dispose()
        }
    }

    private suspend fun failedRefresh(identity: String, type: String) {
        report("Context metadata refresh failed: $type")
        try {
            update { state ->
                val old = state.connections[identity] ?: Entry()
                state.copy(connections = state.connections + (identity to old.copy(
                    attemptedAt = clock(), refreshFailed = true, touchedAt = clock(),
                )))
            }
        } catch (error: IOException) {
            report("Context metadata cache write failed: ${error.javaClass.simpleName}")
        } catch (error: IllegalArgumentException) {
            report("Context metadata cache is invalid: ${error.javaClass.simpleName}")
        }
    }

    private suspend fun fetch(request: Request): JsonObject {
        val text = suspendCancellableCoroutine<String> { continuation ->
            val call = http.newCall(request)
            continuation.invokeOnCancellation { call.cancel() }
            call.enqueue(object : Callback {
                override fun onFailure(call: Call, e: IOException) {
                    if (!continuation.isCancelled) continuation.resumeWithException(e)
                }
                override fun onResponse(call: Call, response: Response) {
                    try {
                        response.use {
                            if (!it.isSuccessful) throw IOException("Metadata HTTP ${it.code}")
                            val body = it.body
                            val source = body.source()
                            source.request(MAX_METADATA_BYTES + 1)
                            if (source.buffer.size > MAX_METADATA_BYTES) throw IOException("Metadata exceeded limit")
                            continuation.resume(source.readUtf8())
                        }
                    } catch (error: IOException) {
                        if (!continuation.isCancelled) continuation.resumeWithException(error)
                    }
                }
            })
        }
        return json.parseToJsonElement(text) as? JsonObject ?: throw IOException("Invalid metadata object")
    }

    private suspend fun read(): State = try {
        decode(store.data.first()[KEY])
    } catch (error: IOException) {
        report("Context metadata cache read failed: ${error.javaClass.simpleName}")
        State()
    }

    private fun decode(value: String?): State = try {
        (value?.let { json.decodeFromString<State>(it) } ?: State()).also { state ->
            require(state.connections.size <= 64 && state.catalog.size <= 256)
            state.catalog.values.forEach { it.validated() }
            state.connections.values.forEach {
                it.limits.validated()
                require(it.calibration.ratios.size <= 8 &&
                    it.calibration.ratios.all { ratio -> ratio.isFinite() && ratio > 0 && ratio <= 8192 })
                require(it.maxSuccessRaw in 0..16_777_216 && it.successAt >= 0)
            }
        }
    } catch (error: IllegalArgumentException) {
        report("Context metadata cache is invalid: ${error.javaClass.simpleName}")
        State()
    }

    private suspend fun update(transform: (State) -> State) {
        currentCoroutineContext().ensureActive()
        withContext(Dispatchers.IO) {
            stateGate.withLock {
                val previous = cached ?: read()
                val next = transform(previous)
                if (next == previous) {
                    cached = previous
                    return@withLock
                }
                cached = next.copy(
                    connections = next.connections.entries.sortedByDescending { it.value.touchedAt }
                        .take(64).associate { it.toPair() },
                    catalog = next.catalog.entries.toList().takeLast(256).associate { it.toPair() },
                )
                if (dirty.trySend(Unit).isFailure) {
                    report("Context metadata persistence is unavailable")
                }
            }
        }
    }

    @Serializable private data class State(
        val connections: Map<String, Entry> = emptyMap(),
        val catalog: Map<String, ModelLimits> = emptyMap(),
    )
    @Serializable private data class Entry(
        val limits: ModelLimits = ModelLimits(),
        val calibration: UsageCalibration = UsageCalibration(),
        val refreshedAt: Long = 0,
        val touchedAt: Long = 0,
        val attemptedAt: Long = 0,
        val refreshFailed: Boolean = false,
        val maxSuccessRaw: Long = 0,
        val successAt: Long = 0,
    )

    companion object {
        private val KEY = stringPreferencesKey("context.o200k.v1")
        private const val DAY_MS = 86_400_000L
        private const val MAX_METADATA_BYTES = 2L * 1024 * 1024
        private const val MAX_SUCCESS_AGE = 30L * DAY_MS

        fun catalogProvider(provider: OpenAiProviderConfig): String? = provider.catalogProvider()

        private fun JsonObject.number(name: String): Long? {
            val value = get(name) ?: return null
            if (value is kotlinx.serialization.json.JsonNull) return null
            return (value as? JsonPrimitive)?.longOrNull?.also {
                require(it in 1..16_777_216) { "Invalid model limit" }
            } ?: throw IllegalArgumentException("Invalid model limit")
        }
    }
}
