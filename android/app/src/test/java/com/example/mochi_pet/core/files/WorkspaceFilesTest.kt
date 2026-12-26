package com.example.mochi_pet.core.files

import com.example.mochi_pet.core.agent.tool.ToolDiscovery
import com.example.mochi_pet.core.agent.tool.ToolExecutionContext
import com.example.mochi_pet.core.agent.tool.ToolRegistry
import com.example.mochi_pet.core.agent.tool.ToolResultEnvelope
import com.example.mochi_pet.core.model.MochiSurface
import java.io.File
import java.nio.file.Files
import java.time.LocalDate
import java.time.Clock
import java.time.Duration
import java.time.Instant
import java.time.ZoneOffset
import java.util.UUID
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test

class WorkspaceFilesTest {
    private val directory = File("build/workspace-test-${UUID.randomUUID()}")
    private val root = File(directory, "workspace")
    private val external = File(directory, "external")
    private val files = WorkspaceFiles(root, listOf(external))
    private val context = ToolExecutionContext(LocalDate.of(2026, 12, 10), MochiSurface.Conversation)

    @Before fun setup() = runBlocking { external.mkdirs(); files.initialize() }
    @After fun cleanup() { directory.deleteRecursively() }

    @Test fun `only scoped Lab writes provision drafts and upload cleanup preserves them`() = runBlocking {
        val store = com.example.mochi_pet.core.lab.MiniAppStore(File(root.canonicalFile, "miniapp"), File(directory, "lab"))
        val workspace = WorkspaceFiles(root, miniApps = store)
        val path = "miniapp/water/main.js"
        expect(FileFailure.ACCESS_DENIED) { workspace.write(path, "create", "x") }
        expect(FileFailure.ACCESS_DENIED) { workspace.write(path, "create", "x", miniappId = "other") }
        expect(FileFailure.UNSUPPORTED_FORMAT) { workspace.write("work/main.js", "create", "x") }
        workspace.write(path, "create", "let x = 1", miniappId = "water")
        workspace.write("miniapp/water/index.html", "create", "<script src='main.js'></script>", miniappId = "water")
        val preview = store.preview("water")
        store.accept("water", preview.revision)
        workspace.cleanUploads(Instant.now().plus(Duration.ofDays(100))) { true }
        assertEquals("let x = 1", workspace.read(path).text)
        assertEquals("let x = 1", store.resource("water", preview.revision, "main.js")!!.decodeToString())
    }

    @Test fun `UTF8 paging is lossless repeatable bounded and version bound`() = runBlocking {
        val text = "A中😀".repeat(9000)
        val file = files.write("outputs/report.txt", "create", text)
        var offset = 0
        val read = StringBuilder()
        do {
            val page = files.read(file.path, offset, 8192, file.version)
            assertTrue(page.text.toByteArray().size <= 8192)
            assertEquals(page, files.read(file.path, offset, 8192, file.version))
            read.append(page.text)
            offset = page.nextOffset ?: -1
        } while (offset >= 0)
        assertEquals(text, read.toString())
        val middle = files.read(file.path, 2, 4)
        assertEquals(1, middle.offset)
        assertEquals("中", middle.text)
        files.write(file.path, "replace", "new", file.version)
        expect(FileFailure.STALE_VERSION) { files.read(file.path, version = file.version) }
    }

    @Test fun `writes need a current version and a unique exact edit`() = runBlocking {
        val file = files.write("outputs/report.html", "create", "<p>old old</p>")
        expect(FileFailure.STALE_VERSION) { files.write(file.path, "replace", "bad") }
        expect(FileFailure.STALE_VERSION) { files.write(file.path, "create", "bad") }
        expect(FileFailure.AMBIGUOUS_EDIT) {
            files.write(file.path, "edit", version = file.version, oldText = "old", newText = "new")
        }
        expect(FileFailure.AMBIGUOUS_EDIT) {
            files.write(file.path, "edit", version = file.version, oldText = "missing", newText = "new")
        }
        val updated = files.write(file.path, "edit", version = file.version, oldText = "old old", newText = "new")
        assertEquals("<p>new</p>", files.read(file.path).text)
        assertNotEquals(file.version, updated.version)
        expect(FileFailure.ACCESS_DENIED) {
            files.write(file.path, "replace", "not committed", updated.version, authorized = { false })
        }
        assertEquals("<p>new</p>", files.read(file.path).text)
        assertTrue(File(root, "outputs").listFiles()!!.none { it.name.endsWith(".part") })
    }

