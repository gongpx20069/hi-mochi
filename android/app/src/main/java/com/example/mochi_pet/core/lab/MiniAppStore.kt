package com.example.mochi_pet.core.lab

import java.io.File
import java.nio.file.Files
import java.util.UUID
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

data class MiniApp(
    val id: String,
    val title: String,
    val icon: String,
    val revision: String,
    val dataVersion: Long,
    val preview: Boolean,
    val canRollback: Boolean,
    val updatedAt: Long,
    val error: String?,
    val iconFile: File? = null,
)

sealed interface IconChange {
    data object Keep : IconChange
    data object Remove : IconChange
    class Replace(val png: ByteArray) : IconChange
}

@Serializable
private data class Revision(val id: String, val title: String, val icon: String)

@Serializable
private data class Entry(
    val id: String,
    val folder: String,
    val schedules: Set<String> = emptySet(),
    val refreshFailed: Boolean = false,
    val stateFile: String = "state.json",
    val current: Revision? = null,
    val previous: Revision? = null,
    val pending: Revision? = null,
    val title: String? = null,
    val icon: String? = null,
    val iconFile: String? = null,
    val dataVersion: Long = 0,
    val updatedAt: Long = 0,
    val error: String? = null,
) {
    fun model(privateRoot: File): MiniApp {
        val shown = pending ?: current
        return MiniApp(id, title ?: shown?.title ?: id, icon ?: shown?.icon ?: "🧩", shown?.id.orEmpty(),
            dataVersion, pending != null, previous != null && pending == null, updatedAt,
            error ?: if (refreshFailed) "Refresh failed" else null,
            iconFile?.let { privateRoot.child(folder).child(it) })
    }
}

@Serializable
private data class Catalog(
    val entries: List<Entry> = emptyList(),
    val selected: String? = null,
    val rail: Boolean = true,
) {
    fun update(entry: Entry) = copy(entries = if (entries.none { it.id == entry.id }) entries + entry
        else entries.map { if (it.id == entry.id) entry else it })
}

/**
 * Workspace is the mutable draft and live data source. Only the atomic private catalog can
 * make a completed code snapshot visible. SDK state belongs to the installation, not a revision.
 */
