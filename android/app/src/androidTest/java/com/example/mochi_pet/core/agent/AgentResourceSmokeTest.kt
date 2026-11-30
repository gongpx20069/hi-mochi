package com.example.mochi_pet.core.agent

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.example.mochi_extension.BundledExtensionTools
import com.example.mochi_pet.core.resources.AgentResources
import com.example.mochi_pet.core.skills.readiness
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class AgentResourceSmokeTest {
    @Test
    fun extensionDescriptorsSurviveAndroidAssetPackaging() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        for (id in listOf("mijia", "termux", "webdav")) {
            val text = context.assets.open("extension_tools/$id/definitions.json").bufferedReader().use { it.readText() }
            val packaged = Json.parseToJsonElement(text).jsonObject.getValue("tools").jsonArray
            val loaded = BundledExtensionTools.load(id)
            assertEquals(packaged.size, loaded.size)
            packaged.zip(loaded).forEach { (entry, tool) ->
                val source = entry.jsonObject
                assertEquals(source.getValue("name").jsonPrimitive.content, tool.name)
                assertEquals(source.getValue("description").jsonPrimitive.content, tool.description)
                assertEquals(source.getValue("inputSchema"), Json.parseToJsonElement(tool.inputSchemaJson))
            }
        }
    }

    @Test
    fun apkAssetsAndRuntimeLoaderUseTheSameValidatedResources() {
        val catalog = AgentResources.catalog
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val path = "skills/tencent-docs-knowledge/SKILL.md"
        val packaged = context.assets.open("agent_resource/$path").bufferedReader().use { it.readText() }
        assertEquals(packaged, catalog.readText(path))
        val skill = catalog.builtInSkills.single { it.id == "builtin:tencent-docs-knowledge" }
        assertFalse(skill.readiness(emptySet()).isReady)
        assertTrue(skill.readiness(setOf("tencent_docs_get_content")).isReady)
        assertTrue(catalog.skillResource("tencent-docs-knowledge", "references/spreadsheets.md")!!.contains("SmartSheet"))
        catalog.preloadToolDefinitions()
        assertEquals("browser_read", catalog.toolDefinition("browser_read")
            .getValue("function").jsonObject.getValue("name").jsonPrimitive.content)
    }
}