    @Test fun `external user files are read in place but app data and escapes are excluded`() = runBlocking {
        val input = File(external, "notes.txt").apply { writeText("user file") }
        assertEquals("user file", files.read(input.absolutePath).text)
        assertTrue(files.list("upload").entries.isEmpty())
        val internal = File(directory, "credentials.txt").apply { writeText("not accessible") }
        expect(FileFailure.ACCESS_DENIED) { files.read(internal.absolutePath) }
        expect(FileFailure.ACCESS_DENIED) { files.read("../credentials.txt") }
        val android = File(external, "Android/data/notes.txt").apply { parentFile!!.mkdirs(); writeText("private") }
        expect(FileFailure.ACCESS_DENIED) { files.read(android.absolutePath) }
    }

    @Test fun `creation rechecks destination before publishing and removes staging on conflict`() = runBlocking {
        val destination = File(root, "outputs/race.txt")
        expect(FileFailure.STALE_VERSION) {
            files.write(destination.absolutePath, "create", "new", authorized = {
                destination.writeText("existing")
                true
            })
        }
        assertEquals("existing", destination.readText())
        assertEquals(listOf("race.txt"), destination.parentFile!!.list()!!.toList())
    }

    @Test fun `storage-only formats and malformed UTF8 never masquerade as parsed text`() = runBlocking {
        for (name in listOf("report.pdf", "report.docx", "report.xlsx", "picture.png")) {
            val file = files.import(name, byteArrayOf(1, 2, 3))
            expect(FileFailure.UNSUPPORTED_PARSER) { files.read(file.path) }
            val output = java.io.ByteArrayOutputStream()
            files.copyVersioned(file.path, file.version, output)
            assertArrayEquals(byteArrayOf(1, 2, 3), output.toByteArray())
        }
        val invalid = files.import("invalid.txt", byteArrayOf(0xc3.toByte(), 0x28))
        expect(FileFailure.UNSUPPORTED_PARSER) { files.read(invalid.path) }
        for (name in listOf("code.exe", "archive.zip")) {
            expect(FileFailure.UNSUPPORTED_FORMAT) { files.import(name, byteArrayOf(1)) }
        }
    }

    @Test fun `suspended import leaves local operations available and publishes only complete content`() = runBlocking {
        val started = CompletableDeferred<Unit>()
        val finish = CompletableDeferred<Unit>()
        val download = async {
            files.importStream("download.txt") {
                it.write("first ".toByteArray())
                started.complete(Unit)
                finish.await()
                it.write("last".toByteArray())
            }
        }
        try {
            withTimeout(5000) { started.await() }
            val staging = directory.listFiles()!!.single { it.name.startsWith(".mochi-import-") }
            withTimeout(5000) {
                assertTrue(files.list("upload").entries.isEmpty())
                expect(FileFailure.ACCESS_DENIED) { files.read(staging.absolutePath) }
                val local = files.write("outputs/local.txt", "create", "local")
                assertEquals("local", files.read(local.path).text)
            }
            finish.complete(Unit)
            val imported = withTimeout(5000) { download.await() }
            assertEquals("first last", files.read(imported.path).text)
            assertEquals(imported.version, files.describe(imported.path).version)
            assertFalse(staging.exists())
            assertEquals(1, File(imported.path).parentFile!!.list()!!.size)
        } finally {
            download.cancelAndJoin()
        }
    }

