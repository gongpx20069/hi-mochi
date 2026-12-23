package com.example.mochi_pet.platform.browser

import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import com.example.mochi_pet.core.browser.BrowserMode
import com.example.mochi_pet.core.followup.FollowUpTool
import com.example.mochi_pet.core.agent.tool.ToolExecutionContext
import com.example.mochi_pet.core.model.MochiSurface
import com.example.mochi_pet.core.agentlink.AgentLinkResultState
import com.example.mochi_pet.core.agentlink.FollowedAgentLinkTask
import com.example.mochi_pet.platform.followup.FollowUpSources
import com.example.mochi_pet.platform.followup.FollowUpEvent
import com.example.mochi_pet.platform.followup.FollowUps
import com.example.mochi_pet.platform.followup.PullRateLimit
import com.example.mochi_pet.platform.followup.WatchListCodec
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
    private val events = mutableListOf<FollowUpEvent>()
    private val schedule = mutableListOf<Long?>()
    private var now = 100L
    private var enabled = true
    private var subscriptions = AgentLinkResultState()
    private val target = ReplyTarget("https://example.org/im", BrowserMode.DESKTOP, "Store", "A question", "thread")
    private val reply = buildJsonObject { put("state", "reply"); put("preview", "Available") }
    private var read: suspend (ReplyTarget) -> JsonObject? = { reply }
    private var pull: suspend () -> JsonObject = { error("Unexpected PR read") }
    private val manager by lazy {
        FollowUps(
            PreferenceDataStoreFactory.create(scope = CoroutineScope(Dispatchers.IO + job)) { file },
            object : ApiKeyCipher {
                override fun encrypt(plaintext: String) = EncryptedSecret(plaintext.reversed(), "test")
                override fun decrypt(secret: EncryptedSecret) = secret.ciphertext.reversed()
            },
            observer = FollowUpSources(
                browser = BrowserFollowUpObserver(
                    bindPage = { peer, sent, rule -> target.copy(peer = peer, sent = sent, rule = rule) },
                    read = { read(it) },
                ),
                availableTools = { if (enabled) it else emptySet() },
                subscriptions = { subscriptions },
                workBuddyStatus = { if (it == "msg-1") "reply_received" else null },
                submit = { _, event -> events.add(event) },
                readPull = { pull() },
            ),
            schedule = { schedule.add(it) }, now = { now },
        )
    }

    @After fun close() = runBlocking { job.cancelAndJoin() }

    @Test fun `retiring local watches preserves both generations of browser watches`() {
        val watches = Json.decodeFromString(WatchListCodec, """[
            {"id":"one","originalTask":"a","expiresAt":1000,"lastCheck":100,
             "target":{"url":"https://example.org/im","mode":"DESKTOP"}},
            {"id":"plan","originalTask":"b","expiresAt":900,"lastCheck":100,
             "target":{"type":"local","id":"plan","title":"Report","condition":"FAILED","baseline":1}},
            {"id":"two","originalTask":"c","expiresAt":800,"lastCheck":100,
             "target":{"type":"browser","url":"https://example.org/im","mode":"DESKTOP",
             "rule":{"condition":"UNREAD"},"baseline":{"key":{"digest":"hash","unread":2}}}}
        ]""")
        assertEquals(listOf("one", "two"), watches.map { it.id })
        assertEquals(800L, watches.last().expiresAt)
        assertEquals(2, (watches.last().target as ReplyTarget).baseline.getValue("key").unread)
    }

    private suspend fun registerInputs(inputs: String, predicate: String) {
        val tool = FollowUpTool(manager, "original", request =
            com.example.mochi_pet.core.followup.FollowUpRequest("Compare both", now))
        val args = Json.parseToJsonElement("""{
            "operation":"create","context":"Prices","inputs":[$inputs],"predicate":"$predicate"
        }""").jsonObject
        val context = ToolExecutionContext(java.time.LocalDate.of(2026, 12, 18), MochiSurface.Face)
        tool.execute(args, context)
    }

    private val replies = """
        {"name":"a","source":"browser","arguments":{"condition":"reply","peer":"A","sent":"Price?"}},
        {"name":"b","source":"browser","arguments":{"condition":"reply","peer":"B","sent":"Price?"}}
    """
    private val pr = """{"name":"pr","source":"github_pr","arguments":{"owner":"demo","repo":"fixture","pull_number":1}}"""

    @Test fun `named replies retain verified progress and use the original request when due`() = runBlocking {
        registerInputs(replies, "current.a.replied && current.b.replied")
        val watch = manager.watches.first().single()
        assertEquals(now + 7 * 86_400_000L, watch.expiresAt)
        assertEquals(now + 30 * 60_000L, watch.dueAt)
        read = { error("Too early") }
        manager.refresh()
        now = watch.dueAt
        read = { if (it.peer == "A") reply else buildJsonObject { put("state", "waiting") } }
        manager.refresh()
        assertTrue(events.isEmpty())
        now += 30 * 60_000L
        read = { assertEquals("B", it.peer); reply }
        manager.refresh()
        val event = events.single()
        assertEquals("matched", event.outcome)
        assertEquals(setOf("a", "b"), event.evidence!!.keys)
        val prompt = event.prompt(null, now, false)
        assertTrue(prompt.contains("Compare both") && prompt.contains("Prices"))
        assertFalse(prompt.contains("(from agent)"))
    }

    @Test fun `incomplete checks retain only verified replies and never evaluate partial snapshots`() = runBlocking {
        for (failure in listOf("busy", "unavailable", "exception")) {
            registerInputs(replies, "current.a.replied || current.b.replied")
            now = manager.watches.first().single().dueAt
            read = {
                when {
                    it.peer == "A" -> reply
                    failure == "busy" -> null
                    failure == "exception" -> throw java.io.IOException()
                    else -> buildJsonObject { put("state", "unavailable") }
                }
            }
            manager.refresh()
            val pending = manager.watches.first().single()
            assertEquals(setOf("a"), pending.progress?.keys)
            assertEquals(failure != "busy", pending.unavailable)
            assertTrue(events.isEmpty())
            now = pending.dueAt
            read = { assertEquals("B", it.peer); reply }
            manager.refresh()
            assertEquals("matched", events.single().outcome)
            events.clear()
        }
    }

    @Test fun `PR reads are shared per round and limits defer without losing watches or reusing stale state`() = runBlocking {
        var reads = 0
        var merged = false
        var limited = false
        pull = {
            reads++
            if (limited) throw PullRateLimit(now + 3_600_000)
            buildJsonObject { put("merged", merged) }
        }
        registerInputs(pr, "current.pr.merged")
        registerInputs(pr, "current.pr.merged === true")
        assertEquals(2, manager.watches.first().size)
        reads = 0
        limited = true
        repeat(2) {
            now = manager.watches.first().first().dueAt
            manager.refresh()
            val watches = manager.watches.first()
            assertEquals(2, watches.size)
            assertTrue(watches.all { !it.unavailable && it.dueAt == now + 3_600_000 })
            now += 1_800_000
            manager.refresh()
            assertEquals(it + 1, reads)
        }
        limited = false
        now += 1_800_000
        manager.refresh()
        assertEquals(3, reads)
        assertTrue(manager.watches.first().all { it.progress == null && it.retryAt == null })
        merged = true
        now += 1_800_000
        manager.refresh()
        assertEquals(4, reads)
        assertEquals(listOf("matched", "matched"), events.map { it.outcome })
    }

    @Test fun `mixed plan keeps replies through a rate limit but reads current values again`() = runBlocking {
        pull = { buildJsonObject { put("comments", 0) } }
        registerInputs("$replies,$pr", "current.a.replied && current.b.replied && current.pr.comments > 0")
        now = manager.watches.first().single().dueAt
        pull = { throw PullRateLimit(now + 3_600_000) }
        manager.refresh()
        val limited = manager.watches.first().single()
        assertEquals(setOf("a", "b"), limited.progress?.keys)
        read = { throw AssertionError("Already confirmed") }
        now = limited.dueAt
        pull = { buildJsonObject { put("comments", 0) } }
        manager.refresh()
        assertTrue(events.isEmpty())
        val waiting = manager.watches.first().single()
        assertEquals(setOf("a", "b"), waiting.progress?.keys)
        now = waiting.dueAt
        pull = { buildJsonObject { put("comments", 1) } }
        manager.refresh()
        assertEquals("matched", events.single().outcome)
    }

    @Test fun `limit beyond expiry does not extend deadline or prevent cancellation`() = runBlocking {
        pull = { buildJsonObject { put("merged", false) } }
        registerInputs(pr, "current.pr.merged")
        registerInputs(pr, "current.pr.merged === true")
        val watch = manager.watches.first().first()
        now = watch.dueAt
        pull = { throw PullRateLimit(watch.expiresAt + 1000) }
        manager.refresh()
        manager.stop(watch.id)
        assertEquals(watch.expiresAt, manager.watches.first().single().dueAt)
        now = watch.expiresAt
        manager.refresh()
        assertEquals("expired", events.single().outcome)
    }

    @Test fun `calendar and schedule cannot create follow ups`() = runBlocking {
        val tool = FollowUpTool(manager, "original")
        val context = ToolExecutionContext(java.time.LocalDate.of(2026, 12, 18), MochiSurface.Face)
        for ((source, condition) in listOf("calendar" to "ended", "schedule" to "failed")) {
            val args = buildJsonObject {
                put("operation", "create"); put("source", source); put("condition", condition); put("target_id", "id")
            }
            assertTrue(runCatching { tool.execute(args, context) }.exceptionOrNull() is IllegalArgumentException)
        }
        assertTrue(manager.watches.first().isEmpty())
    }

    @Test fun `WorkBuddy checks require an existing receipt and never create a second watch`() = runBlocking {
        val context = ToolExecutionContext(java.time.LocalDate.of(2026, 12, 18), MochiSurface.Face)
        val tool = FollowUpTool(manager, "original")
        fun query(id: String) = buildJsonObject {
            put("operation", "check"); put("source", "workbuddy"); put("target_id", id)
        }
        val data = tool.execute(query("msg-1"), context).data!!.jsonObject
        assertEquals("workbuddy", data.getValue("managed_by").jsonPrimitive.content)
        assertEquals("reply_received", data.getValue("last_known_state").jsonPrimitive.content)
        assertEquals("false", data.getValue("active").jsonPrimitive.content)
        assertNull(tool.execute(query("unknown"), context).data)
        enabled = false
        assertNull(tool.execute(query("msg-1"), context).data)
        assertTrue(schedule.isEmpty())
        assertTrue(manager.watches.first().isEmpty())
    }

    @Test fun `AgentLink checks only existing readable subscriptions and never schedules a watch`() = runBlocking {
        val task = FollowedAgentLinkTask("device", "chat", "op", "Task")
        subscriptions = AgentLinkResultState(listOf(task), canAnnounce = true)
        val args = Json.parseToJsonElement("""{"operation":"check","source":"agentlink","target_id":"op"}""").jsonObject
        val context = ToolExecutionContext(java.time.LocalDate.of(2026, 12, 18), MochiSurface.Face)
        val tool = FollowUpTool(manager, "original")
        assertNull(tool.execute(args, context).data)
        subscriptions = subscriptions.copy(readableMachineIds = setOf("device"))
        val result = tool.execute(args, context)
        assertEquals("agentlink", result.data?.jsonObject?.get("managed_by")?.jsonPrimitive?.content)
        assertTrue(schedule.isEmpty())
        assertTrue(manager.watches.first().isEmpty())
    }

    @Test fun `tool validates source and locks renewals to the same rule and deadline`() = runBlocking {
        val context = ToolExecutionContext(java.time.LocalDate.of(2026, 12, 18), MochiSurface.Face)
        val request = Json.parseToJsonElement("""{"operation":"create","source":"browser","condition":"unread"}""").jsonObject
        val event = FollowUpEvent("original", target.url, "", "changed", null, 3_600_000, PageRule(PageCondition.UNREAD))
        val tool = FollowUpTool(manager, "original", FollowUpTool.Renewal(event.source, event.expiresAt, 30, event::permits))
        for (extra in listOf("""{"source":"email"}""", """{"label":"other"}""", """{"minutes":0}""")) {
            val args = JsonObject(request + Json.parseToJsonElement(extra).jsonObject)
            assertTrue(runCatching { tool.execute(args, context) }.exceptionOrNull() is IllegalArgumentException)
        }
        assertTrue(manager.watches.first().isEmpty())
        val result = tool.execute(request, context)
        assertEquals("browser", result.data?.jsonObject?.get("source")?.jsonPrimitive?.content)
        assertEquals(event.expiresAt, manager.watches.first().single().expiresAt)
    }

    private fun custom(expression: String) = checkNotNull(
        Json.parseToJsonElement("""{"conditions":$expression}""").jsonObject.followUpRule(),
    )

    @Test fun `custom conditions enforce the global leaf limit depth types and trusted bindings`() {
        val leaf = """{"target":"Status","operator":"changed"}"""
        val eight = List(8) { leaf }.joinToString(",")
        assertEquals(1, custom("""{"all":[$eight]}""").bindings.size)
        for (expression in listOf(
            """{"all":[$leaf,{"any":[$eight]}]}""",
            """{"not":{"not":{"not":$leaf}}}""",
            """{"all":[]}""", """{"any":[],"not":$leaf}""", """{"not":[$leaf]}""",
            """{"target":"Price","operator":"lt","value":"99"}""",
            """{"target":"Buy","operator":"click"}""",
            """{"any":[{"target":"Buy","operator":"enabled","selector":"#buy"}]}""",
        )) assertTrue(runCatching { custom(expression) }.exceptionOrNull() is IllegalArgumentException)
        assertTrue(runCatching {
            Json.parseToJsonElement("""{"conditions":$leaf,"condition":"unread"}""").jsonObject.followUpRule()
        }.isFailure)
    }

    @Test fun `one persistent watch waits for the whole expression without mixing observations`() = runBlocking {
        val rule = custom("""{"all":[{"target":"Price","operator":"lt","value":1800},
            {"not":{"target":"Status","operator":"contains","value":"Unavailable"}}]}""")
        val price = PageField("price", "Price", "¥1750")
        val status = PageField("status", "Status", "Unavailable", slot = 1)
        val ready = status.copy(value = "Ready")
        val base = rule.baseline(listOf(price, status))
        val watch = manager.register(ReplyTarget(target.url, target.mode, rule = rule, baseline = base), "original", 600_000)
        val restored = checkNotNull((manager.watches.first().single().target as ReplyTarget).rule)
        assertEquals("unavailable", restored.compare(listOf(price), base)["state"]?.jsonPrimitive?.content)
        assertEquals("unavailable", restored.compare(listOf(price.copy(key = "other"), ready), base)["state"]?.jsonPrimitive?.content)
        read = { restored.compare(listOf(price.copy(value = "¥1800"), ready), it.baseline) }
        manager.refresh(watch.id)
        assertTrue(events.isEmpty())
        read = { restored.compare(listOf(price, ready), it.baseline) }
        manager.refresh(watch.id)
        assertEquals(rule, events.single().rule)
        assertEquals("changed", events.single().outcome)
        assertTrue(manager.watches.first().isEmpty())
    }

    @Test fun `any uses only matching evidence and shares a numeric binding across comparisons`() {
        val rule = custom("""{"any":[{"all":[{"target":"Value","operator":"increased"},
            {"target":"Value","operator":"gt","value":5}]},{"target":"Status","operator":"eq","value":"Done"}]}""")
        val number = PageField("value", "Value", "3")
        val state = PageField("status", "Status", "Pending", slot = 1)
        val base = rule.baseline(listOf(number, state))
        assertEquals("waiting", rule.compare(listOf(number.copy(value = "5"), state), base)["state"]?.jsonPrimitive?.content)
        assertEquals("Status: Done", rule.compare(listOf(number.copy(value = "4"), state.copy(value = "Done")),
            base)["preview"]?.jsonPrimitive?.content)
        assertEquals("Value: 6", rule.compare(listOf(number.copy(value = "6"), state), base)["preview"]?.jsonPrimitive?.content)
    }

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

    @Test fun `ten distinct watches share a worker and duplicates do not extend the deadline`() = runBlocking {
        val first = manager.register(target, "original", 1000)
        assertEquals(first, manager.register(target, "original", 2000))
        for (i in 2..10) manager.register(target.copy(peer = "Peer $i"), "original", 1000)
        assertTrue(runCatching { manager.register(target.copy(peer = "Extra"), "original", 1000) }
            .exceptionOrNull() is IllegalStateException)
        assertEquals(10, manager.watches.first().size)
        assertEquals(listOf(1000L), schedule)
        assertFalse(file.readText().contains(target.sent))
        manager.stop(first.id)
        now = 1000
        read = { error("Expired watches must not open a page") }
        manager.refresh()
        assertEquals(List(9) { "expired" }, events.map { it.outcome })
        assertEquals(listOf(1000L, null), schedule)
    }

    @Test fun `preemption leaves the watch due and a reply returns to Main exactly once`() = runBlocking {
        val task = manager.register(target, "original", 6_000_000)
        now += 1_800_000
        read = { null }
        manager.refresh()
        assertEquals(task, manager.watches.first().single())
        read = { buildJsonObject { put("state", "waiting") } }
        manager.refresh()
        assertTrue(events.isEmpty())
        read = { reply }
        now += 1_800_000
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
