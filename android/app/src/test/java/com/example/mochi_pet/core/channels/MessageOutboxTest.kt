package com.example.mochi_pet.core.channels

import android.app.Application
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.example.mochi_pet.core.agent.AgentOrchestrator
import com.example.mochi_pet.core.agent.AgentRunRequest
import com.example.mochi_pet.core.agent.llm.OpenAiChatClient
import com.example.mochi_pet.core.agent.llm.OpenAiChatMessage
import com.example.mochi_pet.core.agent.llm.OpenAiChatRequest
import com.example.mochi_pet.core.agent.llm.OpenAiChatResponse
import com.example.mochi_pet.core.agent.llm.OpenAiChoice
import com.example.mochi_pet.core.agent.llm.OpenAiFunctionCall
import com.example.mochi_pet.core.agent.llm.OpenAiProviderConfig
import com.example.mochi_pet.core.agent.llm.OpenAiToolCall
import com.example.mochi_pet.core.agent.tool.AgentTool
import com.example.mochi_pet.core.agent.tool.ToolDiscovery
import com.example.mochi_pet.core.agent.tool.ToolDisclosurePolicy
import com.example.mochi_pet.core.agent.tool.ToolExecutionContext
import com.example.mochi_pet.core.agent.tool.ToolRegistry
import com.example.mochi_pet.core.agent.tool.ToolResultEnvelope
import com.example.mochi_pet.core.agent.tool.ToolSchemaLanguage
import com.example.mochi_pet.core.database.MochiDatabase
import com.example.mochi_pet.core.database.entity.MessageDeliveryEntity
import com.example.mochi_pet.core.model.MochiSurface
import com.example.mochi_pet.core.resources.AgentResources
import com.example.mochi_pet.core.settings.ApiKeyCipher
import com.example.mochi_pet.core.settings.EncryptedSecret
import java.time.LocalDate
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
class MessageOutboxTest {
    private lateinit var database: MochiDatabase
    private lateinit var tasks: RoomConversationTaskStore
    private val connections = Connections()
    private val source = ConversationSource("connection", "My WeChat", "WECHAT", "account", 2,
        "owner", "owner", "message", "private-context")

    @Before fun setup() {
        database = Room.inMemoryDatabaseBuilder(ApplicationProvider.getApplicationContext(), MochiDatabase::class.java).build()
        tasks = RoomConversationTaskStore(database, object : ApiKeyCipher {
            override fun encrypt(plaintext: String) = EncryptedSecret(plaintext, "fixture")
            override fun decrypt(secret: EncryptedSecret) = secret.ciphertext
        })
    }

    @After fun close() { database.close() }

    private suspend fun local(): ConversationTask {
        tasks.admit("Owner context", source)
        return tasks.admit("Send a message", ConversationSource()).also {
            tasks.updateStatus(it.id, ConversationTaskStatus.RUNNING)
        }
    }

    @Test fun `local message uses owner route and identical repeated text is not resent`() = runBlocking {
        val local = local()
        val sent = mutableListOf<String>()
        val outbox = outbox { message, text, claim ->
            assertEquals("owner", message.senderId)
            assertEquals("message", message.messageId)
            assertEquals("private-context", message.replyContext)
            assertNotNull(message.deliveryId)
            claim()
            sent += text
        }
        val text = "你好🙂".repeat(2000)
        val result = outbox.deliver(local.id, "connection", text) { true }
        assertEquals("SENT", result.data!!.jsonObject["delivery"]!!.jsonPrimitive.content)
        assertEquals(text, sent.joinToString(""))
        assertTrue(sent.size > 1)
        val count = sent.size
        assertEquals(result, outbox.deliver(local.id, "connection", text) { true })
        assertEquals(count, sent.size)
        assertTrue(tasks.get(local.id)!!.source.local)
    }

