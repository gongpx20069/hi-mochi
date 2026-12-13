package com.example.mochi_pet.core.channels

import android.app.Application
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.example.mochi_pet.core.database.MochiDatabase
import com.example.mochi_pet.core.database.entity.AttachmentDeliveryEntity
import com.example.mochi_pet.core.settings.ApiKeyCipher
import com.example.mochi_pet.core.settings.EncryptedSecret
import java.io.File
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
class FileOutboxTest {
    private lateinit var database: MochiDatabase
    private lateinit var tasks: RoomConversationTaskStore
    private val connections = Connections()
    private val source = ConversationSource("connection", "My WeChat", "WECHAT", "account", 2,
        "owner", "owner", "message", "private-context")
    private val file = ChannelFile("report.html", "text/html", File("unused-fixture"), "version")

    @Before fun setup() {
        database = Room.inMemoryDatabaseBuilder(ApplicationProvider.getApplicationContext(), MochiDatabase::class.java).build()
        tasks = RoomConversationTaskStore(database, object : ApiKeyCipher {
            override fun encrypt(plaintext: String) = EncryptedSecret(plaintext, "fixture")
            override fun decrypt(secret: EncryptedSecret) = secret.ciphertext
        })
    }

    @After fun close() { database.close() }

    @Test fun `explicit owner delivery keeps local source immutable and binds exact original route`() = runBlocking {
        val route = tasks.admit("Owner context", source)
        val local = tasks.admit("Send HTML to My WeChat", ConversationSource())
        tasks.updateStatus(local.id, ConversationTaskStatus.RUNNING)
        var sends = 0
        val outbox = outbox { message, claim ->
            assertEquals("message", message.messageId)
            assertEquals("owner", message.senderId)
            assertEquals("private-context", message.replyContext)
            claim(); sends++
        }

        assertNull(outbox.route(local.id, null))
        assertEquals(route.id, outbox.route(local.id, "connection")?.id)
        val result = outbox.deliver(local.id, route, "attachment", file) { true }
        assertEquals("SENT", result.data!!.jsonObject["delivery"]!!.jsonPrimitive.content)
        assertTrue(tasks.get(local.id)!!.source.local)
        assertEquals("connection", tasks.get(route.id)!!.source.connectionId)
        outbox.deliver(local.id, route, "another-copy", file) { true }
        assertEquals(1, sends)
    }

