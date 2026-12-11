package com.example.mochi_pet.platform.files

import android.app.Application
import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.example.mochi_pet.core.channels.ConversationSource
import com.example.mochi_pet.core.channels.ChannelConnection
import com.example.mochi_pet.core.channels.ChannelKind
import com.example.mochi_pet.core.channels.ConversationDeliveryStatus
import com.example.mochi_pet.core.channels.ConversationTaskStatus
import com.example.mochi_pet.core.channels.FileDeliverySummary
import com.example.mochi_pet.core.channels.RoomConversationTaskStore
import com.example.mochi_pet.core.database.MochiDatabase
import com.example.mochi_pet.core.database.entity.AttachmentDeliveryEntity
import com.example.mochi_pet.core.files.WorkspaceFiles
import com.example.mochi_pet.core.memory.RoomAgentMemoryRepository
import com.example.mochi_pet.core.settings.ApiKeyCipher
import com.example.mochi_pet.core.settings.EncryptedSecret
import java.io.File
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
class ChatFileStoreTest {
    private lateinit var context: Context
    private lateinit var database: MochiDatabase
    private lateinit var workspace: WorkspaceFiles
    private lateinit var files: ChatFileStore
    private lateinit var tasks: RoomConversationTaskStore

    @Before fun setup() = runBlocking {
        context = ApplicationProvider.getApplicationContext()
        database = Room.inMemoryDatabaseBuilder(context, MochiDatabase::class.java).build()
        workspace = WorkspaceFiles(File(context.noBackupFilesDir, "workspace"))
        workspace.initialize()
        files = ChatFileStore(context, database.agentMemoryDao(), workspace)
        tasks = RoomConversationTaskStore(database, object : ApiKeyCipher {
            override fun encrypt(plaintext: String) = EncryptedSecret(plaintext, "fixture")
            override fun decrypt(secret: EncryptedSecret) = secret.ciphertext
        })
    }

    @After fun close() { database.close(); context.noBackupFilesDir.deleteRecursively() }

    @Test fun `frozen HTML result survives source changes and reopening without parsing or losing provenance`() = runBlocking {
        val original = workspace.write("outputs/report.html", "create", "<script>never execute</script>")
        val attachment = files.freeze(original.path, original.version, "generated")
        val task = tasks.admit("Generate HTML", ConversationSource())
        files.recordResult(attachment, task.id)
        workspace.write(original.path, "replace", "changed", original.version)
        val reopened = ChatFileStore(context, database.agentMemoryDao(), workspace)
        assertEquals(attachment, reopened.describe(attachment.id))
        val frozen = File(context.noBackupFilesDir, "file-attachments/${attachment.id}/content")
        assertEquals("<script>never execute</script>", frozen.readText())
        val row = RoomAgentMemoryRepository(database.agentMemoryDao()).observeHistory().first().last()
        assertEquals(attachment.id, row.fileId)
        assertEquals("local", row.sourcePlatform)
        assertFalse(row.content.contains("<script>"))
        frozen.writeText("corrupted")
        assertTrue(runCatching { reopened.describe(attachment.id) }.isFailure)
    }

    @Test fun `mixed task retains file image and text with metadata-only model input`() = runBlocking {
        val original = workspace.import("report.txt", "private document contents".toByteArray())
        val attachment = files.freeze(original.path, original.version, "picker")
        val imageId = "00000000-0000-0000-0000-000000000001"
        val task = tasks.admit("Compare these", ConversationSource(), imageId, attachment.id)
        val input = database.agentMemoryDao().taskInput(task.id)!!
        assertEquals("Compare these", input.content)
        assertEquals(imageId, input.imageId)
        assertEquals(attachment.id, input.fileId)
        val prompt = files.inputMetadata(task.id)!!
        assertTrue(prompt.contains(original.path.replace("\\", "\\\\")))
        assertTrue(prompt.contains(original.version))
        assertFalse(prompt.contains("private document contents"))
        assertFalse(prompt.contains("picker"))
    }

    @Test fun `delivery observes destination and status without changing local source and survives route pruning`() = runBlocking {
        val connection = ChannelConnection("wx", "Current name", ChannelKind.WECHAT, "bot", "owner")
        val connections = MutableStateFlow(listOf(connection))
        val route = tasks.admit("Owner context", ConversationSource("wx", "Original name", "WECHAT",
            "bot", 0, "chat", "owner", "message", "private-context"))
        val local = tasks.admit("Send to WeChat", ConversationSource())
        val original = workspace.write("outputs/result.html", "create", "<p>report</p>")
        val attachment = files.freeze(original.path, original.version, "generated")
        files.recordResult(attachment, local.id)
        val dao = database.attachmentDeliveryDao()
        val store = ChatFileStore(context, database.agentMemoryDao(), workspace, dao, connections)
        val observed = Channel<FileDeliverySummary?>(Channel.UNLIMITED)
        val job = launch { store.delivery(attachment.id).collect { observed.send(it) } }
        try {
            assertNull(withTimeout(5000) { observed.receive() })
            dao.insert(AttachmentDeliveryEntity("receipt", attachment.id, local.id, route.id, "wx", 0,
                original.version, "PENDING", System.currentTimeMillis()))
            assertEquals(FileDeliverySummary("wx", "Current name", "WECHAT", ConversationDeliveryStatus.PENDING),
                withTimeout(5000) { observed.receive() })
            dao.claim("receipt")
            assertEquals(ConversationDeliveryStatus.SENDING, withTimeout(5000) { observed.receive() }!!.state)
            dao.finish("receipt", "SENT")
            assertEquals(ConversationDeliveryStatus.SENT, withTimeout(5000) { observed.receive() }!!.state)
            connections.value = listOf(connection.copy(name = "Renamed"))
            assertEquals("Renamed", withTimeout(5000) { observed.receive() }!!.connectionName)
            connections.value = emptyList()
            assertEquals("Original name", withTimeout(5000) { observed.receive() }!!.connectionName)
            tasks.updateStatus(route.id, ConversationTaskStatus.FAILED, error = "Fixture ended")
            database.conversationTaskDao().pruneReceipts(Long.MAX_VALUE)
            assertNull(tasks.get(route.id))
            val reopened = ChatFileStore(context, database.agentMemoryDao(), workspace, dao)
            assertEquals(FileDeliverySummary("wx", "Original name", "WECHAT", ConversationDeliveryStatus.SENT),
                reopened.delivery(attachment.id).first())
            val row = RoomAgentMemoryRepository(database.agentMemoryDao()).observeHistory().first().last()
            assertEquals("local", row.sourcePlatform)
            assertNull(row.sourceConnectionId)
            dao.prune(Long.MAX_VALUE)
            assertNull(withTimeout(5000) { observed.receive() })
        } finally {
            job.cancelAndJoin()
            observed.close()
        }
    }
}
