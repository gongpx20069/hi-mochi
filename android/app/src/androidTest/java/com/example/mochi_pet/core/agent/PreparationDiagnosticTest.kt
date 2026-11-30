package com.example.mochi_pet.core.agent

import android.os.Bundle
import android.os.SystemClock
import android.view.WindowManager
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.example.mochi_pet.MochiApplication
import com.example.mochi_pet.MainActivity
import com.example.mochi_pet.core.agent.llm.OpenAiChatClient
import com.example.mochi_pet.core.agent.llm.OpenAiChatRequest
import com.example.mochi_pet.core.agent.llm.OpenAiChatResponse
import com.example.mochi_pet.core.agent.llm.OpenAiProviderConfig
import com.example.mochi_pet.core.agent.llm.ProviderType
import com.example.mochi_pet.core.agent.tool.EnglishToolSchemas
import com.example.mochi_pet.core.agent.tool.ToolSchemaLanguage
import com.example.mochi_pet.core.extensions.ExtensionToolScope
import com.example.mochi_pet.core.skills.prepareForModel
import com.example.mochi_pet.core.tools.readyToolNames
import java.nio.file.Files
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class PreparationDiagnosticTest {
    @Test fun inspectAndReplayEnglishPreparation() = runBlocking<Unit> {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val arguments = InstrumentationRegistry.getArguments()
        assumeTrue(arguments.getString("mochiPreparationDiagnostic") == "true")
        val app = instrumentation.targetContext.applicationContext as MochiApplication
        val before = app.providerSettingsRepository.loadProfiles()
        val speechBefore = app.speechSettingsRepository.loadProfiles()
        val config = app.providerSettingsRepository.loadRuntimeConfig()
        check(config.providerType == ProviderType.AZURE_OPENAI) { "Expected the authorized active Azure connection" }
        val productionCache = app.cacheDir.resolve("english-tool-schemas")
        fun cacheSnapshot() = productionCache.listFiles { file -> file.extension == "json" }.orEmpty()
            .associate { it.name to (it.lastModified() to it.length()) }
        val originalCache = cacheSnapshot()
        val report = linkedMapOf<String, kotlinx.serialization.json.JsonElement>()
        val events = mutableListOf<JsonObject>()
        fun publish() {
            val value = JsonObject(report + ("events" to JsonArray(events)))
            app.cacheDir.resolve("preparation-diagnostic.json").writeText(value.toString())
            instrumentation.sendStatus(0, Bundle().apply { putString("stream", "\n$value\n") })
        }
        report["production_cache_entries"] = JsonPrimitive(originalCache.size)
        report["production_cache_write_times"] = JsonArray(originalCache.values.map { JsonPrimitive(it.first) }.sortedBy { it.content })
        report["protocol"] = JsonPrimitive(config.apiProtocol.name)
        report["saved_timeout_seconds"] = JsonPrimitive(config.timeoutSeconds)
        report["foreground_timeout_seconds"] = JsonPrimitive(config.forForegroundRequest().timeoutSeconds)
        var phase = "catalog"
        suspend fun <T> measured(name: String, block: suspend () -> T): T {
            phase = name
            val started = SystemClock.elapsedRealtime()
            return try {
                block()
            } finally {
                events += buildJsonObject {
                    put("phase", name)
                    put("duration_ms", SystemClock.elapsedRealtime() - started)
                }
            }
        }
        val activity = ActivityScenario.launch(MainActivity::class.java)
        activity.onActivity { it.window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON) }
        try {
            withTimeout(600_000) {
                val tools = measured("external_tool_metadata") {
                    app.toolCatalogRepository.loadEnabledMcpTools() +
                        app.toolCatalogRepository.loadEnabledExtensionTools(ExtensionToolScope.FOREGROUND_MAIN) +
                        app.toolCatalogRepository.loadEnabledRestTools()
                }
                val skills = measured("skill_metadata") {
                    val ready = app.toolCatalogRepository.loadSummary().readyToolNames() +
                        setOf("load_skill", "request_user_assistance", "delegate_agent")
                    app.skillRepository.listEnabledMetadata(ready)
                }
                report["external_tools"] = JsonPrimitive(tools.size)
                report["non_latin_tool_schemas"] = JsonPrimitive(tools.count { tool ->
                    ToolSchemaLanguage.texts(tool.schema).values.any { !ToolSchemaLanguage.isEnglishText(it) }
                })
                report["enabled_skills"] = JsonPrimitive(skills.size)
                report["non_latin_skill_descriptions"] = JsonPrimitive(skills.count {
                    !ToolSchemaLanguage.isEnglishText(it.description)
                })
                publish()
                if (arguments.getString("mochiColdPreparation") != "true") return@withTimeout
                var requests = 0
                val client = object : OpenAiChatClient {
                    override suspend fun complete(config: OpenAiProviderConfig, request: OpenAiChatRequest): OpenAiChatResponse {
                        check(++requests <= 64) { "Diagnostic translation request budget exceeded" }
                        check(request.tools.isEmpty()) { "Translation must not expose callable Tools" }
                        val started = SystemClock.elapsedRealtime()
                        val startedUptime = SystemClock.uptimeMillis()
                        var errorType: String? = null
                        try {
                            return app.openAiChatClient.complete(config, request)
                        } catch (error: Exception) {
                            errorType = error::class.java.simpleName
                            throw error
                        } finally {
                            events += buildJsonObject {
                                put("phase", phase)
                                put("request", requests)
                                put("duration_ms", SystemClock.elapsedRealtime() - started)
                                put("uptime_ms", SystemClock.uptimeMillis() - startedUptime)
                                put("status", if (errorType == null) "success" else "failed")
                                errorType?.let { put("error_type", it) }
                            }
                            report["translation_requests"] = JsonPrimitive(requests)
                            publish()
                        }
                    }
                }
                val isolatedCache = Files.createTempDirectory(app.cacheDir.toPath(), "preparation-diagnostic-").toFile()
                try {
                    val preparer = EnglishToolSchemas(client, { config }, isolatedCache)
                    measured("cold_skill_descriptions") { skills.prepareForModel(preparer::prepareInstruction) }
                    measured("cold_tool_schemas") { preparer.prepare(tools) }
                    val coldRequests = requests
                    report["isolated_cache_entries"] = JsonPrimitive(isolatedCache.listFiles().orEmpty().size)
                    measured("warm_skill_descriptions") { skills.prepareForModel(preparer::prepareInstruction) }
                    measured("warm_tool_schemas") { preparer.prepare(tools) }
                    check(requests == coldRequests) { "Warm preparation unexpectedly called the model" }
                    report["warm_translation_requests"] = JsonPrimitive(requests - coldRequests)
                } finally {
                    isolatedCache.listFiles().orEmpty().forEach { check(it.delete()) { "Cannot remove diagnostic cache entry" } }
                    check(isolatedCache.delete()) { "Cannot remove isolated diagnostic cache" }
                }
            }
            report["status"] = JsonPrimitive("completed")
        } catch (error: Exception) {
            report["status"] = JsonPrimitive("failed")
            report["error_type"] = JsonPrimitive(error::class.java.simpleName)
            throw error
        } finally {
            try {
                check(before == app.providerSettingsRepository.loadProfiles()) { "Provider settings changed" }
                check(speechBefore == app.speechSettingsRepository.loadProfiles()) { "Speech settings changed" }
                check(originalCache == cacheSnapshot()) { "Production preparation cache changed" }
                publish()
            } finally {
                activity.close()
            }
        }
    }
}