    @Test fun `revocation tool disable and source completion at dispatch prevent send`() = runBlocking {
        for (action in listOf("connection", "tool", "source")) {
            connections.connections.value = listOf(connections.connection)
            val local = local()
            var enabled = true
            var sends = 0
            val outbox = outbox { _, _, claim ->
                when (action) {
                    "connection" -> connections.connections.value = listOf(connections.connection.copy(enabled = false))
                    "tool" -> enabled = false
                    else -> tasks.updateStatus(local.id, ConversationTaskStatus.CANCELLED)
                }
                claim()
                sends++
            }
            val result = outbox.deliver(local.id, "connection", "Hello") { enabled }
            assertTrue(result.message!!.startsWith("DELIVERY_FAILED"))
            assertEquals(0, sends)
        }
    }

    @Test fun `Feishu protocol preserves reply route and separates independent identical sends`() = runBlocking {
        connections.connections.value = listOf(connections.connection.copy(kind = ChannelKind.FEISHU))
        tasks.admit("Owner context", source.copy(platform = "FEISHU"))
        okhttp3.mockwebserver.MockWebServer().use { server ->
            val outbox = MessageOutbox(database, connections, tasks) {
                FeishuChannel(okhttp3.OkHttpClient(), server.url("/"))
            }
            val ids = mutableSetOf<String>()
            repeat(2) {
                server.enqueue(okhttp3.mockwebserver.MockResponse().setBody("""{"code":0,"tenant_access_token":"fixture"}"""))
                server.enqueue(okhttp3.mockwebserver.MockResponse().setBody("""{"code":0,"data":{"message_id":"ack"}}"""))
                val local = tasks.admit("Send hello", ConversationSource())
                tasks.updateStatus(local.id, ConversationTaskStatus.RUNNING)
                assertEquals("ok", outbox.deliver(local.id, "connection", "Hello") { true }.status)
                checkNotNull(server.takeRequest(5, java.util.concurrent.TimeUnit.SECONDS))
                val request = checkNotNull(server.takeRequest(5, java.util.concurrent.TimeUnit.SECONDS))
                assertEquals("/open-apis/im/v1/messages/message/reply", request.path)
                val body = parseObject(request.body.readUtf8())
                assertEquals("Hello", parseObject(body.string("content")).string("text"))
                ids += body.string("uuid")
                assertEquals("ok", outbox.deliver(local.id, "connection", "Hello") { true }.status)
            }
            assertEquals(2, ids.size)
            assertEquals(4, server.requestCount)
        }
    }

    @Test fun `failure after a confirmed part never repeats uncertain delivery`() = runBlocking {
        val local = local()
        var sends = 0
        val outbox = outbox { _, _, claim ->
            claim()
            if (++sends == 2) throw java.io.IOException("fixture")
        }
        val text = "你好".repeat(3000)
        assertTrue(outbox.deliver(local.id, "connection", text) { true }.message!!.startsWith("DELIVERY_UNKNOWN"))
        outbox.deliver(local.id, "connection", text) { true }
        assertEquals(2, sends)
        database.openHelper.readableDatabase.query("SELECT state, partsSent FROM message_deliveries").use {
            assertTrue(it.moveToFirst())
            assertEquals("UNKNOWN", it.getString(0))
            assertEquals(1, it.getInt(1))
        }
    }

    @Test fun `cancellation and restart mark dispatched messages unknown without replay`() = runBlocking {
        val local = local()
        val waiting = CompletableDeferred<Unit>()
        val outbox = outbox { _, _, claim -> claim(); waiting.complete(Unit); awaitCancellation() }
        val job = launch(Dispatchers.IO) { outbox.deliver(local.id, "connection", "Hello") { true } }
        withTimeout(5000) { waiting.await(); job.cancelAndJoin() }
        val dao = database.messageDeliveryDao()
        dao.insert(MessageDeliveryEntity("crashed", "task2", "route", "connection", 2, "hash2", "SENDING", 0, 1, System.currentTimeMillis()))
        dao.insert(MessageDeliveryEntity("pending", "task3", "route", "connection", 2, "hash3", "PENDING", 0, 1, System.currentTimeMillis()))
        outbox.recover()
        assertEquals("UNKNOWN", dao.existing("task2", "connection", 2, "hash2")!!.state)
        assertEquals("FAILED", dao.existing("task3", "connection", 2, "hash3")!!.state)
        assertTrue(outbox.deliver(local.id, "connection", "Hello") { true }.message!!.startsWith("DELIVERY_UNKNOWN"))
    }

