package com.example.mochi_pet.platform.images

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.provider.OpenableColumns
import android.util.AtomicFile
import com.example.mochi_pet.core.agent.tool.ModelImageAttachment
import com.example.mochi_pet.core.database.dao.AgentMemoryDao
import com.example.mochi_pet.core.database.entity.AgentMemoryEntity
import com.example.mochi_pet.core.images.ImageNormalizer
import com.example.mochi_pet.core.files.WorkspaceFiles
import java.io.File
import java.io.IOException
import java.util.UUID
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

data class ChatImage(val id: String, val width: Int, val height: Int, val byteCount: Int)

class ChatImageStore(
    private val context: Context,
    private val memories: AgentMemoryDao,
    private val workspace: WorkspaceFiles = WorkspaceFiles(File(context.noBackupFilesDir, "workspace")),
) {
    private val directory = File(context.noBackupFilesDir, "chat-images")
    private val inbox = File(context.noBackupFilesDir, "workspace/inbox/images")
    private val mutex = Mutex()

    suspend fun import(uri: Uri): ChatImage = withContext(Dispatchers.IO) {
        require(uri.scheme == "content") { "Select an image using the Android photo picker." }
        val bytes = context.contentResolver.openInputStream(uri)?.use(ImageNormalizer::read)
            ?: throw IOException("The selected image is unavailable.")
        val name = context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use {
            if (it.moveToFirst()) it.getString(0)?.take(255) else null
        } ?: "image"
        saveImage(bytes, name, uri.toString())
    }

    suspend fun save(bytes: ByteArray): ChatImage = saveImage(bytes, "camera", "camera")

    suspend fun saveImage(bytes: ByteArray, originalName: String, source: String): ChatImage = withContext(Dispatchers.IO) {
        val normalized = ImageNormalizer.normalize(bytes)
        currentCoroutineContext().ensureActive()
        mutex.withLock {
            val extension = if (normalized.image.mimeType == "image/png") "png" else "jpg"
            workspace.initialize()
            val uploaded = workspace.import("image.$extension", normalized.image.bytes, image = true)
            val id = UUID.randomUUID().toString()
            check(directory.isDirectory || directory.mkdirs()) { "Image storage is unavailable." }
            val snapshot = File(directory, "$id.image")
            val atomic = AtomicFile(snapshot)
            val output = atomic.startWrite()
            try {
                output.write(normalized.image.bytes)
                atomic.finishWrite(output)
                val metadata = File(context.noBackupFilesDir, "image-provenance/$id.json")
                check(metadata.parentFile!!.isDirectory || metadata.parentFile!!.mkdirs())
                val manifest = AtomicFile(metadata)
                val stream = manifest.startWrite()
                try {
                    stream.write(buildJsonObject {
                        put("original_name", originalName); put("source", source)
                        put("path", uploaded.path)
                    }.toString().toByteArray(Charsets.UTF_8))
                    manifest.finishWrite(stream)
                } catch (error: Exception) {
                    manifest.failWrite(stream)
                    throw error
                }
            } catch (error: IOException) {
                atomic.failWrite(output)
                snapshot.delete()
                throw error
            }
            ChatImage(id, normalized.width, normalized.height, normalized.image.bytes.size)
        }
    }

    suspend fun describe(id: String): ChatImage = withContext(Dispatchers.IO) {
        val source = file(id)
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(source.path, bounds)
        check(bounds.outWidth > 0 && source.length() in 1..ImageNormalizer.MAX_MODEL_BYTES.toLong()) {
            "This image is unavailable. Attach it again."
        }
        ChatImage(id, bounds.outWidth, bounds.outHeight, source.length().toInt())
    }

    suspend fun preview(id: String, maxDimension: Int = 1024): Bitmap = withContext(Dispatchers.IO) {
        require(maxDimension in 1..ImageNormalizer.MAX_DIMENSION)
        val image = describe(id)
        var sample = 1
        while (maxOf(image.width, image.height) / sample > maxDimension) sample *= 2
        BitmapFactory.decodeFile(file(id).path, BitmapFactory.Options().apply { inSampleSize = sample })
            ?: throw IOException("This image is unavailable. Attach it again.")
    }

    suspend fun modelImage(id: String): ModelImageAttachment = withContext(Dispatchers.IO) {
        describe(id)
        val bytes = file(id).inputStream().use(ImageNormalizer::read)
        val mime = if (bytes[0] == 0x89.toByte()) "image/png" else "image/jpeg"
        ModelImageAttachment(mime, bytes)
    }

    suspend fun inputImage(taskId: String): ModelImageAttachment? =
        memories.inputImageId(taskId)?.let { modelImage(it) }

    suspend fun <T> retain(id: String?, action: suspend () -> T): T = withContext(Dispatchers.IO) {
        mutex.withLock {
            if (id != null) {
                describe(id)
                check(file(id).setLastModified(System.currentTimeMillis())) { "Image storage is unavailable." }
            }
            action()
        }
    }

    suspend fun recordCapture(id: String, taskId: String?) = retain(id) {
        val source = taskId?.let { checkNotNull(memories.taskInput(it)) { "Conversation source is unavailable." } }
        memories.insertMemoryRows(listOf(AgentMemoryEntity(
            id = UUID.randomUUID().toString(), turnId = taskId, role = "assistant",
            type = "image_msg", content = "[Image]", searchText = "",
            createdAtEpochMillis = System.currentTimeMillis(), taskId = taskId,
            sourcePlatform = source?.sourcePlatform ?: "local", imageId = id,
            sourceConnectionId = source?.sourceConnectionId, sourceName = source?.sourceName,
            sourceProvenance = source?.sourceProvenance,
        )))
    }

    suspend fun cleanOrphans() = withContext(Dispatchers.IO) {
        mutex.withLock {
            val cutoff = System.currentTimeMillis() - 24 * 60 * 60 * 1000L
            directory.listFiles().orEmpty().filter {
                it.isFile && it.lastModified() < cutoff && IMAGE_FILE.matches(it.name)
            }.chunked(200).forEach { files ->
                val referenced = memories.referencedImageIds(files.map { it.name.substringBefore(".image") }).toSet()
                files.filterNot {
                    val id = it.name.substringBefore(".image")
                    id in referenced || File(context.noBackupFilesDir, "image-provenance/$id.json").isFile
                }.forEach {
                    if (!it.delete()) throw IOException("Unused image could not be removed.")
                }
            }
            context.cacheDir.listFiles().orEmpty().filter {
                it.isFile && it.lastModified() < cutoff && CAPTURE_FILE.matches(it.name)
            }.forEach { if (!it.delete()) throw IOException("Temporary photo could not be removed.") }
        }
    }

    private fun file(id: String): File {
        require(IMAGE_ID.matches(id)) { "Invalid image reference." }
        val folder = File(inbox, id)
        return File(folder, "image.png").takeIf { it.isFile }
            ?: File(folder, "image.jpg").takeIf { it.isFile }
            ?: File(directory, "$id.image")
    }

    companion object {
        private const val ID_PATTERN = "[a-f0-9]{8}-[a-f0-9]{4}-[a-f0-9]{4}-[a-f0-9]{4}-[a-f0-9]{12}"
        private val IMAGE_ID = Regex(ID_PATTERN)
        private val IMAGE_FILE = Regex("$ID_PATTERN\\.image(?:\\.new|\\.bak)?")
        private val CAPTURE_FILE = Regex("mochi-capture-[0-9]+\\.jpg")
    }
}
