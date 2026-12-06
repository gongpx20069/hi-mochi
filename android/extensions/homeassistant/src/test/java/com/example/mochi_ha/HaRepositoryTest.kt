package com.example.mochi_ha

import android.app.Application
import androidx.test.core.app.ApplicationProvider
import java.util.Base64
import java.util.UUID
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
class HaRepositoryTest {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val server = MockWebServer()
    private lateinit var repository: HaRepository
    private lateinit var connection: HaConnection
    private val tool = HaTool("HassTurnOn", "Fixture tool", parseHaObject("""{"type":"object"}"""))

    @Before fun setup(): Unit = runBlocking {
        server.start()
        val context = ApplicationProvider.getApplicationContext<Application>()
        repository = HaRepository(context, scope, object : HaCipher {
            override fun encrypt(value: String): String = Base64.getEncoder().encodeToString(value.toByteArray())
            override fun decrypt(value: String): String = Base64.getDecoder().decode(value).toString(Charsets.UTF_8)
        })
        withTimeout(5_000) { repository.state.first { !it.loading } }
        connection = HaConnection(name = "User chosen", endpoint = server.url("/api/mcp/assist").toString(),
            allowLan = true, allowHttp = true, accessToken = "fixture-token", tools = listOf(tool),
            allowed = setOf(tool.fingerprint))
        repository.save(connection, null)
        withTimeout(5_000) { repository.state.first { it.connections.isNotEmpty() } }
    }

    @After fun cleanup() {
        scope.cancel()
        server.shutdown()
    }

    @Test fun `unselected tools stale revisions and removed connections cannot dispatch`() = runBlocking {
        fails(HaError.CHANGED) { executeHa(repository, connection.alias(tool), arguments("old-revision")) }
        fails(HaError.CHANGED) { executeHa(repository, "ha_unknown", arguments(connection.revision)) }
        val updated = connection.copy(revision = UUID.randomUUID().toString(), allowed = emptySet())
        repository.save(updated, connection.revision)
        fails(HaError.CHANGED) { executeHa(repository, connection.alias(tool), arguments(connection.revision)) }
        fails(HaError.CHANGED) { repository.save(connection, connection.revision) }
        repository.disconnect()
        fails(HaError.CHANGED) { repository.current(updated.id, updated.revision) }
        assertEquals(0, server.requestCount)
    }

    @Test fun `changed server schema prevents the action without replay or implicit permission`() = runBlocking {
        handshake("""{"type":"object","properties":{"new":{"type":"string"}}}""")
        fails(HaError.CHANGED) { executeHa(repository, connection.alias(tool), arguments(connection.revision)) }
        assertEquals(3, server.requestCount)
    }

    @Test fun `selected tool dispatch removes host metadata and preserves a verified result`() = runBlocking {
        handshake()
        server.enqueue(json("""{"jsonrpc":"2.0","id":3,"result":{"content":[{"type":"text","text":"accepted"}]}}"""))
        val result = executeHa(repository, connection.alias(tool), arguments(connection.revision))
        assertTrue(result.toString().contains("accepted"))
        repeat(3) { server.takeRequest() }
        val request = parseHaObject(server.takeRequest().body.readUtf8())
        assertEquals("tools/call", request.text("method"))
        assertFalse(request.toString().contains("_ha_revision"))
        assertFalse(result.toString().contains("fixture-token"))
    }

    @Test fun `revocation while an action is in flight rejects its late result and never retries`() = runBlocking {
        handshake()
        server.enqueue(json("""{"jsonrpc":"2.0","id":3,"result":{"content":[]}}""").setBodyDelay(500, TimeUnit.MILLISECONDS))
        val result = async {
            fails(HaError.CHANGED) { executeHa(repository, connection.alias(tool), arguments(connection.revision)) }
        }
        withTimeout(5_000) {
            kotlinx.coroutines.withContext(Dispatchers.IO) { repeat(4) { server.takeRequest() } }
            repository.remove(connection.id, connection.revision)
            result.await()
        }
        assertEquals(4, server.requestCount)
    }

    private fun arguments(revision: String) = buildJsonObject { put("_ha_revision", revision) }

    private fun handshake(schema: String = """{"type":"object"}""") {
        server.enqueue(json("""{"jsonrpc":"2.0","id":1,"result":{"protocolVersion":"2025-03-26"}}"""))
        server.enqueue(MockResponse().setResponseCode(202))
        server.enqueue(json("""{"jsonrpc":"2.0","id":2,"result":{"tools":[{"name":"HassTurnOn","description":"Fixture tool","inputSchema":$schema}]}}"""))
    }

    private fun json(body: String) = MockResponse().addHeader("Content-Type", "application/json").setBody(body)

    private suspend fun fails(error: HaError, action: suspend () -> Any) {
        try { action(); fail("Expected $error") } catch (failure: HaException) { assertEquals(error, failure.code) }
    }
}
