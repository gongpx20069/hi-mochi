package com.example.mochi_pet.core.agent.tool

import com.example.mochi_pet.core.model.MochiSurface
import com.example.mochi_pet.core.resources.AgentResources
import com.example.mochi_pet.core.agent.llm.ProviderConfigurationException
import com.example.mochi_pet.core.skills.MochiSkill
import com.example.mochi_pet.core.skills.SkillOrigin
import java.time.Instant
import java.time.LocalDate
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.*
import org.junit.Test

class ToolDiscoveryTest {
    private val context = ToolExecutionContext(LocalDate.of(2026, 11, 17), MochiSurface.Face)

    @Test fun `context is returned only for selected tools and refreshed without changing English schemas`() = runBlocking {
        val tools = listOf(fixture("browser_read", "Read page"), fixture("delivery", "Deliver result"))
        val lookups = mutableListOf<String>()
        var label = "我的微信"
        val registry = ToolRegistry(tools, discoveryContext = {
            lookups += it
            if (it == "delivery") buildJsonObject { put("name", label) } else null
        }).withTool(fixture("present_card", "Display card"))
        val discovery = ToolDiscovery(registry)
        discovery.schemas()
        assertTrue(lookups.isEmpty())
        val browser = search(discovery, """{"query":"browser_read","limit":1}""")
        assertFalse(browser.data!!.jsonObject.getValue("loaded_tools").jsonArray.single().jsonObject.containsKey("context"))
        assertEquals(listOf("browser_read"), lookups)
        repeat(2) {
            val result = search(discovery, """{"query":"delivery","limit":1}""")
            assertEquals(label, result.data!!.jsonObject.getValue("loaded_tools").jsonArray.single().jsonObject
                .getValue("context").jsonObject.getValue("name").jsonPrimitive.content)
            assertEquals(tools.last().schema, discovery.schemas().single { ToolDiscovery.schemaName(it) == "delivery" })
            discovery.schemas().forEach(ToolSchemaLanguage::requireEnglish)
            label = "新名称"
        }
        assertEquals(listOf("browser_read", "delivery", "delivery"), lookups)
    }

    @Test fun `revocation during context lookup cannot disclose a tool or its data`() = runBlocking {
        var enabled = true
        val discovery = ToolDiscovery(ToolRegistry(
            listOf(fixture("delivery", "Deliver result")),
            discoveryContext = {
                enabled = false
                buildJsonObject { put("name", "我的微信") }
            },
            isAvailable = { enabled },
        ))
        val result = search(discovery, """{"query":"delivery"}""")
        assertEquals("PERMISSION_DENIED", result.code)
        assertFalse(result.data.toString().contains("我的微信"))
        assertEquals(setOf("tool_search"), discovery.names())
    }

    @Test fun `oversized context fails explicitly without publishing partial definitions`() = runBlocking {
        val discovery = ToolDiscovery(ToolRegistry(
            listOf(fixture("delivery", "Deliver result")),
            discoveryContext = { buildJsonObject { put("name", "x".repeat(ToolDisclosurePolicy.MAX_VISIBLE_BYTES)) } },
        ))
        assertEquals("CONFLICT", search(discovery, """{"query":"delivery"}""").code)
        assertEquals(setOf("tool_search"), discovery.names())
    }

    @Test fun `indexed and unlisted tools are deferred until discovered and still obey revocation`() = runBlocking {
        val names = listOf("recall_memory", "navigate_mochi_ui", "manage_mochi_calendar", "manage_mochi_schedule",
            "follow_up", "get_current_weather", "camera_capture", "run_sandboxed_javascript")
        var enabled = true
        val discovery = ToolDiscovery(ToolRegistry(names.map { fixture(it, "Capability") }, isAvailable = { enabled }))
        assertEquals(setOf("tool_search"), discovery.names())
        for (name in names) {
            assertEquals("PERMISSION_DENIED", discovery.execute(name, "{}", context, discovery.names()).code)
            assertEquals("ok", search(discovery, """{"query":"$name","limit":1}""").status)
            assertTrue(name in discovery.names())
        }
        enabled = false
        assertEquals("PERMISSION_DENIED", discovery.execute(names.first(), "{}", context, names.toSet()).code)
        assertEquals(setOf("tool_search"), discovery.names())
    }

