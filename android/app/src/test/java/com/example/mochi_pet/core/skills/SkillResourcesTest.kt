package com.example.mochi_pet.core.skills

import com.example.mochi_pet.core.agent.tool.ToolExecutionContext
import com.example.mochi_pet.core.agent.tool.ToolRegistry
import com.example.mochi_pet.core.model.MochiSurface
import com.example.mochi_pet.core.resources.AgentResourceCatalog
import com.example.mochi_pet.core.resources.AgentResources
import com.example.mochi_pet.core.resources.AgentPrompt
import com.example.mochi_pet.core.resources.AgentPromptMessage
import java.time.LocalDate
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class SkillResourcesTest {
    private val catalog get() = AgentResources.catalog
    private val skill get() = catalog.builtInSkills.single { it.id == "builtin:tencent-docs-knowledge" }.copy(enabled = true)
    private val context = ToolExecutionContext(LocalDate.of(2026, 11, 30), MochiSurface.Conversation)

    @Test fun `unified skills load English workflow references without model translation`() = runBlocking {
        for ((name, toolName, references) in listOf(
            Triple("dingtalk", "dingtalk_docs_search_documents", listOf("documents", "chat")),
            Triple("smart-home", "ha_home_state_123", listOf("mi-home", "home-assistant")),
        )) {
            val skill = catalog.builtInSkills.single { it.id == "builtin:$name" }.copy(enabled = true)
            val loader = LoadSkillTool(TestSkills(skill), setOf(toolName), prepareText = {
                com.example.mochi_pet.core.agent.tool.ToolSchemaLanguage.requireEnglishText(it)
            })
            val main = loader.execute(buildJsonObject { put("skill_name", name) }, context)
            assertEquals("ok", main.status)
            val instructions = main.data!!.jsonObject.getValue("content").jsonPrimitive.content
            for (reference in references) {
                assertTrue(instructions.contains("references/$reference.md"))
                val result = loader.execute(buildJsonObject {
                    put("skill_name", name)
                    put("resource_path", "references/$reference.md")
                }, context)
                assertEquals("ok", result.status)
                val content = result.data!!.jsonObject.getValue("content").jsonPrimitive.content
                assertTrue(content.isNotBlank())
                assertFalse(instructions.contains(content))
                assertFalse(content.contains("# Related tools"))
            }
        }
    }

    @Test fun `resources are packaged separately and loaded only when requested`() = runBlocking {
        val repository = TestSkills(skill)
        val tool = LoadSkillTool(repository, setOf("tencent_docs_sheet_get_cell_data"))
        val main = tool.execute(buildJsonObject { put("skill_name", "tencent-docs-knowledge") }, context)
        val instructions = main.data!!.jsonObject.getValue("content").jsonPrimitive.content
        assertTrue(instructions.contains("references/spreadsheets.md"))
        assertFalse(instructions.contains("real typed field/record IDs"))
        val reference = tool.execute(buildJsonObject {
            put("skill_name", "tencent-docs-knowledge")
            put("resource_path", "references\\spreadsheets.md")
        }, context)
        assertEquals("ok", reference.status)
        val text = reference.data!!.jsonObject.getValue("content").jsonPrimitive.content
        assertTrue(text.contains("real typed field/record IDs"))
        assertFalse(text.contains("Related tools"))
        assertFalse(text.contains("# Tencent Docs Knowledge"))
    }

    @Test fun `resource paths cannot escape the skill or expose host metadata`() {
        for (path in listOf("../SKILL.md", "references/../../other/SKILL.md", "/references/a.md", "prompts/agent/main.md",
            "C:\\references\\a.md", "references//a.md", "references/%2e%2e/a.md", "agents/mochi.json")) {
            assertThrows(IllegalArgumentException::class.java) { catalog.skillResource("tencent-docs-knowledge", path) }
        }
        assertNull(catalog.skillResource("browser", "references/spreadsheets.md"))
        assertNull(catalog.skillResource("tencent-docs-knowledge", "references/missing.md"))
    }

    @Test fun `resource read rechecks permission after preparation`() = runBlocking {
        val repository = TestSkills(skill)
        val tool = LoadSkillTool(repository, setOf("tencent_docs_sheet_get_cell_data"), prepareText = {
            repository.current = null
            it
        })
        val result = tool.execute(buildJsonObject {
            put("skill_name", "tencent-docs-knowledge")
            put("resource_path", "references/spreadsheets.md")
        }, context)
        assertEquals("STALE_REF", result.code)
        assertNull(result.data)
    }

    @Test fun `resource loading keeps provider readiness and argument gates`() = runBlocking {
        val repository = TestSkills(skill)
        val tool = LoadSkillTool(repository, emptySet())
        val arguments = """{"skill_name":"tencent-docs-knowledge","resource_path":"references/spreadsheets.md"}"""
        assertEquals("PERMISSION_DENIED", ToolRegistry(listOf(tool)).execute("load_skill", arguments, context).code)
        val enabled = ToolRegistry(listOf(LoadSkillTool(repository, setOf("tencent_docs_sheet_get_cell_data"))))
        assertEquals("INVALID_ARGS", enabled.execute("load_skill",
            """{"skill_name":"tencent-docs-knowledge","resource_cursor":"invalid"}""", context).code)
        assertEquals("INVALID_ARGS", enabled.execute("load_skill",
            """{"skill_name":"tencent-docs-knowledge","resource_path":"references/spreadsheets.md","tool_cursor":"invalid"}""", context).code)
        assertEquals("INVALID_ARGS", enabled.execute("load_skill",
            """{"skill_name":"tencent-docs-knowledge","resource_path":"references/../../SKILL.md"}""", context).code)
    }

    @Test fun `resource pagination is lossless bounded and revision bound`() {
        val text = ("Read the reference \uD83D\uDE00.\n").repeat(2000)
        var cursor: String? = null
        val result = StringBuilder()
        do {
            val page = SkillResourcePage.read(skill, "references/test.md", text, cursor)
            assertTrue(page.content.toByteArray(Charsets.UTF_8).size <= 12 * 1024)
            result.append(page.content)
            cursor = page.nextCursor
        } while (cursor != null)
        assertEquals(text, result.toString())
        val first = SkillResourcePage.read(skill, "references/test.md", text, null)
        assertThrows(SkillResourceChangedException::class.java) {
            SkillResourcePage.read(skill, "references/other.md", text, first.nextCursor)
        }
        assertThrows(SkillResourceChangedException::class.java) {
            SkillResourcePage.read(skill, "references/test.md", text + "changed", first.nextCursor)
        }
    }

    @Test fun `catalog rejects modified resources instead of caching corrupted instructions`() {
        val bytes = "expected".toByteArray()
        for (resource in listOf("skills/example/references/a.md", AgentPrompt.MAIN.path, "prompts/messages.json")) {
            val index = """{"version":1,"files":{"$resource":{"bytes":${bytes.size},"sha256":"${AgentResourceCatalog.sha256("expected")}"}},"skills":[]}"""
            val corrupted = AgentResourceCatalog { path -> (if (path == "index.json") index else "tampered").byteInputStream() }
            assertThrows(IllegalStateException::class.java) { corrupted.readText(resource) }
        }
    }

    @Test fun `all prompt resources load independently of Skills and keep fragment whitespace`() {
        AgentPrompt.entries.forEach { prompt ->
            assertEquals(catalog.readText(prompt.path).removeSuffix("\n"), prompt.text)
            com.example.mochi_pet.core.agent.tool.ToolSchemaLanguage.requireEnglishText(prompt.text)
        }
        val messages = kotlinx.serialization.json.Json.decodeFromString<Map<String, String>>(
            catalog.readText("prompts/messages.json"),
        )
        assertEquals(AgentPromptMessage.entries.map { it.name }.toSet(), messages.keys)
        AgentPromptMessage.entries.forEach { assertEquals(messages.getValue(it.name), it.text) }
    }

    @Test fun `missing prompt resource fails without a fallback`() {
        val missing = AgentResourceCatalog {
            """{"version":1,"files":{},"skills":[]}""".byteInputStream()
        }
        assertThrows(IllegalStateException::class.java) { missing.readText(AgentPrompt.MAIN.path) }
        assertThrows(IllegalStateException::class.java) { missing.promptMessages }
    }

    private class TestSkills(var current: MochiSkill?) : SkillRepository {
        override suspend fun loadEnabledSkill(name: String) = current?.takeIf { it.enabled }
        override suspend fun listSkills(): List<MochiSkill> = error("Unexpected catalog read")
        override suspend fun listEnabledMetadata(availableToolNames: Set<String>?): List<AgentSkillMetadata> = error("Unexpected metadata read")
        override suspend fun install(download: DownloadedSkill): MochiSkill = error("Unexpected write")
        override suspend fun updateContent(id: String, content: String): MochiSkill = error("Unexpected write")
        override suspend fun setEnabled(id: String, enabled: Boolean): MochiSkill = error("Unexpected write")
        override suspend fun applyUpstream(download: DownloadedSkill): MochiSkill = error("Unexpected write")
        override suspend fun markChecked(id: String, upstreamDigest: String): MochiSkill = error("Unexpected write")
        override suspend fun delete(id: String): Unit = error("Unexpected write")
    }
}
