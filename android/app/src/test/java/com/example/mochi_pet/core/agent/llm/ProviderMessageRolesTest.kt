package com.example.mochi_pet.core.agent.llm

import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Assert.assertThrows
import org.junit.Test

class ProviderMessageRolesTest {
    @Test fun `configuration controls exact deployment and version support with first match precedence`() {
        val policy = Json.decodeFromString<ProviderMessageRoles>("""{
            "defaultRole":"system",
            "rules":[
                {"providers":["azure-openai"],"apiProtocol":"CHAT_COMPLETIONS","models":["excluded"],"role":"system"},
                {"providers":["azure-openai"],"apiProtocol":"CHAT_COMPLETIONS","models":["confirmed","excluded"],
                 "apiVersions":["2025-04-01-preview"],"role":"developer"}
            ]
        }""")
        fun role(model: String, version: String = "2025-04-01-preview", protocol: ApiProtocol = ApiProtocol.CHAT_COMPLETIONS) =
            policy.roleFor(OpenAiProviderConfig(
                providerType = ProviderType.AZURE_OPENAI, endpoint = "https://fixture.openai.azure.com",
                apiKey = "fixture", model = model, apiVersion = version, apiProtocol = protocol,
            ))
        assertEquals("developer", role("confirmed"))
        assertEquals("system", role("excluded"))
        assertEquals("system", role("unconfirmed"))
        assertEquals("system", role("confirmed-snapshot"))
        assertEquals("system", role("confirmed", version = "2024-10-21"))
        assertEquals("system", role("confirmed", protocol = ApiProtocol.RESPONSES))
    }

    @Test fun `unrecognized endpoints cannot inherit support from an official brand or model name`() {
        for (endpoint in listOf(
            "https://api.openai.com.example.org/v1",
            "http://api.openai.com/v1",
            "https://api.openai.com:8443/v1",
            "https://api.openai.com/proxy/v1",
            "https://api.openai.com/v1?proxy=1",
            "https://user@api.openai.com/v1",
            "https://api.openai.com/v1#fragment",
        )) {
            assertEquals(endpoint, "system", ProviderMessageRoles.bundled.roleFor(OpenAiProviderConfig(
                providerType = ProviderType.OPENAI, endpoint = endpoint, apiKey = "fixture",
                model = "gpt-4.1", apiProtocol = ApiProtocol.RESPONSES,
            )))
        }
        assertEquals("system", ProviderMessageRoles.bundled.roleFor(OpenAiProviderConfig(
            providerType = ProviderType.AZURE_OPENAI, endpoint = "https://fixture.openai.azure.com.example.org",
            apiKey = "fixture", model = "gpt-6.1-terra", apiProtocol = ApiProtocol.RESPONSES,
        )))
    }

    @Test fun `normalization changes only developer roles without mutating shared messages or request`() {
        val messages = listOf(
            OpenAiChatMessage("system", "persona"),
            OpenAiChatMessage("developer", "pending receipts"),
            OpenAiChatMessage("user", "request", contentParts = listOf(OpenAiChatContentPart("text", "request"))),
            OpenAiChatMessage("assistant", "tool call", reasoningContent = "reasoning"),
            OpenAiChatMessage("tool", "untrusted evidence", toolCallId = "call-1"),
            OpenAiChatMessage("developer", "follow-up"),
            OpenAiChatMessage("developer", "compacted receipts"),
        )
        val original = OpenAiChatRequest(messages = messages, outputTokenLimit = 1234)
        val compatible = original.withProviderMessageRoles(config("https://api-inference.modelscope.cn/v1"))
        assertEquals(original.copy(messages = messages.map {
            if (it.role == "developer") it.copy(role = "system") else it
        }), compatible)
        assertEquals(3, original.messages.count { it.role == "developer" })
        for (index in listOf(0, 2, 3, 4)) assertSame(messages[index], compatible.messages[index])
        assertSame(original, original.withProviderMessageRoles(config("https://api.openai.com/v1")))
        val noDeveloper = original.copy(messages = messages.filterNot { it.role == "developer" })
        assertSame(noDeveloper, noDeveloper.withProviderMessageRoles(config("https://unknown.example/v1")))
    }

    @Test fun `invalid policy cannot silently enable unknown interfaces or ignore misspelled selectors`() {
        for (policy in listOf(
            """{"defaultRole":"developer","rules":[]}""",
            """{"defaultRole":"system","rules":[{"providers":[],"apiProtocol":"RESPONSES","role":"developer"}]}""",
            """{"defaultRole":"system","rules":[{"providers":["openai"],"apiProtocol":"RESPONSES","role":"developer","models":[]}]}""",
            """{"defaultRole":"system","rules":[{"providers":["openai"],"apiProtocol":"RESPONSES","role":"developer","model":["confirmed"]}]}""",
        )) {
            assertThrows(IllegalArgumentException::class.java) { Json.decodeFromString<ProviderMessageRoles>(policy) }
        }
    }

    private fun config(endpoint: String) = OpenAiProviderConfig(
        endpoint = endpoint, apiKey = "fixture", model = "gpt-4.1",
    )
}