    @Test fun `base preparation and matched definitions are cached per run without preparing siblings`() = runBlocking {
        val tools = listOf(fixture("browser_read", "Read page"), fixture("remote_read", "Read remote"), fixture("remote_write", "Write remote"))
        val prepared = mutableListOf<String>()
        val registry = ToolRegistry(tools, prepareSchema = {
            prepared += ToolDiscovery.schemaName(it)
            it
        })
        val discovery = ToolDiscovery(registry)
        assertEquals(setOf("browser_read", "tool_search"), discovery.names())
        assertEquals(listOf("browser_read"), prepared)
        assertEquals("ok", search(discovery, """{"query":"remote_read","limit":1}""").status)
        assertEquals(setOf("browser_read", "remote_read", "tool_search"), discovery.names())
        assertEquals("ok", search(discovery, """{"query":"remote_read","limit":1}""").status)
        assertEquals(listOf("browser_read", "remote_read"), prepared)
        assertEquals(setOf("browser_read", "tool_search"), ToolDiscovery(registry).names())
        assertEquals(listOf("browser_read", "remote_read", "browser_read"), prepared)
    }

    @Test fun `disclosure budgets count complete prepared schema instead of smaller source`() = runBlocking {
        val tool = fixture("remote_read", "Read remote", 1)
        val prepared = ToolSchemaLanguage.replace(tool.schema,
            mapOf("/function/parameters/properties/value/description" to "English annotation ".repeat(100)))
        val maximum = ToolDisclosurePolicy.budgetBytes(listOf(ToolDisclosurePolicy.searchSchema, tool.schema))
        val discovery = ToolDiscovery(ToolRegistry(listOf(tool), prepareSchema = { prepared }), maxVisibleBytes = maximum)
        val result = search(discovery, """{"query":"remote_read","limit":1}""")
        assertEquals("CONFLICT", result.code)
        assertEquals(prepared.toString().toByteArray(Charsets.UTF_8).size.toString(),
            result.data!!.jsonObject.getValue("omitted_for_budget").jsonArray.single().jsonObject
                .getValue("schema_bytes").jsonPrimitive.content)
        assertEquals(setOf("tool_search"), discovery.names())
    }

    @Test fun `failed preparation cannot disclose a partially prepared selection`() = runBlocking {
        val tools = listOf(fixture("a_remote", "Read remote"), fixture("b_remote", "Read remote"))
        val discovery = ToolDiscovery(ToolRegistry(tools, prepareSchema = {
            if (ToolDiscovery.schemaName(it) == "b_remote") throw ToolSchemaTranslationException("Invalid translation")
            it
        }))
        assertEquals("PROVIDER_ERROR", search(discovery, """{"query":"Read remote","limit":2}""").code)
        assertEquals(setOf("tool_search"), discovery.names())
        val untranslated = ToolDiscovery(ToolRegistry(listOf(fixture("remote_read", "读取记录"))))
        assertEquals("PROVIDER_ERROR", search(untranslated, """{"query":"remote_read"}""").code)
        assertEquals(setOf("tool_search"), untranslated.names())
    }

    @Test fun `provider preparation failures retain their type and publish no deferred definitions`() = runBlocking {
        val failure = ProviderConfigurationException("Provider unavailable")
        for (base in listOf(false, true)) {
            val discovery = ToolDiscovery(ToolRegistry(
                listOf(fixture("remote_read", "Read remote")),
                prepareSchema = { throw failure },
            ), baseNames = if (base) setOf("remote_read") else emptySet())
            val actual = assertThrows(ProviderConfigurationException::class.java) {
                runBlocking {
                    if (base) discovery.schemas() else search(discovery, """{"query":"remote_read"}""")
                }
            }
            assertSame(failure, actual)
            if (!base) assertEquals(setOf("tool_search"), discovery.names())
        }
    }

