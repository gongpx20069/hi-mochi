package com.example.mochi_pet.platform.images

import android.app.Application
import android.content.Context
import android.graphics.Bitmap
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.example.mochi_pet.core.channels.ConversationSource
import com.example.mochi_pet.core.channels.RoomConversationTaskStore
import com.example.mochi_pet.core.database.MochiDatabase
import com.example.mochi_pet.core.memory.RoomAgentMemoryRepository
import com.example.mochi_pet.core.files.WorkspaceFiles
import com.example.mochi_pet.core.settings.ApiKeyCipher
import com.example.mochi_pet.core.settings.EncryptedSecret
import java.io.ByteArrayOutputStream
import java.io.File
import java.time.Clock
import java.time.Instant
import java.time.ZoneOffset
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ChatImageStoreTest {
    private lateinit var context: Context
    private lateinit var database: MochiDatabase
    private lateinit var images: ChatImageStore
    private lateinit var tasks: RoomConversationTaskStore

    @Before fun setup() {
        context = ApplicationProvider.getApplicationContext()
        database = Room.inMemoryDatabaseBuilder(context, MochiDatabase::class.java).build()
        images = ChatImageStore(context, database.agentMemoryDao())
        tasks = RoomConversationTaskStore(database, object : ApiKeyCipher {
            override fun encrypt(plaintext: String) = EncryptedSecret(plaintext, "test-iv")
            override fun decrypt(secret: EncryptedSecret) = secret.ciphertext
        })
    }

    @After fun close() { database.close() }

    @Test fun `queued image survives repository recreation without entering model history`() = runBlocking {
        val image = images.save(png())
        val task = images.retain(image.id) { tasks.admit("[Image]", ConversationSource(), image.id) }
        val recreated = ChatImageStore(context, database.agentMemoryDao())
        assertEquals("image/png", recreated.inputImage(task.id)?.mimeType)
        tasks.complete(task.id, "A synthetic image")
        val history = RoomAgentMemoryRepository(database.agentMemoryDao())
        assertEquals(image.id, history.observeHistory().first().first().imageId)
        assertTrue(history.loadContext("image", 2).recentMessages.all { it.contentParts == null })
    }

    @Test fun `new history snapshots remain persistent while legacy orphans and captures are cleaned`() = runBlocking {
        val kept = images.save(png())
        val orphan = images.save(png())
        val draft = images.save(png())
        tasks.admit("[Image]", ConversationSource(), kept.id)
        val old = System.currentTimeMillis() - 48 * 60 * 60 * 1000L
        val root = File(context.noBackupFilesDir, "chat-images")
        val keptFile = File(root, "${kept.id}.image")
        val orphanFile = File(root, "${orphan.id}.image")
        assertTrue(keptFile.setLastModified(old))
        assertTrue(orphanFile.setLastModified(old))
        val capture = File(context.cacheDir, "mochi-capture-123.jpg").apply { writeBytes(png()); setLastModified(old) }
        root.mkdirs()
        val legacy = File(root, "00000000-0000-0000-0000-000000000001.image")
            .apply { writeBytes(png()); setLastModified(old) }
        images.cleanOrphans()
        assertTrue(keptFile.exists())
        assertTrue(orphanFile.exists())
        assertTrue(File(root, "${draft.id}.image").exists())
        assertFalse(legacy.exists())
        assertFalse(capture.exists())
        assertTrue(runCatching { images.modelImage("../outside") }.isFailure)
    }

    @Test fun `upload cleanup preserves historical image bytes and legacy inbox references`() = runBlocking {
        val old = Instant.parse("2026-10-01T00:00:00Z")
        val workspace = WorkspaceFiles(File(context.noBackupFilesDir, "workspace"), clock = Clock.fixed(old, ZoneOffset.UTC))
        val store = ChatImageStore(context, database.agentMemoryDao(), workspace)
        val image = store.save(png())
        val upload = File(workspace.root, "upload/2026-10-01/images").listFiles()!!.single().listFiles()!!.single()
        assertTrue(upload.setLastModified(old.toEpochMilli()))
        assertTrue(workspace.cleanUploads(Instant.parse("2026-11-01T00:00:00Z")) { true })
        assertTrue(upload.exists())
        assertTrue(workspace.cleanUploads(Instant.parse("2026-12-01T00:00:00Z")) { true })
        assertFalse(upload.exists())
        val reopened = ChatImageStore(context, database.agentMemoryDao())
        assertEquals(image, reopened.describe(image.id))
        assertEquals("image/png", reopened.modelImage(image.id).mimeType)
        val legacyId = "00000000-0000-0000-0000-000000000003"
        File(workspace.root, "inbox/images/$legacyId/image.png").apply { parentFile!!.mkdirs(); writeBytes(png()) }
        assertEquals("image/png", reopened.modelImage(legacyId).mimeType)
    }
    @Test fun `remote camera artifacts retain the channel source rather than claiming local origin`() = runBlocking {
        val task = tasks.admit("Take a photo", ConversationSource(
            connectionId = "test-channel", connectionName = "Test channel", platform = "feishu",
            accountId = "test-account", conversationId = "test-chat", senderId = "test-owner", messageId = "test-message",
        ))
        val image = images.save(png())
        images.recordCapture(image.id, task.id)
        val row = RoomAgentMemoryRepository(database.agentMemoryDao()).observeHistory().first().last()
        assertEquals("test-channel", row.sourceConnectionId)
        assertEquals("Test channel", row.sourceName)
        assertEquals("feishu", row.sourcePlatform)
        assertEquals(image.id, row.imageId)
        assertTrue(RoomAgentMemoryRepository(database.agentMemoryDao()).loadContext("photo", 2).recentMessages.isEmpty())
    }

    private fun png(): ByteArray {
        val bitmap = Bitmap.createBitmap(64, 32, Bitmap.Config.ARGB_8888)
        return try {
            ByteArrayOutputStream().use { output ->
                check(bitmap.compress(Bitmap.CompressFormat.PNG, 100, output))
                output.toByteArray()
            }
        } finally { bitmap.recycle() }
    }
}
