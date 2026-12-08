package com.example.mochi_ha

import java.net.InetAddress
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.JsonObject
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.SocketPolicy
import okhttp3.tls.HandshakeCertificates
import okhttp3.tls.HeldCertificate
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test

class HaClientTest {
    private val server = MockWebServer()
    private lateinit var config: HaConnection

    @Before fun start() {
        server.start()
        config = HaConnection(name = "My instance", endpoint = server.url("/api/mcp/assist").toString(),
            allowLan = true, allowHttp = true, accessToken = "fixture-token")
    }
    @After fun stop() { server.shutdown() }

    @Test fun `private addresses and plaintext require separate explicit permission including literal IPs`() {
        listOf("127.0.0.1", "::1", "192.168.1.2", "10.1.2.3", "172.16.1.2", "100.64.1.2", "fd00::1").forEach {
            val address = InetAddress.getByName(it)
            fails(HaError.NETWORK_POLICY) {
                HaNetwork.validateAddresses(listOf(address), config.copy(allowLan = false, endpoint = "https://ha.example/api/mcp"))
            }
            HaNetwork.validateAddresses(listOf(address), config)
        }
        for (address in listOf("0.0.0.0", "0.0.0.1", "169.254.169.254", "fe80::1", "224.0.0.1", "255.255.255.255")) {
            fails(HaError.NETWORK_POLICY) { HaNetwork.validateAddresses(listOf(InetAddress.getByName(address)), config) }
        }
        fails(HaError.NETWORK_POLICY) { HaNetwork.client(config.copy(allowLan = false, endpoint = "https://127.0.0.1/api/mcp")) }
        fails(HaError.NETWORK_POLICY) { HaNetwork.client(config.copy(endpoint = "http://8.8.8.8/api/mcp")) }
        fails(HaError.NETWORK_POLICY) { HaNetwork.client(config.copy(allowHttp = false)) }
        for (url in listOf("https://user:secret@ha.example/api/mcp", "https://ha.example/api/mcp?token=x",
            "https://ha.example/api/states", "https://ha.example/api/mcp#fragment")) {
            fails(HaError.INVALID_INPUT) { HaNetwork.url(config.copy(endpoint = url)) }
        }
    }

    @Test fun `MCP handshake pagination names and session routing are preserved`() = runBlocking {
        initialize()
        enqueue("""{"tools":[${tool("GetLiveContext")}],"nextCursor":"page-two"}""", 2)
        enqueue("""{"tools":[${tool("HassTurnOn")}]}""", 3)
        val client = HaMcpClient(config)
        client.initialize()
        assertEquals(listOf("GetLiveContext", "HassTurnOn"), client.tools().map { it.name })
        val init = server.takeRequest()
        assertEquals("Bearer fixture-token", init.getHeader("Authorization"))
        assertEquals("initialize", parseHaObject(init.body.readUtf8()).text("method"))
        assertEquals("notifications/initialized", parseHaObject(server.takeRequest().body.readUtf8()).text("method"))
        val tools = server.takeRequest()
        assertEquals("session-one", tools.getHeader("Mcp-Session-Id"))
        assertEquals("2025-03-26", tools.getHeader("MCP-Protocol-Version"))
        assertEquals("page-two", (parseHaObject(server.takeRequest().body.readUtf8())["params"] as JsonObject).text("cursor"))
    }

    @Test fun `SSE notifications are skipped and embedded credentials never cross the result boundary`() = runBlocking {
        val content = """{"jsonrpc":"2.0","id":1,"result":{"content":[{"type":"text","text":"fixture-token"}]}}"""
        server.enqueue(MockResponse().addHeader("Content-Type", "text/event-stream")
            .setChunkedBody(": heartbeat\n\ndata: {\"jsonrpc\":\"2.0\",\"method\":\"notifications/progress\"}\n\n" +
                "data: $content\n\n", 11))
        val result = HaMcpClient(config).call("HassTurnOn", JsonObject(emptyMap()))
        assertFalse(result.toString().contains("fixture-token"))
        assertTrue(result.toString().contains("[redacted]"))
    }