    @Test fun `Tool and Skill revocation while preparing cannot publish stale matches`() = runBlocking {
        for (revokeSkill in listOf(false, true)) {
            var enabled = true
            var currentSkill: MochiSkill? = skill("remote_read")
            val discovery = ToolDiscovery(ToolRegistry(
                listOf(fixture("remote_read", "Read remote")),
                availableNames = { if (enabled) it else emptySet() },
                prepareSchema = {
                    if (revokeSkill) currentSkill = null else enabled = false
                    it
                },
            ), skillProvider = { currentSkill })
            val arguments = if (revokeSkill) """{"query":"remote_read","skill_name":"fixture"}"""
                else """{"query":"remote_read"}"""
            assertEquals(if (revokeSkill) "STALE_REF" else "PERMISSION_DENIED", search(discovery, arguments).code)
            assertEquals(setOf("tool_search"), discovery.names())
        }
    }

    @Test fun `cancellation during schema preparation leaves no newly visible definitions`() = runBlocking {
        val entered = CompletableDeferred<Unit>()
        val discovery = ToolDiscovery(ToolRegistry(
            listOf(fixture("remote_read", "Read remote")),
            prepareSchema = {
                entered.complete(Unit)
                CompletableDeferred<Unit>().await()
                it
            },
        ))
        val work = async { search(discovery, """{"query":"remote_read"}""") }
        entered.await()
        work.cancelAndJoin()
        assertEquals(setOf("tool_search"), discovery.names())
    }

    @Test fun `base Tool revoked during preparation is excluded from first model request`() = runBlocking {
        var enabled = true
        val discovery = ToolDiscovery(ToolRegistry(
            listOf(fixture("browser_read", "Read page")),
            availableNames = { if (enabled) it else emptySet() },
            prepareSchema = { enabled = false; it },
        ))
        assertEquals(setOf("tool_search"), discovery.names())
        enabled = true
        assertEquals(setOf("tool_search"), discovery.names())
    }

    @Test fun `Skill scope filters before limit without changing global BM25 scores or requiring load`() = runBlocking {
        val tools = (1..8).map { fixture("other_$it", "Read document") } +
            fixture("z_scoped", "Read document")
        val skill = skill("z_scoped")
        val index = ToolSearchIndex(tools.map { it.schema })
        assertFalse(index.search("Read document").take(5).contains("z_scoped"))
        assertEquals(index.search("Read document").filter { it == "z_scoped" },
            index.search("Read document", setOf("z_scoped")))
        val discovery = ToolDiscovery(ToolRegistry(tools), skillProvider = { skill })
        val result = search(discovery, """{"query":"Read document","skill_name":"fixture","limit":1}""")
        assertEquals("ok", result.status)
        val data = result.data!!.jsonObject
        assertEquals("fixture", data.getValue("skill_name").jsonPrimitive.content)
        assertEquals("1", data.getValue("candidate_count").jsonPrimitive.content)
        assertEquals(setOf("z_scoped", "tool_search"), discovery.names())
        assertEquals(setOf("name"), data.getValue("loaded_tools").jsonArray.single().jsonObject.keys)
        assertEquals("NOT_FOUND", search(discovery, """{"query":"other_1","skill_name":"fixture"}""").code)
        assertEquals("ok", search(discovery, """{"query":"other_1","limit":1}""").status)
    }

    @Test fun `unknown disabled empty and unready Skill scopes never fall back or escape actor registry`() = runBlocking {
        val tools = ToolRegistry(listOf(fixture("remote_read", "Read document")))
        for (skill in listOf(null, skill("remote_read").copy(enabled = false))) {
            assertEquals("NOT_FOUND", search(ToolDiscovery(tools, skillProvider = { skill }),
                """{"query":"remote_read","skill_name":"fixture"}""").code)
        }
        val unavailable = ToolDiscovery(tools, skillProvider = { skill("another_actors_tool") })
        assertEquals("PERMISSION_DENIED", search(unavailable, """{"query":"remote_read","skill_name":"fixture"}""").code)
        val empty = ToolDiscovery(tools, skillProvider = { skill("") })
        assertEquals("NOT_FOUND", search(empty, """{"query":"remote_read","skill_name":"fixture"}""").code)
        assertEquals(setOf("tool_search"), empty.names())
    }