    @Test fun `discovery context exposes only enabled authorized routes without changing schemas`() = runBlocking {
        val destinations = ChannelDestinations(database, connections, tasks)
        val schema = AgentResources.toolDefinition("deliver_message_to_channel")
        assertTrue(destinations.discoveryContext("deliver_message_to_channel")!!
            .getValue("available_destinations").jsonArray.isEmpty())
        assertNull(destinations.discoveryContext("browser_read"))
        tasks.admit("Owner context", source)
        connections.connections.value = listOf(connections.connection.copy(name = "微信\"\nlabel"),
            connections.connection.copy(id = "no-route", name = "No route"))
        var lookups = 0
        val tool = DeliverMessageToChannelTool(outbox { _, _, _ -> error("Discovery must not send") }, null) { true }
        val discovery = ToolDiscovery(
            ToolRegistry(listOf(tool), discoveryContext = {
                lookups++
                destinations.discoveryContext(it)
            }),
        )
        assertEquals(listOf("tool_search"), discovery.schemas().map(ToolDiscovery::schemaName))
        assertEquals(0, lookups)
        val result = discovery.execute("tool_search", """{"query":"deliver_message_to_channel","limit":1}""",
            ToolExecutionContext(LocalDate.now(), MochiSurface.Conversation), setOf("tool_search"))
        assertEquals("ok", result.status)
        val destination = result.data!!.jsonObject.getValue("loaded_tools").jsonArray.single().jsonObject
            .getValue("context").jsonObject.getValue("available_destinations").jsonArray.single().jsonObject
        assertEquals("微信\"\nlabel", destination.getValue("name").jsonPrimitive.content)
        assertEquals("connection", destination.getValue("connection_id").jsonPrimitive.content)
        assertEquals(schema, discovery.schemas().single { ToolDiscovery.schemaName(it) == tool.name })
        discovery.schemas().forEach(ToolSchemaLanguage::requireEnglish)
        discovery.schemas()
        assertEquals(1, lookups)
        for (name in listOf("deliver_file", "deliver_message_to_channel")) {
            val described = destinations.discoveryContext(name).toString()
            assertTrue(described.contains("available_destinations"))
            assertFalse(described.contains("No route"))
            assertFalse(described.contains("private-context"))
            assertFalse(described.contains("\"owner\""))
            assertFalse(name in ToolDisclosurePolicy.baseNames)
        }
        connections.connections.value = listOf(connections.connection.copy(enabled = false))
        assertTrue(destinations.discoveryContext(tool.name)!!.getValue("available_destinations").jsonArray.isEmpty())
        connections.connections.value = listOf(connections.connection.copy(revision = 3))
        assertTrue(destinations.discoveryContext(tool.name)!!.getValue("available_destinations").jsonArray.isEmpty())
    }

