package com.example.mochi_pet.core.extensions

import com.example.mochi_extension.ExtensionFileTransfer
import com.example.mochi_pet.core.agent.tool.*
import com.example.mochi_pet.core.files.WorkspaceFiles
import java.io.File
import java.security.MessageDigest
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.serialization.json.*

internal class WorkBuddyFileTool(
    private val delegate: AgentTool,
    private val client: MochiExtensionClient,
    private val workspace: WorkspaceFiles?,
    private val connection: String,
    private val authorized: suspend () -> Boolean,
) : AgentTool by delegate {
    override suspend fun execute(arguments: JsonObject, context: ToolExecutionContext): ToolResultEnvelope {
        val action = (arguments["action"] as? JsonPrimitive)?.content
        if (action !in setOf("list", "read", "download")) {
            return ToolResultEnvelope.error(ToolErrorCode.INVALID_ARGS, "Unknown WorkBuddy file action.")
        }
        if (action == "download" && workspace == null) {
            return ToolResultEnvelope.error(ToolErrorCode.PERMISSION_DENIED, "Workspace file import is unavailable.")
        }
        val result = delegate.execute(arguments, context)
        if (action != "download" || result.status != "ok") return result
        try {
            val data = result.data!!.jsonObject
            fun text(key: String) = data.getValue(key).jsonPrimitive.let { check(it.isString); it.content }
            check(text("state") == "staged")
            val id = text("transfer_id")
            check(ExtensionFileTransfer.validId(id))
            val expectedBytes = data.getValue("bytes").jsonPrimitive.long
            check(expectedBytes in 0..ExtensionFileTransfer.MAX_BYTES)
            check(data.getValue("expires_at").jsonPrimitive.long > System.currentTimeMillis())
            val expectedHash = text("sha256")
            check(expectedHash.matches(Regex("[a-f0-9]{64}")))
            check(authorized())
            val saved = workspace!!.importWorkBuddyFile(text("name"), authorized) { output ->
                client.openFile(id, connection).use { input ->
                    val hash = MessageDigest.getInstance("SHA-256")
                    val buffer = ByteArray(32 * 1024)
                    var size = 0L
                    while (true) {
                        currentCoroutineContext().ensureActive()
                        val count = input.read(buffer)
                        if (count < 0) break
                        size += count
                        check(size <= expectedBytes)
                        hash.update(buffer, 0, count)
                        output.write(buffer, 0, count)
                    }
                    check(size == expectedBytes && hash.digest().joinToString("") { "%02x".format(it) } == expectedHash)
                }
            }
            return ToolResultEnvelope.success(buildJsonObject {
                put("state", "saved"); put("path", saved.path); put("directory", File(saved.path).parent)
                put("name", saved.name); put("bytes", saved.size); put("mime_type", saved.mime); put("version", saved.version)
            })
        } catch (cancelled: CancellationException) { throw cancelled
        } catch (_: Exception) {
            return ToolResultEnvelope.error(ToolErrorCode.PROVIDER_ERROR,
                "File was not saved to Workspace. The remote upload/share may already exist; do not automatically retry.")
        }
    }
}
