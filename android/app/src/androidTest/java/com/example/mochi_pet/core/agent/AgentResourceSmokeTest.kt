package com.example.mochi_pet.core.agent

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.example.mochi_extension.BundledExtensionTools
import com.example.mochi_pet.MochiApplication
import com.example.mochi_pet.createAgentRunner
import com.example.mochi_pet.core.agent.llm.OpenAiChatClient
import com.example.mochi_pet.core.agent.llm.OpenAiChatMessage
import com.example.mochi_pet.core.agent.llm.OpenAiChatRequest
import com.example.mochi_pet.core.agent.llm.OpenAiChatResponse
import com.example.mochi_pet.core.agent.llm.OpenAiChoice
import com.example.mochi_pet.core.agent.llm.OpenAiFunctionCall
import com.example.mochi_pet.core.agent.llm.OpenAiProviderConfig
import com.example.mochi_pet.core.agent.llm.OpenAiToolCall
import com.example.mochi_pet.core.agent.tool.ToolExecutionContext
import com.example.mochi_pet.core.model.MochiSurface
import com.example.mochi_pet.core.resources.AgentResources
import com.example.mochi_pet.core.resources.AgentPrompt
import com.example.mochi_pet.core.resources.AgentPromptMessage
import com.example.mochi_pet.core.skills.readiness
import java.time.LocalDate
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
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
    fun injectedClientAlsoHandlesTheResearcherAndParentContinuation() = runBlocking {
        val app = InstrumentationRegistry.getInstrumentation().targetContext.applicationContext as MochiApplication
        var calls = 0
        val client = object : OpenAiChatClient {
            override suspend fun complete(config: OpenAiProviderConfig, request: OpenAiChatRequest): OpenAiChatResponse {
                calls++
                val message = if (calls == 1) OpenAiChatMessage(
                    role = "assistant",
                    toolCalls = listOf(OpenAiToolCall("fixture-delegate", function = OpenAiFunctionCall(
                        "delegate_agent", """{"agent":"researcher","task":"Return the fixture result without Tools."}""",
                    ))),
                ) else OpenAiChatMessage(
                    role = "assistant",
                    content = """{"reply":"Fixture complete","emotion":"neutral"}""",
                )
                check(calls <= 3) { "Unexpected model continuation" }
                return OpenAiChatResponse(listOf(OpenAiChoice(message)))
            }
        }
        val reply = withTimeout(15_000) {
            app.createAgentRunner(
                sink = { error("Fixture must not navigate") },
                observer = AgentPipelineObserver { _, _ -> },
                onWeatherLoaded = { error("Fixture must not read weather") },
                includeBrowser = false,
                includeAgentLink = false,
                chatClient = client,
            ).run(AgentRunRequest(
                provider = OpenAiProviderConfig(
                    endpoint = "https://invalid.invalid", apiKey = "test-only", model = "fixture", timeoutSeconds = 1,
                ),
                query = "Run the fixture.",
                currentEmotion = "neutral",
                context = ToolExecutionContext(LocalDate.now(), MochiSurface.Conversation),
            ))
        }
        assertEquals(3, calls)
        assertEquals("Fixture complete", reply.reply)
    }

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
        AgentPrompt.entries.forEach { prompt ->
            val packaged = context.assets.open("agent_resource/${prompt.path}").bufferedReader().use { it.readText() }
            assertEquals(packaged.removeSuffix("\n"), prompt.text)
        }
        val fragments = context.assets.open("agent_resource/prompts/messages.json").bufferedReader().use {
            Json.decodeFromString<Map<String, String>>(it.readText())
        }
        AgentPromptMessage.entries.forEach { assertEquals(fragments.getValue(it.name), it.text) }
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
