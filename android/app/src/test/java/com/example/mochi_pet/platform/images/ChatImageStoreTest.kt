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
import com.example.mochi_pet.core.settings.ApiKeyCipher
import com.example.mochi_pet.core.settings.EncryptedSecret
import java.io.ByteArrayOutputStream
import java.io.File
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

    @Test fun `new inbox images remain persistent while legacy orphans and captures are cleaned`() = runBlocking {
        val kept = images.save(png())
        val orphan = images.save(png())
        val draft = images.save(png())
        tasks.admit("[Image]", ConversationSource(), kept.id)
        val old = System.currentTimeMillis() - 48 * 60 * 60 * 1000L
        val root = File(context.noBackupFilesDir, "chat-images")
        val inbox = File(context.noBackupFilesDir, "workspace/inbox/images")
        val keptFile = File(inbox, "${kept.id}/image.png")
        val orphanFile = File(inbox, "${orphan.id}/image.png")
        assertTrue(keptFile.setLastModified(old))
        assertTrue(orphanFile.setLastModified(old))
        val capture = File(context.cacheDir, "mochi-capture-123.jpg").apply { writeBytes(png()); setLastModified(old) }
        root.mkdirs()
        val legacy = File(root, "00000000-0000-0000-0000-000000000001.image")
            .apply { writeBytes(png()); setLastModified(old) }
        images.cleanOrphans()
        assertTrue(keptFile.exists())
        assertTrue(orphanFile.exists())
        assertTrue(File(inbox, "${draft.id}/image.png").exists())
        assertFalse(legacy.exists())
        assertFalse(capture.exists())
        assertTrue(runCatching { images.modelImage("../outside") }.isFailure)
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
