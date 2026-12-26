package com.example.mochi_pet.core.lab

import java.io.File
import java.nio.file.Files
import java.util.UUID
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test

class MiniAppStoreTest {
    private val directory = File("build/lab-test-${UUID.randomUUID()}")
    private val root = File(directory, "workspace/miniapp")
    private val privateRoot = File(directory, "lab")
    private val store = MiniAppStore(root, privateRoot)

    @After fun cleanup() { directory.deleteRecursively() }

    private fun write(path: String, text: String, target: MiniAppStore = store) {
        val file = File(root, path)
        target.writeDraft(file, text.encodeToByteArray())
    }

    private suspend fun install(id: String): String {
        write("$id/index.html", "<p>first</p>")
        val version = store.preview(id).revision
        store.accept(id, version)
        return version
    }

    @Test fun `unfinished drafts share the thirty app limit and deletion frees a slot`() = runBlocking {
        repeat(30) { write("app$it/index.html", "draft") }
        val reopened = MiniAppStore(root, privateRoot)
        assertEquals(30, reopened.apps.value.size)
        assertThrows(LabLimit::class.java) { write("another/index.html", "new", reopened) }
        assertFalse(File(root, "another").exists())
        write("app0/index.html", "changed", reopened)
        reopened.preview("app0")
        reopened.delete("app1")
        write("another/index.html", "new", reopened)
        assertEquals(30, reopened.apps.value.size)
    }

    @Test fun `thirty MiB draft counts data but not previous revisions`() = runBlocking {
        install("water")
        val chunk = ByteArray(1024 * 1024)
        repeat(29) { store.writeDraft(File(root, "water/assets/$it.png"), chunk) }
        store.writeDraft(File(root, "water/index.html"), chunk)
        assertThrows(LabLimit::class.java) { write("water/data/value.json", "1") }
        store.writeDraft(File(root, "water/index.html"), chunk.copyOf(chunk.size - 1))
        write("water/data/value.json", "1")
        assertEquals("1", store.readData("water", "value.json"))
    }

    @Test fun `full Lab still allows switching to an app with a longer id and deleting it`() = runBlocking {
        install("longer")
        install("x")
        val filler = File(privateRoot, "other")
        java.io.RandomAccessFile(filler, "rw").use {
            it.setLength(300L * 1024 * 1024 - root.storedBytes() - privateRoot.storedBytes())
        }
        store.select("longer")
        assertEquals("longer", store.selectedId.value)
        store.delete("longer")
        assertEquals("x", store.selectedId.value)
    }

    @Test fun `total limit checks preview state icon refresh and rollback before replacing anything`() = runBlocking {
        install("water")
        write("water/index.html", "v2")
        val current = store.preview("water").revision
        store.accept("water", current)
        store.writeState("water", "key", "1")
        val folder = store.installation("water")
        store.refresh(folder, "old")
        val expected = File(root, "water").storedBytes() + File(privateRoot, folder).storedBytes()
        assertEquals(expected, store.deletionBytes("water"))
        val filler = File(privateRoot, "other")
        java.io.RandomAccessFile(filler, "rw").use {
            it.setLength(300L * 1024 * 1024 - root.storedBytes() - privateRoot.storedBytes() - 1)
        }
        write("water/index.html", "v3!")
        assertThrows(LabLimit::class.java) { write("water/index.html", "more") }
        assertThrows(LabLimit::class.java) { runBlocking { store.preview("water") } }
        assertThrows(LabLimit::class.java) { runBlocking { store.rollback("water") } }
        assertThrows(LabLimit::class.java) { store.writeState("water", "key", "123") }
        assertThrows(LabLimit::class.java) { runBlocking {
            store.rename("water", "Title", "W", IconChange.Replace(byteArrayOf(1)))
        } }
        store.refresh(folder, "new larger response")
        assertEquals("""{"text":"old"}""", store.readData("water", "latest.json"))
        assertEquals("1", store.readState("water", "key"))
        assertEquals("v3!", File(root, "water/index.html").readText())
        assertEquals(current, store.apps.value.single().revision)
        write("water/index.html", "v")
        store.delete("water")
        assertTrue(store.apps.value.isEmpty())
    }

    @Test fun `linked updates survive restart but cannot reach a reused ID`() = runBlocking {
        install("water")
        val owner = store.installation("water")
        store.linkSchedule(owner, "daily")
        val reopened = MiniAppStore(root, privateRoot)
        assertEquals(owner, reopened.scheduleOwner("daily"))
        reopened.refresh(owner, "first")
        val updated = reopened.apps.value.single()
        reopened.refresh(owner, "first")
        assertEquals(updated.dataVersion, reopened.apps.value.single().dataVersion)
        reopened.refresh(owner, null)
        assertNotNull(reopened.apps.value.single().error)
        assertEquals("""{"text":"first"}""", reopened.readData("water", "latest.json"))
        reopened.delete("water")
        write("water/index.html", "<p>new</p>", reopened)
        reopened.preview("water")
        reopened.refresh(owner, "late")
        assertNull(reopened.readData("water", "latest.json"))
        assertNull(reopened.scheduleOwner("daily"))
    }

