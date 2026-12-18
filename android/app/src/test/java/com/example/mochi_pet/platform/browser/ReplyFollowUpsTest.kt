package com.example.mochi_pet.platform.browser

import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import com.example.mochi_pet.core.browser.BrowserMode
import com.example.mochi_pet.core.browser.followUpRule
import com.example.mochi_pet.core.settings.ApiKeyCipher
import com.example.mochi_pet.core.settings.EncryptedSecret
import java.io.File
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = android.app.Application::class)
class ReplyFollowUpsTest {
    @get:Rule val directory = TemporaryFolder()
    private val job = SupervisorJob()
    private val file by lazy { File(directory.root, "replies.preferences_pb") }
    private val events = mutableListOf<ReplyEvent>()
    private val schedule = mutableListOf<Boolean>()
    private var now = 100L
    private var enabled = true
    private val target = ReplyTarget("https://example.org/im", BrowserMode.DESKTOP, "Store", "A question", "thread")
    private val reply = buildJsonObject { put("state", "reply"); put("preview", "Available") }
    private var read: suspend (ReplyTarget) -> JsonObject? = { reply }
    private val manager by lazy {
        ReplyFollowUps(
            PreferenceDataStoreFactory.create(scope = CoroutineScope(Dispatchers.IO + job)) { file },
            object : ApiKeyCipher {
                override fun encrypt(plaintext: String) = EncryptedSecret(plaintext.reversed(), "test")
                override fun decrypt(secret: EncryptedSecret) = secret.ciphertext.reversed()
            },
            enabled = { enabled }, observe = { read(it) }, dispatch = { _, event -> events.add(event) },
            schedule = { schedule.add(it) }, now = { now },
        )
    }

    @After fun close() = runBlocking { job.cancelAndJoin() }

    @Test fun `conditions reject executable input and inconsistent arguments`() {
        for (input in listOf(
            """{"condition":"unread","script":"alert(1)"}""",
            """{"condition":"unread","url":"https://other.example"}""",
            """{"condition":"number_below","label":"Price"}""",
            """{"condition":"text_changed","threshold":1,"label":"Stock"}""",
            """{"condition":"button_enabled","label":" "}""",
            """{"condition":"unread","sent":"hello"}""",
        )) {
            assertTrue(runCatching { Json.parseToJsonElement(input).jsonObject.followUpRule() }.isFailure)
        }
    }

    @Test fun `inbox is one watch and reports only new unread evidence to Main`() = runBlocking {
        val rule = checkNotNull(Json.parseToJsonElement("""{"condition":"unread"}""").jsonObject.followUpRule())
        val a = PageField("1", "Shop A", "Old preview", 2)
        val b = PageField("2", "Shop B", "Already read")
        val base = rule.baseline(listOf(a, b))
        val inbox = ReplyTarget(target.url, target.mode, rule = rule, baseline = base)
        val watch = manager.register(inbox, "original", 600_000)
        assertEquals(inbox, manager.watches.first().single().target)
        assertFalse(base.toString().contains("Old preview"))
        read = { rule.compare(listOf(b.copy(value = "Sent by me"), a), it.baseline) }
        manager.refresh(watch.id)
        assertTrue(events.isEmpty())
        val c = PageField("3", "Shop C", "Private reply", 1)
        assertEquals("unavailable", rule.compare(listOf(c), base)["state"]?.jsonPrimitive?.content)
        read = { rule.compare(listOf(c, a.copy(unread = 3), b), it.baseline) }
        manager.refresh(watch.id)
        val event = events.single()
        assertEquals("changed", event.outcome)
        assertEquals(rule, event.rule)
        assertEquals("Shop C: 1 unread\nShop A: 3 unread", event.preview)
        assertEquals(watch.expiresAt, event.expiresAt)
        assertTrue(manager.watches.first().isEmpty())
    }

