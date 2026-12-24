package com.example.mochi_pet.core.extensions

import com.example.mochi_extension.ExtensionAttachmentDescriptor
import com.example.mochi_pet.core.agent.tool.*
import com.example.mochi_pet.core.files.WorkspaceFiles
import com.example.mochi_pet.core.model.MochiSurface
import java.io.ByteArrayInputStream
import java.io.File
import java.io.InputStream
import java.security.MessageDigest
import java.time.LocalDate
import java.util.UUID
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.*
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class WorkBuddyFileToolTest {
    @get:Rule val temporary = TemporaryFolder()
    private val context = ToolExecutionContext(LocalDate.now(), MochiSurface.Conversation)
    private val bytes = "Task report\n".toByteArray()
    private val transferId = UUID.randomUUID().toString()
    private var name = "report.txt"
    private var hash = digest(bytes)
    private var authorized = true
    private var closed = false
    private var revokeAtEnd = false
    private var cancelRead = false
    private var expectedBytes = bytes.size
    private var transfers = 0
    private val delegate = object : AgentTool {
        override val name = "workbuddy_files"
        override val schema = JsonObject(emptyMap())
        override suspend fun execute(arguments: JsonObject, context: ToolExecutionContext): ToolResultEnvelope {
            transfers++
            return ToolResultEnvelope.success(buildJsonObject {
                put("state", "staged"); put("transfer_id", transferId)
                put("name", this@WorkBuddyFileToolTest.name); put("bytes", expectedBytes)
                put("sha256", hash); put("expires_at", System.currentTimeMillis() + 60_000)
            })
        }
    }
    private val client = object : MochiExtensionClient {
        override val attachmentEvents = emptyFlow<ExtensionImageAttachment>()
        override suspend fun snapshot() = MochiExtensionSnapshot()
        override fun agentTool(definition: com.example.mochi_extension.ExtensionToolDefinition, scope: ExtensionToolScope) = delegate
        override suspend fun disconnect() = Unit
        override suspend fun openAttachment(descriptor: ExtensionAttachmentDescriptor): OpenedExtensionAttachment =
            error("Must not use image attachment contract")
        override suspend fun openFile(fileId: String, connectionRevision: String): InputStream {
            assertEquals(transferId, fileId)
            assertEquals("revision", connectionRevision)
            return object : ByteArrayInputStream(bytes) {
                override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
                    if (cancelRead) throw CancellationException("Transfer cancelled")
                    val count = super.read(buffer, offset, length)
                    if (count < 0 && revokeAtEnd) authorized = false
                    return count
                }
                override fun close() { closed = true; super.close() }
            }
        }
    }
    private fun tool(workspace: WorkspaceFiles) = WorkBuddyFileTool(delegate, client, workspace, "revision") { authorized }
    private val args = buildJsonObject {
        put("action", "download"); put("conversation_id", "task"); put("artifact_id", "file")
    }

    @Test fun `download atomically saves originals and returns real workspace directory and path`() = runBlocking {
        val root = temporary.newFolder("workspace")
        val workspace = WorkspaceFiles(root).also { it.initialize() }
        val result = tool(workspace).execute(args, context)
        assertEquals("ok", result.status)
        val data = result.data!!.jsonObject
        assertEquals("saved", data.getValue("state").jsonPrimitive.content)
        val path = data.getValue("path").jsonPrimitive.content
        assertEquals(File(path).parent, data.getValue("directory").jsonPrimitive.content)
        assertTrue(File(path).canonicalPath.startsWith(File(root, "workbuddy_ws").canonicalPath + File.separator))
        assertArrayEquals(bytes, File(path).readBytes())
        assertEquals("Task report\n", workspace.read(path).text)
        assertFalse("transfer_id" in data)
        assertTrue(closed)
        val again = tool(workspace).execute(args, context).data!!.jsonObject.getValue("path").jsonPrimitive.content
        assertNotEquals(path, again)
        assertTrue(File(path).isFile)
    }

    @Test fun `hash mismatch and revoked import leave no partial workspace files`() = runBlocking {
        val root = temporary.newFolder("workspace")
        val workspace = WorkspaceFiles(root).also { it.initialize() }
        hash = "0".repeat(64)
        assertEquals("error", tool(workspace).execute(args, context).status)
        assertTrue(root.walkTopDown().none { it.isFile })
        assertTrue(closed)
        hash = digest(bytes)
        revokeAtEnd = true
        assertEquals("error", tool(workspace).execute(args, context).status)
        assertTrue(root.walkTopDown().none { it.isFile })
        assertEquals(2, transfers)
        assertTrue(temporary.root.listFiles()!!.none { it.name.startsWith(".mochi-import-") })
    }

    @Test fun `rejects untrusted filename without opening a file stream`() = runBlocking {
        val root = temporary.newFolder("workspace")
        val workspace = WorkspaceFiles(root).also { it.initialize() }
        name = "../outside.txt"
        assertEquals("error", tool(workspace).execute(args, context).status)
        assertFalse(closed)
        assertFalse(File(temporary.root, "outside.txt").exists())
        assertTrue(root.walkTopDown().none { it.isFile })
    }

    @Test fun `length mismatch and cancellation close streams and discard staging`() = runBlocking {
        val root = temporary.newFolder("workspace")
        val workspace = WorkspaceFiles(root).also { it.initialize() }
        for (length in listOf(bytes.size - 1, bytes.size + 1)) {
            expectedBytes = length
            closed = false
            assertEquals("error", tool(workspace).execute(args, context).status)
            assertTrue(closed)
        }
        expectedBytes = bytes.size
        closed = false
        cancelRead = true
        assertTrue(runCatching { tool(workspace).execute(args, context) }.exceptionOrNull() is CancellationException)
        assertTrue(closed)
        assertEquals(3, transfers)
        assertTrue(root.walkTopDown().none { it.isFile })
        assertTrue(temporary.root.listFiles()!!.none { it.name.startsWith(".mochi-import-") })
    }

    private fun digest(value: ByteArray) = MessageDigest.getInstance("SHA-256").digest(value).joinToString("") { "%02x".format(it) }
}