    @Test fun `cancelled failed and oversized imports leave no staging or published files`() = runBlocking {
        val started = CompletableDeferred<Unit>()
        val download = launch {
            files.importStream("cancelled.txt") {
                it.write("partial".toByteArray())
                started.complete(Unit)
                awaitCancellation()
            }
        }
        try {
            withTimeout(5000) { started.await() }
        } finally {
            download.cancelAndJoin()
        }
        val failure = java.io.IOException("download fixture")
        try {
            files.importStream("failed.txt") { it.write(1); throw failure }
            fail("Expected download failure")
        } catch (error: java.io.IOException) { assertEquals(failure.message, error.message) }
        expect(FileFailure.TOO_LARGE) {
            files.importStream("large.txt") { output ->
                val buffer = ByteArray(8192)
                repeat(MAX_FILE_BYTES / buffer.size + 1) { output.write(buffer) }
            }
        }
        assertTrue(files.list("upload").entries.isEmpty())
        assertTrue(directory.listFiles()!!.none { it.name.startsWith(".mochi-import-") })
    }

    @Test fun `filename and content searches are metadata only with explicit continuation`() = runBlocking {
        files.write("outputs/a.txt", "create", "needle text")
        files.write("outputs/b.txt", "create", "needle more")
        val first = files.search("outputs", "needle", true, limit = 1)
        assertEquals(listOf("a.txt"), first.entries.map { it.name })
        val second = files.search("outputs", "needle", true, first.nextOffset!!, limit = 1)
        assertEquals(listOf("b.txt"), second.entries.map { it.name })
        assertNull(second.nextOffset)
        assertEquals(listOf("a.txt"), files.search("outputs", "a.txt", false).entries.map { it.name })
        assertEquals(listOf("a.txt"), files.list("outputs", limit = 1).entries.map { it.name })
    }

    @Test fun `metadata paging reuses the hash but edits and delivery still reject changed content`() = runBlocking {
        val source = File(external, "large.txt").absoluteFile.apply { writeText("a".repeat(20000)) }
        val first = files.read(source.path)
        val modified = Files.getLastModifiedTime(source.toPath())
        source.writeText("b".repeat(20000))
        Files.setLastModifiedTime(source.toPath(), modified)
        val page = files.read(source.path, first.nextOffset!!, version = first.file.version)
        assertEquals(first.file.version, page.file.version)
        assertTrue(page.text.all { it == 'b' })
        expect(FileFailure.STALE_VERSION) { files.write(source.path, "replace", "new", first.file.version) }
        expect(FileFailure.STALE_VERSION) {
            files.copyVersioned(source.path, first.file.version, java.io.ByteArrayOutputStream())
        }
        source.appendText("size changed")
        expect(FileFailure.STALE_VERSION) { files.read(source.path, version = first.file.version) }
        val current = files.read(source.path)
        val updated = files.write(source.path, "replace", "c".repeat(20000), current.file.version)
        assertEquals(updated.version, files.read(source.path).file.version)
    }

    @Test fun `dated cleanup skips active paging recent changes legacy files and generated results`() = runBlocking {
        val old = Instant.parse("2026-10-01T10:00:00Z")
        var imports = 0
        val dated = WorkspaceFiles(root, clock = Clock.fixed(old, ZoneOffset.UTC), onImported = { imports++ })
        val expired = dated.import("report.txt", "expired".toByteArray())
        val paged = dated.import("report.txt", "paged".toByteArray())
        val edited = dated.import("report.txt", "edited".toByteArray())
        for (file in listOf(expired, paged, edited)) assertTrue(File(file.path).setLastModified(old.toEpochMilli()))
        assertEquals(3, imports)
        assertTrue(expired.path.replace('\\', '/').contains("/upload/2026-10-01/files/"))
        assertNotEquals(expired.path, paged.path)
        files.read(paged.path)
        assertTrue(File(edited.path).setLastModified(Instant.parse("2026-12-01T00:00:00Z").toEpochMilli()))
        val legacy = File(root, "inbox/files/legacy.txt").apply { parentFile!!.mkdirs(); writeText("keep") }
        val output = files.write("outputs/keep.txt", "create", "keep")
        val cutoff = Instant.parse("2026-11-01T00:00:00Z")
        assertFalse(files.cleanUploads(cutoff) { false })
        assertTrue(File(expired.path).exists())
        assertTrue(files.cleanUploads(cutoff) { true })
        assertFalse(File(expired.path).exists())
        assertTrue(File(paged.path).exists())
        assertTrue(File(edited.path).exists())
        assertTrue(legacy.exists())
        assertTrue(File(output.path).exists())
    }

