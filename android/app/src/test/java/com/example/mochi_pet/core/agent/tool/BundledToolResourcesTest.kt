package com.example.mochi_pet.core.agent.tool

import com.example.mochi_pet.core.resources.AgentResources
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class BundledToolResourcesTest {
    @Test fun `every bundled translation matches its source and changes annotations only`() {
        val index = AgentResources::class.java.getResourceAsStream("/assets/agent_resource/index.json")!!
            .bufferedReader().use { Json.parseToJsonElement(it.readText()).jsonObject }
        val paths = index.getValue("annotations").jsonObject
        assertTrue("The APK must actually include pretranslated tools", paths.isNotEmpty())
        paths.forEach { (name, value) ->
            val path = value.jsonPrimitive.content
            val source = Json.parseToJsonElement(AgentResources.catalog.readText(
                path.removeSuffix("annotations.en.json") + "source.schema.json",
            )).jsonObject
            assertEquals(name, ToolDiscovery.schemaName(source))
            val annotations = AgentResources.catalog.englishAnnotations(source)
            assertNotNull("Fingerprint mismatch for $name", annotations)
            val original = ToolSchemaLanguage.texts(source)
            assertEquals(original.filterValues { !ToolSchemaLanguage.isEnglishText(it) }.keys, annotations!!.keys)
            val prepared = ToolSchemaLanguage.replace(source, annotations)
            ToolSchemaLanguage.requireEnglish(prepared)
            assertEquals("Translation changed structure or literal values for $name",
                source, ToolSchemaLanguage.replace(prepared, original))
            val function = source.getValue("function").jsonObject
            val changed = JsonObject(source + ("function" to JsonObject(function +
                ("description" to JsonPrimitive(function.getValue("description").jsonPrimitive.content + " updated")))))
            assertNull("Stale translation matched an updated source: $name", AgentResources.catalog.englishAnnotations(changed))
        }
    }

    @Test fun `all packaged native schemas have English model annotations`() {
        val index = AgentResources::class.java.getResourceAsStream("/assets/agent_resource/index.json")!!
            .bufferedReader().use { Json.parseToJsonElement(it.readText()).jsonObject }
        index.getValue("files").jsonObject.keys
            .filter { it.startsWith("tools/builtin/") && it.endsWith("/definition.json") }
            .forEach { path ->
                val name = path.removePrefix("tools/builtin/").substringBefore('/')
                val schema = AgentResources.toolDefinition(name)
                assertEquals(name, ToolDiscovery.schemaName(schema))
                ToolSchemaLanguage.requireEnglish(schema)
            }
    }
}
