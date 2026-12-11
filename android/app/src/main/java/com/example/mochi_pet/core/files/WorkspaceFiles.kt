package com.example.mochi_pet.core.files

import java.io.File
import java.io.IOException
import java.nio.ByteBuffer
import java.nio.charset.CodingErrorAction
import java.nio.file.Files
import java.nio.file.LinkOption
import java.nio.file.StandardCopyOption
import java.nio.file.StandardOpenOption
import java.security.MessageDigest
import java.util.UUID
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable

const val MAX_FILE_BYTES = 20 * 1024 * 1024
val FILE_TOOL_NAMES = setOf("list_files", "search_files", "read_file", "write_file", "deliver_file")

enum class FileFailure { INVALID_PATH, ACCESS_DENIED, NOT_FOUND, UNSUPPORTED_FORMAT, UNSUPPORTED_PARSER, TOO_LARGE, STALE_VERSION, AMBIGUOUS_EDIT, IO_ERROR }
class WorkspaceException(val failure: FileFailure) : IOException(failure.name)

@Serializable
data class WorkspaceFile(
    val path: String,
    val name: String,
    val mime: String,
    val size: Long,
    val version: String,
)

data class FilePage(
    val file: WorkspaceFile,
    val text: String,
    val offset: Int,
    val previousOffset: Int?,
    val nextOffset: Int?,
)

data class FileEntry(val path: String, val name: String, val directory: Boolean, val size: Long)
data class FileListing(val entries: List<FileEntry>, val nextOffset: Int?)

/**
 * Private workspace plus already OS-accessible shared user storage. No permission grants,
 * content-provider URIs, internal application files, or symlink traversal.
 */
