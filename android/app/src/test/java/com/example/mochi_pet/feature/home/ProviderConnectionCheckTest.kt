package com.example.mochi_pet.feature.home

import com.example.mochi_pet.core.agent.llm.OpenAiChatClient
import com.example.mochi_pet.core.agent.llm.OpenAiChatMessage
import com.example.mochi_pet.core.agent.llm.OpenAiChatRequest
import com.example.mochi_pet.core.agent.llm.OpenAiChatResponse
import com.example.mochi_pet.core.agent.llm.OpenAiChoice
import com.example.mochi_pet.core.agent.llm.OpenAiFunctionCall
import com.example.mochi_pet.core.agent.llm.OpenAiProviderConfig
import com.example.mochi_pet.core.agent.llm.OpenAiToolCall
import com.example.mochi_pet.core.agent.llm.ProviderProtocolException
import com.example.mochi_pet.core.settings.ProviderSettingsInput
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.delay
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
class ProviderConnectionCheckTest {
    private val input = ProviderSettingsInput(endpoint = "https://example.test/v1",
        model = "fixture", apiKeyReplacement = "synthetic-token")

    @Test fun `connection check uses a bounded draft and accepts a simulated tool without execution`() = runBlocking {
        var calls = 0
        val client = object : OpenAiChatClient {
            override suspend fun complete(config: OpenAiProviderConfig, request: OpenAiChatRequest): OpenAiChatResponse {
                calls++
                assertEquals(input.timeoutSeconds.toLong(), config.timeoutSeconds)
                assertEquals(1, request.tools.size)
                return response("mochi_connection_check", "{}")
            }
        }
        checkProviderConnection(input, client)
        assertEquals(1, calls)
    }

    @Test fun `configured sixty second connection accepts a reply after forty seconds without retry`() = runTest {
        var calls = 0
        val client = object : OpenAiChatClient {
            override suspend fun complete(config: OpenAiProviderConfig, request: OpenAiChatRequest): OpenAiChatResponse {
                calls++
                assertEquals(60L, config.timeoutSeconds)
                delay(40_000)
                return response("mochi_connection_check", "{}")
            }
        }
        checkProviderConnection(input.copy(timeoutSeconds = 60), client)
        assertEquals(40_000L, testScheduler.currentTime)
        assertEquals(1, calls)
    }

    @Test fun `connection deadline follows short and long configured limits without retry`() = runTest {
        for (seconds in listOf(2, 60)) {
            var calls = 0
            val start = testScheduler.currentTime
            val client = object : OpenAiChatClient {
                override suspend fun complete(config: OpenAiProviderConfig, request: OpenAiChatRequest): OpenAiChatResponse {
                    calls++
                    assertEquals(seconds.toLong(), config.timeoutSeconds)
                    delay(seconds * 1_000L + 10_000)
                    return response("mochi_connection_check", "{}")
                }
            }
            val error = runCatching { checkProviderConnection(input.copy(timeoutSeconds = seconds), client) }.exceptionOrNull()
            assertTrue(error is TimeoutCancellationException)
            assertEquals(seconds * 1_000L, testScheduler.currentTime - start)
            assertEquals(1, calls)
        }
    }

    @Test fun `text replies wrong functions and unexpected arguments cannot pass connection setup`() = runBlocking {
        for (invalid in listOf(
            OpenAiChatResponse(listOf(OpenAiChoice(OpenAiChatMessage("assistant", "OK")))),
            response("different_tool", "{}"), response("mochi_connection_check", """{"unexpected":true}"""),
            response("mochi_connection_check", "not-json"),
        )) {
            val client = object : OpenAiChatClient {
                override suspend fun complete(config: OpenAiProviderConfig, request: OpenAiChatRequest) = invalid
            }
            val error = runCatching { checkProviderConnection(input, client) }.exceptionOrNull()
            assertTrue(error is ProviderProtocolException)
        }
    }

    private fun response(name: String, arguments: String) = OpenAiChatResponse(listOf(OpenAiChoice(
        OpenAiChatMessage("assistant", toolCalls = listOf(OpenAiToolCall("fixture-call",
            function = OpenAiFunctionCall(name, arguments)))),
    )))
}