    @Test fun `Skill and optional tool revocation during search cannot publish stale definitions`() = runBlocking {
        for (revokeSkill in listOf(true, false)) {
            var reads = 0
            val skill = skill("").copy(id = "builtin:app-assistant", origin = SkillOrigin.BUILT_IN)
            val tools = ToolRegistry(listOf(fixture("app_read", "Read"), fixture("media_read", "Read")),
                availableNames = { requested -> if (++reads == 1 || revokeSkill) requested else setOf("app_read") })
            var loads = 0
            val discovery = ToolDiscovery(tools, baseNames = emptySet(), skillProvider = {
                if (++loads == 1 || !revokeSkill) skill else null
            })
            assertEquals("STALE_REF", search(discovery, """{"query":"app_read","skill_name":"fixture"}""").code)
            assertEquals(setOf("tool_search"), discovery.names())
        }
    }

    @Test fun `cancellation during Skill scope recheck cannot publish definitions`() = runBlocking {
        val entered = CompletableDeferred<Unit>()
        val release = CompletableDeferred<Unit>()
        var loads = 0
        val discovery = ToolDiscovery(ToolRegistry(listOf(fixture("remote_read", "Read"))), skillProvider = {
            if (++loads == 2) {
                entered.complete(Unit)
                release.await()
            }
            skill("remote_read")
        })
        val work = async { search(discovery, """{"query":"remote_read","skill_name":"fixture"}""") }
        entered.await()
        work.cancelAndJoin()
        assertEquals(setOf("tool_search"), discovery.names())
    }

    @Test fun `batch availability is scoped and execution still checks live permission`() = runBlocking {
        val tools = (1..80).map { fixture("remote_$it", "Read data") }
        var batches = 0
        var individualChecks = 0
        var enabled = true
        val registry = ToolRegistry(tools, availableNames = { requested ->
            batches++
            assertEquals(tools.map { it.name }.toSet(), requested)
            requested + "another_actors_tool"
        }, isAvailable = {
            individualChecks++
            enabled
        })
        assertEquals(80, registry.availableSchemas().size)
        assertEquals(1, batches)
        assertEquals(0, individualChecks)
        enabled = false
        assertEquals("PERMISSION_DENIED", registry.execute("remote_1", "{}", context).code)
        assertEquals(1, individualChecks)
    }

    @Test fun `search rechecks a batch snapshot before publishing newly discovered tools`() = runBlocking {
        val tool = fixture("remote_read", "Read")
        var batches = 0
        val discovery = ToolDiscovery(ToolRegistry(listOf(tool), availableNames = { requested ->
            if (++batches == 1) requested else emptySet()
        }))
        assertEquals("PERMISSION_DENIED", search(discovery, """{"query":"remote_read"}""").code)
        assertEquals(2, batches)
        assertEquals(setOf("tool_search"), discovery.names())
    }

    @Test fun `apps media and document schemas require search without changing other base tools`() = runBlocking {
        val app = fixture("app_read", "Read apps")
        val media = fixture("media_control", "Playback")
        val document = fixture("tencent_docs_smartsheet_add_fields", "Add fields to a Tencent Docs smartsheet")
        val discovery = ToolDiscovery(ToolRegistry(listOf(app, media, document)))
        val firstNames = discovery.schemas().map(ToolDiscovery::schemaName).toSet()
        assertEquals(setOf("tool_search"), firstNames)
        for (tool in listOf(app, media)) {
            assertEquals("PERMISSION_DENIED", discovery.execute(tool.name, "{}", context, firstNames).code)
            assertEquals("ok", search(discovery, """{"query":"${tool.name}","limit":1}""").status)
            assertEquals("ok", discovery.execute(tool.name, "{}", context, discovery.names()).status)
        }
        assertEquals("PERMISSION_DENIED", discovery.execute(document.name, "{}", context, firstNames).code)
        assertEquals("ok", search(discovery, """{"query":"腾讯智能表新增字段","limit":1}""").status)
        assertEquals(document.schema, discovery.schemas().single { ToolDiscovery.schemaName(it) == document.name })
        assertEquals("PERMISSION_DENIED", discovery.execute(document.name, "{}", context, firstNames).code)
        assertEquals("ok", discovery.execute(document.name, "{}", context, discovery.names()).status)
        val before = ToolDisclosurePolicy.arrayBytes(discovery.schemas())
        assertEquals("ok", search(discovery, """{"query":"tencent_docs_smartsheet_add_fields"}""").status)
        assertEquals(before, ToolDisclosurePolicy.arrayBytes(discovery.schemas()))
    }