    @Test fun `cleanup retains files for thirty days and images for sixty days`() = runBlocking {
        val uploadedAt = Instant.parse("2026-10-01T10:00:00Z")
        val dated = WorkspaceFiles(root, clock = Clock.fixed(uploadedAt, ZoneOffset.UTC))
        val document = File(dated.import("report.txt", "report".toByteArray()).path)
        val image = File(dated.import("image.png", byteArrayOf(1), image = true).path)
        for (file in listOf(document, image)) assertTrue(file.setLastModified(uploadedAt.toEpochMilli()))
        val thirtyDays = uploadedAt.plus(Duration.ofDays(30))
        assertTrue(dated.cleanUploads(thirtyDays) { true })
        assertTrue(document.exists())
        assertTrue(image.exists())
        assertTrue(dated.cleanUploads(thirtyDays.plusSeconds(1)) { true })
        assertFalse(document.exists())
        assertTrue(image.exists())
        val sixtyDays = uploadedAt.plus(Duration.ofDays(60))
        assertTrue(dated.cleanUploads(sixtyDays) { true })
        assertTrue(image.exists())
        assertTrue(dated.cleanUploads(sixtyDays.plusSeconds(1)) { true })
        assertFalse(image.exists())
    }

    @Test fun `native tools remain deferred and recheck revocation before delivery`() = runBlocking {
        val file = files.write("outputs/a.txt", "create", "old")
        var enabled = true
        var deliveries = 0
        val tools = workspaceFileTools(files, { enabled }) { path, version, _ ->
            val output = java.io.ByteArrayOutputStream()
            val metadata = files.copyVersioned(path, version, output)
            assertEquals(file.version, metadata.version)
            assertEquals("old", output.toString(Charsets.UTF_8.name()))
            deliveries++
            ToolResultEnvelope.success()
        }
        val registry = ToolRegistry(tools)
        assertEquals(setOf("tool_search"), ToolDiscovery(registry).schemas().map(ToolDiscovery::schemaName).toSet())
        val arguments = """{"path":"outputs/a.txt","version":"${file.version}"}"""
        assertEquals("ok", registry.execute("deliver_file", arguments, context).status)
        enabled = false
        assertEquals("PERMISSION_DENIED", registry.execute("deliver_file", arguments, context).code)
        assertEquals(1, deliveries)
        enabled = true
        assertEquals("INVALID_ARGS", registry.execute("read_file",
            """{"path":"outputs/a.txt","max_bytes":32769}""", context).code)
    }

    @Test fun `symlinks cannot escape read or write boundaries`() = runBlocking {
        val target = File(directory, "sensitive.txt").apply { writeText("private") }
        val link = File(root, "outputs/link.txt")
        try {
            Files.createSymbolicLink(link.toPath(), target.toPath().toAbsolutePath())
        } catch (_: java.nio.file.FileSystemException) {
            // Windows without developer-mode symlink rights cannot create this fixture.
            org.junit.Assume.assumeTrue("Symlink creation requires host permission", false)
        }
        expect(FileFailure.ACCESS_DENIED) { files.read(link.absolutePath) }
        expect(FileFailure.ACCESS_DENIED) { files.write(link.absolutePath, "create", "replacement") }
        assertEquals("private", target.readText())
    }

    private suspend fun expect(failure: FileFailure, action: suspend () -> Any?) {
        try { action(); fail("Expected $failure") }
        catch (error: WorkspaceException) { assertEquals(failure, error.failure) }
    }
}
