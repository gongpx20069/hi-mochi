package com.example.mochi_pet.core.apps

import com.example.mochi_pet.core.agent.tool.ToolErrorCode
import com.example.mochi_pet.core.agent.tool.ModelImageAttachment
import com.example.mochi_pet.core.agent.tool.ToolExecutionContext
import com.example.mochi_pet.core.agent.tool.ToolRegistry
import com.example.mochi_pet.core.extensions.ExtensionToolScope
import com.example.mochi_pet.core.media.MediaFailure
import com.example.mochi_pet.core.model.MochiSurface
import java.time.LocalDate
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.CancellationException
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AppToolsTest {
    private val context = ToolExecutionContext(LocalDate.of(2026, 11, 3), MochiSurface.Conversation)
    private val platform = FakeAppPlatform()
    private var enabled = true
    private val runtime = AppToolRuntime(platform)
    private fun registry() = ToolRegistry(runtime.tools(ExtensionToolScope.FOREGROUND_MAIN) { enabled })

    @Test fun `empty observations recommend handoff without claiming task success and later reads can recover`() = runTest {
        platform.observe = true
        platform.controls = emptyList()
        platform.emptyReason = "root_not_visible"
        val tools = registry()
        val opened = tools.execute("app_navigate", """{"app_id":"app-1","action":"open"}""", context)
        assertEquals("foreground_observed", opened.data!!.jsonObject.getValue("outcome").jsonPrimitive.content)
        val empty = opened.data.jsonObject.getValue("snapshot").jsonObject
        assertEquals("empty_root", empty.getValue("state").jsonPrimitive.content)
        assertEquals("handoff_or_return", empty.getValue("recovery").jsonPrimitive.content)
        platform.controls = null
        platform.emptyReason = null
        val recovered = tools.execute("app_read", """{"app_id":"app-1"}""", context)
        val fresh = recovered.data!!.jsonObject.getValue("snapshot").jsonObject
        assertEquals("true", fresh.getValue("readable").jsonPrimitive.content)
        assertFalse("recovery" in fresh)
        assertEquals(listOf("open"), platform.actions)
    }

    @Test fun `unreadable vision requests never capture and do not prevent later eligible captures`() = runTest {
        val tools = registry()
        val visionContext = context.copy(modelImageInputAllowed = true, appVisionProvider = "opaque-profile")
        val args = """{"app_id":"app-1","vision":true}"""
        platform.controls = emptyList()
        for (reason in listOf("root_not_visible", "no_visible_children", "no_eligible_elements")) {
            platform.emptyReason = reason
            val result = tools.execute("app_read", args, visionContext)
            assertEquals("CONFLICT", result.code)
            assertTrue(result.message.orEmpty().contains(reason))
            assertTrue(result.message.orEmpty().contains("handoff or return"))
            assertTrue(result.modelImages.isEmpty())
        }
        assertTrue(platform.actions.isEmpty())
        platform.controls = listOf(AppUiElement("", "Readable heading", emptyList()))
        platform.emptyReason = null
        val result = tools.execute("app_read", args, visionContext)
        assertEquals("ok", result.status)
        assertEquals(1, result.modelImages.size)
        val page = result.data!!.jsonObject.getValue("snapshot").jsonObject
        assertEquals("text_only", page.getValue("state").jsonPrimitive.content)
        assertFalse("recovery" in page)
        assertEquals(listOf("capture"), platform.actions)
    }

    @Test fun `batch recovers a stale named list once but never replays a click`() = runTest {
        platform.observe = true
        val tools = registry()
        platform.rejectNextRef = true
        val scroll = tools.execute("app_batch",
            """{"app_id":"app-1","steps":[{"tool":"swipe","find":"Search","direction":"forward"}]}""", context)
        assertEquals("ok", scroll.status)
        platform.rejectNextRef = true
        val click = tools.execute("app_batch",
            """{"app_id":"app-1","steps":[{"tool":"tap","find":"Search"}]}""", context)
        assertEquals("STALE_REF", click.code)
        assertEquals(listOf("SCROLL_FORWARD"), platform.actions)
    }

    @Test fun `diagnostic report contains no controls text or image and cannot request vision`() = runTest {
        val tools = registry()
        val report = tools.execute("app_read", """{"app_id":"app-1","diagnostics":true}""", context)
        assertEquals("ok", report.status)
        assertTrue("diagnostics" in report.data!!.jsonObject)
        assertFalse("Search" in report.data.toString() || "snapshot" in report.data.jsonObject)
        val denied = tools.execute("app_read", """{"app_id":"app-1","diagnostics":true,"vision":true}""", context)
        assertEquals("error", denied.status)
        assertTrue(platform.actions.isEmpty())
    }

    @Test fun `role waits match semantics and require text on the same row when specified`() = runTest {
        platform.controls = listOf(AppUiElement("r", "Find", listOf("click"), AppUiRole.SEARCH),
            AppUiElement("", "Other", emptyList()))
        val tools = registry()
        suspend fun wait(extra: String) = tools.execute("app_batch",
            """{"app_id":"app-1","steps":[{"tool":"wait_for","role":"search","timeout_ms":0$extra}]}""", context)
        assertEquals("ok", wait("").status)
        assertEquals("TIMEOUT", wait(""","text":"Other"""").code)
        assertTrue(platform.actions.isEmpty())
    }

    @Test fun `fresh refs do not imply progress and drag cannot repeat through paging`() = runTest {
        platform.observe = true
        platform.labels = listOf("Home")
        val tools = registry()
        tools.execute("app_read", """{"app_id":"app-1"}""", context)
        val invalid = tools.execute("app_scroll", """{"app_id":"app-1","ref":"ref-1","direction":"drag_start","pages":2}""", context)
        assertEquals("error", invalid.status)
        tools.execute("app_read", """{"app_id":"app-1"}""", context)
        val result = tools.execute("app_click", """{"app_id":"app-1","ref":"ref-2"}""", context)
        assertEquals("unchanged", result.data!!.jsonObject.getValue("observation").jsonPrimitive.content)
        assertEquals(listOf("CLICK"), platform.actions)
    }

    @Test fun `discovery and opening are independent of media and accessibility but UI needs assistance`() = runTest {
        val registry = registry()
        assertEquals(APP_TOOL_NAMES, registry.names)
        assertTrue(runtime.tools(ExtensionToolScope.SCHEDULED) { true }.isEmpty())
        assertTrue(runtime.tools(ExtensionToolScope.SUBAGENT) { true }.isEmpty())
        platform.assistance = false
        assertEquals("ok", registry.execute("app_read", "{}", context).status)
        assertEquals("NOT_FOUND", registry.execute("app_navigate", """{"app_id":"guessed","action":"open"}""", context).code)
        assertTrue(platform.actions.isEmpty())
        val result = registry.execute("app_navigate", """{"app_id":"app-1","action":"open"}""", context)
        assertEquals("ok", result.status)
        assertEquals("false", result.data!!.jsonObject.getValue("verified").jsonPrimitive.content)
        assertEquals("PERMISSION_DENIED", registry.execute("app_read", """{"app_id":"app-1"}""", context).code)
        assertEquals(listOf("open"), platform.actions)
    }

    @Test fun `foreground confirmation is independent of readable elements`() = runTest {
        platform.observe = true
        platform.controls = emptyList()
        val result = registry().execute("app_navigate", """{"app_id":"app-1","action":"open"}""", context)
        val data = result.data!!.jsonObject
        assertEquals("true", data.getValue("verified").jsonPrimitive.content)
        val snapshot = data.getValue("snapshot").jsonObject
        assertEquals("false", snapshot.getValue("readable").jsonPrimitive.content)
        assertEquals("no_readable_elements", snapshot.getValue("reason").jsonPrimitive.content)
        assertEquals(listOf("open"), platform.actions)
    }

    @Test fun `send requires a separate click and cannot be batched`() = runTest {
        platform.controls = listOf(AppUiElement("ref-1", "发送", listOf("click"), AppUiRole.SEND))
        val tools = registry()
        val batch = tools.execute("app_batch", """{"app_id":"app-1","steps":[{"tool":"tap","find":"发送"}]}""", context)
        assertEquals("CONFLICT", batch.code)
        assertTrue(platform.actions.isEmpty())
        platform.controls = listOf(AppUiElement("ref-2", "发送", listOf("click"), AppUiRole.SEND))
        tools.execute("app_read", """{"app_id":"app-1"}""", context)
        assertEquals("ok", tools.execute("app_click", """{"app_id":"app-1","ref":"ref-2"}""", context).status)
        assertEquals(listOf("CLICK"), platform.actions)
    }

    @Test fun `read click input and scroll share references within one registry but not across registries`() = runTest {
        val first = registry()
        val second = registry()
        assertEquals("ok", first.execute("app_read", """{"app_id":"app-1"}""", context).status)
        val click = """{"app_id":"app-1","ref":"ref-1"}"""
        assertEquals("CONFLICT", second.execute("app_click", click, context).code)
        assertEquals("ok", first.execute("app_click", click, context).status)
        assertEquals("CONFLICT", first.execute("app_click", click, context).code)
        first.execute("app_read", """{"app_id":"app-1"}""", context)
        assertEquals("ok", first.execute("app_input", """{"app_id":"app-1","ref":"ref-2","text":"song"}""", context).status)
        first.execute("app_read", """{"app_id":"app-1"}""", context)
        assertEquals("ok", first.execute("app_scroll", """{"app_id":"app-1","ref":"ref-3","direction":"forward"}""", context).status)
        assertEquals(listOf("CLICK", "INPUT", "SCROLL_FORWARD"), platform.actions)
    }

    @Test fun `invalid inputs and live revocation never dispatch actions`() = runTest {
        val registry = registry()
        for ((name, args) in listOf(
            "app_read" to """{"player_id":"app-1"}""",
            "app_navigate" to """{"app_id":"app-1","action":"return","title":"song"}""",
            "app_click" to """{"app_id":"app-1","ref":"r","x":12}""",
            "app_input" to """{"app_id":"app-1","ref":"r","text":12}""",
            "app_input" to """{"app_id":"app-1","ref":"r","text":"a\nb"}""",
            "app_scroll" to """{"app_id":"app-1","ref":"r","direction":"sideways"}""",
            "app_scroll" to """{"app_id":"app-1","ref":"r","direction":"forward","pages":31}""",
            "app_click" to """{"app_id":"app-1","ref":"r","long_press":"true"}""",
            "app_read" to """{"vision":true}""",
            "app_read" to """{"app_id":"app-1","vision":1}""",
        )) assertEquals(name, "INVALID_ARGS", registry.execute(name, args, context).code)
        platform.beforeDispatch = { enabled = false }
        assertEquals("PERMISSION_DENIED",
            registry.execute("app_navigate", """{"app_id":"app-1","action":"open"}""", context).code)
        assertTrue(platform.actions.isEmpty())
    }

    @Test fun `open and long press return self-contained observations with fresh refs`() = runTest {
        platform.observe = true
        val tools = registry()
        val opened = tools.execute("app_navigate", """{"app_id":"app-1","action":"open"}""", context)
        val screen = opened.data!!.jsonObject.getValue("snapshot").jsonObject
        assertEquals("ref-1", screen.getValue("controls").jsonArray.first().jsonArray.first().jsonPrimitive.content)
        assertTrue("text" in screen)
        val click = tools.execute("app_click", """{"app_id":"app-1","ref":"ref-1","long_press":true}""", context)
        val fresh = click.data!!.jsonObject.getValue("snapshot").jsonObject
        assertEquals("ref-2", fresh.getValue("controls").jsonArray.first().jsonArray.first().jsonPrimitive.content)
        assertEquals(screen["text"], fresh["text"])
        assertEquals(listOf("open", "LONG_CLICK"), platform.actions)
    }

    @Test fun `batch resolves fresh controls skips conditions and waits without model round trips`() = runTest {
        platform.observe = true
        platform.labels = listOf("Home", "Ready", "Results")
        val result = registry().execute("app_batch", """{"app_id":"app-1","steps":[
            {"tool":"launch"},{"tool":"tap","find":"Close","if_shown":"Close"},
            {"tool":"tap","find":"search"},{"tool":"type","find":"Search","text":"headphones","if_shown":"Ready"},
            {"tool":"wait_for","any":["Results","Empty"],"timeout_ms":0}
        ]}""", context)
        assertEquals("ok", result.status)
        assertEquals(listOf("open", "CLICK", "INPUT"), platform.actions)
        assertEquals("2", result.data!!.jsonObject.getValue("skipped").jsonArray.single().jsonPrimitive.content)
        assertEquals("4", result.data.jsonObject.getValue("observed").jsonPrimitive.content)
        assertTrue("ref-3" in result.data.toString())
        assertFalse("ref-2" in result.data.toString())
    }

    @Test fun `batch validates all steps first and never continues past a revoked permission`() = runTest {
        platform.observe = true
        val tools = ToolRegistry(runtime.tools(ExtensionToolScope.FOREGROUND_MAIN) { it != "app_input" || enabled })
        val args = """{"app_id":"app-1","steps":[{"tool":"launch"},{"tool":"tap","find":"Search"},
            {"tool":"type","find":"Search","text":"123456"},{"tool":"tap","find":"Search"}]}"""
        assertEquals("INVALID_ARGS", tools.execute("app_batch", args, context).code)
        assertTrue(platform.actions.isEmpty())
        platform.afterAction = { enabled = false }
        val result = tools.execute("app_batch", args.replace("123456", "headphones"), context)
        assertEquals("PERMISSION_DENIED", result.code)
        assertTrue("3/4" in result.message.orEmpty())
        assertEquals(listOf("open", "CLICK"), platform.actions)
    }

    @Test fun `swipe until stops at the first matching page and failed waits halt the batch`() = runTest {
        platform.observe = true
        platform.labels = listOf("Stopwatch", "Next", "Stop")
        val result = registry().execute("app_batch", """{"app_id":"app-1","steps":[
            {"tool":"swipe","direction":"up","until":"Stop"},
            {"tool":"wait_for","gone":true,"text":"Stop","timeout_ms":0},
            {"tool":"tap","find":"Search"}
        ]}""", context)
        assertEquals("TIMEOUT", result.code)
        assertEquals(listOf("SCROLL_FORWARD", "SCROLL_FORWARD"), platform.actions)
    }

    @Test fun `ambiguous targets and unchanged toggles stop before later steps`() = runTest {
        platform.observe = true
        val args = """{"app_id":"app-1","steps":[
            {"tool":"tap","find":"Alerts","if_off":"Alerts"},{"tool":"launch"}
        ]}"""
        val toggle = AppUiElement("ref-1", "Alerts", listOf("click"), kind = "switch", checked = false)
        platform.controls = listOf(toggle, toggle.copy(ref = "another"))
        val tools = registry()
        assertEquals("CONFLICT", tools.execute("app_batch", args, context).code)
        assertTrue(platform.actions.isEmpty())
        platform.controls = listOf(toggle.copy(ref = "ref-2"))
        assertEquals("CONFLICT", tools.execute("app_batch", args, context).code)
        assertEquals(listOf("CLICK"), platform.actions)
    }

    @Test fun `missing observation after dispatch stops the batch and invalidates the previous ref`() = runTest {
        val tools = registry()
        assertEquals("ok", tools.execute("app_read", """{"app_id":"app-1"}""", context).status)
        val args = """{"app_id":"app-1","steps":[{"tool":"tap","ref":"ref-1"},{"tool":"launch"}]}"""
        val result = tools.execute("app_batch", args, context)
        assertEquals("CONFLICT", result.code)
        assertTrue("1/2" in result.message.orEmpty())
        val retry = tools.execute("app_batch", args, context)
        assertEquals("CONFLICT", retry.code)
        assertTrue("Read current refs first" in retry.message.orEmpty())
        assertEquals(listOf("CLICK"), platform.actions)
    }

    @Test fun `a truncated page cannot satisfy an absence condition or trigger a later action`() = runTest {
        platform.truncated = true
        val result = registry().execute("app_batch", """{"app_id":"app-1","steps":[
            {"tool":"tap","find":"Search","if_not_shown":"Loading"},{"tool":"launch"}
        ]}""", context)
        assertEquals("CONFLICT", result.code)
        assertTrue(platform.actions.isEmpty())
    }

    @Test fun `batch wait observes changes and cancellation prevents remaining actions`() = runTest {
        platform.observe = true
        platform.labels = listOf("Loading", "Ready")
        platform.afterAction = { throw CancellationException("stopped") }
        try {
            registry().execute("app_batch", """{"app_id":"app-1","steps":[
                {"tool":"wait_for","text":"Ready"},{"tool":"tap","find":"Search"},{"tool":"launch"}
            ]}""", context)
            throw AssertionError("Expected cancellation")
        } catch (_: CancellationException) {
            assertEquals(listOf("CLICK"), platform.actions)
        }
    }

    @Test fun `vision needs a supported provider and returns fresh post-consent refs without provider identity`() = runTest {
        val tools = registry()
        val args = """{"app_id":"app-1","vision":true}"""
        assertEquals("PERMISSION_DENIED", tools.execute("app_read", args, context).code)
        assertTrue(platform.actions.isEmpty())
        val result = tools.execute("app_read", args, context.copy(modelImageInputAllowed = true, appVisionProvider = "opaque-profile"))
        assertEquals(listOf("capture"), platform.actions)
        assertEquals(1, result.modelImages.size)
        assertFalse(result.data.toString().contains("opaque-profile"))
        assertTrue(result.data.toString().contains("ref-2"))
    }

    @Test fun `multiple list pages use fresh refs and stop on duplicate content`() = runTest {
        platform.observe = true
        platform.labels = listOf("A", "B", "B")
        val tools = registry()
        tools.execute("app_read", """{"app_id":"app-1"}""", context)
        val result = tools.execute("app_scroll", """{"app_id":"app-1","ref":"ref-1","direction":"forward","pages":5}""", context)
        assertEquals(listOf("SCROLL_FORWARD", "SCROLL_FORWARD"), platform.actions)
        val data = result.data!!.jsonObject
        assertEquals(listOf("A", "B"), data.getValue("earlierLabels").jsonArray.map { it.jsonPrimitive.content })
        assertEquals("true", data.getValue("partial").jsonPrimitive.content)
        assertFalse(data.toString().contains("ref-1"))
    }

    @Test fun `revoked read permission or cancellation halts multi-page dispatch`() = runTest {
        platform.observe = true
        val args = """{"app_id":"app-1","ref":"ref-1","direction":"forward","pages":3}"""
        val tools = ToolRegistry(runtime.tools(ExtensionToolScope.FOREGROUND_MAIN) { it != "app_read" || enabled })
        tools.execute("app_read", """{"app_id":"app-1"}""", context)
        platform.afterAction = { enabled = false }
        assertEquals("PERMISSION_DENIED", tools.execute("app_scroll", args, context).code)
        assertEquals(1, platform.actions.size)
        enabled = true
        tools.execute("app_read", """{"app_id":"app-1"}""", context)
        platform.afterAction = { throw CancellationException("stopped") }
        try {
            tools.execute("app_scroll", args.replace("ref-1", "ref-3"), context)
            throw AssertionError("Cancelled paging should not return")
        } catch (_: CancellationException) {
            assertEquals(2, platform.actions.size)
        }
    }

    @Test fun `confidential input never reaches app`() = runTest {
        val tools = registry()
        for (text in listOf("123456", "１２３４５６", "验证码 42", "one-time code", "password")) {
            val args = """{"app_id":"app-1","ref":"ref-1","text":"$text"}"""
            assertEquals("PERMISSION_DENIED", tools.execute("app_input", args, context).code)
        }
        assertTrue(platform.actions.isEmpty())
    }

    @Test fun `return reports navigation separately without implying playback or retrying`() = runTest {
        val blocked = registry().execute("app_navigate", """{"app_id":"app-1","action":"return"}""", context)
        assertEquals("error", blocked.status)
        assertEquals("CONFLICT", blocked.code)
        assertTrue(blocked.message!!.contains("Background pop-up permission"))
        assertEquals(listOf("return"), platform.actions)
        platform.returned = true
        val result = registry().execute("app_navigate", """{"app_id":"app-1","action":"return"}""", context)
        assertEquals("ok", result.status)
        assertEquals("true", result.data!!.jsonObject.getValue("returnedToMochi").jsonPrimitive.content)
        assertFalse("playbackVerified" in result.data.jsonObject)
        assertEquals(listOf("return", "return"), platform.actions)
    }

    private class FakeAppPlatform : AppPlatform {
        var assistance = true
        var returned = false
        var beforeDispatch: () -> Unit = {}
        var afterAction: () -> Unit = {}
        var observe = false
        var truncated = false
        var labels = listOf("List text")
        var controls: List<AppUiElement>? = null
        var emptyReason: String? = null
        val actions = mutableListOf<String>()
        private var owner: String? = null
        private var currentRef: String? = null
        var rejectNextRef = false
        private var reads = 0
        override suspend fun apps() = AppCatalog(listOf(AppInfo("app-1", "fixture.reader", "Reader", true)), assistance, assistance)
        override suspend fun open(appId: String, checkActive: suspend () -> Unit) {
            beforeDispatch()
            checkActive()
            actions += "open"
        }
        override suspend fun observeOpenedApp(appId: String, owner: String, checkActive: suspend () -> Unit) =
            if (observe) appUi(appId, AppUiAction.READ, null, null, owner, checkActive) else null
        override suspend fun captureApp(appId: String, provider: String, checkActive: suspend () -> Unit): ModelImageAttachment {
            checkActive()
            actions += "capture"
            return ModelImageAttachment("image/png", byteArrayOf(1))
        }
        override suspend fun returnToMochi(checkActive: suspend () -> Unit): Boolean {
            checkActive()
            actions += "return"
            return returned
        }
        override suspend fun appUi(
            appId: String, action: AppUiAction, ref: String?, text: String?, owner: String,
            checkActive: suspend () -> Unit,
        ): AppUiSnapshot? {
            checkActive()
            if (!assistance) throw MediaFailure(ToolErrorCode.PERMISSION_DENIED, "No app assistance")
            if (action == AppUiAction.DIAGNOSE) return AppUiSnapshot(
                listOf(AppUiElement("r", "Search", listOf("click"))), false,
                diagnostics = kotlinx.serialization.json.buildJsonObject {},
            )
            if (action == AppUiAction.READ) {
                this.owner = owner
                val newRef = "ref-${++reads}"
                currentRef = newRef
                controls?.let { return AppUiSnapshot(it, false, emptyReason) }
                return AppUiSnapshot(listOf(
                    AppUiElement(newRef, "Search", listOf("click", "long_click", "input", "scroll_forward"), listKey = "list"),
                    AppUiElement("", labels.getOrNull(reads - 1) ?: labels.last(), emptyList(), listKey = "list"),
                ), truncated)
            }
            if (action == AppUiAction.RETURN) return null
            if (rejectNextRef) {
                rejectNextRef = false
                throw MediaFailure(ToolErrorCode.STALE_REF, "Expired before dispatch")
            }
            if (this.owner != owner || currentRef != ref || ref == null) {
                throw MediaFailure(ToolErrorCode.CONFLICT, "Stale or foreign reference")
            }
            currentRef = null
            actions += action.name
            val result = observeOpenedApp(appId, owner, checkActive)
            afterAction()
            return result
        }
    }
}
