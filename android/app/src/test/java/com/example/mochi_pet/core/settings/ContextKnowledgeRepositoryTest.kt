package com.example.mochi_pet.core.settings

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.core.stringPreferencesKey
import com.example.mochi_pet.core.agent.llm.OpenAiProviderConfig
import com.example.mochi_pet.core.agent.llm.ProviderType
import com.example.mochi_pet.core.agent.context.ModelLimits
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeout
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.After
import org.junit.Assert.*
import org.junit.Test

class ContextKnowledgeRepositoryTest {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val store = MemoryStore()
    private val reports = mutableListOf<String>()
    private val config = OpenAiProviderConfig(
        endpoint = "https://api.groq.com/openai/v1", model = "fixture",
        apiKey = "fixture-key", contextIdentity = "fixture-identity",
    )
    private val bundle = """{"groq/fixture":{"context":8192,"output":4096,"source":"catalog-snapshot"}}"""

    @After fun close() { scope.cancel() }

    @Test fun `packaged catalog resolves offline and validates all bundled limits`() = runBlocking {
        val catalog = java.io.File("src/main/assets/model-context-catalog.json").readText()
        val entries = kotlinx.serialization.json.Json.parseToJsonElement(catalog) as kotlinx.serialization.json.JsonObject
        val model = entries.keys.first { it.startsWith("groq/") }.substringAfter('/')
        val repository = ContextKnowledgeRepository(store, { catalog }, scope, { reports += it })
        val snapshot = repository.snapshot(OpenAiProviderConfig(
            endpoint = config.endpoint, model = model, apiKey = "fixture",
        ))
        assertTrue(snapshot.limits.context != null || snapshot.limits.input != null)
        assertEquals("catalog-snapshot", snapshot.limits.source)
        assertEquals("stale", snapshot.metadataState)
        assertTrue(reports.isEmpty())
    }

    @Test fun `provider routing isolates endpoint products regions protocols and deployments`() {
        assertEquals("groq", ContextKnowledgeRepository.catalogProvider(config))
        for (endpoint in listOf(
            "https://proxy.invalid/openai/v1", "http://api.groq.com/openai/v1",
            "https://api.groq.com/openai/v1?tenant=other", "https://api.groq.com:444/openai/v1",
            "https://api.groq.com/other/v1", "https://user@api.groq.com/openai/v1",
        )) assertNull(ContextKnowledgeRepository.catalogProvider(provider(endpoint = endpoint)))
        assertNull(ContextKnowledgeRepository.catalogProvider(provider(providerType = ProviderType.AZURE_OPENAI)))
        assertEquals("moonshotai-cn", ContextKnowledgeRepository.catalogProvider(provider(endpoint = "https://api.moonshot.cn/v1")))
        assertEquals("moonshotai", ContextKnowledgeRepository.catalogProvider(provider(endpoint = "https://api.moonshot.ai/v1")))
    }

    @Test fun `provider metadata survives failed public refresh without sending credentials to catalog`() = runBlocking {
        val requests = java.util.Collections.synchronizedList(mutableListOf<okhttp3.Request>())
        val repository = repository { request ->
            requests += request
            if (request.url.host == "api.groq.com") {
                200 to """{"context_window":32768,"max_completion_tokens":8192}"""
            } else 503 to "{}"
        }
        val initial = repository.snapshot(config)
        assertEquals(8192L, initial.limits.context)
        awaitStored(""""refreshFailed":true""")
        val refreshed = repository.snapshot(config)
        assertEquals(32768L, refreshed.limits.context)
        assertEquals("provider", refreshed.limits.source)
        assertEquals("refresh-failed", refreshed.metadataState)
        assertEquals(2, requests.size)
        assertEquals("Bearer fixture-key", requests.first().header("Authorization"))
        assertNull(requests.last().header("Authorization"))
        assertFalse(requests.last().url.toString().contains("fixture"))
        assertTrue(reports.all { !it.contains("fixture-key") })
    }

    @Test fun `malformed limits retain offline snapshot and throttle refresh failures`() = runBlocking {
        var requests = 0
        val repository = repository { requests++; 200 to """{"context_window":-1}""" }
        repository.snapshot(config)
        awaitStored(""""refreshFailed":true""")
        repeat(3) { assertEquals(8192L, repository.snapshot(config).limits.context) }
        assertEquals(1, requests)
        assertTrue(reports.isNotEmpty())
    }

    @Test fun `custom proxy has unknown capacity and configuration scoped calibration`() = runBlocking {
        val repository = repository { error("Unknown endpoint must not refresh") }
        val proxy = provider(endpoint = "https://proxy.invalid/v1")
        assertNull(repository.snapshot(proxy).limits.context)
        assertEquals("discovery-unavailable", repository.snapshot(proxy).metadataState)
        repeat(3) { repository.observe(proxy.contextIdentity, 4000, 6000) }
        assertEquals(1.5, repository.snapshot(proxy).calibration.multiplier, 0.001)
        assertEquals(2.0, repository.snapshot(provider(endpoint = proxy.endpoint, contextIdentity = "changed")).calibration.multiplier, 0.001)
    }

