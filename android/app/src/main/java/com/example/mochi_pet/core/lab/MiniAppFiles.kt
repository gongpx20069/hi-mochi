package com.example.mochi_pet.core.lab

import java.io.File
import java.nio.file.Files
import java.nio.file.FileVisitResult
import java.nio.file.LinkOption.NOFOLLOW_LINKS
import java.nio.file.Path
import java.nio.file.SimpleFileVisitor
import java.nio.file.attribute.BasicFileAttributes
import java.nio.file.StandardCopyOption.ATOMIC_MOVE
import java.nio.file.StandardCopyOption.REPLACE_EXISTING
import java.util.UUID
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.jsoup.Jsoup

internal const val DATA_LIMIT = 256 * 1024
internal const val CODE_LIMIT = 1024 * 1024
internal const val APP_LIMIT = 30 * CODE_LIMIT
internal const val LAB_LIMIT = 300L * CODE_LIMIT
internal const val APP_COUNT_LIMIT = 30
internal const val COUNT_MESSAGE = "Lab has 30 mini apps. Delete an unused mini app before creating another."
internal const val STORAGE_MESSAGE = "Lab storage limit (300 MB) reached. Delete an unused mini app to free space."
internal const val APP_MESSAGE = "This mini app exceeds 30 MB. Reduce its files before continuing."

internal class LabLimit(val reason: String) : IllegalArgumentException(reason)

internal fun File.storedBytes(): Long {
    if (Files.notExists(toPath(), NOFOLLOW_LINKS)) return 0
    var total = 0L
    Files.walkFileTree(toPath(), object : SimpleFileVisitor<Path>() {
        override fun visitFile(file: Path, attrs: BasicFileAttributes): FileVisitResult {
            val name = file.fileName.toString()
            if (attrs.isRegularFile && !(name.startsWith(".mochi-") && name.endsWith(".part"))) total += attrs.size()
            return FileVisitResult.CONTINUE
        }
    })
    return total
}
private val segment = Regex("[A-Za-z0-9_-][A-Za-z0-9_.-]{0,95}")
private val assetTypes = setOf("js", "css", "json", "png", "jpg", "jpeg", "webp", "gif", "svg", "woff", "woff2", "txt")
private val number = Regex("-?(?:0|[1-9][0-9]*)(?:\\.[0-9]+)?(?:[eE][+-]?[0-9]+)?")

internal fun validPath(path: String): Boolean {
    if (path in setOf("index.html", "style.css", "main.js", "app.json")) return true
    val parts = path.split('/')
    if (parts.size !in 2..5 || !parts.all(segment::matches)) return false
    return when (parts.first()) {
        "assets" -> parts.last().substringAfterLast('.', "") in assetTypes
        "data" -> path.endsWith(".json")
        else -> false
    }
}

internal fun checkedJson(text: String): JsonElement {
    // The JSON tree parser also accepts arbitrary bare literals. Only expose JSON to the SDK.
    fun checkValue(value: JsonElement, depth: Int) {
        require(depth <= 32)
        when (value) {
            is JsonArray -> value.forEach { checkValue(it, depth + 1) }
            is JsonObject -> value.values.forEach { checkValue(it, depth + 1) }
            is JsonPrimitive -> require(value.isString || value.content in setOf("true", "false", "null") ||
                number.matches(value.content))
        }
    }
    return Json.parseToJsonElement(text).also { checkValue(it, 0) }
}

internal fun File.child(path: String): File {
    require(!Files.isSymbolicLink(toPath()))
    return path.split('/').fold(this) { parent, name ->
        require(segment.matches(name))
        File(parent, name).also { require(!Files.isSymbolicLink(it.toPath())) }
    }
}

internal fun File.bounded(limit: Int): ByteArray {
    require(Files.isRegularFile(toPath(), NOFOLLOW_LINKS) && length() <= limit)
    return Files.newInputStream(toPath(), NOFOLLOW_LINKS).use { it.readBytes() }.also { require(it.size <= limit) }
}

internal fun File.replace(bytes: ByteArray) {
    val parent = requireNotNull(parentFile)
    Files.createDirectories(parent.toPath())
    val staging = parent.child("${UUID.randomUUID()}.part")
    try {
        staging.outputStream().use { it.write(bytes); it.fd.sync() }
        Files.move(staging.toPath(), toPath(), ATOMIC_MOVE, REPLACE_EXISTING)
    } finally {
        staging.delete()
    }
}

internal fun File.removeTree() {
    if (Files.isDirectory(toPath(), NOFOLLOW_LINKS)) {
        checkNotNull(listFiles()).forEach { it.removeTree() }
    }
    Files.deleteIfExists(toPath())
}

internal fun File.draftFiles(): Map<String, File> {
    if (!exists()) return emptyMap()
    val files = mutableMapOf<String, File>()
    fun visit(directory: File, prefix: String) {
        require(Files.isDirectory(directory.toPath(), NOFOLLOW_LINKS))
        for (entry in checkNotNull(directory.listFiles())) {
            val path = prefix + entry.name
            if (Files.isDirectory(entry.toPath(), NOFOLLOW_LINKS)) {
                require(validPath("$path/test.json"))
                visit(entry, "$path/")
            } else {
                require(Files.isRegularFile(entry.toPath(), NOFOLLOW_LINKS))
                if (entry.name.startsWith(".mochi-") && entry.name.endsWith(".part")) continue
                require(validPath(path) && files.size < 128)
                files[path] = entry
            }
        }
    }
    visit(this, "")
    return files
}

private val cssReference = Regex("""(?:url\(\s*['"]?|@import\s+['"])([^'")\s]+)""", RegexOption.IGNORE_CASE)

internal fun validateBundle(files: Map<String, ByteArray>) {
    val html = requireNotNull(files["index.html"]) { "Missing index.html" }.decodeToString(throwOnInvalidSequence = true)
    require(html.isNotBlank())
    val document = Jsoup.parse(html)
    require(document.select("base, iframe, frame, object, embed, [srcset]").isEmpty())
    fun reference(raw: String, prefix: String = "") {
        val path = raw.trim().substringBefore('#').substringBefore('?').removePrefix("./")
        if (path.isEmpty() && raw.startsWith("#")) return
        require(path.isNotEmpty() && prefix + path in files) { "Missing or unsupported local reference" }
    }
    fun css(text: String, prefix: String = "") {
        cssReference.findAll(text).forEach { reference(it.groupValues[1], prefix) }
    }
    document.select("[src], [href], [poster], [style], style").forEach { element ->
        for (attr in listOf("src", "href", "poster")) {
            if (element.hasAttr(attr)) reference(element.attr(attr))
        }
        if (element.hasAttr("style")) css(element.attr("style"))
        if (element.normalName() == "style") css(element.data())
    }
    files.filterKeys { it.endsWith(".css") }.forEach { (path, bytes) ->
        css(bytes.decodeToString(throwOnInvalidSequence = true), path.substringBeforeLast('/', "").let {
            if (it.isEmpty()) "" else "$it/"
        })
    }
}