    @Test fun `Android operations rank ahead of similar browser tools without exact names`() {
        val names = com.example.mochi_pet.core.apps.APP_TOOL_NAMES +
            ToolDisclosurePolicy.baseNames.filter { it.startsWith("browser_") }
        val index = ToolSearchIndex(names.map { AgentResources.toolDefinition(it) })
        for ((query, expected) in mapOf(
            "app screenshot" to "app_read",
            "launch Android app" to "app_navigate",
            "long press app control" to "app_click",
            "type text in app field" to "app_input",
            "swipe app list" to "app_scroll",
            "app action sequence" to "app_batch",
        )) {
            assertEquals(query, expected, index.search(query).firstOrNull())
        }
    }

    @Test fun `follow up ranks for conditions and remote status without becoming a base tool`() {
        val index = ToolSearchIndex(listOf(
            AgentResources.toolDefinition("follow_up"),
            AgentResources.toolDefinition("manage_mochi_schedule"),
            fixture("workbuddy_chat", "Check WorkBuddy PC availability or read replies.").schema,
            fixture("agentlink_chat", "Control authorized shared AgentLink chats.").schema,
        ))
        for (query in listOf("follow up", "price drop", "watch replies", "WorkBuddy status", "AgentLink status")) {
            assertEquals(query, "follow_up", index.search(query).first())
        }
        assertFalse("follow_up" in ToolDisclosurePolicy.baseNames)
        assertFalse("workbuddy_chat" in ToolDisclosurePolicy.baseNames)
    }

    @Test fun `ranking uses exact names and Chinese descriptions without indexing nested schema prose`() {
        val schemas = listOf(
            fixture("amap_direction", "Plan driving and walking routes").schema,
            fixture("tencent_docs_smartsheet_add_fields", "Add fields to a spreadsheet").schema,
            fixture("webdav_read", "读取网盘文件").schema,
        )
        val index = ToolSearchIndex(schemas)
        assertEquals("amap_direction", index.search("高德路线").first())
        assertEquals("tencent_docs_smartsheet_add_fields", index.search("新增智能表字段").first())
        assertEquals("webdav_read", index.search("读取网盘文件").first())
        assertEquals("amap_direction", index.search("AMAP_DIRECTION").first())
        assertTrue(index.search("unmatchedzzzz").isEmpty())
    }

    @Test fun `malformed and empty queries fail explicitly and misses do not load everything`() = runBlocking {
        val discovery = ToolDiscovery(ToolRegistry(listOf(fixture("remote_tool", "Remote capability"))))
        for (arguments in listOf(
            "{}", """{"query":""}""", """{"query":12}""", """{"query":"remote","limit":"2"}""",
            """{"query":"remote","limit":0}""", """{"query":"remote","limit":9}""",
            """{"query":"remote","limit":1.5}""", """{"query":"remote","extra":true}""", "[]",
            """{"query":"remote","skill_name":null}""", """{"query":"remote","skill_name":3}""",
            """{"query":"remote","skill_name":""}""", """{"query":"remote","skill_name":"Wrong Name"}""",
            """{"query":"remote","skill_name":"${"a".repeat(65)}"}""",
        )) {
            assertEquals(arguments, "INVALID_ARGS", search(discovery, arguments).code)
        }
        assertEquals("NOT_FOUND", search(discovery, """{"query":"unmatchedzzzz"}""").code)
        assertEquals(setOf("tool_search"), discovery.names())
    }