    @Test fun `Azure explains unavailable discovery without guessing capacity and accepts explicit provider limits`() = runBlocking {
        val repository = repository { error("Azure deployment must not query a public model catalog") }
        val azure = provider(endpoint = "https://fixture.openai.azure.com", providerType = ProviderType.AZURE_OPENAI)
        val initial = repository.snapshot(azure)
        assertEquals("discovery-unavailable", initial.metadataState)
        assertNull(initial.limits.context)
        assertNull(initial.limits.input)

        repository.successful(azure.contextIdentity, 5000)
        repository.tighten(azure.contextIdentity, ModelLimits(output = 4096, source = "provider"))
        val outputOnly = repository.snapshot(azure)
        assertEquals("discovery-unavailable", outputOnly.metadataState)
        assertNull(outputOnly.limits.input)
        assertNull(outputOnly.limits.context)

        repository.tighten(azure.contextIdentity, ModelLimits(input = 8192, source = "provider"))
        val confirmed = repository.snapshot(azure)
        assertEquals(8192L, confirmed.limits.input)
        assertEquals("provider", confirmed.limits.source)
        assertNotEquals("discovery-unavailable", confirmed.metadataState)
        val changed = repository.snapshot(provider(endpoint = azure.endpoint,
            providerType = ProviderType.AZURE_OPENAI, contextIdentity = "changed"))
        assertEquals("discovery-unavailable", changed.metadataState)
        assertNull(changed.limits.input)
    }

    @Test fun `one successful maximum is immediate while persistence is blocked and survives reopen`() = runBlocking {
        val entered = CompletableDeferred<Unit>()
        val release = CompletableDeferred<Unit>()
        store.beforeWrite = { entered.complete(Unit); release.await() }
        val repository = repository { error("Offline snapshot must not refresh") }
        repository.cachedSnapshot(config)
        repository.successful(config.contextIdentity, 5000)
        entered.await()
        withTimeout(1000) {
            repository.successful(config.contextIdentity, 4000)
            assertEquals(5000L, repository.cachedSnapshot(config).maxSuccessRaw)
            repository.successful(config.contextIdentity, 6000)
            assertEquals(6000L, repository.cachedSnapshot(config).maxSuccessRaw)
            assertEquals(0L, repository.cachedSnapshot(provider(contextIdentity = "changed")).maxSuccessRaw)
        }
        release.complete(Unit)
        awaitStored(""""maxSuccessRaw":6000""")
        val reopened = repository { error("Offline snapshot must not refresh") }
        assertEquals(6000L, reopened.cachedSnapshot(config).maxSuccessRaw)
        assertEquals(8192L, reopened.cachedSnapshot(config).limits.context)
    }

    @Test fun `successful maximum expires and never becomes a capacity`() = runBlocking {
        var now = 172_800_000L
        val repository = ContextKnowledgeRepository(store, { "{}" }, scope, { reports += it }, { now })
        val proxy = provider(endpoint = "https://proxy.invalid/v1")
        repository.successful(proxy.contextIdentity, 5000)
        assertNull(repository.cachedSnapshot(proxy).limits.context)
        now += 31L * 24 * 60 * 60 * 1000
        assertEquals(0L, repository.cachedSnapshot(proxy).maxSuccessRaw)
        repository.successful(proxy.contextIdentity, 1000)
        assertEquals(1000L, repository.cachedSnapshot(proxy).maxSuccessRaw)
        assertNull(repository.cachedSnapshot(proxy).limits.input)
    }

    private fun repository(reply: (okhttp3.Request) -> Pair<Int, String>) = ContextKnowledgeRepository(
        store, { bundle }, scope, { synchronized(reports) { reports += it } }, { 172_800_000L },
        OkHttpClient.Builder().addInterceptor { chain ->
            val (code, body) = reply(chain.request())
            Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1)
                .code(code).message("fixture").body(body.toResponseBody()).build()
        }.build(),
    )

    private suspend fun awaitStored(text: String) = withTimeout(5000) {
        store.data.first { it[stringPreferencesKey("context.o200k.v1")].orEmpty().contains(text) }
    }

    private fun provider(
        endpoint: String = config.endpoint,
        providerType: ProviderType = config.providerType,
        contextIdentity: String = "fixture-identity",
    ) = OpenAiProviderConfig(endpoint = endpoint, providerType = providerType,
        model = config.model, apiKey = config.apiKey, contextIdentity = contextIdentity)

    private class MemoryStore : DataStore<Preferences> {
        override val data = MutableStateFlow(emptyPreferences())
        var beforeWrite: suspend () -> Unit = {}
        private val gate = Mutex()
        override suspend fun updateData(transform: suspend (Preferences) -> Preferences): Preferences =
            gate.withLock { beforeWrite(); transform(data.value).also { data.value = it } }
    }
}