class WorkspaceFiles(
    root: File,
    private val externalRoots: List<File> = emptyList(),
    private val excludedRoots: List<File> = emptyList(),
) {
    val root: File = root.canonicalFile
    private val mutex = Mutex()
    private val textTypes = mapOf("txt" to "text/plain", "md" to "text/markdown", "csv" to "text/csv",
        "json" to "application/json", "html" to "text/html")
    private val storageTypes = textTypes + mapOf(
        "jpg" to "image/jpeg", "jpeg" to "image/jpeg", "png" to "image/png", "webp" to "image/webp",
        "pdf" to "application/pdf",
        "docx" to "application/vnd.openxmlformats-officedocument.wordprocessingml.document",
        "xlsx" to "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet",
    )

    suspend fun initialize() = io {
        resolve(root.path)
        listOf("inbox/images", "inbox/files", "outputs", "work").forEach {
            val directory = File(root, it)
            if (!directory.isDirectory && !directory.mkdirs()) throw WorkspaceException(FileFailure.IO_ERROR)
        }
    }

    suspend fun describe(path: String): WorkspaceFile = io { describeFile(resolve(path)) }

    suspend fun list(path: String = ".", offset: Int = 0, limit: Int = 100): FileListing = io {
        require(offset >= 0 && limit in 1..100)
        val directory = resolve(path)
        if (!directory.isDirectory) throw WorkspaceException(FileFailure.NOT_FOUND)
        val entries = (directory.listFiles() ?: throw WorkspaceException(FileFailure.ACCESS_DENIED))
            .filter { child -> try { resolve(child.path); true } catch (_: WorkspaceException) { false } }
            .sortedBy { it.name }
        FileListing(entries.drop(offset).take(limit).map { FileEntry(it.path, it.name, it.isDirectory, it.length()) },
            (offset + limit).takeIf { it < entries.size })
    }

    suspend fun search(path: String, query: String, contents: Boolean, offset: Int = 0, limit: Int = 50): FileListing = io {
        require(query.isNotBlank() && query.length <= 512 && offset >= 0 && limit in 1..100)
        val directory = resolve(path)
        if (!directory.isDirectory) throw WorkspaceException(FileFailure.NOT_FOUND)
        // One directory per search keeps external-storage scans bounded and predictable.
        val candidates = (directory.listFiles() ?: throw WorkspaceException(FileFailure.ACCESS_DENIED))
            .sortedBy { it.name }
        val matches = mutableListOf<FileEntry>()
        var index = offset
        var scanned = 0
        var scannedBytes = 0L
        while (index < candidates.size && matches.size < limit && scanned++ < 200 && scannedBytes < MAX_FILE_BYTES) {
            currentCoroutineContext().ensureActive()
            val file = candidates[index++]
            try {
                resolve(file.path)
                val match = if (!contents) file.name.contains(query, ignoreCase = true)
                    else file.isFile && file.extension.lowercase() in textTypes &&
                        containsText(file, query).also { scannedBytes += file.length() }
                if (match) matches += FileEntry(file.path, file.name, file.isDirectory, file.length())
            } catch (error: WorkspaceException) {
                if (error.failure !in setOf(FileFailure.ACCESS_DENIED, FileFailure.TOO_LARGE,
                        FileFailure.UNSUPPORTED_PARSER)) throw error
            }
        }
        FileListing(matches, index.takeIf { it < candidates.size })
    }

    suspend fun read(path: String, offset: Int = 0, maxBytes: Int = 8192, version: String? = null): FilePage = io {
        require(offset >= 0 && maxBytes in 4..32768)
        val file = resolve(path)
        requireText(file)
        val captureStart = maxOf(0, offset - 3)
        val captureEnd = offset.toLong() + maxBytes + 4
        val window = java.io.ByteArrayOutputStream(maxBytes + 8)
        val hash = MessageDigest.getInstance("SHA-256")
        var total = 0
        stream(file) { bytes, count ->
            hash.update(bytes, 0, count)
            val start = maxOf(0, captureStart - total)
            val end = minOf(count.toLong(), captureEnd - total).toInt()
            if (end > start) window.write(bytes, start, end - start)
            total += count
        }
        val metadata = WorkspaceFile(file.path, file.name, mime(file), total.toLong(), hex(hash.digest()))
        checkVersion(metadata.version, version)
        if (offset > total) throw IllegalArgumentException("offset exceeds file size")
        val bytes = window.toByteArray()
        val start = boundaryBefore(bytes, offset - captureStart)
        val end = boundaryBefore(bytes, minOf(bytes.size, start + maxBytes))
        val actual = captureStart + start
        FilePage(metadata, decode(bytes.copyOfRange(start, end)), actual,
            maxOf(0, actual - maxBytes).takeIf { actual > 0 },
            (captureStart + end).takeIf { it < total })
    }

    suspend fun write(
        path: String,
        mode: String,
        text: String? = null,
        version: String? = null,
        oldText: String? = null,
        newText: String? = null,
        authorized: suspend () -> Boolean = { true },
    ): WorkspaceFile = io {
        val file = resolve(path)
        requireText(file)
        val exists = file.exists()
        if (mode == "create" && exists) throw WorkspaceException(FileFailure.STALE_VERSION)
        if (mode != "create" && !exists) throw WorkspaceException(FileFailure.NOT_FOUND)
        val before = if (exists) readBytes(file) else null
        if (exists && (version == null || digest(before!!) != version)) throw WorkspaceException(FileFailure.STALE_VERSION)
        val content = when (mode) {
            "create", "replace" -> requireNotNull(text) { "text is required" }
            "edit" -> {
                require(!oldText.isNullOrEmpty() && newText != null) { "old_text and new_text are required" }
                val original = decode(requireNotNull(before))
                val first = original.indexOf(oldText)
                if (first < 0 || original.indexOf(oldText, first + 1) >= 0) throw WorkspaceException(FileFailure.AMBIGUOUS_EDIT)
                original.replaceRange(first, first + oldText.length, newText)
            }
            else -> throw IllegalArgumentException("mode must be create, replace or edit")
        }
        val bytes = content.toByteArray(Charsets.UTF_8)
        if (bytes.size > MAX_FILE_BYTES) throw WorkspaceException(FileFailure.TOO_LARGE)
        val parent = resolve(file.parent ?: throw WorkspaceException(FileFailure.INVALID_PATH))
        if (!parent.isDirectory) throw WorkspaceException(FileFailure.NOT_FOUND)
        val staging = File(parent, ".mochi-${UUID.randomUUID()}.part")
        try {
            Files.newByteChannel(staging.toPath(), StandardOpenOption.CREATE_NEW, StandardOpenOption.WRITE,
                LinkOption.NOFOLLOW_LINKS).use { channel ->
                val buffer = ByteBuffer.wrap(bytes)
                while (buffer.hasRemaining()) { currentCoroutineContext().ensureActive(); channel.write(buffer) }
                (channel as? java.nio.channels.FileChannel)?.force(true)
            }
            currentCoroutineContext().ensureActive()
            if (!authorized()) throw WorkspaceException(FileFailure.ACCESS_DENIED)
            resolve(file.path)
            if (exists && digest(readBytes(file)) != version || !exists && file.exists()) {
                throw WorkspaceException(FileFailure.STALE_VERSION)
            }
            if (mode == "create" && !file.toPath().startsWith(root.toPath())) {
                // External writers do not share the workspace lock; never overwrite their files.
                Files.createLink(file.toPath(), staging.toPath())
            } else {
                // Android blocks app hard links. Private workspace writes share this mutex.
                Files.move(staging.toPath(), file.toPath(), StandardCopyOption.ATOMIC_MOVE,
                    StandardCopyOption.REPLACE_EXISTING)
            }
            metadata(file, bytes)
        } finally {
            staging.delete()
        }
    }

    suspend fun import(name: String, bytes: ByteArray, image: Boolean = false): WorkspaceFile =
        importStream(name, image) { it.write(bytes) }

    suspend fun importStream(name: String, image: Boolean = false,
        write: suspend (java.io.OutputStream) -> Unit): WorkspaceFile = io {
        require(name.isNotBlank() && name.length <= 255 && name != "." && name != ".." &&
            name.none { it == '/' || it == '\\' || it.code < 32 }) { "Invalid filename" }
        val file = File(root, "inbox/${if (image) "images" else "files"}/${UUID.randomUUID()}/$name")
        mime(file)
        if (!file.parentFile!!.mkdirs()) throw WorkspaceException(FileFailure.IO_ERROR)
        try {
            val hash = MessageDigest.getInstance("SHA-256")
            var size = 0L
            java.io.FileOutputStream(file).use { output ->
                val bounded = object : java.io.OutputStream() {
                    override fun write(value: Int) = write(byteArrayOf(value.toByte()), 0, 1)
                    override fun write(bytes: ByteArray, offset: Int, length: Int) {
                        if (size + length > MAX_FILE_BYTES) throw WorkspaceException(FileFailure.TOO_LARGE)
                        output.write(bytes, offset, length); hash.update(bytes, offset, length); size += length
                    }
                }
                write(bounded)
                currentCoroutineContext().ensureActive()
                output.fd.sync()
            }
            WorkspaceFile(file.path, file.name, mime(file), size, hex(hash.digest()))
        } catch (error: Exception) {
            file.delete()
            file.parentFile?.delete()
            throw error
        }
    }

    suspend fun copyVersioned(path: String, version: String, output: java.io.OutputStream): WorkspaceFile = io {
        val file = resolve(path)
        val hash = MessageDigest.getInstance("SHA-256")
        var size = 0L
        stream(file) { bytes, count -> output.write(bytes, 0, count); hash.update(bytes, 0, count); size += count }
        val actual = hex(hash.digest())
        checkVersion(actual, version)
        WorkspaceFile(file.path, file.name, mime(file), size, actual)
    }

    private fun resolve(path: String): File {
        if (path.isBlank() || path.indexOf('\u0000') >= 0) throw WorkspaceException(FileFailure.INVALID_PATH)
        val input = File(path).let { if (it.isAbsolute) it else File(root, path) }.toPath().toAbsolutePath().normalize()
        val workspace = root.toPath().toAbsolutePath().normalize()
        val inWorkspace = input.startsWith(workspace)
        if (!inWorkspace && externalRoots.none { input.startsWith(it.toPath().toAbsolutePath().normalize()) }) {
            throw WorkspaceException(FileFailure.ACCESS_DENIED)
        }
        if (excludedRoots.any { input.startsWith(it.toPath().toAbsolutePath().normalize()) } ||
            !inWorkspace && input.any { it.toString() == "Android" }) throw WorkspaceException(FileFailure.ACCESS_DENIED)
        var part = input.root
        input.forEach {
            part = part.resolve(it)
            if (Files.isSymbolicLink(part)) throw WorkspaceException(FileFailure.ACCESS_DENIED)
        }
        if (Files.exists(input, LinkOption.NOFOLLOW_LINKS) &&
            !Files.isRegularFile(input, LinkOption.NOFOLLOW_LINKS) && !Files.isDirectory(input, LinkOption.NOFOLLOW_LINKS)) {
            throw WorkspaceException(FileFailure.ACCESS_DENIED)
        }
        return input.toFile()
    }

    private suspend fun describeFile(file: File): WorkspaceFile {
        val hash = MessageDigest.getInstance("SHA-256")
        var size = 0L
        stream(file) { bytes, count -> hash.update(bytes, 0, count); size += count }
        return WorkspaceFile(file.path, file.name, mime(file), size, hex(hash.digest()))
    }

    private suspend fun containsText(file: File, query: String): Boolean {
        resolve(file.path)
        if (file.length() > MAX_FILE_BYTES) throw WorkspaceException(FileFailure.TOO_LARGE)
        val decoder = Charsets.UTF_8.newDecoder().onMalformedInput(CodingErrorAction.REPORT)
            .onUnmappableCharacter(CodingErrorAction.REPORT)
        return Files.newByteChannel(file.toPath(), StandardOpenOption.READ, LinkOption.NOFOLLOW_LINKS).use { channel ->
            val input = java.nio.channels.Channels.newInputStream(channel)
            var bytesRead = 0L
            val bounded = object : java.io.FilterInputStream(input) {
                override fun read(bytes: ByteArray, offset: Int, length: Int): Int {
                    val count = super.read(bytes, offset, length)
                    if (count > 0) bytesRead += count
                    if (bytesRead > MAX_FILE_BYTES) throw WorkspaceException(FileFailure.TOO_LARGE)
                    return count
                }
            }
            try {
                java.io.InputStreamReader(bounded, decoder).use { reader ->
                    val buffer = CharArray(4096)
                    var tail = ""
                    var found = false
                    while (true) {
                        currentCoroutineContext().ensureActive()
                        val count = reader.read(buffer)
                        if (count < 0) break
                        val chunk = tail + String(buffer, 0, count)
                        if (chunk.contains(query, ignoreCase = true)) { found = true; break }
                        tail = chunk.takeLast(query.length - 1)
                    }
                    found
                }
            } catch (_: java.nio.charset.CharacterCodingException) {
                throw WorkspaceException(FileFailure.UNSUPPORTED_PARSER)
            }
        }
    }

    private fun mime(file: File): String =
        storageTypes[file.extension.lowercase()] ?: throw WorkspaceException(FileFailure.UNSUPPORTED_FORMAT)

    private fun requireText(file: File) {
        mime(file)
        if (file.extension.lowercase() !in textTypes) throw WorkspaceException(FileFailure.UNSUPPORTED_PARSER)
    }

    private fun metadata(file: File, bytes: ByteArray) = WorkspaceFile(file.path, file.name, mime(file), bytes.size.toLong(), digest(bytes))

    private suspend fun readBytes(file: File): ByteArray {
        val output = java.io.ByteArrayOutputStream()
        stream(file) { bytes, count -> output.write(bytes, 0, count) }
        return output.toByteArray()
    }

    private suspend fun stream(file: File, consume: (ByteArray, Int) -> Unit) {
        resolve(file.path)
        if (!file.isFile) throw WorkspaceException(FileFailure.NOT_FOUND)
        if (file.length() > MAX_FILE_BYTES) throw WorkspaceException(FileFailure.TOO_LARGE)
        Files.newByteChannel(file.toPath(), StandardOpenOption.READ, LinkOption.NOFOLLOW_LINKS).use { channel ->
            var total = 0
            val buffer = ByteBuffer.allocate(8192)
            while (true) {
                currentCoroutineContext().ensureActive()
                buffer.clear()
                val count = channel.read(buffer)
                if (count < 0) break
                total += count
                if (total > MAX_FILE_BYTES) throw WorkspaceException(FileFailure.TOO_LARGE)
                consume(buffer.array(), count)
            }
        }
    }

    private fun decode(bytes: ByteArray): String = try {
        Charsets.UTF_8.newDecoder().onMalformedInput(CodingErrorAction.REPORT)
            .onUnmappableCharacter(CodingErrorAction.REPORT).decode(ByteBuffer.wrap(bytes)).toString()
    } catch (_: java.nio.charset.CharacterCodingException) {
        throw WorkspaceException(FileFailure.UNSUPPORTED_PARSER)
    }

    private fun boundaryBefore(bytes: ByteArray, position: Int): Int {
        var result = position
        while (result > 0 && result < bytes.size && bytes[result].toInt() and 0xc0 == 0x80) result--
        return result
    }

    private fun checkVersion(actual: String, requested: String?) {
        if (requested != null && actual != requested) throw WorkspaceException(FileFailure.STALE_VERSION)
    }

    private fun digest(bytes: ByteArray): String =
        hex(MessageDigest.getInstance("SHA-256").digest(bytes))

    private fun hex(bytes: ByteArray): String = bytes.joinToString("") { "%02x".format(it) }

    private suspend fun <T> io(action: suspend () -> T): T = withContext(Dispatchers.IO) {
        mutex.withLock { action() }
    }
}