    @Test fun `Chinese destination names survive discovery execution and final model rounds for both delivery tools`() = runBlocking {
        tasks.admit("Owner context", source)
        val channelName = "我的微信\"\nlabel🙂"
        connections.connections.value = listOf(connections.connection.copy(name = channelName))
        val destinations = ChannelDestinations(database, connections, tasks)
        for (toolName in listOf("deliver_file", "deliver_message_to_channel")) {
            var executions = 0
            val tool = object : AgentTool {
                override val name = toolName
                override val schema = AgentResources.toolDefinition(name)
                override suspend fun execute(arguments: JsonObject, context: ToolExecutionContext): ToolResultEnvelope {
                    assertEquals("connection", arguments.getValue("connection_id").jsonPrimitive.content)
                    executions++
                    return ToolResultEnvelope.success()
                }
            }
            var rounds = 0
            val client = object : OpenAiChatClient {
                override suspend fun complete(config: OpenAiProviderConfig, request: OpenAiChatRequest): OpenAiChatResponse {
                    request.tools.forEach(ToolSchemaLanguage::requireEnglish)
                    assertFalse(request.tools.toString().contains(channelName))
                    val message = when (++rounds) {
                        1 -> {
                            assertEquals(listOf("tool_search"), request.tools.map(ToolDiscovery::schemaName))
                            OpenAiChatMessage("assistant", toolCalls = listOf(OpenAiToolCall("search",
                                function = OpenAiFunctionCall("tool_search", """{"query":"$toolName","limit":1}"""))))
                        }
                        2 -> {
                            assertTrue(request.tools.any { ToolDiscovery.schemaName(it) == toolName })
                            val result = parseObject(request.messages.single { it.toolCallId == "search" }.content!!)
                            val entry = result.getValue("data").jsonObject.getValue("loaded_tools").jsonArray.single().jsonObject
                            assertEquals(toolName, entry.getValue("name").jsonPrimitive.content)
                            val destination = entry.getValue("context").jsonObject
                                .getValue("available_destinations").jsonArray.single().jsonObject
                            assertEquals(channelName, destination.getValue("name").jsonPrimitive.content)
                            assertEquals("WECHAT", destination.getValue("platform").jsonPrimitive.content)
                            val arguments = if (toolName == "deliver_file") {
                                """{"connection_id":"connection","path":"outputs/report.txt","version":"fixture"}"""
                            } else """{"connection_id":"connection","text":"Hello"}"""
                            OpenAiChatMessage("assistant", toolCalls = listOf(OpenAiToolCall("delivery",
                                function = OpenAiFunctionCall(toolName, arguments))))
                        }
                        3 -> {
                            assertEquals("ok", parseObject(request.messages.single { it.toolCallId == "delivery" }.content!!).string("status"))
                            OpenAiChatMessage("assistant", "Done")
                        }
                        else -> error("Unexpected model round")
                    }
                    return OpenAiChatResponse(listOf(OpenAiChoice(message)))
                }
            }
            val reply = AgentOrchestrator(client,
                ToolRegistry(listOf(tool), discoveryContext = destinations::discoveryContext),
            ).run(AgentRunRequest(
                provider = OpenAiProviderConfig(endpoint = "https://example.com/v1", apiKey = "fixture", model = "fixture"),
                query = "Send the result to my channel",
                context = ToolExecutionContext(LocalDate.now(), MochiSurface.Conversation),
            ))
            assertEquals("Done", reply.reply)
            assertEquals(3, rounds)
            assertEquals(1, executions)
        }
    }

    private fun outbox(send: suspend (ChannelInbound, String, suspend () -> Unit) -> Unit): MessageOutbox =
        MessageOutbox(database, connections, tasks) {
            object : ChannelTransport {
                override suspend fun receive(connection: ChannelConnection, credentials: ChannelCredentials,
                    onMessage: suspend (ChannelInbound) -> Unit, onConnected: suspend () -> Unit) = error("Unused")
                override suspend fun send(connection: ChannelConnection, credentials: ChannelCredentials,
                    message: ChannelInbound, text: String, part: Int, beforeDispatch: suspend () -> Unit) = send(message, text, beforeDispatch)
            }
        }

    private class Connections : ChannelConnections {
        val connection = ChannelConnection("connection", "My WeChat", ChannelKind.WECHAT, "account", "owner", true, 2)
        override val connections = MutableStateFlow(listOf(connection))
        override suspend fun credentials(id: String) = ChannelCredentials("account", "", "fixture")
        override suspend fun load() = Unit
        override suspend fun save(draft: ChannelDraft): ChannelConnection = error("Unused")
        override suspend fun setEnabled(id: String, enabled: Boolean) = error("Unused")
        override suspend fun delete(id: String) = error("Unused")
    }
}
