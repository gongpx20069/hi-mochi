package com.example.mochi_workbuddy

import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.*
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.After
import org.junit.Assert.*
import org.junit.Test

class WorkBuddyStoreTest {
    private val broker = MockWebServer()
    private val provider = MockWebServer()
    private val api = WorkBuddyApi(broker.url("/").toString().trimEnd('/'), provider.url("/localassistant").toString())
    private var saved = Session()
    private fun store() = WorkBuddyStore(api, saved) { saved = it }
    private fun args(action: String) = buildJsonObject {
        put("_connection", saved.revision)
        put("action", action)
        if (action == "send") put("content", "Sort documents")
    }

    @After fun stop() {
        broker.shutdown()
        provider.shutdown()
    }

    @Test fun `login binds the initiating device and rotates credentials without sending tasks to the broker`() = runBlocking {
        val store = store()
        val state = store.begin()
        assertTrue(runCatching { store.complete("not-the-state", "example") }.isFailure)
        assertEquals(0, broker.requestCount)
        broker.enqueue(MockResponse().setBody("""{"access_token":"old","refresh_token":"first","expires_in":1}"""))
        store.complete(state, "example")
        assertTrue(runCatching { store.complete(state, "example") }.isFailure)
        assertEquals("/token", broker.takeRequest().path)
        broker.enqueue(MockResponse().setBody("""{"access_token":"next","refresh_token":"rotated","expires_in":3600}"""))
        provider.enqueue(MockResponse().setBody("""{"code":0,"data":{"online":true}}"""))
        assertTrue(store.execute(args("status")).getValue("online").jsonPrimitive.boolean)
        assertEquals("""{"refresh_token":"first"}""", broker.takeRequest().body.readUtf8())
        assertEquals("rotated", saved.refresh)
        assertEquals("Bearer next", provider.takeRequest().getHeader("Authorization"))
        val stale = args("send")
        store.disconnect()
        assertTrue(runCatching { store.execute(stale) }.isFailure)
        assertEquals(1, provider.requestCount)
    }

    @Test fun `one outstanding receipt survives restart and a reply is not a task completion`() = runBlocking {
        saved = Session("one", "example", "refresh", Long.MAX_VALUE)
        val first = store()
        provider.enqueue(MockResponse().setBody("""{"code":0,"data":{"message_id":"a&b"}}"""))
        assertEquals("submitted", first.execute(args("send")).text("state"))
        val post = provider.takeRequest()
        assertEquals("/localassistant/message", post.path)
        assertEquals("""{"content":"Sort documents","msg_type":"text"}""", post.body.readUtf8())
        val restored = store()
        fun checkStatus(id: String) = JsonObject(args("_subscription") + ("target_id" to JsonPrimitive(id)))
        assertEquals("waiting", restored.execute(checkStatus("a&b")).text("state"))
        assertTrue(runCatching { restored.execute(checkStatus("unrelated")) }.isFailure)
        assertEquals("already_waiting", restored.execute(args("send")).text("state"))
        assertEquals(1, provider.requestCount)
        provider.enqueue(MockResponse().setBody("""{"code":0,"data":{"messages":[
            {"role":"assistant","msg_type":"text","content":["Working"],"metadata":{"ignored":"private"}}
        ]}}"""))
        val report = restored.execute(args("_check"))
        assertEquals("/localassistant/message?message_id=a%26b", provider.takeRequest().path)
        assertEquals("Working", report.text("reply"))
        assertFalse(report.containsKey("state"))
        assertEquals("""{"state":"reply_received"}""", restored.execute(checkStatus("a&b")).toString())
        assertEquals("Working", saved.reply)
        assertEquals(0, broker.requestCount)
        fun ack(sent: Long) = JsonObject(args("_ack") + ("sent" to JsonPrimitive(sent)))
        restored.execute(ack(saved.sent - 1))
        assertEquals("report_pending", restored.execute(args("send")).text("state"))
        assertEquals("Working", saved.reply)
        restored.execute(ack(saved.sent))
        assertEquals(0L, saved.sent)
        assertEquals("reply_received", restored.execute(checkStatus("a&b")).text("state"))
        assertEquals(2, provider.requestCount)
        provider.enqueue(MockResponse().setBody("""{"code":0,"data":{"message_id":"next"}}"""))
        assertEquals("next", restored.execute(args("send")).text("message_id"))
        assertTrue(runCatching { restored.execute(checkStatus("a&b")) }.isFailure)
    }

    @Test fun `expired receipt is reported without polling or silently replacing it`() = runBlocking {
        saved = Session("one", "example", "refresh", Long.MAX_VALUE, messageId = "old", sent = 1)
        val restored = store()
        assertEquals("report_pending", restored.execute(args("send")).text("state"))
        assertNotNull(restored.execute(args("_check")).text("reply"))
        assertEquals("expired", saved.outcome)
        assertEquals(0, provider.requestCount)
    }

    @Test fun `intervening user input prevents attributing another reply`() = runBlocking {
        saved = Session("one", "example", "refresh", Long.MAX_VALUE, messageId = "m", sent = System.currentTimeMillis())
        val earlier = """{"role":"assistant","msg_type":"text","content":["progress"]},""".repeat(8)
        provider.enqueue(MockResponse().setBody("""{"code":0,"data":{"messages":[
            $earlier
            {"role":"user","msg_type":"text","content":["another request"]},
            {"role":"assistant","msg_type":"text","content":["unrelated answer"]}
        ]}}"""))
        val report = store().execute(args("_check"))
        assertFalse(report.toString().contains("unrelated answer"))
        assertTrue(report.text("reply")!!.contains("changed"))
    }
}
