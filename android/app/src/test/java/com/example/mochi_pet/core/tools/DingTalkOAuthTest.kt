package com.example.mochi_pet.core.tools

import com.example.mochi_pet.core.mcp.McpAuthenticationException
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.*
import kotlinx.serialization.json.*
import okhttp3.*
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.ResponseBody.Companion.toResponseBody
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okio.Buffer
import org.junit.Assert.*
import org.junit.Test

class DingTalkOAuthTest {
    @Test fun `managed device login validates organization and needs no client secret`() = runBlocking {
        val requests = mutableListOf<Request>()
        val client = fixture(requests) { request ->
            when (request.url.encodedPath) {
                "/cli/clientId" -> """{"success":true,"result":"fixture-client"}"""
                "/oauth2/device/code.json" -> grant
                "/cli/oauth/device/poll" -> """{"success":true,"data":{"status":"APPROVED","authCode":"fixture-code"}}"""
                "/oauth2/getToken" -> {
                    val body = Json.parseToJsonElement(Buffer().also { request.body!!.writeTo(it) }.readUtf8()).jsonObject
                    assertEquals(setOf("clientId", "authCode", "grantType"), body.keys)
                    assertEquals("fixture-code", body["authCode"]!!.jsonPrimitive.content)
                    tokens
                }
                "/cli/cliAuthEnabled" -> {
                    assertEquals("synthetic-access", request.header("x-user-access-token"))
                    """{"success":true,"result":{"cliAuthEnabled":true}}"""
                }
                else -> error("Unexpected fixture request")
            }
        }
        var opened = ""
        val result = client.authorize { opened = it }
        assertEquals("https://login.dingtalk.com/oauth2/device?user_code=fixture", opened)
        assertEquals("synthetic-access", result.accessToken)
        assertEquals("synthetic-refresh", result.refreshToken)
        assertEquals(5, requests.size)
        assertTrue(requests.all { it.header("Authorization") == null })
    }

    @Test fun `poll envelopes remain atomic and denied authorization never exchanges tokens`() = runBlocking {
        for (poll in listOf(
            """{"success":false,"data":{"status":"REJECTED"}}""",
            """{"success":true,"data":{"status":"APPROVED"},"result":{"status":"APPROVED","authCode":"wrong-envelope"}}""",
        )) {
            val requests = mutableListOf<Request>()
            val client = fixture(requests) {
                when (it.url.encodedPath) {
                    "/cli/clientId" -> """{"success":true,"result":"fixture-client"}"""
                    "/oauth2/device/code.json" -> grant
                    "/cli/oauth/device/poll" -> poll
                    else -> error("Must not exchange a rejected or mixed response")
                }
            }
            assertThrows(McpAuthenticationException::class.java) { runBlocking { client.authorize {} } }
            assertEquals(3, requests.size)
        }
    }

    @Test fun `legacy device polling and disabled organization fail closed without admin requests`() = runBlocking {
        val requests = mutableListOf<Request>()
        val client = fixture(requests) {
            when (it.url.encodedPath) {
                "/cli/clientId" -> """{"success":true,"result":"fixture-client"}"""
                "/oauth2/device/code.json" -> grant.replace(",\"flowId\":\"fixture-flow\"", "")
                "/oauth2/device/token.json" -> """{"success":true,"result":{"authCode":"fixture-code"}}"""
                "/oauth2/getToken" -> tokens
                "/cli/cliAuthEnabled" -> """{"success":true,"result":{"cliAuthEnabled":false}}"""
                else -> error("Must not request administrative approval")
            }
        }
        val error = assertThrows(McpAuthenticationException::class.java) { runBlocking { client.authorize {} } }
        assertEquals(DINGTALK_ORG_ACCESS, error.message)
        assertEquals(5, requests.size)
    }

    @Test fun `refresh rejects another account malformed payload and reflected secrets`() = runBlocking {
        for (response in listOf(
            tokens.replace("fixture-user", "another-user"),
            tokens.replace("\"expiresIn\":3600", "\"expiresIn\":0"),
            """{"errorCode":"expired","errorMsg":"synthetic-refresh"}""",
            """{"accessToken":"synthetic-access"""",
        )) {
            val client = fixture(mutableListOf()) { response }
            val error = assertThrows(McpAuthenticationException::class.java) {
                runBlocking { client.refresh("fixture-client", "synthetic-refresh", """["fixture-corp","fixture-user"]""") }
            }
            assertTrue(generateSequence<Throwable>(error) { it.cause }.none {
                it.toString().contains("synthetic-access") || it.toString().contains("synthetic-refresh")
            })
        }
    }

