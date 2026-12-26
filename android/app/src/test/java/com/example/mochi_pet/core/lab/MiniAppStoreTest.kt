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
        target.beforeWrite(file, text.encodeToByteArray())
        file.writeText(text)
        target.afterWrite(file)
    }

    private suspend fun install(id: String): String {
        write("$id/index.html", "<p>first</p>")
        val version = store.preview(id).revision
        store.accept(id, version)
        return version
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