    @Test fun `oversized definition fails without truncation and smaller matches report omission`() = runBlocking {
        val small = fixture("small_fields", "Add fields")
        val large = fixture("large_fields", "Add fields", 5000)
        val maximum = ToolDisclosurePolicy.budgetBytes(listOf(ToolDisclosurePolicy.searchSchema, small.schema))
        val discovery = ToolDiscovery(ToolRegistry(listOf(small, large)), maxVisibleBytes = maximum)
        assertEquals("CONFLICT", search(discovery, """{"query":"large_fields","limit":1}""").code)
        assertEquals(setOf("tool_search"), discovery.names())
        val result = search(discovery, """{"query":"fields","limit":2}""")
        assertEquals("ok", result.status)
        assertTrue(result.data.toString().contains("large_fields"))
        assertEquals(setOf("tool_search", small.name), discovery.names())
        assertEquals(small.schema, discovery.schemas().first())
    }

    @Test fun `revocation removes loaded schemas and blocks calls with old visible names`() = runBlocking {
        val tool = fixture("remote_read", "Read remote data")
        var enabled = true
        val registry = ToolRegistry(listOf(tool)) { enabled }
        val discovery = ToolDiscovery(registry)
        assertEquals("ok", search(discovery, """{"query":"remote_read"}""").status)
        val supplied = discovery.names()
        enabled = false
        assertEquals("PERMISSION_DENIED", discovery.execute(tool.name, "{}", context, supplied).code)
        assertEquals(setOf("tool_search"), discovery.names())
        assertEquals("NOT_FOUND", search(discovery, """{"query":"remote_read"}""").code)
        enabled = true
        assertEquals(setOf("tool_search"), discovery.names())
        assertEquals(setOf("tool_search"), ToolDiscovery(registry).names())
    }

    @Test fun `cancelled search cannot publish definitions after availability suspension`() = runBlocking {
        val tool = fixture("remote_read", "Read")
        val entered = CompletableDeferred<Unit>()
        val release = CompletableDeferred<Unit>()
        var block = true
        val discovery = ToolDiscovery(ToolRegistry(listOf(tool)) {
            if (block) {
                entered.complete(Unit)
                release.await()
            }
            true
        })
        val work = async {
            discovery.execute("tool_search", """{"query":"remote_read"}""", context, setOf("tool_search"))
        }
        entered.await()
        work.cancelAndJoin()
        block = false
        release.complete(Unit)
        assertEquals(setOf("tool_search"), discovery.names())
    }

    private suspend fun ToolDiscovery.names() = schemas().mapTo(mutableSetOf(), ToolDiscovery::schemaName)
    private fun skill(tools: String) = MochiSkill(
        id = "fixture", name = "fixture", description = "Read documents",
        content = "---\nname: fixture\nallowed-tools: $tools\n---\nRead documents.",
        origin = SkillOrigin.MARKET, source = "fixture", sourceUrl = "",
        upstreamDigest = "fixture", localDigest = "fixture", enabled = true, modified = false,
        updateAvailable = false, installedAt = Instant.EPOCH, updatedAt = Instant.EPOCH,
    )
    private suspend fun search(discovery: ToolDiscovery, arguments: String) =
        discovery.execute("tool_search", arguments, context, setOf("tool_search"))

    private fun fixture(name: String, description: String, padding: Int = 0): AgentTool = object : AgentTool {
        override val name = name
        override val schema = functionToolSchema(name, description, buildJsonObject {
            if (padding > 0) put("value", buildJsonObject {
                put("type", "string")
                put("description", "x".repeat(padding))
            })
        }, emptyList())
        override suspend fun execute(arguments: JsonObject, context: ToolExecutionContext) =
            ToolResultEnvelope.success(buildJsonObject { put("executed", true) })
    }
}