    @Test fun `navigation snapshots complete drafts and only matching preview can publish`() = runBlocking {
        val first = install("water")
        store.writeState("water", "amount", "1250", first)
        write("water/index.html", """<script src="main.js"></script><link rel="stylesheet" href="./style.css">""")
        write("water/style.css", "body { color: red }")
        assertThrows(IllegalArgumentException::class.java) { runBlocking { store.preview("water") } }
        assertEquals(first, store.apps.value.single().revision)
        assertNotNull(store.apps.value.single().error)
        assertEquals("<p>first</p>", store.resource("water", first, "index.html")?.decodeToString())
        write("water/main.js", "let amount = 1")
        val draft = store.preview("water")
        write("water/main.js", "let amount = 2")
        assertEquals("let amount = 1", store.resource("water", draft.revision, "main.js")?.decodeToString())
        val replacement = store.preview("water")
        store.accept("water", draft.revision)
        assertEquals(replacement, store.apps.value.single())
        store.writeState("water", "amount", "0", replacement.revision)
        assertEquals("0", store.readState("water", "amount"))
        store.reject("water", replacement.revision, "runtime")
        assertEquals("1250", store.readState("water", "amount"))
        assertEquals(first, store.apps.value.single().revision)
        assertEquals("runtime", store.apps.value.single().error)
        assertNull(store.resource("water", replacement.revision, "main.js"))
    }

    @Test fun `entries and closed data updates survive restart rollback and native changes`() = runBlocking {
        val first = install("water")
        store.writeState("water", "amount", "1250")
        write("water/app.json", """{"title":"Drinks","icon":"🥤"}""")
        write("water/index.html", "second")
        val draft = store.preview("water")
        assertEquals("Drinks", draft.title)
        store.accept("water", draft.revision)
        assertFalse(store.preview("water").preview)
        install("second")
        store.rename("water", "Hydrate", "💧")
        store.setRailVisible(false)
        store.move("water", 1)
        write("water/data/prices.json", """{"price":3}""")
        val reopened = MiniAppStore(root, privateRoot)
        assertEquals("second", reopened.selectedId.value)
        assertFalse(reopened.railVisible.value)
        assertEquals("Hydrate", reopened.apps.value.last().title)
        assertTrue(reopened.apps.value.last().dataVersion > 0)
        assertTrue(reopened.apps.value.last().updatedAt > 0)
        reopened.rollback("water")
        assertEquals(first, reopened.apps.value.last().revision)
        assertEquals("<p>first</p>", File(root, "water/index.html").readText())
        assertEquals("""{"price":3}""", reopened.readData("water", "prices.json"))
        assertEquals("1250", reopened.readState("water", "amount"))
        assertNull(reopened.readState("second", "amount"))
        assertNull(reopened.readData("second", "../water/data/prices.json"))
        assertNull(reopened.resource("second", first, "index.html"))
    }

    @Test fun `private icon survives updates rollback and rename and is removed on replacement or reset`() = runBlocking {
        install("water")
        val first = byteArrayOf(1, 2, 3)
        store.rename("water", "Water", "W", IconChange.Replace(first))
        val file = requireNotNull(store.apps.value.single().iconFile)
        assertTrue(file.toPath().startsWith(privateRoot.absoluteFile.toPath()))
        write("water/index.html", "updated")
        store.accept("water", store.preview("water").revision)
        val reopened = MiniAppStore(root, privateRoot)
        reopened.rollback("water")
        reopened.rename("water", "Drinks", "D")
        assertArrayEquals(first, reopened.apps.value.single().iconFile!!.readBytes())
        reopened.rename("water", "Drinks", "D", IconChange.Replace(byteArrayOf(4)))
        assertFalse(file.exists())
        val replacement = requireNotNull(reopened.apps.value.single().iconFile)
        reopened.rename("water", "Drinks", "D", IconChange.Remove)
        assertFalse(replacement.exists())
        assertNull(MiniAppStore(root, privateRoot).apps.value.single().iconFile)
    }

    @Test fun `delete unlinks first and recreating same ID never inherits entries`() = runBlocking {
        install("water")
        store.writeState("water", "key", "true")
        val removed = mutableListOf<String>()
        val reopened = MiniAppStore(root, privateRoot) {
            assertTrue(File(root, "$it/index.html").exists())
            removed += it
        }
        reopened.delete("water")
        assertEquals(listOf("water"), removed)
        assertNull(reopened.selectedId.value)
        assertFalse(File(root, "water").exists())
        write("water/index.html", "new", reopened)
        reopened.preview("water")
        assertNull(reopened.readState("water", "key"))
    }

    @Test fun `invalid paths literals and quota failures leave prior data intact`() = runBlocking {
        val version = install("water")
        listOf("water/../second/index.html", "water/storage.json", "water/data/index.html", "water/assets/../x.js",
            "water/assets/evil.html", "water/index.js", "../escape/index.html").forEach {
            assertThrows(IllegalArgumentException::class.java) { write(it, "1") }
        }
        store.writeState("water", "k", "42")
        listOf("notjson", "[", "\"${"x".repeat(65536)}\"").forEach {
            assertThrows(IllegalArgumentException::class.java) { store.writeState("water", "k", it) }
        }
        assertEquals("42", store.readState("water", "k"))
        write("water/data/source.json", "[1]")
        assertThrows(IllegalArgumentException::class.java) { write("water/data/source.json", "{") }
        assertEquals("[1]", store.readData("water", "source.json"))
        assertNull(store.resource("water", version, "data/source.json"))
        assertNull(store.resource("water", version, "../state.json"))
    }

    @Test fun `links inside drafts are not followed`() = runBlocking {
        install("water")
        val link = File(root, "water/data").toPath()
        assumeTrue(runCatching { Files.createSymbolicLink(link, privateRoot.absoluteFile.toPath()) }.isSuccess)
        try {
            assertNull(store.readData("water", "catalog.json"))
            assertThrows(IllegalArgumentException::class.java) { write("water/data/catalog.json", "{}") }
            assertThrows(IllegalArgumentException::class.java) { runBlocking { store.preview("water") } }
        } finally {
            Files.delete(link)
        }
        Unit
    }
}
