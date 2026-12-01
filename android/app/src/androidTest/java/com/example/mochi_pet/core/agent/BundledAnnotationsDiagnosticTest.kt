package com.example.mochi_pet.core.agent

import android.os.Bundle
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.example.mochi_pet.MochiApplication
import com.example.mochi_pet.core.agent.tool.EnglishToolSchemas
import com.example.mochi_pet.core.agent.tool.ToolSchemaLanguage
import java.io.File
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class BundledAnnotationsDiagnosticTest {
    @Test
    fun exportExistingTencentAnnotationCacheOnly() = runBlocking {
        assumeTrue(InstrumentationRegistry.getArguments().getString("mochiExportBundledEnglish") == "true")
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val app = instrumentation.targetContext.applicationContext as MochiApplication
        val tools = app.toolCatalogRepository.loadEnabledMcpTools().filter { it.name.startsWith("tencent_docs_") }
        check(tools.isNotEmpty()) { "No enabled Tencent schemas to export" }
        tools.forEach { tool ->
            val schema = tool.schema
            val digest = EnglishToolSchemas.schemaFingerprint(schema)
            val file = File(app.cacheDir, "english-tool-schemas/$digest.json")
            check(file.isFile) { "A required translation is not cached; no model request was made" }
            val entries = Json.parseToJsonElement(file.readText()).jsonObject.getValue("translations").jsonArray
            val translations = entries.associate { entry ->
                entry.jsonObject.getValue("id").jsonPrimitive.content to entry.jsonObject.getValue("text").jsonPrimitive.content
            }
            val pending = ToolSchemaLanguage.texts(schema).filterValues { !ToolSchemaLanguage.isEnglishText(it) }
            check(entries.size == translations.size && translations.keys == pending.keys)
            check(translations.values.all(ToolSchemaLanguage::isEnglishText))
            val report = buildJsonObject {
                put("version", 1)
                put("name", tool.name)
                put("source_sha256", digest)
                put("translations", buildJsonObject { translations.forEach { (key, value) -> put(key, value) } })
            }
            // Only public tool contracts and their cached annotations; never settings, tokens or business results.
            instrumentation.sendStatus(0, Bundle().apply {
                putString("mochi_bundled_annotations", report.toString())
                putString("mochi_source_schema", JsonObject(mapOf(tool.name to schema)).toString())
            })
        }
    }
}
