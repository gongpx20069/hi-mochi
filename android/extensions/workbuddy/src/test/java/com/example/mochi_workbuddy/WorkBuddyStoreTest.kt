package com.example.mochi_workbuddy

import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.*
import org.junit.Assert.*
import org.junit.Test

class WorkBuddyStoreTest {
    private var saved = Session()
    private val requests = mutableListOf<JsonObject>()
    private var calls = 0
    private var permission = true
    private var failSend = false
    private var historyArgs = buildJsonArray {}
    private val remote = object : WorkBuddyRemote {
        override suspend fun account(cookie: String) = "owner"
        override suspend fun devices(cookie: String, user: String) = listOf(buildJsonObject {
            put("deviceId", "pc"); put("deviceName", "My computer"); put("remoteViewFlag", if (permission) 1 else 0)
        })
        override suspend fun invoke(session: Session, method: String, args: JsonArray): JsonElement {
            calls++
            return when (method.substringAfterLast(':')) {
                "list" -> buildJsonArray {}
                "requests" -> {
                    historyArgs = args
                    JsonArray(requests)
                }
                "cancel" -> JsonNull
                "sendPrompt" -> {
                    if (failSend) throw RemoteFailure("Disconnected after submission.")
                    requests += buildJsonObject {
                        put("id", "r1"); put("state", "running"); put("userMessage", args[1])
                    }
                    JsonNull
                }
                else -> error("Unexpected test method")
            }
        }
        override fun close() = Unit
    }
    private fun store() = WorkBuddyStore(remote, saved) { saved = it }
    private fun args(action: String, block: JsonObjectBuilder.() -> Unit = {}) = buildJsonObject {
        put("action", action); put("_connection", saved.revision); block()
    }
    private suspend fun connected(): WorkBuddyStore = store().apply {
        signIn("own-browser-session")
        chooseDevice("pc")
    }
    private suspend fun send(store: WorkBuddyStore) = store.execute(args("send") {
        put("conversation_id", "chat"); put("content", "Draft an outline")
    })

    @Test fun `selection requires live desktop permission and disconnect revokes stale handles`() = runBlocking {
        val store = store()
        store.signIn("own-browser-session")
        permission = false
        assertTrue(runCatching { store.chooseDevice("pc") }.isFailure)
        assertEquals("", saved.revision)
        assertEquals(0, calls)
        permission = true
        store.chooseDevice("pc")
        val previous = args("read") { put("conversation_id", "chat") }
        store.disconnect()
        assertEquals(Session(), saved)
        assertTrue(runCatching { store.execute(previous) }.isFailure)
        assertEquals(1, calls)
    }

    @Test fun `send receipt survives restart and check does not consume report or use network`() = runBlocking {
        val first = connected()
        val id = send(first).text("message_id")
        val restored = store()
        assertEquals("already_waiting", send(restored).text("state"))
        requests[0] = JsonObject(requests[0] + mapOf(
            "state" to JsonPrimitive("completed"),
            "assistantMessage" to buildJsonArray {
                addJsonObject { put("type", "thinking"); put("text", "hidden") }
                addJsonObject { put("type", "text"); put("text", "Outline ready") }
            },
        ))
        assertTrue(restored.execute(args("_check")).text("reply")!!.contains("Outline ready"))
        assertFalse(saved.reply.contains("hidden"))
        val count = calls
        assertEquals("reply_received", restored.execute(args("_subscription") { put("target_id", id) }).text("state"))
        assertTrue(runCatching { restored.execute(args("_subscription") { put("target_id", "other") }) }.isFailure)
        assertEquals(count, calls)
        assertEquals("report_pending", send(restored).text("state"))
        restored.execute(args("_ack") { put("sent", saved.sent - 1) })
        assertTrue(saved.reply.isNotEmpty())
        restored.execute(args("_ack") { put("sent", saved.sent) })
        assertEquals(0L, saved.sent)
        assertEquals("", saved.submittedText)
    }

    @Test fun `uncertain send is not repeated and different human input is not attributed to Mochi`() = runBlocking {
        val store = connected()
        failSend = true
        assertTrue(runCatching { send(store) }.isFailure)
        val count = calls
        assertEquals("already_waiting", send(store).text("state"))
        assertEquals(count, calls)
        requests += buildJsonObject {
            put("id", "human"); put("state", "completed"); put("userMessage", "another request")
            put("assistantMessage", "Not Mochi's result")
        }
        store.execute(args("_check"))
        assertEquals("conversation_changed", saved.outcome)
        assertFalse(saved.reply.contains("Not Mochi"))
    }

    @Test fun `cancel requires current running request and expiry never resends`() = runBlocking {
        val store = connected()
        send(store)
        assertTrue(runCatching {
            store.execute(args("cancel") { put("conversation_id", "chat"); put("request_id", "old") })
        }.isFailure)
        assertEquals("cancel_requested", store.execute(args("cancel") {
            put("conversation_id", "chat"); put("request_id", "r1")
        }).text("state"))
        saved = saved.copy(sent = 1)
        val count = calls
        store().execute(args("_check"))
        assertEquals("expired", saved.outcome)
        assertEquals(count, calls)
    }

    @Test fun `read returns bounded older page cursor and rejects invalid fields before network`() = runBlocking {
        val store = connected()
        repeat(13) { index -> requests += buildJsonObject { put("id", "r$index"); put("state", "completed") } }
        val result = store.execute(args("read") { put("conversation_id", "chat") })
        assertEquals(12, result.getValue("requests").jsonArray.size)
        assertTrue(result.getValue("has_older").jsonPrimitive.boolean)
        assertEquals("r1", result.text("before_request_id"))
        store.execute(args("read") { put("conversation_id", "chat"); put("before_request_id", "r1") })
        assertEquals("r1", historyArgs[1].jsonObject.text("beforeRequestId"))
        val count = calls
        assertTrue(runCatching { store.execute(args("status") { put("device_id", "other") }) }.isFailure)
        assertTrue(runCatching {
            store.execute(args("read") { put("conversation_id", "chat"); put("before_request_id", 1) })
        }.isFailure)
        assertEquals(count, calls)
    }

    @Test fun `unknown desktop state does not become a completed receipt`() = runBlocking {
        val store = connected()
        send(store)
        requests[0] = JsonObject(requests[0] + ("state" to JsonPrimitive("new-server-state")))
        store.execute(args("_check"))
        assertEquals("", saved.outcome)
        assertEquals("", saved.reply)
    }
}