    @Test fun `remote errors mismatched IDs redirects and oversized responses never become success`() = runBlocking {
        enqueue("""{"content":[],"isError":true}""", 1)
        failsSuspend(HaError.REMOTE_TOOL) { HaMcpClient(config).call("HassTurnOn", JsonObject(emptyMap())) }
        enqueue("""{"content":[]}""", 99)
        failsSuspend(HaError.PROTOCOL) { HaMcpClient(config).call("HassTurnOn", JsonObject(emptyMap())) }
        server.enqueue(MockResponse().setResponseCode(307).addHeader("Location", server.url("/redirect")))
        failsSuspend(HaError.CONNECTION) { HaMcpClient(config).call("HassTurnOn", JsonObject(emptyMap())) }
        server.enqueue(MockResponse().addHeader("Content-Type", "application/json").setChunkedBody("x".repeat(262_145), 511))
        failsSuspend(HaError.LIMIT) { HaMcpClient(config).call("GetLiveContext", JsonObject(emptyMap())) }
        assertEquals(4, server.requestCount)
    }

    @Test fun `503 Retry-After cannot silently replay an action`() = runBlocking {
        server.enqueue(MockResponse().setResponseCode(503).addHeader("Retry-After", "0"))
        enqueue("""{"content":[]}""", 1)
        failsSuspend(HaError.CONNECTION) { HaMcpClient(config).call("HassTurnOn", JsonObject(emptyMap())) }
        assertEquals(1, server.requestCount)
    }

    @Test fun `stateful sessions are closed after discovery without calling any device tool`() = runBlocking {
        initialize()
        enqueue("""{"tools":[${tool("GetLiveContext")}]}""", 2)
        server.enqueue(MockResponse().setResponseCode(204))
        assertEquals(1, HaMcpClient(config).withSession { tools() }.size)
        repeat(3) { server.takeRequest() }
        val close = server.takeRequest()
        assertEquals("DELETE", close.method)
        assertEquals("/api/mcp/assist", close.path)
        assertEquals("session-one", close.getHeader("Mcp-Session-Id"))
        assertEquals(4, server.requestCount)
    }

    @Test fun `cancelled dispatched calls are not retried`() = runBlocking {
        server.enqueue(MockResponse().setSocketPolicy(SocketPolicy.NO_RESPONSE))
        val pending = async { HaMcpClient(config).call("HassTurnOn", JsonObject(emptyMap())) }
        withTimeout(3_000) {
            kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { server.takeRequest() }
            pending.cancelAndJoin()
        }
        assertEquals(1, server.requestCount)
    }

    @Test fun `schema changes invalidate aliases and selection is never inferred from readonly hints`() {
        val first = HaTool("GetLiveContext", "Read context", parseHaObject("""{"type":"object"}"""), true)
        val changed = first.copy(schema = parseHaObject("""{"type":"object","properties":{"new":{"type":"string"}}}"""))
        assertNotEquals(config.alias(first), config.alias(changed))
        assertTrue(config.copy(tools = listOf(first)).definitions().isEmpty())
        assertTrue(config.copy(tools = listOf(changed), allowed = setOf(first.fingerprint)).definitions().isEmpty())
        assertNotEquals(config.alias(first), config.copy(id = java.util.UUID.randomUUID().toString()).alias(first))
        assertFalse(config.toString().contains(config.accessToken))
    }

    @Test fun `TLS rejects an untrusted local certificate rather than downgrading or trusting all`() = runBlocking {
        val certificate = HeldCertificate.Builder().commonName("HA fixture")
            .addSubjectAlternativeName("localhost").build()
        server.useHttps(HandshakeCertificates.Builder().heldCertificate(certificate).build().sslSocketFactory(), false)
        failsSuspend(HaError.CONNECTION) {
            HaMcpClient(config.copy(endpoint = server.url("/api/mcp").toString()))
                .call("GetLiveContext", JsonObject(emptyMap()))
        }
        assertEquals(0, server.requestCount)
    }

    @Test fun `selected tool count and aggregate schema limits apply across instances`() {
        val tools = (1..33).map { HaTool("tool$it", "Fixture", parseHaObject("""{"type":"object"}""")) }
        validateConnections(listOf(config.copy(tools = tools, allowed = tools.take(32).map { it.fingerprint }.toSet())))
        fails(HaError.LIMIT) {
            validateConnections(listOf(config.copy(tools = tools, allowed = tools.map { it.fingerprint }.toSet())))
        }
        val large = (1..8).map {
            HaTool("tool$it", "Fixture",
                parseHaObject("""{"type":"object","description":"${"x".repeat(55 * 1_024)}"}"""))
        }
        fails(HaError.LIMIT) {
            validateConnections(listOf(config.copy(tools = large, allowed = large.map { it.fingerprint }.toSet())))
        }
    }