    @Test fun `native HTML write and explicit WeChat delivery freeze bytes before actual protocol dispatch`() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Application>()
        val workspace = com.example.mochi_pet.core.files.WorkspaceFiles(File(context.noBackupFilesDir, "workspace"))
        try {
            workspace.initialize()
            val files = com.example.mochi_pet.platform.files.ChatFileStore(context, database.agentMemoryDao(), workspace)
            val ownerRoute = tasks.admit("Owner context", source)
            val local = tasks.admit("Create HTML and send it to My WeChat", ConversationSource())
            tasks.updateStatus(local.id, ConversationTaskStatus.RUNNING)
            okhttp3.mockwebserver.MockWebServer().use { server ->
                server.enqueue(okhttp3.mockwebserver.MockResponse()
                    .setBody("""{"upload_full_url":"${server.url("/cdn")}"}"""))
                server.enqueue(okhttp3.mockwebserver.MockResponse().setHeader("x-encrypted-param", "media-key"))
                server.enqueue(okhttp3.mockwebserver.MockResponse().setBody("""{"ret":0,"message_id":"ack"}"""))
                val outbox = FileOutbox(database, connections, tasks) {
                    WeChatChannel(okhttp3.OkHttpClient(), server.url("/"), true)
                }
                val tools = com.example.mochi_pet.core.files.workspaceFileTools(workspace, { true }) { path, version, destination ->
                    val route = checkNotNull(outbox.route(local.id, destination))
                    val frozen = files.freeze(path, version, "generated")
                    files.recordResult(frozen, local.id)
                    outbox.deliver(local.id, route, frozen.id, files.channelFile(frozen.id)) { true }
                }
                val registry = com.example.mochi_pet.core.agent.tool.ToolRegistry(tools)
                val execution = com.example.mochi_pet.core.agent.tool.ToolExecutionContext(java.time.LocalDate.now(),
                    com.example.mochi_pet.core.model.MochiSurface.Conversation)
                val written = registry.execute("write_file",
                    """{"path":"outputs/report.html","mode":"create","text":"<html><body>Verified report</body></html>"}""", execution)
                assertEquals("ok", written.status)
                val version = written.data!!.jsonObject["version"]!!.jsonPrimitive.content
                val delivered = registry.execute("deliver_file",
                    """{"path":"outputs/report.html","version":"$version","connection_id":"connection"}""", execution)
                assertEquals("SENT", delivered.data!!.jsonObject["delivery"]!!.jsonPrimitive.content)
                assertTrue(tasks.get(local.id)!!.source.local)
                assertEquals(ownerRoute.id, database.attachmentDeliveryDao().existing(local.id, ownerRoute.id, version)!!.routeTaskId)
                repeat(2) { checkNotNull(server.takeRequest(5, java.util.concurrent.TimeUnit.SECONDS)) }
                val request = parseObject(checkNotNull(server.takeRequest(5, java.util.concurrent.TimeUnit.SECONDS))
                    .body.readUtf8()).obj("msg")
                assertEquals("owner", request.string("to_user_id"))
                assertEquals("private-context", request.string("context_token"))
                val item = (request["item_list"] as kotlinx.serialization.json.JsonArray).single().jsonObject
                assertEquals("report.html", item.obj("file_item").string("file_name"))
            }
        } finally {
            workspace.root.deleteRecursively()
            File(context.noBackupFilesDir, "file-attachments").deleteRecursively()
        }
    }

    @Test fun `independent Feishu deliveries of identical bytes use distinct receipt UUIDs without replay`() = runBlocking {
        connections.connections.value = listOf(connections.connection.copy(name = "My Feishu", kind = ChannelKind.FEISHU))
        val route = tasks.admit("Owner context", source.copy(connectionName = "My Feishu", platform = "FEISHU"))
        val bytes = File.createTempFile("mochi-feishu-", ".html").apply { writeText("<p>Same report</p>") }
        try {
            val attachment = file.copy(file = bytes)
            okhttp3.mockwebserver.MockWebServer().use { server ->
                val outbox = FileOutbox(database, connections, tasks) {
                    FeishuChannel(okhttp3.OkHttpClient(), server.url("/"))
                }
                val uuids = mutableListOf<String>()
                repeat(2) { index ->
                    server.enqueue(okhttp3.mockwebserver.MockResponse()
                        .setBody("""{"code":0,"tenant_access_token":"fixture"}"""))
                    server.enqueue(okhttp3.mockwebserver.MockResponse()
                        .setBody("""{"code":0,"data":{"file_key":"file-key"}}"""))
                    server.enqueue(okhttp3.mockwebserver.MockResponse()
                        .setBody("""{"code":0,"data":{"message_id":"sent-$index"}}"""))
                    val local = tasks.admit("Send the same report to My Feishu", ConversationSource())
                    tasks.updateStatus(local.id, ConversationTaskStatus.RUNNING)
                    val result = outbox.deliver(local.id, route, "attachment-$index", attachment) { true }
                    assertEquals("SENT", result.data!!.jsonObject["delivery"]!!.jsonPrimitive.content)
                    repeat(2) { checkNotNull(server.takeRequest(5, java.util.concurrent.TimeUnit.SECONDS)) }
                    val request = checkNotNull(server.takeRequest(5, java.util.concurrent.TimeUnit.SECONDS))
                    assertEquals("/open-apis/im/v1/messages/message/reply", request.path)
                    val uuid = parseObject(request.body.readUtf8()).string("uuid")
                    assertEquals(database.attachmentDeliveryDao().existing(local.id, route.id, file.version)!!.id, uuid)
                    uuids += uuid
                    assertEquals(result, outbox.deliver(local.id, route, "another-copy-$index", attachment) { true })
                    assertEquals((index + 1) * 3, server.requestCount)
                }
                assertNotEquals(uuids[0], uuids[1])
            }
        } finally {
            bytes.delete()
        }
    }

    @Test fun `post-claim failures persist unknown and repeated tool calls never resend`() = runBlocking {
        val route = tasks.admit("Owner request", source)
        tasks.updateStatus(route.id, ConversationTaskStatus.RUNNING)
        var sends = 0
        val outbox = outbox { _, claim -> claim(); sends++; throw java.io.IOException("fixture") }
        assertTrue(outbox.deliver(route.id, route, "attachment", file) { true }.message!!.startsWith("DELIVERY_UNKNOWN"))
        val receipt = database.attachmentDeliveryDao().existing(route.id, route.id, file.version)!!
        assertEquals("UNKNOWN", receipt.state)
        outbox.deliver(route.id, route, "another-copy", file) { true }
        assertEquals(1, sends)
    }

    @Test fun `revocation or disabled tool prevents final dispatch after upload preparation`() = runBlocking {
        for (revoke in listOf("tool", "connection", "receive")) {
            connections.connections.value = listOf(connections.connection)
            val route = tasks.admit("Owner context", source.copy(messageId = "message-$revoke"))
            tasks.updateStatus(route.id, ConversationTaskStatus.RUNNING)
            var enabled = true
            var sends = 0
            val outbox = outbox { _, claim ->
                when (revoke) {
                    "connection" -> connections.connections.value = emptyList()
                    "receive" -> connections.connections.value = listOf(connections.connection.copy(enabled = false))
                    else -> enabled = false
                }
                claim(); sends++
            }
            val result = outbox.deliver(route.id, route, "attachment", file, requireEnabled = true) { enabled }
            assertTrue(result.message!!.startsWith("DELIVERY_FAILED"))
            assertEquals("FAILED", database.attachmentDeliveryDao().existing(route.id, route.id, file.version)!!.state)
            assertEquals(0, sends)
        }
    }

    @Test fun `cancellation preserves unknown after claim and process recovery never replays`() = runBlocking {
        val route = tasks.admit("Owner request", source)
        tasks.updateStatus(route.id, ConversationTaskStatus.RUNNING)
        val waiting = CompletableDeferred<Unit>()
        val outbox = outbox { _, claim -> claim(); waiting.complete(Unit); awaitCancellation() }
        val job = launch(Dispatchers.IO) { outbox.deliver(route.id, route, "attachment", file) { true } }
        withTimeout(5000) { waiting.await(); job.cancelAndJoin() }
        assertEquals("UNKNOWN", database.attachmentDeliveryDao().existing(route.id, route.id, file.version)!!.state)
        val dao = database.attachmentDeliveryDao()
        dao.insert(AttachmentDeliveryEntity("crashed", "file2", "task2", "route2", "connection", 2, "v2", "SENDING", System.currentTimeMillis()))
        dao.insert(AttachmentDeliveryEntity("pending", "file3", "task3", "route3", "connection", 2, "v3", "PENDING", System.currentTimeMillis()))
        outbox.recover()
        assertEquals("UNKNOWN", dao.existing("task2", "route2", "v2")!!.state)
        assertEquals("FAILED", dao.existing("task3", "route3", "v3")!!.state)
    }

    private fun outbox(send: suspend (ChannelInbound, suspend () -> Unit) -> Unit): FileOutbox =
        FileOutbox(database, connections, tasks) {
            object : ChannelTransport {
                override suspend fun receive(connection: ChannelConnection, credentials: ChannelCredentials,
                    onMessage: suspend (ChannelInbound) -> Unit, onConnected: suspend () -> Unit) = error("Unused")
                override suspend fun send(connection: ChannelConnection, credentials: ChannelCredentials,
                    message: ChannelInbound, text: String, part: Int, beforeDispatch: suspend () -> Unit) = error("Unused")
                override suspend fun sendFile(connection: ChannelConnection, credentials: ChannelCredentials,
                    message: ChannelInbound, file: ChannelFile, deliveryId: String,
                    beforeDispatch: suspend () -> Unit) = send(message, beforeDispatch)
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