    @Test fun `access failures explain the actual gate without exposing provider messages`() = runBlocking {
        val cases = mapOf(
            """{"success":true,"result":{"cliAuthEnabled":false,"userScope":"specified"}}""" to DINGTALK_USER_ACCESS,
            """{"success":true,"result":{"cliAuthEnabled":false,"userScope":"forbidden","channelScope":"specified"}}""" to DINGTALK_USER_ACCESS,
            """{"success":true,"result":{"cliAuthEnabled":false,"channelScope":"specified"}}""" to DINGTALK_CHANNEL_ACCESS,
            """{"success":false,"errorCode":"CHANNEL_REQUIRED"}""" to DINGTALK_CHANNEL_ACCESS,
            """{"success":false,"errorCode":"ENTERPRISE_NOT_AUTHORIZED","errorMsg":"synthetic-access"}""" to DINGTALK_ENTERPRISE_ACCESS,
            """{"success":false,"errorCode":"NO_AUTH"}""" to DINGTALK_RECONNECT,
            """{"success":false,"errorMsg":"synthetic-access"}""" to DINGTALK_ACCESS_CHECK_FAILED,
            """{"success":true,"result":{}}""" to DINGTALK_ACCESS_CHECK_FAILED,
        )
        for ((response, expected) in cases) {
            val client = fixture(mutableListOf()) { response }
            val error = assertThrows(McpAuthenticationException::class.java) {
                runBlocking { client.checkAccess("synthetic-access") }
            }
            assertEquals(expected, error.message)
            assertFalse(error.toString().contains("synthetic-access"))
        }
    }

    @Test fun `untrusted browser destination is rejected before opening or polling`() = runBlocking {
        val requests = mutableListOf<Request>()
        val client = fixture(requests) {
            if (it.url.encodedPath == "/cli/clientId") """{"success":true,"result":"fixture-client"}"""
            else grant.replace("https://login.dingtalk.com/oauth2/device", "https://example.com/steal")
        }
        var opened = false
        assertThrows(McpAuthenticationException::class.java) { runBlocking { client.authorize { opened = true } } }
        assertFalse(opened)
        assertEquals(2, requests.size)
    }

    @Test fun `HTTP failures distinguish throttling service outages and authentication without leaking bodies`() = runBlocking {
        for ((code, expected) in mapOf(
            401 to DINGTALK_RECONNECT,
            403 to DINGTALK_REQUEST_FAILED,
            429 to DINGTALK_RATE_LIMITED,
            503 to DINGTALK_SERVICE_UNAVAILABLE,
        )) {
            val requests = mutableListOf<Request>()
            val client = fixture(requests, code) { """{"errorMsg":"synthetic-refresh"}""" }
            for (checkAccess in listOf(false, true)) {
                val error = assertThrows(McpAuthenticationException::class.java) {
                    runBlocking {
                        if (checkAccess) client.checkAccess("synthetic-access") else client.authorize {}
                    }
                }
                assertEquals(expected, error.message)
                assertFalse(error.toString().contains("synthetic-refresh"))
            }
            assertEquals(2, requests.size)
        }
    }

    @Test fun `refresh preserves an unrotated token and permits optional identity metadata`() = runBlocking {
        val requests = mutableListOf<Request>()
        val client = fixture(requests) {
            if (it.url.encodedPath == "/oauth2/refreshToken") """{"accessToken":"new-synthetic-access","expiresIn":3600}"""
            else """{"success":true,"result":{"cliAuthEnabled":true}}"""
        }
        val result = client.refresh("fixture-client", "synthetic-refresh", null)
        assertEquals("synthetic-refresh", result.refreshToken)
        assertEquals("new-synthetic-access", result.accessToken)
        assertNull(result.identity)
        assertEquals(1, requests.size)
    }

    @Test fun `authorization cancels a stalled response and never follows redirects`() = runBlocking {
        MockWebServer().use { http ->
            val client = DingTalkOAuthClient(OkHttpClient.Builder().addInterceptor {
                it.proceed(it.request().newBuilder().url(http.url("/auth")).build())
            }.build())
            http.enqueue(MockResponse().setBody("""{"success":true,"result":"fixture-client"}""")
                .setBodyDelay(3, TimeUnit.SECONDS))
            assertThrows(TimeoutCancellationException::class.java) {
                runBlocking { withTimeout(500) { client.authorize {} } }
            }
            http.enqueue(MockResponse().setResponseCode(307).setHeader("Location", http.url("/leak")))
            assertThrows(McpAuthenticationException::class.java) { runBlocking { client.authorize {} } }
            assertEquals(2, http.requestCount)
        }
    }

    private fun fixture(requests: MutableList<Request>, code: Int = 200, respond: (Request) -> String): DingTalkOAuthClient =
        DingTalkOAuthClient(OkHttpClient.Builder().addInterceptor {
            requests.add(it.request())
            Response.Builder().request(it.request()).protocol(Protocol.HTTP_1_1).code(code).message("fixture")
                .body(respond(it.request()).toResponseBody("application/json".toMediaType())).build()
        }.build())

    private val grant = """{"success":true,"result":{"deviceCode":"fixture-device","userCode":"fixture","verificationUriComplete":"https://login.dingtalk.com/oauth2/device?user_code=fixture","expiresIn":600,"interval":2,"flowId":"fixture-flow"}}"""
    private val tokens = """{"accessToken":"synthetic-access","refreshToken":"synthetic-refresh","expiresIn":3600,"corpId":"fixture-corp","userId":"fixture-user"}"""
}
