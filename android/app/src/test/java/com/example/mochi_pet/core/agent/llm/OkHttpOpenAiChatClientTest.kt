package com.example.mochi_pet.core.agent.llm

import com.example.mochi_pet.core.settings.ProviderPreset
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.SocketPolicy
import java.io.InterruptedIOException
import java.util.concurrent.TimeUnit
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class OkHttpOpenAiChatClientTest {
    @Test fun `configured roles reach both wire protocols including confirmed Azure Responses`() = runBlocking {
        val loopback = OkHttpOpenAiChatClient(OkHttpClient.Builder().addInterceptor { chain ->
            chain.proceed(chain.request().newBuilder().url(server.url("/fixture")).build())
        }.build())
        val original = OpenAiChatRequest(messages = listOf(
            OpenAiChatMessage("system", "persona"),
            OpenAiChatMessage("developer", "pending receipts"),
            OpenAiChatMessage("user", "request"),
            OpenAiChatMessage("developer", "follow-up"),
            OpenAiChatMessage("developer", "compacted receipts"),
        ))
        for (protocol in ApiProtocol.entries) {
            val cases = listOf(
                Triple(ProviderPreset.OPENAI, "gpt-4.1", "developer"),
                Triple(ProviderPreset.OPENAI, "unknown-model", if (protocol == ApiProtocol.RESPONSES) "developer" else "system"),
                Triple(ProviderPreset.AZURE, "gpt-6.1-terra", if (protocol == ApiProtocol.RESPONSES) "developer" else "system"),
                Triple(ProviderPreset.MINIMAX, "MiniMax-M4", if (protocol == ApiProtocol.RESPONSES) "developer" else "system"),
            ) + listOf(
                ProviderPreset.GROQ, ProviderPreset.MODELSCOPE, ProviderPreset.DEEPSEEK,
                ProviderPreset.KIMI, ProviderPreset.GLM, ProviderPreset.AGNES, ProviderPreset.CUSTOM,
            ).map { Triple(it, "fixture-model", "system") }
            for ((preset, model, role) in cases) {
                val endpoint = when (preset) {
                    ProviderPreset.AZURE -> "https://fixture.openai.azure.com"
                    ProviderPreset.CUSTOM -> "https://dashscope.aliyuncs.com/compatible-mode/v1"
                    else -> preset.endpoint
                }
                server.enqueue(MockResponse().setBody(if (protocol == ApiProtocol.RESPONSES)
                    """{"status":"completed","output":[{"type":"message","role":"assistant","content":[{"type":"output_text","text":"ok"}]}]}"""
                    else """{"choices":[{"message":{"role":"assistant","content":"ok"}}]}"""))
                loopback.complete(OpenAiProviderConfig(
                    providerType = preset.protocol, endpoint = endpoint, apiKey = "fixture", model = model,
                    apiProtocol = protocol, apiVersion = "2024-10-21",
                ), original)
                val body = Json.parseToJsonElement(server.takeRequest().body.readUtf8()).jsonObject
                val messages = body.getValue(if (protocol == ApiProtocol.RESPONSES) "input" else "messages").jsonArray
                assertEquals("$preset $protocol", listOf("system", role, "user", role, role),
                    messages.map { it.jsonObject.getValue("role").jsonPrimitive.content })
                assertEquals(original.messages.map { it.content },
                    messages.map { it.jsonObject.getValue("content").jsonPrimitive.content })
            }
        }
        assertEquals(22, server.requestCount)
        assertEquals(listOf("system", "developer", "user", "developer", "developer"), original.messages.map { it.role })
    }

    @Test fun `context rejection is distinct from quota generic errors and output errors`() = runBlocking {
        for (protocol in ApiProtocol.entries) {
            for (status in listOf(200, 400, 413, 422)) {
                val code = if (status == 200) "context_window_exceeded" else "context_length_exceeded"
                server.enqueue(MockResponse().setResponseCode(status).setBody(
                    """{"status":"failed","error":{"code":"$code","message":"maximum context length is 32,768 tokens"}}""",
                ))
                val error = assertThrows(ProviderContextLimitException::class.java) {
                    runBlocking { client.complete(config(server.url("/").toString(), apiProtocol = protocol), request()) }
                }
                assertEquals(32768L, error.contextTokens)
                assertEquals(status, error.httpStatus)
                assertEquals(code, error.providerCode)
            }
        }
        for ((status, code) in listOf(429 to "context_length_exceeded", 400 to "rate_limit_exceeded", 400 to "invalid_max_tokens")) {
            server.enqueue(MockResponse().setResponseCode(status).setBody("""{"error":{"code":"$code"}}"""))
            assertThrows(ProviderHttpException::class.java) {
                runBlocking { client.complete(config(server.url("/").toString()), request()) }
            }
        }
        val config = config(server.url("/").toString())
        server.enqueue(MockResponse().setResponseCode(400).setBody(
            """{"error":{"code":"${config.apiKey}","message":"maximum context length is 32,768 tokens"}}""",
        ))
        val error = assertThrows(ProviderContextLimitException::class.java) {
            runBlocking { client.complete(config, request()) }
        }
        assertEquals(400, error.httpStatus)
        assertEquals(32768L, error.contextTokens)
        assertNull(error.providerCode)
    }

    @Test fun `chat usage preserves subsets and unknown endpoint omits unconfirmed output ceiling`() = runBlocking {
        server.enqueue(MockResponse().setBody(
            """{"choices":[{"message":{"role":"assistant","content":"ok"}}],"usage":{"prompt_tokens":3000,"completion_tokens":120,"prompt_tokens_details":{"cached_tokens":2000},"completion_tokens_details":{"reasoning_tokens":100}}}""",
        ))
        val response = client.complete(config(server.url("/").toString()), request().copy(outputTokenLimit = 2048))
        assertEquals(3000L, response.usage?.validInput)
        assertEquals(120L, response.usage?.outputTokens)
        assertEquals(2000L, response.usage?.inputDetails?.cachedTokens)
        assertEquals(100L, response.usage?.outputDetails?.reasoningTokens)
        val sent = Json.parseToJsonElement(server.takeRequest().body.readUtf8()).jsonObject
        assertTrue("max_tokens" !in sent && "max_completion_tokens" !in sent)
    }

    @Test fun `responses maps usage and output ceiling without double counting cache or reasoning`() = runBlocking {
        server.enqueue(MockResponse().setBody(
            """{"status":"completed","output":[{"type":"message","role":"assistant","content":[{"type":"output_text","text":"ok"}]}],"usage":{"input_tokens":3000,"output_tokens":120,"input_tokens_details":{"cached_tokens":2000},"output_tokens_details":{"reasoning_tokens":100}}}""",
        ))
        val response = client.complete(config(server.url("/").toString(), apiProtocol = ApiProtocol.RESPONSES),
            request().copy(outputTokenLimit = 2048))
        assertEquals(3000L, response.usage?.validInput)
        assertEquals(120L, response.usage?.outputTokens)
        assertEquals(2000L, response.usage?.inputDetails?.cachedTokens)
        assertEquals(100L, response.usage?.outputDetails?.reasoningTokens)
        val sent = Json.parseToJsonElement(server.takeRequest().body.readUtf8()).jsonObject
        assertTrue("max_output_tokens" !in sent)
    }

    @Test fun `custom official endpoints serialize the resolved output field into actual HTTP bodies`() = runBlocking {
        val loopback = OkHttpOpenAiChatClient(OkHttpClient.Builder().addInterceptor { chain ->
            chain.proceed(chain.request().newBuilder().url(server.url("/fixture")).build())
        }.build())
        for ((endpoint, protocol, expected) in listOf(
            Triple("https://api.openai.com/v1", ApiProtocol.CHAT_COMPLETIONS, "max_completion_tokens"),
            Triple("https://api.openai.com/v1", ApiProtocol.RESPONSES, "max_output_tokens"),
            Triple("https://api.deepseek.com/v1", ApiProtocol.CHAT_COMPLETIONS, "max_tokens"),
        )) {
            server.enqueue(MockResponse().setBody(if (protocol == ApiProtocol.RESPONSES)
                """{"status":"completed","output":[{"type":"message","role":"assistant","content":[{"type":"output_text","text":"ok"}]}]}"""
                else """{"choices":[{"message":{"role":"assistant","content":"ok"}}]}"""))
            loopback.complete(OpenAiProviderConfig(endpoint = endpoint, apiKey = "fixture", model = "o3", apiProtocol = protocol),
                request().copy(outputTokenLimit = 2048))
            val sent = Json.parseToJsonElement(server.takeRequest().body.readUtf8()).jsonObject
            assertEquals("2048", sent[expected]?.jsonPrimitive?.content)
            assertEquals(listOf(expected), sent.keys.filter { it in setOf("max_tokens", "max_completion_tokens", "max_output_tokens") })
        }
    }

    @Test fun `official presets generate exact chat completion URLs without network access`() = runBlocking {
        val expected = mapOf(
            ProviderPreset.OPENAI to "https://api.openai.com/v1/chat/completions",
            ProviderPreset.GROQ to "https://api.groq.com/openai/v1/chat/completions",
            ProviderPreset.MODELSCOPE to "https://api-inference.modelscope.cn/v1/chat/completions",
            ProviderPreset.DEEPSEEK to "https://api.deepseek.com/chat/completions",
            ProviderPreset.KIMI to "https://api.moonshot.cn/v1/chat/completions",
            ProviderPreset.GLM to "https://open.bigmodel.cn/api/paas/v4/chat/completions",
            ProviderPreset.MINIMAX to "https://api.minimax.cn/v1/chat/completions",
            ProviderPreset.AGNES to "https://apihub.agnes-ai.com/v1/chat/completions",
        )
        val urls = mutableListOf<String>()
        val intercepted = OkHttpOpenAiChatClient(OkHttpClient.Builder().addInterceptor { chain ->
            urls += chain.request().url.toString()
            Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1)
                .code(200).message("OK")
                .body("""{"choices":[{"message":{"role":"assistant","content":"{}"}}]}""".toResponseBody())
                .build()
        }.build())
        expected.forEach { (preset, url) ->
            intercepted.complete(OpenAiProviderConfig(
                providerType = preset.protocol, endpoint = preset.endpoint,
                apiKey = "fixture-key", model = "fixture-model",
            ), request())
            assertEquals(url, urls.last())
        }
        assertEquals(expected.size, urls.size)
    }

    @Test fun `cancellation interrupts a stalled response body without waiting for provider timeout`() {
        server.enqueue(successResponse().setBodyDelay(3, TimeUnit.SECONDS))
        val started = System.nanoTime()
        assertThrows(TimeoutCancellationException::class.java) {
            runBlocking { withTimeout(500) { client.complete(config(server.url("/").toString()), request()) } }
        }
        assertTrue(TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - started) < 2_000)
        assertEquals(1, server.requestCount)
    }

    @Test fun `compatible provider reasoning remains in the same-run assistant tool message`() = runBlocking {
        server.enqueue(MockResponse().setBody(
            """{"choices":[{"message":{"role":"assistant","content":null,"reasoning_content":"synthetic reasoning","tool_calls":[{"id":"tool-1","type":"function","function":{"name":"fixture","arguments":"{}"}}]}}]}""",
        ))
        val assistant = client.complete(config(server.url("/v1").toString()), request()).choices.single().message
        assertEquals("synthetic reasoning", assistant.reasoningContent)
        server.takeRequest()
        server.enqueue(successResponse())
        client.complete(config(server.url("/v1").toString()), OpenAiChatRequest(messages = listOf(
            assistant.copy(role = "assistant"),
            OpenAiChatMessage("tool", "{}", toolCallId = "tool-1"),
        )))
        val sent = Json.parseToJsonElement(server.takeRequest().body.readUtf8()).jsonObject
        assertEquals("synthetic reasoning", sent["messages"]!!.jsonArray.first().jsonObject["reasoning_content"]!!.jsonPrimitive.content)
    }
    private lateinit var server: MockWebServer
    private lateinit var client: OkHttpOpenAiChatClient

    @Before
    fun setUp() {
        server = MockWebServer()
        server.start()
        client = OkHttpOpenAiChatClient()
    }

    @After
    fun tearDown() {
        server.shutdown()
    }

    @Test
    fun `transport uses the configured timeout without a foreground cap`() = runBlocking {
        for (timeout in listOf(1L, 30L, 60L, 300L)) {
            val transport = OkHttpOpenAiChatClient(OkHttpClient.Builder().addInterceptor { chain ->
                assertEquals(TimeUnit.SECONDS.toNanos(timeout), chain.call().timeout().timeoutNanos())
                assertEquals((timeout * 1000).toInt(), chain.connectTimeoutMillis())
                assertEquals((timeout * 1000).toInt(), chain.readTimeoutMillis())
                assertEquals((timeout * 1000).toInt(), chain.writeTimeoutMillis())
                Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1)
                    .code(200).message("fixture")
                    .body("""{"choices":[{"message":{"role":"assistant","content":"{}"}}]}""".toResponseBody())
                    .build()
            }.build())
            transport.complete(OpenAiProviderConfig(
                providerType = ProviderType.AZURE_OPENAI,
                endpoint = server.url("/").toString(),
                apiKey = "test-key",
                model = "test-deployment",
                apiVersion = "2024-10-21",
                timeoutSeconds = timeout,
            ), request())
        }
    }

    @Test(timeout = 10_000)
    fun `stalled request times out at the configured deadline without replay`() {
        server.enqueue(MockResponse().setSocketPolicy(SocketPolicy.NO_RESPONSE))
        val start = System.nanoTime()

        val error = assertThrows(ProviderNetworkException::class.java) {
            runBlocking {
                client.complete(
                    config = OpenAiProviderConfig(endpoint = server.url("/").toString(),
                        apiKey = "fixture", model = "fixture", timeoutSeconds = 1),
                    request = request(),
                )
            }
        }

        val elapsed = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - start)
        assertTrue("Elapsed: $elapsed ms", elapsed in 700L..8_000L)
        assertTrue(error.cause is InterruptedIOException)
        assertEquals("timeout", com.example.mochi_pet.core.diagnostics.providerFailure(error).code)
        assertEquals(1, server.requestCount)
    }

    @Test
    fun `posts OpenAI-compatible request with bearer token`() = runBlocking {
        server.enqueue(successResponse())

        val response = client.complete(
            config = config(server.url("/v1/").toString()),
            request = request(),
        )

        val recorded = server.takeRequest()
        assertEquals("/v1/chat/completions", recorded.path)
        assertEquals("Bearer secret", recorded.getHeader("Authorization"))
        assertEquals("{}", response.choices.single().message.content)
    }

    @Test
    fun `posts Azure request with deployment path and api key header`() =
        runBlocking {
            server.enqueue(successResponse())

            client.complete(
                config = OpenAiProviderConfig(
                    providerType = ProviderType.AZURE_OPENAI,
                    endpoint = server.url("/").toString(),
                    apiKey = "azure-secret",
                    model = "mochi-deployment",
                    apiVersion = "2024-10-21",
                ),
                request = request(),
            )

            val recorded = server.takeRequest()
            assertEquals(
                "/openai/deployments/mochi-deployment/chat/completions" +
                    "?api-version=2024-10-21",
                recorded.path,
            )
            assertEquals("azure-secret", recorded.getHeader("api-key"))
            assertEquals(null, recorded.getHeader("Authorization"))
            assertEquals(false, recorded.body.readUtf8().contains("\"model\""))
        }

    @Test
    fun `serializes bounded image content parts`() = runBlocking {
        server.enqueue(successResponse())

        client.complete(
            config = config(server.url("/v1/").toString()),
            request = OpenAiChatRequest(
                messages = listOf(
                    OpenAiChatMessage(
                        role = "user",
                        contentParts = listOf(
                            OpenAiChatContentPart(
                                type = "text",
                                text = "Describe this image.",
                            ),
                            OpenAiChatContentPart(
                                type = "image_url",
                                imageUrl = OpenAiImageUrl(
                                    url = "data:image/jpeg;base64,AQID",
                                ),
                            ),
                        ),
                    ),
                ),
            ),
        )

        val body = server.takeRequest().body.readUtf8()
        assertTrue(body.contains("\"type\":\"image_url\""))
        assertTrue(body.contains("data:image/jpeg;base64,AQID"))
        assertTrue(!body.contains("\"contentParts\""))
    }

    @Test
    fun `accepts null tool calls in provider response`() = runBlocking {
        server.enqueue(
            MockResponse()
                .setResponseCode(200)
                .setHeader("Content-Type", "application/json")
                .setBody(
                    """
                    {
                      "choices": [
                        {
                          "message": {
                            "role": "assistant",
                            "content": "Done",
                            "tool_calls": null
                          }
                        }
                      ]
                    }
                    """.trimIndent(),
                ),
        )

        val response = client.complete(
            config = config(server.url("/v1/").toString()),
            request = OpenAiChatRequest(
                messages = listOf(
                    OpenAiChatMessage(role = "user", content = "Hello"),
                ),
            ),
        )

        assertEquals("Done", response.choices.single().message.content)
        assertEquals(null, response.choices.single().message.toolCalls)
    }

    @Test
    fun `surfaces provider HTTP error without exposing request secret`() {
        server.enqueue(
            MockResponse()
                .setResponseCode(401)
                .setHeader("Content-Type", "application/json")
                .setBody("""{"error":{"message":"Invalid secret"}}"""),
        )

        val error = assertThrows(ProviderHttpException::class.java) {
            runBlocking {
                client.complete(
                    config = config(server.url("/").toString()),
                    request = request(),
                )
            }
        }

        assertEquals(401, error.statusCode)
        assertEquals("Invalid [REDACTED]", error.message)
    }

    @Test
    fun `classifies only the known ModelScope access rejection as requiring account binding`() {
        val bindingMessage = "Please bind your Alibaba Cloud account before use."
        val official = "https://api-inference.modelscope.cn/v1"
        val cases = listOf(
            Triple(official, 401, bindingMessage),
            Triple(official, 403, "  ${bindingMessage.uppercase()}  "),
            Triple(official, 403, "Invalid Access Token"),
            Triple(official, 429, bindingMessage),
            Triple("https://api-inference.modelscope.cn.example.com/v1", 403, bindingMessage),
            Triple(official, 403, "$bindingMessage private response detail"),
        )
        cases.forEachIndexed { index, (endpoint, status, detail) ->
            var calls = 0
            val intercepted = OkHttpOpenAiChatClient(OkHttpClient.Builder().addInterceptor { chain ->
                calls++
                Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1)
                    .code(status).message("Rejected")
                    .body("""{"error":{"message":"$detail"}}""".toResponseBody()).build()
            }.build())
            val error = assertThrows(ProviderHttpException::class.java) {
                runBlocking { intercepted.complete(config(endpoint), request()) }
            }
            assertEquals(status, error.statusCode)
            assertEquals(
                if (index < 2) ProviderHttpErrorReason.MODELSCOPE_ACCOUNT_BINDING_REQUIRED else null,
                error.reason,
            )
            assertEquals(1, calls)
        }
    }

    @Test
    fun `rejects response larger than configured limit`() {
        server.enqueue(
            MockResponse()
                .setResponseCode(200)
                .setBody("x".repeat(200)),
        )

        assertThrows(ProviderResponseTooLargeException::class.java) {
            runBlocking {
                client.complete(
                    config = config(
                        endpoint = server.url("/").toString(),
                        maxResponseBytes = 100,
                    ),
                    request = request(),
                )
            }
        }
    }

    private fun successResponse(): MockResponse =
        MockResponse()
            .setResponseCode(200)
            .setHeader("Content-Type", "application/json")
            .setBody(
                """
                {
                  "choices":[
                    {"message":{"role":"assistant","content":"{}"}}
                  ]
                }
                """.trimIndent(),
            )

    private fun config(
        endpoint: String,
        maxResponseBytes: Long = 1024,
        apiProtocol: ApiProtocol = ApiProtocol.CHAT_COMPLETIONS,
    ): OpenAiProviderConfig =
        OpenAiProviderConfig(
            endpoint = endpoint,
            apiKey = "secret",
            model = "test-model",
            maxResponseBytes = maxResponseBytes,
            apiProtocol = apiProtocol,
        )

    private fun request(): OpenAiChatRequest =
        OpenAiChatRequest(
            model = "test-model",
            messages = listOf(
                OpenAiChatMessage(role = "user", content = "hello"),
            ),
        )
}
