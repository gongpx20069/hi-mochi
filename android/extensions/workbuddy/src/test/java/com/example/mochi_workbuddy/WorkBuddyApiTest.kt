package com.example.mochi_workbuddy

import java.util.Base64
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.*
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.Assert.*
import org.junit.Test

class WorkBuddyApiTest {
    @Test fun `personal login and devices use only extension session and bounded account responses`() = runBlocking {
        val server = MockWebServer()
        try {
            val api = WorkBuddyApi(server.url("/").toString().trimEnd('/'))
            server.enqueue(MockResponse().setBody("""{"data":{"accounts":[{"uid":"me","type":"personal"}]}}"""))
            assertEquals("me", api.account("session=fixture"))
            assertEquals("session=fixture", server.takeRequest().getHeader("Cookie"))
            server.enqueue(MockResponse().setBody("""{"data":{"devices":[{"deviceType":"local","deviceId":"pc","remoteViewFlag":1},{"deviceType":"cloud","deviceId":"cloud"}]}}"""))
            assertEquals(listOf("pc"), api.devices("session=fixture", "me").map { it.text("deviceId") })
            assertEquals("me", server.takeRequest().getHeader("X-User-Id"))
            server.enqueue(MockResponse().setResponseCode(401))
            assertTrue(runCatching { api.devices("session=fixture", "me") }.exceptionOrNull() is AuthorizationExpired)
        } finally { server.shutdown() }
    }

    @Test fun `channel envelopes round trip with authorized scope and reject altered or expired version`() {
        val key = Base64.getEncoder().encodeToString(ByteArray(32) { (it + 1).toByte() })
        val credentials = buildJsonObject {
            put("keyVersion", "v1")
            for (name in listOf("encryptionKeys", "signingKeys")) putJsonObject(name) { put("reply:#me", key) }
        }
        val codec = WorkBuddyEnvelope(credentials)
        val body = buildJsonObject { put("success", true); put("result", "hello") }
        val envelope = codec.encode(body, "reply:request#me", "pc")
        assertEquals(body.toString(), codec.decode(envelope, "reply:request#me").decodeToString())
        assertTrue(runCatching { codec.decode(JsonObject(envelope + ("senderDeviceId" to JsonPrimitive("other"))), "reply:request#me") }.isFailure)
        assertTrue(runCatching { codec.decode(JsonObject(envelope + ("keyVersion" to JsonPrimitive("v2"))), "reply:request#me") }.isFailure)
        assertTrue(runCatching { codec.decode(envelope, "reply:request#someone-else") }.isFailure)
    }

    @Test fun `history projection excludes reasoning and tool payloads`() {
        val record = buildJsonObject {
            put("id", "r")
            put("state", "completed")
            putJsonArray("assistantMessage") {
                addJsonObject { put("type", "thinking"); put("text", "private reasoning") }
                addJsonObject { put("type", "tool_result"); put("text", "unselected tool output") }
                addJsonObject { put("type", "text"); put("text", "Visible answer") }
            }
        }
        assertEquals("Visible answer", projectRequest(record).text("assistant"))
    }

    @Test fun `projection exposes truncation and preserves Unicode through continuation`() {
        val text = "\uD83D\uDE00".repeat(5001)
        val record = buildJsonObject {
            put("id", "r"); put("assistantMessage", text)
            putJsonArray("userMessage") {
                addJsonObject { put("type", "thinking"); put("text", "hidden") }
                addJsonObject { put("type", "text"); put("text", "Question") }
            }
        }
        val first = projectRequest(record)
        assertTrue(first.getValue("truncated").jsonPrimitive.boolean)
        assertEquals(4000, first.getValue("next_offset").jsonPrimitive.int)
        val rest = projectRequest(record, 4000, expectedVersion = first.text("version"))
        assertEquals(text, first.text("assistant") + rest.text("assistant"))
        assertFalse(rest.getValue("has_more").jsonPrimitive.boolean)
        assertFalse("next_offset" in rest)
        assertFalse(first.toString().contains("hidden"))
        val limited = projectRequest(buildJsonObject {
            put("id", "r")
            putJsonArray("assistantMessage") { repeat(65) { add("text") } }
        })
        assertTrue(limited.getValue("text_limited").jsonPrimitive.boolean)
        assertTrue(limited.getValue("truncated").jsonPrimitive.boolean)
        assertFalse(limited.getValue("has_more").jsonPrimitive.boolean)
    }
}
