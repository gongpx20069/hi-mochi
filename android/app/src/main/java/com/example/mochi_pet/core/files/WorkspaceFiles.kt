package com.example.mochi_pet.core.files

import com.example.mochi_pet.core.lab.MiniAppStore

import java.io.File
import java.io.IOException
import java.nio.ByteBuffer
import java.nio.charset.CodingErrorAction
import java.nio.file.Files
import java.nio.file.LinkOption
import java.nio.file.StandardCopyOption
import java.nio.file.StandardOpenOption
import java.nio.file.attribute.BasicFileAttributes
import java.nio.file.attribute.FileTime
import java.security.MessageDigest
import java.time.Clock
import java.time.Duration
import java.time.Instant
import java.time.LocalDate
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
    private val clock: Clock = Clock.systemDefaultZone(),
    private val miniApps: MiniAppStore? = null,
    private val onImported: () -> Unit = {},
) {
    val root: File = root.canonicalFile
    private val lab = File(this.root, "miniapp").toPath()
    private val labTypes = mapOf("css" to "text/css", "js" to "text/javascript")
    private val mutex = Mutex()
    private data class Stamp(val size: Long, val modified: FileTime, val key: Any?)
    private data class ReadVersion(val stamp: Stamp, val file: WorkspaceFile)
    private val readVersions = object : LinkedHashMap<String, ReadVersion>(32, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, ReadVersion>?) = size > 32
    }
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
        listOf("upload", "outputs", "work", "miniapp").forEach {
            val directory = resolve(it)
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
                    else file.isFile && isText(file) &&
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
        val before = stamp(file)
        val metadata = readVersions[file.path]?.takeIf { it.stamp == before }?.file ?: describeFile(file)
        if (stamp(file) != before) throw WorkspaceException(FileFailure.STALE_VERSION)
        checkVersion(metadata.version, version)
        val total = metadata.size.toInt()
        if (offset > total) throw IllegalArgumentException("offset exceeds file size")
        val captureStart = maxOf(0, offset - 3)
        val buffer = ByteBuffer.allocate(minOf(total - captureStart, maxBytes + 7))
        Files.newByteChannel(file.toPath(), StandardOpenOption.READ, LinkOption.NOFOLLOW_LINKS).use { channel ->
            channel.position(captureStart.toLong())
            while (buffer.hasRemaining()) {
                currentCoroutineContext().ensureActive()
                if (channel.read(buffer) < 0) break
            }
        }
        if (stamp(file) != before || buffer.hasRemaining()) throw WorkspaceException(FileFailure.STALE_VERSION)
        readVersions[file.path] = ReadVersion(before, metadata)
        val bytes = buffer.array()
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
        miniappId: String? = null,
        authorized: suspend () -> Boolean = { true },
    ): WorkspaceFile = io {
        val file = resolve(path)
        val store = if (file.toPath().startsWith(lab) || miniappId != null) {
            if (miniappId == null || !MiniAppStore.validId(miniappId) ||
                !file.toPath().startsWith(lab.resolve(miniappId)) || ".." in File(path).toPath().map { it.toString() }) {
                throw WorkspaceException(FileFailure.ACCESS_DENIED)
            }
            miniApps ?: throw WorkspaceException(FileFailure.ACCESS_DENIED)
        } else null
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
        if (store != null) {
            if (!authorized()) throw WorkspaceException(FileFailure.ACCESS_DENIED)
            store.prepareWrite(file, bytes)
        }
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
            fun publish() {
                if (mode == "create" && !file.toPath().startsWith(root.toPath())) {
                    // External writers do not share the workspace lock; never overwrite their files.
                    Files.createLink(file.toPath(), staging.toPath())
                } else {
                    // Android blocks app hard links. Private workspace writes share this mutex.
                    Files.move(staging.toPath(), file.toPath(), StandardCopyOption.ATOMIC_MOVE,
                        StandardCopyOption.REPLACE_EXISTING)
                }
            }
            if (store != null && (before == null || !before.contentEquals(bytes))) {
                store.writeDraft(file, bytes, ::publish)
            } else publish()
            readVersions.remove(file.path)
            metadata(file, bytes)
        } finally {
            staging.delete()
        }
    }

    suspend fun import(name: String, bytes: ByteArray, image: Boolean = false): WorkspaceFile =
        importStream(name, image) { it.write(bytes) }

    suspend fun importStream(name: String, image: Boolean = false,
        write: suspend (java.io.OutputStream) -> Unit): WorkspaceFile = withContext(Dispatchers.IO) {
        importInto(name, "upload/${LocalDate.now(clock)}/${if (image) "images" else "files"}/${UUID.randomUUID()}",
            { true }, write).also { onImported() }
    }

    suspend fun importWorkBuddyFile(name: String, authorized: suspend () -> Boolean,
        write: suspend (java.io.OutputStream) -> Unit): WorkspaceFile =
        importInto(name, "workbuddy_ws/${UUID.randomUUID()}", authorized, write)

    private suspend fun importInto(name: String, directory: String, authorized: suspend () -> Boolean,
        write: suspend (java.io.OutputStream) -> Unit): WorkspaceFile = withContext(Dispatchers.IO) {
        require(name.isNotBlank() && name.length <= 255 && name != "." && name != ".." &&
            name.none { it == '/' || it == '\\' || it.code < 32 }) { "Invalid filename" }
        val file = File(root, "$directory/$name")
        val contentType = mime(file)
        val staging = io {
            resolve(file.path)
            // The workspace's private parent is outside Tool-visible user storage.
            Files.createTempFile(requireNotNull(root.parentFile).toPath(), ".mochi-import-", ".part")
        }
        val imported = try {
            val hash = MessageDigest.getInstance("SHA-256")
            var size = 0L
            java.io.FileOutputStream(staging.toFile()).use { output ->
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
            io {
                if (!authorized()) throw WorkspaceException(FileFailure.ACCESS_DENIED)
                resolve(file.path)
                val parent = requireNotNull(file.parentFile)
                if (!parent.mkdirs()) throw WorkspaceException(FileFailure.IO_ERROR)
                try {
                    currentCoroutineContext().ensureActive()
                    Files.move(staging, file.toPath(), StandardCopyOption.ATOMIC_MOVE)
                } catch (error: Exception) {
                    Files.deleteIfExists(parent.toPath())
                    throw error
                }
                WorkspaceFile(file.path, file.name, contentType, size, hex(hash.digest()))
            }
        } finally {
            Files.deleteIfExists(staging)
        }
        imported
    }

    suspend fun cleanUploads(now: Instant, canClean: suspend () -> Boolean): Boolean = withContext(Dispatchers.IO) {
        val uploads = io { resolve("upload") }
        if (!uploads.exists()) return@withContext true
        if (!uploads.isDirectory) throw WorkspaceException(FileFailure.ACCESS_DENIED)
        val cutoffs = mapOf("files" to now.minus(Duration.ofDays(30)), "images" to now.minus(Duration.ofDays(60)))
        Files.newDirectoryStream(uploads.toPath()).use { dates ->
            for (date in dates) {
                currentCoroutineContext().ensureActive()
                val day = try { LocalDate.parse(date.fileName.toString()) }
                    catch (_: java.time.format.DateTimeParseException) { continue }
                if (Files.isSymbolicLink(date) ||
                    !Files.isDirectory(date, LinkOption.NOFOLLOW_LINKS)) continue
                for ((kind, cutoff) in cutoffs) {
                    if (day > cutoff.atZone(clock.zone).toLocalDate()) continue
                    val folder = date.resolve(kind)
                    if (Files.isSymbolicLink(folder) || !Files.isDirectory(folder, LinkOption.NOFOLLOW_LINKS)) continue
                    Files.newDirectoryStream(folder).use { entries ->
                        for (entry in entries) {
                            if (!UPLOAD_ID.matches(entry.fileName.toString()) || Files.isSymbolicLink(entry) ||
                                !Files.isDirectory(entry, LinkOption.NOFOLLOW_LINKS)) continue
                            val cleaned = io {
                                if (!canClean()) return@io false
                                resolve(entry.toString())
                                Files.newDirectoryStream(entry).use { contents ->
                                    for (path in contents) {
                                        currentCoroutineContext().ensureActive()
                                        if (Files.isSymbolicLink(path) ||
                                            !Files.isRegularFile(path, LinkOption.NOFOLLOW_LINKS) ||
                                            path.toString() in readVersions ||
                                            Files.getLastModifiedTime(path, LinkOption.NOFOLLOW_LINKS).toInstant() >= cutoff) continue
                                        Files.delete(path)
                                    }
                                }
                                deleteEmptyDirectory(entry)
                                true
                            }
                            if (!cleaned) return@withContext false
                        }
                    }
                    io { deleteEmptyDirectory(folder) }
                }
                io { deleteEmptyDirectory(date) }
            }
        }
        true
    }

    private fun deleteEmptyDirectory(path: java.nio.file.Path) {
        val empty = Files.newDirectoryStream(path).use { !it.iterator().hasNext() }
        if (empty) Files.delete(path)
    }

    private fun stamp(file: File): Stamp {
        if (!file.isFile) throw WorkspaceException(FileFailure.NOT_FOUND)
        val attributes = Files.readAttributes(file.toPath(), BasicFileAttributes::class.java, LinkOption.NOFOLLOW_LINKS)
        if (attributes.size() > MAX_FILE_BYTES) throw WorkspaceException(FileFailure.TOO_LARGE)
        return Stamp(attributes.size(), attributes.lastModifiedTime(), attributes.fileKey())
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

    private fun labType(file: File) = if (file.toPath().startsWith(lab)) labTypes[file.extension] else null

    private fun isText(file: File) = file.extension.lowercase() in textTypes || labType(file) != null

    private fun mime(file: File): String =
        storageTypes[file.extension.lowercase()] ?: labType(file) ?: throw WorkspaceException(FileFailure.UNSUPPORTED_FORMAT)

    private fun requireText(file: File) {
        mime(file)
        if (!isText(file)) throw WorkspaceException(FileFailure.UNSUPPORTED_PARSER)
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

    companion object {
        private val UPLOAD_ID = Regex("[a-f0-9]{8}-[a-f0-9]{4}-[a-f0-9]{4}-[a-f0-9]{4}-[a-f0-9]{12}")
    }
}
