package com.example.mochi_workbuddy

import kotlinx.coroutines.*
import kotlinx.coroutines.test.*
import kotlinx.serialization.json.*
import org.junit.Assert.*
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class WorkBuddyStoreTest {
    private var saved = Session()
    private val requests = mutableListOf<JsonObject>()
    private var calls = 0
    private var deviceCalls = 0
    private var permission = true
    private var failSend = false
    private var rejectSend = false
    private var pauseBeforePublish = false
    private var pauseAfterPublish = false
    private var pause: CompletableDeferred<Unit>? = null
    private var closes = 0
    private var historyArgs = buildJsonArray {}
    private val remote = object : WorkBuddyRemote {
        override suspend fun account(cookie: String) = "owner"
        override suspend fun devices(cookie: String, user: String) = listOf(buildJsonObject {
            put("deviceId", "pc"); put("deviceName", "My computer"); put("remoteViewFlag", if (permission) 1 else 0)
        }).also { deviceCalls++ }
        override suspend fun invoke(session: Session, method: String, args: JsonArray, onPublish: () -> Unit): JsonElement {
            calls++
            return when (method.substringAfterLast(':')) {
                "list" -> { pause?.await(); buildJsonArray {} }
                "requests" -> {
                    historyArgs = args
                    val before = args[1].jsonObject.text("beforeRequestId")
                    JsonArray(if (before == null) requests else requests.takeWhile { it.text("id") != before })
                }
                "cancel" -> JsonNull
                "create" -> buildJsonObject { put("id", "new-chat") }
                "sendPrompt" -> {
                    if (rejectSend) throw RequestNotAccepted()
                    if (pauseBeforePublish) awaitCancellation()
                    onPublish()
                    if (pauseAfterPublish) awaitCancellation()
                    if (failSend) throw RemoteFailure("Disconnected after submission.")
                    requests += buildJsonObject {
                        put("id", "r1"); put("state", "running"); put("userMessage", args[1])
                    }
                    JsonNull
                }
                else -> error("Unexpected test method")
            }
        }
        override fun close() { closes++ }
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

    @Test fun `definitive rejection releases the receipt without automatically resending`() = runBlocking {
        val store = connected()
        rejectSend = true
        assertTrue(runCatching { send(store) }.exceptionOrNull() is RequestNotAccepted)
        val rejectedId = saved.messageId
        val count = calls
        assertEquals(0L, saved.sent)
        assertEquals("not_accepted", saved.outcome)
        assertEquals("", saved.submittedText)
        val restored = store()
        restored.execute(args("_check"))
        assertEquals("not_accepted", restored.execute(args("_subscription") {
            put("target_id", rejectedId)
        }).text("state"))
        assertEquals(count, calls)
        assertEquals("new-chat", restored.execute(args("create")).text("conversation_id"))
        rejectSend = false
        assertEquals("submitted", send(restored).text("state"))
        assertNotEquals(rejectedId, saved.messageId)
        assertEquals(1, requests.size)
    }

    @Test fun `idle expiry never interrupts an active operation and restarts after it completes`() = runTest {
        saved = Session(revision = "grant")
        val store = WorkBuddyStore(remote, saved, relayScope = backgroundScope) { saved = it }
        store.execute(args("list"))
        runCurrent()
        advanceTimeBy(89_000)
        pause = CompletableDeferred()
        val active = async { store.execute(args("list")) }
        runCurrent()
        advanceTimeBy(90_001)
        runCurrent()
        assertEquals(0, closes)
        pause!!.complete(Unit)
        active.await()
        runCurrent()
        advanceTimeBy(89_999)
        assertEquals(0, closes)
        advanceTimeBy(1)
        runCurrent()
        assertEquals(1, closes)
    }

    @Test fun `cancellation propagates but only a published send retains its receipt`() = runTest {
        for (published in listOf(false, true)) {
            saved = Session()
            val store = connected()
            pauseBeforePublish = !published
            pauseAfterPublish = published
            val operation = launch { send(store) }
            runCurrent()
            operation.cancelAndJoin()
            assertTrue(operation.isCancelled)
            assertEquals(published, saved.sent > 0)
            assertEquals(if (published) "" else "not_accepted", saved.outcome)
            val count = calls
            if (published) {
                assertEquals("already_waiting", send(store).text("state"))
                assertEquals(count, calls)
            } else {
                assertEquals("new-chat", store.execute(args("create")).text("conversation_id"))
            }
            store.disconnect()
        }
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
        assertEquals(3, result.getValue("requests").jsonArray.size)
        assertTrue(result.getValue("has_older").jsonPrimitive.boolean)
        assertEquals("r10", result.text("before_request_id"))
        assertEquals(12, store.execute(args("read") {
            put("conversation_id", "chat"); put("limit", 12)
        }).getValue("requests").jsonArray.size)
        store.execute(args("read") { put("conversation_id", "chat"); put("before_request_id", "r1") })
        assertEquals("r1", historyArgs[1].jsonObject.text("beforeRequestId"))
        val count = calls
        assertTrue(runCatching { store.execute(args("status") { put("device_id", "other") }) }.isFailure)
        assertTrue(runCatching {
            store.execute(args("read") { put("conversation_id", "chat"); put("before_request_id", 1) })
        }.isFailure)
        for (extra in listOf(
            buildJsonObject { put("limit", 0) },
            buildJsonObject { put("limit", 13) },
            buildJsonObject { put("limit", "3") },
            buildJsonObject { put("offset", 1) },
            buildJsonObject { put("request_id", "r1"); put("offset", 1) },
        )) {
            assertTrue(runCatching {
                store.execute(JsonObject(args("read") { put("conversation_id", "chat") } + extra))
            }.isFailure)
        }
        assertEquals(count, calls)
    }

    @Test fun `history previews and targeted continuation preserve pages text budget and versions`() = runBlocking {
        val store = connected()
        repeat(7) { index -> requests += buildJsonObject {
            put("id", "r$index"); put("state", "completed")
            put("userMessage", "Question $index"); put("assistantMessage", "answer-$index ".repeat(1000))
        } }
        val seen = mutableListOf<String>()
        var before: String? = null
        do {
            val page = store.execute(args("read") {
                put("conversation_id", "chat"); before?.let { put("before_request_id", it) }
            })
            val records = page.getValue("requests").jsonArray.map { it.jsonObject }
            assertTrue(records.sumOf { it.text("user").orEmpty().length + it.text("assistant").orEmpty().length } <= 8000)
            assertEquals(before, page.text("page_before_request_id"))
            seen += records.map { it.text("request_id")!! }
            val record = records.first()
            val content = StringBuilder(record.text("assistant")!!)
            var next = record
            while (next.getValue("has_more").jsonPrimitive.boolean) {
                val continued = store.execute(args("read") {
                    put("conversation_id", "chat"); put("request_id", record.getValue("request_id"))
                    put("offset", next.getValue("next_offset")); put("version", record.getValue("version"))
                    before?.let { put("before_request_id", it) }
                })
                next = continued.getValue("requests").jsonArray.single().jsonObject
                content.append(next.text("assistant").orEmpty())
            }
            assertEquals(requests.single { it.text("id") == record.text("request_id") }.text("assistantMessage"), content.toString())
            before = page.text("before_request_id")
        } while (before != null)
        assertEquals(7, seen.size)
        assertEquals(requests.map { it.text("id") }.toSet(), seen.toSet())
        val first = store.execute(args("read") {
            put("conversation_id", "chat"); put("request_id", "r6")
        }).getValue("requests").jsonArray.single().jsonObject
        requests[6] = JsonObject(requests[6] + ("assistantMessage" to JsonPrimitive("Changed")))
        assertTrue(runCatching {
            store.execute(args("read") {
                put("conversation_id", "chat"); put("request_id", "r6")
                put("offset", first.getValue("next_offset")); put("version", first.getValue("version"))
            })
        }.exceptionOrNull() is RemoteFailure)
    }

    @Test fun `status receipt matches follow up without network or consumption and plain status is unchanged`() = runBlocking {
        val store = connected()
        val id = send(store).text("message_id")!!
        val count = calls
        val devices = deviceCalls
        val waiting = store.execute(args("status") { put("message_id", id) })
        assertEquals("waiting", waiting.text("state"))
        assertEquals(waiting, store.execute(args("_subscription") { put("target_id", id) }))
        assertTrue(runCatching { store.execute(args("status") { put("message_id", "other") }) }.isFailure)
        assertEquals(count, calls)
        assertEquals(devices, deviceCalls)
        requests[0] = JsonObject(requests[0] + mapOf("state" to JsonPrimitive("done"), "assistantMessage" to JsonPrimitive("Ready")))
        store.execute(args("_check"))
        val savedReply = saved.reply
        val checked = calls
        assertEquals("reply_received", store.execute(args("status") { put("message_id", id) }).text("state"))
        assertEquals(savedReply, saved.reply)
        assertTrue(saved.sent > 0)
        assertEquals(checked, calls)
        assertTrue(store.execute(args("status")).getValue("online").jsonPrimitive.boolean)
        assertEquals(devices + 1, deviceCalls)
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