    @Test fun `cancelling OAuth closes the loopback listener without exchanging a token`() = runBlocking {
        val opened = CompletableDeferred<String>()
        val pending = async {
            HaOAuth.authorize(config) {
                opened.complete(it)
                awaitCancellation()
            }
        }
        val authorization = withTimeout(3_000) { opened.await() }.toHttpUrl()
        val callback = requireNotNull(authorization.queryParameter("redirect_uri")).toHttpUrl()
        withTimeout(3_000) { pending.cancelAndJoin() }
        try {
            java.net.Socket().use { it.connect(java.net.InetSocketAddress("127.0.0.1", callback.port), 500) }
            fail("OAuth callback listener must close on cancellation")
        } catch (_: java.net.ConnectException) {
            assertEquals(0, server.requestCount)
        }
    }

    @Test fun `OAuth PKCE and refresh preserve client identity and never send bearer credentials to token endpoint`() = runBlocking {
        assertEquals("E9Melhoa2OwvFrEMTJguCHaoeK1t8URWbuGJSstw-cM",
            HaOAuth.challenge("dBjftJeZ4CVP-mB92K27uhbUJU1p1r_wW1gFWFOEjXk"))
        server.enqueue(MockResponse().setBody(
            """{"access_token":"replacement-token","expires_in":1800,"token_type":"Bearer"}"""))
        val refreshed = HaOAuth.refresh(config.copy(refreshToken = "refresh-fixture", clientId = "http://127.0.0.1:1234/"))
        assertEquals("replacement-token", refreshed.accessToken)
        assertEquals("refresh-fixture", refreshed.refreshToken)
        assertEquals(config.revision, refreshed.revision)
        val request = server.takeRequest()
        assertEquals("/auth/token", request.path)
        assertNull(request.getHeader("Authorization"))
        val form = request.body.readUtf8()
        assertTrue(form.contains("grant_type=refresh_token") && form.contains("refresh_token=refresh-fixture"))
        assertTrue(form.contains("client_id=http%3A%2F%2F127.0.0.1%3A1234%2F"))
    }

    @Test fun `OAuth loopback flow validates state and exchanges a PKCE code without public callback hosting`() = runBlocking {
        server.enqueue(MockResponse().setBody(
            """{"access_token":"oauth-fixture","refresh_token":"refresh-fixture","expires_in":1800,"token_type":"Bearer"}"""))
        val authorized = withTimeout(5_000) {
            HaOAuth.authorize(config) { authorization ->
                val url = authorization.toHttpUrl()
                assertEquals("/auth/authorize", url.encodedPath)
                assertEquals("S256", url.queryParameter("code_challenge_method"))
                val redirect = requireNotNull(url.queryParameter("redirect_uri"))
                val state = requireNotNull(url.queryParameter("state"))
                val http = OkHttpClient.Builder().callTimeout(2, TimeUnit.SECONDS).build()
                http.read(okhttp3.Request.Builder().url("$redirect?state=wrong&code=unused").build()) {
                    assertEquals(400, it.code)
                }
                http.read(okhttp3.Request.Builder().url("$redirect?state=$state&code=code-fixture").build()) {
                    assertEquals(200, it.code)
                }
            }
        }
        assertEquals("oauth-fixture", authorized.accessToken)
        assertEquals("refresh-fixture", authorized.refreshToken)
        val request = server.takeRequest()
        val form = request.body.readUtf8()
        assertTrue(form.contains("code=code-fixture") && form.contains("code_verifier="))
    }

    private fun initialize() {
        server.enqueue(MockResponse().addHeader("Content-Type", "application/json").addHeader("Mcp-Session-Id", "session-one")
            .setBody("""{"jsonrpc":"2.0","id":1,"result":{"protocolVersion":"2025-03-26","capabilities":{},"serverInfo":{"name":"HA","version":"1"}}}"""))
        server.enqueue(MockResponse().setResponseCode(202))
    }

    private fun enqueue(result: String, id: Int) {
        server.enqueue(MockResponse().addHeader("Content-Type", "application/json")
            .setBody("""{"jsonrpc":"2.0","id":$id,"result":$result}"""))
    }

    private fun tool(name: String): String =
        """{"name":"$name","description":"Fixture tool","inputSchema":{"type":"object"}}"""

    private fun fails(code: HaError, action: () -> Unit) {
        try { action(); fail("Expected $code") } catch (failure: HaException) { assertEquals(code, failure.code) }
    }
    private suspend fun failsSuspend(code: HaError, action: suspend () -> Any) {
        try { action(); fail("Expected $code") } catch (failure: HaException) { assertEquals(code, failure.code) }
    }
}