    @Test fun `three distinct watches share a worker and duplicates do not extend the deadline`() = runBlocking {
        val first = manager.register(target, "original", 1000)
        assertEquals(first, manager.register(target, "original", 2000))
        for (i in 2..3) manager.register(target.copy(peer = "Peer $i"), "original", 1000)
        assertTrue(runCatching { manager.register(target.copy(peer = "Fourth"), "original", 1000) }
            .exceptionOrNull() is IllegalStateException)
        assertEquals(3, manager.watches.first().size)
        assertEquals(listOf(true), schedule)
        assertFalse(file.readText().contains(target.sent))
        manager.stop(first.id)
        now = 1000
        read = { error("Expired watches must not open a page") }
        manager.refresh()
        assertEquals(listOf("expired", "expired"), events.map { it.outcome })
        assertEquals(listOf(true, false), schedule)
    }

    @Test fun `preemption leaves the watch due and a reply returns to Main exactly once`() = runBlocking {
        val task = manager.register(target, "original", 600_000)
        now += 120_000
        read = { null }
        manager.refresh()
        assertEquals(task, manager.watches.first().single())
        read = { buildJsonObject { put("state", "waiting") } }
        manager.refresh()
        assertTrue(events.isEmpty())
        read = { reply }
        now += 120_000
        manager.refresh()
        manager.refresh()
        assertEquals("Available", events.single().preview)
        assertEquals("original", events.single().originalTask)
    }

    @Test fun `cancel and disable suppress late website evidence`() = runBlocking {
        val task = manager.register(target, "original", 1000)
        val observed = CompletableDeferred<Unit>()
        val release = CompletableDeferred<Unit>()
        read = { observed.complete(Unit); release.await(); reply }
        val checking = async { manager.refresh(task.id) }
        withTimeout(5000) { observed.await() }
        manager.stop(task.id)
        release.complete(Unit)
        checking.await()
        assertTrue(events.isEmpty())
        val next = manager.register(target, "original", 1000)
        read = { enabled = false; reply }
        manager.refresh(next.id)
        assertEquals("disabled", events.single().outcome)
        assertNull(events.single().preview)
    }

    @Test fun `interactive demand preempts only the observer and waits for cleanup`() = runBlocking {
        withTimeout(5000) {
            val gate = BrowserGate()
            val started = CompletableDeferred<Unit>()
            var cleaned = false
            val background = async {
                gate.observe<Unit> {
                    started.complete(Unit)
                    try { awaitCancellation() } finally { cleaned = true }
                }

            }
            started.await()
            gate.acquire(wait = true)
            assertTrue(cleaned)
            assertNull(background.await())
            assertNull(gate.observe { "busy" })
            gate.release()
            assertEquals("next", gate.observe { "next" })
        }
    }

    @Test fun `queued foreground work runs before a schedule without cancelling the current owner`() = runBlocking {
        withTimeout(5000) {
            val gate = BrowserGate()
            val order = mutableListOf<String>()
            gate.acquire(wait = true)
            val schedule = async(start = CoroutineStart.UNDISPATCHED) {
                gate.acquire(wait = true, background = true)
                order.add("schedule")
                gate.release()
            }
            val cancelled = async(start = CoroutineStart.UNDISPATCHED) { gate.acquire(wait = true) }
            cancelled.cancelAndJoin()
            val local = async(start = CoroutineStart.UNDISPATCHED) {
                gate.acquire(wait = true)
                order.add("local")
                gate.release()
            }
            assertTrue(order.isEmpty())
            gate.release()
            local.await()
            schedule.await()
            assertEquals(listOf("local", "schedule"), order)
        }
    }

    @Test fun `uncertain observations do not claim a reply and site clearing removes matching watches`() = runBlocking {
        val first = manager.register(target, "original", 1000)
        manager.register(target.copy(url = "https://chat.other.net/inbox"), "another", 1000)
        manager.forgetSite("other.net")
        read = { buildJsonObject { put("state", "unavailable") } }
        manager.refresh(first.id)
        assertTrue(manager.watches.first().single().unavailable)
        manager.refresh(first.id)
        assertEquals("unavailable", events.single().outcome)
        assertNull(events.single().preview)
    }
}
