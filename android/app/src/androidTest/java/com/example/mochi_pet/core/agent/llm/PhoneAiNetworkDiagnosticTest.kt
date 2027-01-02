package com.example.mochi_pet.core.agent.llm

import android.os.Bundle
import android.os.PowerManager
import android.os.SystemClock
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.example.mochi_pet.MainActivity
import com.example.mochi_pet.MochiApplication
import com.example.mochi_pet.createAgentRunner
import com.example.mochi_pet.core.agent.AgentPipelineObserver
import com.example.mochi_pet.core.agent.AgentPipelineStage
import com.example.mochi_pet.core.agent.AgentRunRequest
import com.example.mochi_pet.core.agent.tool.ToolExecutionContext
import com.example.mochi_pet.core.model.MochiSurface
import java.io.IOException
import java.io.InterruptedIOException
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.Proxy
import java.net.SocketException
import java.net.UnknownHostException
import java.time.LocalDate
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference
import javax.net.ssl.SSLException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import okhttp3.Call
import okhttp3.Connection
import okhttp3.EventListener
import okhttp3.Handshake
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class PhoneAiNetworkDiagnosticTest {
    @Test
    fun reportConfiguredTimeout() = runBlocking {
        assumeTrue(InstrumentationRegistry.getArguments().getString("mochiPhoneAiNetworkDiagnostic") == "true")
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val app = instrumentation.targetContext.applicationContext as MochiApplication
        val config = app.providerSettingsRepository.loadRuntimeConfig()
        instrumentation.sendStatus(0, Bundle().apply { putLong("configured_timeout_seconds", config.timeoutSeconds) })
    }

    @Test
    fun distinguishesDnsTimeoutAndApiErrorsWithoutExportingResponseText() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val power = checkNotNull(context.getSystemService(PowerManager::class.java))
        for ((cause, expected) in listOf(
            UnknownHostException("fixture") to "dns_failure",
            InterruptedIOException("fixture") to "transport_timeout",
            SocketException("fixture") to "socket_failure",
        )) {
            val trace = Trace(1, "researcher", power)
            trace.failure(ProviderNetworkException("fixture", cause))
            assertEquals(expected, trace.result().getValue("failure_kind").jsonPrimitive.content)
        }
        val api = Trace(2, "researcher", power)
        api.apiError("""{"error":{"code":"RateLimit","message":"RESPONSE_TEXT_NOT_EXPORTED"}}""")
        api.failure(ProviderHttpException(429, "fixture"))
        assertEquals("http_error", api.result().getValue("failure_kind").jsonPrimitive.content)
        assertEquals("RateLimit", api.result().getValue("api_error_code").jsonPrimitive.content)
        assertFalse(api.result().toString().contains("RESPONSE_TEXT_NOT_EXPORTED"))
    }

    @Test
    fun recordsResponseShapeAndKnownProtocolFailuresWithoutExportingContent() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val trace = Trace(1, "researcher", checkNotNull(context.getSystemService(PowerManager::class.java)))
        trace.responseEnvelope("""{"status":"completed","output":[{"type":"message","phase":"commentary",
            "content":[{"type":"output_text","text":"PRIVATE_RESPONSE_TEXT"}]}],"usage":{"input_tokens":123,"output_tokens":45}}""")
        trace.failure(ProviderProtocolException("Invalid Responses empty output"))
        val report = trace.result().toString()
        assertEquals("Invalid Responses empty output", trace.result()["protocol_failure"]!!.jsonPrimitive.content)
        assertFalse(report.contains("PRIVATE_RESPONSE_TEXT"))
        val shape = trace.result()["response_shape"] as JsonObject
        assertEquals("completed", shape["status"]!!.jsonPrimitive.content)
        assertEquals("commentary", ((shape["items"] as JsonArray).single() as JsonObject)["phase"]!!.jsonPrimitive.content)
        trace.responseEnvelope("""{"status":"PRIVATE_STATUS","output":[{"type":"PRIVATE_TYPE","phase":"PRIVATE_PHASE"}]}""")
        trace.failure(ProviderProtocolException("PRIVATE_EXCEPTION_TEXT"))
        assertFalse(trace.result().toString().contains("PRIVATE"))
    }

    @Test
    fun traceReadOnlySwitchPrices() = runBlocking<Unit>(Dispatchers.Default) {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val arguments = InstrumentationRegistry.getArguments()
        assumeTrue(arguments.getString("mochiPhoneAiNetworkDiagnostic") == "true")
        val app = instrumentation.targetContext.applicationContext as MochiApplication
        val profiles = app.providerSettingsRepository.loadProfiles()
        val config = app.providerSettingsRepository.loadRuntimeConfig()
        check(config.providerType == ProviderType.AZURE_OPENAI && config.apiProtocol == ApiProtocol.RESPONSES)
        check(config.endpoint.toHttpUrl().host == arguments.getString("mochiAzureResourceHost") &&
            config.model == arguments.getString("mochiAzureDeployment")) {
            "The active Azure connection must match the explicitly authorized deployment"
        }
        val query = arguments.getString("mochiReadOnlyQuery") ?: "\u67e5\u770bswitch2\u4ef7\u683c"
        check(query.isNotBlank() && query.length <= 2000) { "Diagnostic query must contain 1-2000 characters" }
        val power = checkNotNull(app.getSystemService(PowerManager::class.java))
        val actor = AtomicReference("main")
        val active = AtomicReference<Trace?>()
        val sequence = AtomicInteger()
        val rows = mutableListOf<JsonObject>()
        val destination = app.cacheDir.resolve("phone-ai-network-diagnostic.json")
        fun save(status: String) {
            destination.writeText(buildJsonObject {
                put("status", status)
                put("request_count", sequence.get())
                put("timeout_seconds", config.timeoutSeconds)
                put("rows", JsonArray(rows.toList()))
            }.toString())
        }
        val http = OkHttpClient.Builder()
            .eventListenerFactory { checkNotNull(active.get()) }
            .addInterceptor { chain ->
                chain.proceed(chain.request()).also { response ->
                    val trace = checkNotNull(active.get())
                    val body = response.peekBody(config.maxResponseBytes).string()
                    trace.responseEnvelope(body)
                    if (!response.isSuccessful) trace.apiError(body)
                }
            }.build()
        val delegate = OkHttpOpenAiChatClient(http)
        val allowed = setOf("delegate_agent", "load_skill", "tool_search",
            "browser_read", "browser_navigate", "browser_scroll")
        val client = object : OpenAiChatClient {
            override suspend fun complete(config: OpenAiProviderConfig, request: OpenAiChatRequest): OpenAiChatResponse {
                val number = sequence.incrementAndGet()
                check(number <= 60) { "Diagnostic model-request limit reached" }
                val trace = Trace(number, actor.get(), power)
                check(active.compareAndSet(null, trace)) { "Diagnostic expects serial model requests" }
                try {
                    val response = delegate.complete(config, request)
                    check(response.choices.flatMap { it.message.toolCalls.orEmpty() }
                        .all { it.type == "function" && it.function.name in allowed }) {
                        "Read-only diagnostic blocked an out-of-scope Tool before dispatch"
                    }
                    trace.response(response)
                    return response
                } catch (error: Exception) {
                    trace.failure(error)
                    throw error
                } finally {
                    active.set(null)
                    val row = trace.result()
                    rows += row
                    save("running")
                    instrumentation.sendStatus(0, Bundle().apply {
                        putString("mochiNetworkTrace", row.toString())
                    })
                }
            }
        }
        save("starting")
        try {
            ActivityScenario.launch(MainActivity::class.java).use {
                app.agentBrowserRuntime.beginTurn(wait = false)
                try {
                    withTimeout(4 * 60_000L) {
                        val runner = app.createAgentRunner(
                            sink = { error("Diagnostic cannot navigate Mochi UI") },
                            observer = AgentPipelineObserver { stage, detail ->
                                actor.set(if (stage == AgentPipelineStage.SUBAGENT) {
                                    when {
                                        detail?.startsWith("Researcher", ignoreCase = true) == true -> "researcher"
                                        detail?.startsWith("Analyst", ignoreCase = true) == true -> "analyst"
                                        else -> "subagent"
                                    }
                                } else "main")
                            },
                            onWeatherLoaded = { error("Diagnostic cannot request weather") },
                            includeBrowser = true,
                            includeBrowserInteractions = false,
                            includeAgentLink = false,
                            taskTitle = "Read-only public lookup diagnostic",
                            chatClient = client,
                        )
                        runner.run(AgentRunRequest(
                            provider = config,
                            query = query,

                            context = ToolExecutionContext(LocalDate.now(), MochiSurface.Conversation),
                            personaSections = listOf(
                                "This is an authorized read-only public information lookup. Delegate the lookup to researcher. " +
                                    "Use only public Browser search/navigation/read/scroll and Skill discovery. " +
                                    "Do not use private documents, apps, accounts, login, cart, ordering, payment, " +
                                    "or any write Tool. Report limitations instead of asking for more permissions.",
                            ),
                        ))
                    }
                    save("completed")
                } finally {
                    app.agentBrowserRuntime.closeTurn()
                }
            }
        } catch (error: Exception) {
            save("failed")
            throw error
        } finally {
            http.dispatcher.executorService.shutdown()
            http.connectionPool.evictAll()
            check(profiles == app.providerSettingsRepository.loadProfiles()) { "Provider settings changed" }
        }
    }

    private class Trace(
        private val sequence: Int,
        private val actor: String,
        private val power: PowerManager,
    ) : EventListener() {
        private val wallStart = System.currentTimeMillis()
        private val started = SystemClock.elapsedRealtime()
        private val uptimeStarted = SystemClock.uptimeMillis()
        private val events = mutableListOf<JsonObject>()
        private var dropped = 0
        private var errorTypes = emptyList<String>()
        private var failureKind: String? = null
        private var statusCode: Int? = null
        private var requestId: String? = null
        private var apiErrorCode: String? = null
        private var apiErrorFormat: String? = null
        private var choiceCount: Int? = null
        private var toolCallCount: Int? = null
        private var contentCharacters: Int? = null
        private var protocolFailure: String? = null
        private var responseShape: JsonObject? = null

        @Synchronized private fun event(name: String, bytes: Long? = null) {
            if (events.size >= 64) { dropped++; return }
            events += buildJsonObject {
                put("event", name)
                put("elapsed_ms", SystemClock.elapsedRealtime() - started)
                put("uptime_ms", SystemClock.uptimeMillis() - uptimeStarted)
                put("interactive", power.isInteractive)
                put("idle_mode", power.isDeviceIdleMode)
                bytes?.let { put("bytes", it) }
            }
        }

        @Synchronized fun failure(error: Throwable) {
            val causes = generateSequence(error) { it.cause }.take(8).toList()
            errorTypes = causes.asSequence()
                .flatMap { sequenceOf(it) + it.suppressed.take(4).asSequence() }
                .map { it.javaClass.simpleName }.distinct().toList()
            failureKind = when {
                error is TimeoutCancellationException -> "diagnostic_deadline"
                error is CancellationException -> "cancelled"
                error is ProviderHttpException -> "http_error"
                causes.any { it is UnknownHostException } -> "dns_failure"
                causes.any { it is InterruptedIOException } -> "transport_timeout"
                causes.any { it is SSLException } -> "tls_failure"
                causes.any { it is SocketException } -> "socket_failure"
                error is ProviderProtocolException -> "api_response_protocol_error"
                causes.any { it is IOException } -> "transport_io_failure"
                else -> "diagnostic_or_protocol_failure"
            }
            protocolFailure = (error as? ProviderProtocolException)?.message?.takeIf {
                it in setOf(
                    "Provider returned invalid Responses JSON",
                    "Provider returned a Responses error",
                    "Provider Responses output is incomplete; check the model output limit",
                    "Provider Responses request did not complete",
                    "Provider declined the Responses request",
                    "Invalid Responses empty output",
                    "Invalid Responses output item",
                    "Invalid Responses output item status",
                    "Invalid Responses output item type",
                    "Invalid Responses output role",
                    "Invalid Responses output content",
                    "Invalid Responses output content part",
                    "Invalid Responses output content type",
                    "Invalid Responses duplicate tool call IDs",
                    "Invalid Responses call_id",
                    "Invalid Responses name",
                    "Invalid Responses arguments",
                )
            }
        }

        @Synchronized fun responseEnvelope(body: String) {
            val root = try {
                Json.parseToJsonElement(body) as? JsonObject
            } catch (_: SerializationException) { null }
            fun category(value: kotlinx.serialization.json.JsonElement?, allowed: Set<String>): String {
                val text = (value as? JsonPrimitive)?.content
                return if (text == null) "missing" else text.takeIf { it in allowed } ?: "other"
            }
            val statuses = setOf("completed", "incomplete", "failed", "in_progress", "queued", "cancelled")
            val types = setOf("reasoning", "message", "function_call", "web_search_call", "computer_call",
                "image_generation_call", "mcp_call", "mcp_list_tools", "mcp_approval_request")
            val output = root?.get("output") as? JsonArray
            responseShape = buildJsonObject {
                put("json_object", root != null)
                put("status", category(root?.get("status"), statuses))
                put("incomplete_reason", category((root?.get("incomplete_details") as? JsonObject)?.get("reason"),
                    setOf("max_output_tokens", "content_filter")))
                put("output_count", output?.size ?: 0)
                put("items", JsonArray(output.orEmpty().take(32).map { element ->
                    val item = element as? JsonObject
                    buildJsonObject {
                        put("type", category(item?.get("type"), types))
                        put("status", category(item?.get("status"), statuses))
                        put("phase", category(item?.get("phase"), setOf("commentary", "final_answer")))
                        put("content_types", JsonArray((item?.get("content") as? JsonArray).orEmpty().take(32).map {
                            JsonPrimitive(category((it as? JsonObject)?.get("type"), setOf("output_text", "refusal")))
                        }))
                    }
                }))
            }
        }

        @Synchronized fun apiError(body: String) {
            val root = try {
                Json.parseToJsonElement(body) as? JsonObject
            } catch (_: SerializationException) {
                apiErrorFormat = "not_json_or_truncated"
                return
            }
            val error = root?.get("error") as? JsonObject
            apiErrorFormat = if (error == null) "unrecognized_json" else "error_object"
            apiErrorCode = (error?.get("code") as? JsonPrimitive)?.content
                ?.takeIf { Regex("[A-Za-z0-9._-]{1,128}").matches(it) }
        }

        @Synchronized fun response(response: OpenAiChatResponse) {
            choiceCount = response.choices.size
            toolCallCount = response.choices.sumOf { it.message.toolCalls.orEmpty().size }
            contentCharacters = response.choices.sumOf { it.message.content?.length ?: 0 }
        }

        @Synchronized fun result() = buildJsonObject {
            put("sequence", sequence)
            put("actor", actor)
            put("wall_start_ms", wallStart)
            put("duration_ms", SystemClock.elapsedRealtime() - started)
            put("error_types", JsonArray(errorTypes.map(::JsonPrimitive)))
            failureKind?.let { put("failure_kind", it) }
            statusCode?.let { put("http_status", it) }
            requestId?.let { put("azure_request_id", it) }
            apiErrorCode?.let { put("api_error_code", it) }
            apiErrorFormat?.let { put("api_error_format", it) }
            choiceCount?.let { put("choice_count", it) }
            toolCallCount?.let { put("tool_call_count", it) }
            contentCharacters?.let { put("content_characters", it) }
            protocolFailure?.let { put("protocol_failure", it) }
            responseShape?.let { put("response_shape", it) }
            put("dropped_events", dropped)
            put("events", JsonArray(events.toList()))
        }

        override fun callStart(call: Call) = event("call_start")
        override fun dnsStart(call: Call, domainName: String) = event("dns_start")
        override fun dnsEnd(call: Call, domainName: String, inetAddressList: List<InetAddress>) = event("dns_end")
        override fun connectStart(call: Call, inetSocketAddress: InetSocketAddress, proxy: Proxy) = event("connect_start")
        override fun secureConnectStart(call: Call) = event("tls_start")
        override fun secureConnectEnd(call: Call, handshake: Handshake?) = event("tls_end")
        override fun connectEnd(call: Call, inetSocketAddress: InetSocketAddress, proxy: Proxy, protocol: Protocol?) =
            event("connect_end")
        override fun connectFailed(call: Call, inetSocketAddress: InetSocketAddress, proxy: Proxy, protocol: Protocol?, ioe: IOException) =
            event("connect_failed")
        override fun connectionAcquired(call: Call, connection: Connection) = event("connection_acquired")
        override fun requestHeadersStart(call: Call) = event("request_headers_start")
        override fun requestBodyEnd(call: Call, byteCount: Long) = event("request_body_end", byteCount)
        @Synchronized override fun responseHeadersEnd(call: Call, response: Response) {
            statusCode = response.code
            requestId = response.header("apim-request-id")?.takeIf { Regex("[A-Za-z0-9._-]{1,128}").matches(it) }
            event("response_headers_end")
        }
        override fun responseBodyStart(call: Call) = event("response_body_start")
        override fun responseBodyEnd(call: Call, byteCount: Long) = event("response_body_end", byteCount)
        override fun callEnd(call: Call) = event("call_end")
        override fun callFailed(call: Call, ioe: IOException) {
            failure(ioe)
            event("call_failed")
        }
    }
}