class MiniAppStore(
    root: File,
    privateRoot: File,
    private val onDelete: suspend (String) -> Unit = {},
) {
    companion object {
        private val identifier = Regex("[a-z0-9][a-z0-9_-]{0,63}")
        fun validId(id: String): Boolean = identifier.matches(id)
    }

    private val root = root.absoluteFile
    private val privateRoot = privateRoot.absoluteFile
    private val catalogFile get() = privateRoot.child("catalog.json")
    private var catalog = if (catalogFile.exists()) Json.decodeFromString<Catalog>(catalogFile.readText()) else Catalog()
    private val models = MutableStateFlow(catalog.entries.map { it.model(this.privateRoot) })
    private val selected = MutableStateFlow(catalog.selected)
    private val rail = MutableStateFlow(catalog.rail)
    val apps: StateFlow<List<MiniApp>> = models.asStateFlow()
    val selectedId: StateFlow<String?> = selected.asStateFlow()
    val railVisible: StateFlow<Boolean> = rail.asStateFlow()

    private fun entry(id: String) = catalog.entries.firstOrNull { it.id == id }
    private fun install(app: Entry) = privateRoot.child(app.folder)
    private fun revision(app: Entry, version: Revision) = install(app).child(version.id)

    private fun commit(next: Catalog) {
        if (next == catalog) return
        catalogFile.replace(Json.encodeToString(next).encodeToByteArray())
        catalog = next
        models.value = next.entries.map { it.model(privateRoot) }
        selected.value = next.selected
        rail.value = next.rail
    }

    private suspend fun <T> io(block: () -> T): T = withContext(Dispatchers.IO) {
        synchronized(this@MiniAppStore) { block() }
    }

    suspend fun select(id: String) = io {
        requireNotNull(entry(id))
        commit(catalog.copy(selected = id))
    }

    suspend fun setRailVisible(visible: Boolean) = io { commit(catalog.copy(rail = visible)) }

    suspend fun move(id: String, index: Int) = io {
        val list = catalog.entries.toMutableList()
        val app = requireNotNull(entry(id))
        list.remove(app)
        list.add(index.coerceIn(0, list.size), app)
        commit(catalog.copy(entries = list))
    }

    private fun label(value: String, limit: Int) = value.trim().also {
        require(it.length in 1..limit && it.none(Char::isISOControl))
    }

    suspend fun rename(id: String, title: String, icon: String, image: IconChange = IconChange.Keep) = io {
        val app = requireNotNull(entry(id))
        val updated = app.copy(title = label(title, 64), icon = label(icon, 16))
        val name = when (image) {
            IconChange.Keep -> app.iconFile
            IconChange.Remove -> null
            is IconChange.Replace -> {
                require(image.png.size in 1..DATA_LIMIT)
                "icon-${UUID.randomUUID()}.png".also { install(app).child(it).replace(image.png) }
            }
        }
        try {
            commit(catalog.update(updated.copy(iconFile = name)))
        } finally {
            if (app.iconFile != name) {
                val obsolete = if (entry(id)?.iconFile == name) app.iconFile else name
                obsolete?.let { Files.deleteIfExists(install(app).child(it).toPath()) }
            }
        }
    }

    // Bind background results to this installation, never to a reusable display ID.
    suspend fun installation(id: String) = io {
        requireNotNull(entry(id)) { "Open the mini app before linking an update" }.folder
    }

    suspend fun linkSchedule(folder: String, schedule: String) = io {
        val app = requireNotNull(catalog.entries.find { it.folder == folder })
        commit(catalog.update(app.copy(schedules = app.schedules + schedule)))
    }

    suspend fun scheduleOwner(schedule: String) = io {
        catalog.entries.find { schedule in it.schedules }?.folder
    }

    suspend fun linkedSchedules(id: String) = io { entry(id)?.schedules.orEmpty() }

    suspend fun refresh(folder: String, result: String?) = io {
        val app = catalog.entries.find { it.folder == folder } ?: return@io
        val bytes = result?.takeIf { it.isNotBlank() }?.let {
            buildJsonObject { put("text", it) }.toString().encodeToByteArray()
        }
        if (bytes == null || bytes.size > DATA_LIMIT) {
            commit(catalog.update(app.copy(refreshFailed = true)))
            return@io
        }
        val file = install(app).child("latest.json")
        val changed = !file.exists() || !file.bounded(DATA_LIMIT).contentEquals(bytes)
        if (changed) file.replace(bytes)
        commit(catalog.update(app.copy(refreshFailed = false, updatedAt = System.currentTimeMillis(),
            dataVersion = if (changed) app.dataVersion + 1 else app.dataVersion)))
    }

    suspend fun delete(id: String) {
        val app = io { entry(id) } ?: return
        onDelete(id)
        io {
            if (entry(id)?.folder != app.folder) return@io
            val remaining = catalog.entries.filterNot { it.id == id }
            val next = if (catalog.selected == id) remaining.firstOrNull()?.id else catalog.selected
            root.child(id).removeTree()
            commit(catalog.copy(entries = remaining, selected = next))
            install(app).removeTree()
        }
    }

    private fun target(file: File): Pair<String, String> {
        val absolute = file.absoluteFile
        require(absolute.toPath().startsWith(root.toPath()))
        val relative = absolute.relativeTo(root).invariantSeparatorsPath
        val id = relative.substringBefore('/')
        val path = relative.substringAfter('/', "")
        require(validId(id) && validPath(path) && root.child(relative).path == absolute.path)
        return id to path
    }

    @Synchronized
    fun beforeWrite(file: File, bytes: ByteArray) {
        val (id, path) = target(file)
        val data = path.startsWith("data/")
        require(path != "data/latest.json") { "latest.json is reserved for linked updates" }
        require(bytes.size <= if (data) DATA_LIMIT else CODE_LIMIT)
        if (path.endsWith(".json")) checkedJson(bytes.decodeToString(throwOnInvalidSequence = true))
        val files = root.child(id).draftFiles()
        require(files.size < 128 || path in files)
        require(files.filterKeys { it != path }.values.sumOf { it.length() } + bytes.size <= APP_LIMIT)
        Files.createDirectories(file.absoluteFile.parentFile!!.toPath())
    }

    @Synchronized
    fun afterWrite(file: File) {
        val (id, path) = target(file)
        val app = entry(id) ?: return
        if (path.startsWith("data/")) {
            commit(catalog.update(app.copy(dataVersion = app.dataVersion + 1, updatedAt = System.currentTimeMillis())))
        }
    }

    private fun metadata(id: String, bytes: ByteArray?): Revision {
        val json = bytes?.let { checkedJson(it.decodeToString(throwOnInvalidSequence = true)) as? JsonObject
            ?: throw IllegalArgumentException("Invalid app.json") }
        fun field(key: String, fallback: String, limit: Int): String {
            val value = json?.get(key) ?: return fallback
            require(value is JsonPrimitive && value.isString)
            return label(value.content, limit)
        }
        return Revision(UUID.randomUUID().toString(), field("title", id, 64), field("icon", "🧩", 16))
    }

    private fun unchanged(app: Entry, code: Map<String, ByteArray>): Boolean {
        val version = app.pending ?: app.current ?: return false
        val files = revision(app, version).draftFiles()
        return files.keys == code.keys && files.all { (path, file) ->
            file.bounded(CODE_LIMIT).contentEquals(code.getValue(path))
        }
    }

    suspend fun preview(id: String): MiniApp = io {
        require(validId(id))
        val old = entry(id)
        try {
            val files = root.child(id).draftFiles()
            require(files.values.sumOf { it.length() } <= APP_LIMIT)
            val code = files.filterKeys { !it.startsWith("data/") }.mapValues { it.value.bounded(CODE_LIMIT) }
            if (old != null && unchanged(old, code)) {
                val app = old.copy(error = null)
                commit(catalog.update(app).copy(selected = id))
                return@io app.model(privateRoot)
            }
            validateBundle(code)
            val version = metadata(id, code["app.json"])
            val timestamp = files.filterKeys { it.startsWith("data/") }.values.maxOfOrNull { it.lastModified() } ?: 0L
            val app = old ?: Entry(id, UUID.randomUUID().toString(),
                updatedAt = timestamp, dataVersion = if (timestamp == 0L) 0 else 1)
            val directory = revision(app, version)
            try {
                code.forEach { (name, bytes) -> directory.child(name).replace(bytes) }
                val draft = app.copy(pending = version, error = null)
                commit(catalog.update(draft).copy(selected = id))
                draft.model(privateRoot)
            } finally {
                if (entry(id)?.pending != version) directory.removeTree()
                else app.pending?.let {
                    revision(app, it).removeTree()
                    Files.deleteIfExists(install(app).child("${it.id}.json").toPath())
                }
            }
        } catch (error: IllegalArgumentException) {
            if (old != null) commit(catalog.update(old.copy(error = "Invalid Mini App draft")))
            throw IllegalArgumentException("Invalid Mini App draft", error)
        }
    }

    suspend fun accept(id: String, revision: String) = io {
        val app = entry(id) ?: return@io
        if (app.pending?.id != revision) return@io
        val staged = install(app).child("$revision.json")
        val state = if (staged.exists()) staged.name else app.stateFile
        commit(catalog.update(app.copy(current = app.pending, previous = app.current, pending = null,
            stateFile = state, error = null)))
        if (state != app.stateFile) Files.deleteIfExists(install(app).child(app.stateFile).toPath())
        app.previous?.let { revision(app, it).removeTree() }
        Unit
    }

    suspend fun reject(id: String, revision: String, reason: String) = io {
        val app = entry(id) ?: return@io
        val pending = app.pending ?: return@io
        if (pending.id != revision) return@io
        commit(catalog.update(app.copy(pending = null, error = reason.take(256))))
        revision(app, pending).removeTree()
        Files.deleteIfExists(install(app).child("$revision.json").toPath())
    }

    suspend fun rollback(id: String) = io {
        val app = entry(id) ?: return@io
        val previous = app.previous ?: return@io
        if (app.pending != null) return@io
        val source = revision(app, previous).draftFiles()
        val draft = root.child(id)
        val existing = draft.draftFiles()
        source.forEach { (path, file) -> draft.child(path).replace(file.bounded(CODE_LIMIT)) }
        existing.filterKeys { it !in source && !it.startsWith("data/") }.values.forEach { Files.delete(it.toPath()) }
        commit(catalog.update(app.copy(current = previous, previous = app.current, error = null)))
    }

    @Synchronized
    fun resource(appId: String, revision: String, path: String): ByteArray? {
        if (!validPath(path) || path.startsWith("data/") || path == "app.json") return null
        val app = entry(appId) ?: return null
        val version = (app.pending ?: app.current)?.takeIf { it.id == revision } ?: return null
        return runCatching { revision(app, version).child(path).bounded(CODE_LIMIT) }.getOrNull()
    }

    @Synchronized
    fun readData(appId: String, path: String): String? {
        val app = entry(appId) ?: return null
        if (!validPath("data/$path")) return null
        return runCatching {
            val file = if (path == "latest.json") install(app).child(path) else root.child("$appId/data/$path")
            file.bounded(DATA_LIMIT).decodeToString(throwOnInvalidSequence = true)
                .also { checkedJson(it) }
        }.getOrNull()
    }

    // A failed preview must not commit initialization or migrations to user state.
    private fun state(app: Entry): Map<String, String> {
        val file = app.pending?.let { install(app).child("${it.id}.json") }?.takeIf(File::exists)
            ?: install(app).child(app.stateFile)
        return if (file.exists()) Json.decodeFromString(file.bounded(CODE_LIMIT).decodeToString()) else emptyMap()
    }

    @Synchronized
    fun readState(appId: String, key: String): String? {
        val app = entry(appId) ?: return null
        return state(app)[key]
    }

    @Synchronized
    fun writeState(appId: String, key: String, json: String, revision: String? = null) {
        val app = requireNotNull(entry(appId))
        require(revision == null || (app.pending ?: app.current)?.id == revision)
        require(key.length in 1..128 && key.none(Char::isISOControl))
        require(json.encodeToByteArray().size <= 64 * 1024)
        checkedJson(json)
        val file = install(app).child(app.pending?.let { "${it.id}.json" } ?: app.stateFile)
        val values = state(app) + (key to json)
        require(values.size <= 512)
        val encoded = Json.encodeToString(values).encodeToByteArray()
        require(encoded.size <= CODE_LIMIT)
        file.replace(encoded)
    }
}
