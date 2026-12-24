package com.example.mochi_workbuddy

import java.io.File
import java.util.UUID
import java.security.MessageDigest
import com.example.mochi_extension.ExtensionFileTransfer
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.serialization.json.*

internal data class WorkBuddyTransfer(
    val id: String, val name: String, val bytes: Long, val expiresAt: Long,
)

internal class WorkBuddyFiles(
    private val directory: File,
    private val download: suspend (String, File, Long) -> Unit,
    private val clock: () -> Long = System::currentTimeMillis,
) {
    private var transfers = emptyList<WorkBuddyTransfer>()

    init { clear() }

    fun clear() {
        directory.listFiles()?.forEach { check(it.delete()) { "Could not clear file cache." } }
        transfers = emptyList()
    }

    fun prune(): List<WorkBuddyTransfer> {
        val valid = transfers.filter { clock() < it.expiresAt && file(it.id).isFile }
        transfers.filterNot { it in valid }.forEach { check(!file(it.id).exists() || file(it.id).delete()) }
        transfers = valid
        return valid
    }

    private fun file(id: String): File {
        require(id.matches(Regex("[a-f0-9-]{36}")))
        return File(directory, id)
    }

    fun forget(id: String) {
        check(prune().any { it.id == id }) { "File expired. Download it again." }
        check(file(id).delete()) { "Could not remove cached file." }
        transfers = transfers.filterNot { it.id == id }
    }

    suspend fun withFile(id: String, write: suspend (File) -> Unit) {
        check(prune().any { it.id == id }) { "File expired. Download it again." }
        write(file(id))
    }

    suspend fun execute(
        args: JsonObject,
        invoke: suspend (String, JsonArray) -> JsonElement,
    ): JsonObject {
        val action = args.text("action")
        val allowed = when (action) {
            "list" -> setOf("conversation_id", "offset")
            "read" -> setOf("conversation_id", "artifact_id", "offset", "length", "version")
            "download" -> setOf("conversation_id", "artifact_id")
            else -> throw IllegalArgumentException("Unknown WorkBuddy file action.")
        }
        require(args.keys.all { it in allowed || it == "action" || it == "_connection" })
        fun id(name: String) = requireNotNull(args.text(name)).also {
            require(it.length <= 256 && it.none(Char::isISOControl))
        }
        val conversation = id("conversation_id")
        val artifact = if (action != "list") id("artifact_id") else null
        val offset = args.integer("offset", 0, 0, if (action == "list") 999 else MAX_TEXT_OFFSET)
        val length = args.integer("length", 4000, 1, 16_000)
        val expected = if (action == "read") args.expectedVersion(offset) else null
        suspend fun call(method: String, params: JsonObject) =
            invoke("wb:artifacts:$method", buildJsonArray { add(params) })

        val entries = remoteItems(call("list", buildJsonObject { put("conversationId", conversation) }))
        check(entries.size <= 1000) { "Too many task files." }
        fun artifactId(item: JsonObject) = item.text("id") ?: item.text("artifactId")
        if (action == "list") return buildJsonObject {
            val page = entries.drop(offset).take(20)
            put("files", JsonArray(page.map { item ->
                buildJsonObject {
                    put("artifact_id", requireNotNull(artifactId(item)))
                    put("name", safeName(item.text("title") ?: item.text("name") ?: "download.bin"))
                    (item.text("mimeType") ?: item.text("contentType"))?.let { put("mime_type", it.take(128)) }
                }
            }))
            put("has_more", offset + page.size < entries.size)
            if (offset + page.size < entries.size) put("next_offset", offset + page.size)
        }
        val item = entries.singleOrNull { artifactId(it) == artifact }
            ?: throw RemoteFailure("File is not in this task. List files again.")
        val name = safeName(item.text("title") ?: item.text("name") ?: "download.bin")
        if (action == "download") require(name.substringAfterLast('.').lowercase() in setOf(
            "txt", "md", "csv", "json", "html", "jpg", "jpeg", "png", "webp", "pdf", "docx", "xlsx",
        )) { "File type is not supported by Workspace." }
        val params = buildJsonObject { put("artifactId", artifact) }
        if (action == "read") {
            val detail = call("get", params) as? JsonObject ?: throw RemoteFailure("Unrecognized file details.")
            val content = (detail["content"] as? JsonPrimitive)?.takeIf { it.isString }?.content
                ?: throw RemoteFailure("No inline text is available. Download the original file instead.")
            val version = textVersion(content)
            if (expected != null && expected != version) throw RemoteFailure("Text changed. Read it again from offset 0.")
            val slice = sliceText(content, offset, length)
            require(offset <= slice.total) { "Text offset is out of range." }
            return buildJsonObject {
                put("artifact_id", artifact); put("name", name)
                put("content", slice.content); put("offset", offset); put("version", version)
                put("truncated", offset > 0 || slice.next != null)
                put("has_more", slice.next != null)
                slice.next?.let { put("next_offset", it) }
                put("text_scope", "returned_inline")
            }
        }
        val cached = prune()
        check(cached.size < 4) { "File transfer cache is full." }
        val maximum = minOf(ExtensionFileTransfer.MAX_BYTES, 40L * 1024 * 1024 - cached.sumOf { it.bytes })
        check(maximum > 0) { "File cache is full." }
        check(directory.isDirectory || directory.mkdirs()) { "File cache unavailable." }
        val transferId = UUID.randomUUID().toString()
        val target = file(transferId)
        var committed = false
        try {
            // Locate can upload a desktop file and create a share. Never probe or replay it.
            val location = call("locate", params) as? JsonObject ?: throw RemoteFailure("Unrecognized download response.")
            val url = location.text("url") ?: location.text("downloadUrl")
                ?: throw RemoteFailure("No direct download address returned.")
            download(url, target, maximum)
            currentCoroutineContext().ensureActive()
            check(target.isFile && target.length() in 0..maximum) { "Invalid downloaded file size." }
            val hash = MessageDigest.getInstance("SHA-256")
            target.inputStream().use { input ->
                val buffer = ByteArray(32 * 1024)
                while (true) {
                    currentCoroutineContext().ensureActive()
                    val size = input.read(buffer)
                    if (size < 0) break
                    hash.update(buffer, 0, size)
                }
            }
            val transfer = WorkBuddyTransfer(transferId, name, target.length(), clock() + 3_600_000)
            transfers = cached + transfer
            committed = true
            return buildJsonObject {
                put("transfer_id", transfer.id); put("name", transfer.name); put("bytes", transfer.bytes)
                put("expires_at", transfer.expiresAt); put("state", "staged")
                put("sha256", hash.digest().joinToString("") { "%02x".format(it) })
            }
        } finally {
            if (!committed) target.delete()
        }
    }

    companion object {
        internal fun safeName(value: String) = value.substringAfterLast('/').substringAfterLast('\\')
            .filterNot { it.isISOControl() || it in "<>:\"|?*" || it in '\u202a'..'\u202e' || it in '\u2066'..'\u2069' }
            .trim().trim('.').take(128).ifBlank { "download.bin" }
    }
}
