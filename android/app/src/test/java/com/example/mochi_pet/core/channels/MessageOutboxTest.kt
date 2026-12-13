package com.example.mochi_pet.core.channels

import android.app.Application
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.example.mochi_pet.core.agent.tool.ToolDisclosurePolicy
import com.example.mochi_pet.core.database.MochiDatabase
import com.example.mochi_pet.core.database.entity.MessageDeliveryEntity
import com.example.mochi_pet.core.resources.AgentResources
import com.example.mochi_pet.core.settings.ApiKeyCipher
import com.example.mochi_pet.core.settings.EncryptedSecret
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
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

    @Test fun `schema exposes only enabled authorized routes without private routing data`() = runBlocking {
        val destinations = ChannelDestinations(database, connections, tasks)
        val schema = AgentResources.toolDefinition("deliver_message_to_channel")
        assertTrue(destinations.describe(schema).toString().contains("No destinations"))
        tasks.admit("Owner context", source)
        connections.connections.value = listOf(connections.connection.copy(name = "微信\"\nlabel"),
            connections.connection.copy(id = "no-route", name = "No route"))
        var preparations = 0
        val tool = DeliverMessageToChannelTool(outbox { _, _, _ -> error("Discovery must not send") }, null) { true }
        val discovery = com.example.mochi_pet.core.agent.tool.ToolDiscovery(
            com.example.mochi_pet.core.agent.tool.ToolRegistry(listOf(tool), appendSchemaContext = {
                preparations++
                destinations.describe(it)
            }),
        )
        assertEquals(listOf("tool_search"), discovery.schemas().map { com.example.mochi_pet.core.agent.tool.ToolDiscovery.schemaName(it) })
        assertEquals(0, preparations)
        val result = discovery.execute("tool_search", """{"query":"deliver_message_to_channel","limit":1}""",
            com.example.mochi_pet.core.agent.tool.ToolExecutionContext(java.time.LocalDate.now(),
                com.example.mochi_pet.core.model.MochiSurface.Conversation), setOf("tool_search"))
        assertEquals("ok", result.status)
        assertTrue(discovery.schemas().toString().contains("微信"))
        discovery.schemas()
        assertEquals(1, preparations)
        for (name in listOf("deliver_file", "deliver_message_to_channel")) {
            val described = destinations.describe(AgentResources.toolDefinition(name)).toString()
            assertTrue(described.contains("Available destinations"))
            assertFalse(described.contains("No route"))
            assertFalse(described.contains("private-context"))
            assertFalse(described.contains("\"owner\""))
            assertFalse(name in ToolDisclosurePolicy.baseNames)
        }
        connections.connections.value = listOf(connections.connection.copy(enabled = false))
        assertTrue(destinations.describe(schema).toString().contains("No destinations"))
        connections.connections.value = listOf(connections.connection.copy(revision = 3))
        assertTrue(destinations.describe(schema).toString().contains("No destinations"))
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
