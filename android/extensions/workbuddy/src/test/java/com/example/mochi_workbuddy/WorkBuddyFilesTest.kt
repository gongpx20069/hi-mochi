package com.example.mochi_workbuddy

import java.io.RandomAccessFile
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.*
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class WorkBuddyFilesTest {
    @get:Rule val temporary = TemporaryFolder()
    private var now = 10L
    private var items = listOf(item("file"))
    private var text = "Task output"
    private val calls = mutableListOf<String>()
    private fun item(id: String) = buildJsonObject {
        put("id", id); put("title", "../report.txt"); put("mimeType", "text/plain")
        put("path", "private desktop path"); put("url", "private signed address")
    }
    private fun args(action: String, id: String = "file") = buildJsonObject {
        put("action", action); put("conversation_id", "task")
        if (action != "list") put("artifact_id", id)
    }
    private suspend fun remote(method: String, parameters: JsonArray): JsonElement {
        calls += method
        return when (method) {
            "wb:artifacts:list" -> {
                assertEquals("task", parameters.single().jsonObject.text("conversationId"))
                JsonArray(items)
            }
            "wb:artifacts:get" -> buildJsonObject { put("content", text) }
            "wb:artifacts:locate" -> buildJsonObject { put("url", "https://download.example/file?grant=fixture") }
            else -> error("Unexpected method")
        }
    }

    @Test fun `lists bounded metadata and reads text without locating or downloading`() = runBlocking {
        val files = WorkBuddyFiles(temporary.newFolder(), { _, _, _ -> error("Must not download") }) { now }
        items = (0..24).map { item("file$it") }
        val result = files.execute(args("list"), ::remote)
        assertEquals(20, result.getValue("files").jsonArray.size)
        assertEquals(20, result.getValue("next_offset").jsonPrimitive.int)
        assertFalse(result.toString().contains("private"))
        val second = files.execute(JsonObject(args("list") + ("offset" to JsonPrimitive(20))), ::remote)
        assertEquals(5, second.getValue("files").jsonArray.size)
        assertFalse(second.getValue("has_more").jsonPrimitive.boolean)
        text = "x".repeat(16_001)
        val read = files.execute(args("read", "file0"), ::remote)
        assertEquals(4000, read.text("content")!!.length)
        assertTrue(read.getValue("truncated").jsonPrimitive.boolean)
        assertFalse(calls.any { it.endsWith("locate") })
    }

    @Test fun `inline text continues without gaps and rejects changes or invalid ranges without downloading`() = runBlocking {
        val files = WorkBuddyFiles(temporary.newFolder(), { _, _, _ -> error("Must not download") })
        text = "a\uD83D\uDE00".repeat(9000)
        val first = files.execute(args("read"), ::remote)
        assertEquals(4000, first.text("content")!!.codePointCount(0, first.text("content")!!.length))
        val second = files.execute(JsonObject(args("read") + buildJsonObject {
            put("offset", first.getValue("next_offset")); put("version", first.getValue("version")); put("length", 16000)
        }), ::remote)
        assertEquals(text, first.text("content") + second.text("content"))
        assertFalse(second.getValue("has_more").jsonPrimitive.boolean)
        assertFalse("next_offset" in second)
        text = "Changed text"
        assertTrue(runCatching {
            files.execute(JsonObject(args("read") + buildJsonObject {
                put("offset", first.getValue("next_offset")); put("version", first.getValue("version"))
            }), ::remote)
        }.exceptionOrNull() is RemoteFailure)
        val count = calls.size
        for (extra in listOf(
            buildJsonObject { put("offset", 1) },
            buildJsonObject { put("length", 0) },
            buildJsonObject { put("length", 16001) },
            buildJsonObject { put("offset", -1) },
            buildJsonObject { put("version", "invalid") },
        )) assertTrue(runCatching { files.execute(JsonObject(args("read") + extra), ::remote) }.isFailure)
        assertEquals(count, calls.size)
        assertFalse(calls.any { it.endsWith("locate") })
    }

    @Test fun `requires current task membership and rejects paths and unknown fields`() = runBlocking {
        val files = WorkBuddyFiles(temporary.newFolder(), { _, _, _ -> error("Must not download") })
        assertTrue(runCatching { files.execute(args("download", "other-task-file"), ::remote) }.isFailure)
        assertEquals(listOf("wb:artifacts:list"), calls)
        calls.clear()
        assertTrue(runCatching {
            files.execute(JsonObject(args("read") + ("path" to JsonPrimitive("C:\\private"))), ::remote)
        }.isFailure)
        assertTrue(runCatching {
            files.execute(JsonObject(args("list") + ("offset" to JsonPrimitive("1"))), ::remote)
        }.isFailure)
        assertTrue(calls.isEmpty())
    }

    @Test fun `download stages original bytes for streaming and expiry revokes capability`() = runBlocking {
        val directory = temporary.newFolder()
        val raw = byteArrayOf(0, 1, 2, 127, -1)
        val files = WorkBuddyFiles(directory, { _, target, limit ->
            assertEquals(20L * 1024 * 1024, limit)
            target.writeBytes(raw)
        }) { now }
        val result = files.execute(args("download"), ::remote)
        assertEquals(listOf("wb:artifacts:list", "wb:artifacts:locate"), calls)
        assertEquals("report.txt", result.text("name"))
        assertFalse(result.toString().contains("https"))
        val id = result.text("transfer_id")!!
        files.withFile(id) { assertArrayEquals(raw, it.readBytes()) }
        now += 3_600_000
        assertTrue(runCatching { files.withFile(id) { error("Must not open expired file") } }.isFailure)
        assertTrue(directory.listFiles()!!.isEmpty())
    }

    @Test fun `failed and cancelled transfers are discarded and never retried`() = runBlocking {
        val directory = temporary.newFolder()
        val files = WorkBuddyFiles(directory, { _, target, _ ->
            target.writeText("partial")
            throw CancellationException("cancel")
        })
        assertTrue(runCatching { files.execute(args("download"), ::remote) }.exceptionOrNull() is CancellationException)
        assertEquals(1, calls.count { it.endsWith("locate") })
        assertTrue(files.prune().isEmpty())
        assertTrue(directory.listFiles()!!.isEmpty())
    }

    @Test fun `unsupported formats fail before locate and restart invalidates cached files`() = runBlocking {
        val directory = temporary.newFolder()
        val files = WorkBuddyFiles(directory, { _, target, _ -> target.writeText("report") })
        items = listOf(JsonObject(item("file") + ("title" to JsonPrimitive("report.exe"))))
        assertTrue(runCatching { files.execute(args("download"), ::remote) }.isFailure)
        assertFalse(calls.any { it.endsWith("locate") })
        items = listOf(item("file"))
        val id = files.execute(args("download"), ::remote).text("transfer_id")!!
        val restarted = WorkBuddyFiles(directory, { _, _, _ -> error("Must not download") })
        assertTrue(runCatching { restarted.withFile(id) { error("Must not open stale transfer") } }.isFailure)
        assertTrue(directory.listFiles()!!.isEmpty())
    }

    @Test fun `cache budget is checked before side effects and clear removes local files only`() = runBlocking {
        val directory = temporary.newFolder()
        val files = WorkBuddyFiles(directory, { _, target, maximum ->
            RandomAccessFile(target, "rw").use { it.setLength(maximum) }
        })
        repeat(2) { files.execute(args("download"), ::remote) }
        val count = calls.count { it.endsWith("locate") }
        assertTrue(runCatching { files.execute(args("download"), ::remote) }.isFailure)
        assertEquals(count, calls.count { it.endsWith("locate") })
        files.clear()
        assertTrue(directory.listFiles()!!.isEmpty())
        assertTrue(files.prune().isEmpty())
        assertFalse(calls.any { it.contains("delete") })
    }
}
