package com.example.mochi_pet.core.files

import com.example.mochi_pet.core.agent.tool.AgentTool
import com.example.mochi_pet.core.agent.tool.ToolErrorCode
import com.example.mochi_pet.core.agent.tool.ToolExecutionContext
import com.example.mochi_pet.core.agent.tool.ToolInputException
import com.example.mochi_pet.core.agent.tool.ToolResultEnvelope
import com.example.mochi_pet.core.lab.LabLimit
import com.example.mochi_pet.core.resources.AgentResources
import java.io.IOException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.put

fun workspaceFileTools(
    files: WorkspaceFiles,
    enabled: suspend (String) -> Boolean,
    onMiniAppWrite: ((String) -> Unit)? = null,
    deliver: suspend (String, String, String?) -> ToolResultEnvelope,
): List<AgentTool> = FILE_TOOL_NAMES.map { name ->
    object : AgentTool {
        override val name = name
        override val schema get() = AgentResources.toolDefinition(name)

        override suspend fun execute(arguments: JsonObject, context: ToolExecutionContext): ToolResultEnvelope {
            try {
                if (!enabled(name)) throw WorkspaceException(FileFailure.ACCESS_DENIED)
                files.initialize()
                val allowed = when (name) {
                    "list_files" -> setOf("path", "offset", "limit")
                    "search_files" -> setOf("path", "query", "contents", "offset", "limit")
                    "read_file" -> setOf("path", "offset", "max_bytes", "version")
                    "write_file" -> setOf("path", "mode", "text", "version", "old_text", "new_text", "miniapp_id")
                    else -> setOf("path", "version", "connection_id")
                }
                if (arguments.keys.any { it !in allowed }) throw ToolInputException("Unexpected file tool fields")
                val path = arguments.text("path") ?: if (name in setOf("list_files", "search_files")) "."
                    else throw ToolInputException("path is required")
                val result = when (name) {
                    "list_files", "search_files" -> {
                        val offset = arguments.integer("offset", 0)
                        val limit = arguments.integer("limit", 50)
                        val listing = if (name == "list_files") files.list(path, offset, limit)
                            else files.search(path, arguments.text("query") ?: throw ToolInputException("query is required"),
                                arguments.boolean("contents"), offset, limit)
                        ToolResultEnvelope.success(buildJsonObject {
                            put("workspace", files.root.absolutePath)
                            put("entries", buildJsonArray {
                                listing.entries.forEach { entry ->
                                    add(buildJsonObject {
                                        put("path", entry.path); put("name", entry.name)
                                        put("directory", entry.directory); put("size", entry.size)
                                    })
                                }
                            })
                            put("next_offset", listing.nextOffset?.let(::JsonPrimitive) ?: JsonNull)
                        })
                    }
                    "read_file" -> {
                        val page = files.read(path, arguments.integer("offset", 0),
                            arguments.integer("max_bytes", 8192), arguments.text("version"))
                        ToolResultEnvelope.success(buildJsonObject {
                            put("file", Json.encodeToJsonElement(WorkspaceFile.serializer(), page.file))
                            put("text", page.text); put("offset", page.offset)
                            put("previous_offset", page.previousOffset?.let(::JsonPrimitive) ?: JsonNull)
                            put("next_offset", page.nextOffset?.let(::JsonPrimitive) ?: JsonNull)
                        })
                    }
                    "write_file" -> {
                        val appId = arguments.text("miniapp_id")
                        if (appId != null && onMiniAppWrite == null) throw WorkspaceException(FileFailure.ACCESS_DENIED)
                        val file = files.write(path, arguments.text("mode") ?: throw ToolInputException("mode is required"),
                            arguments.text("text"), arguments.text("version"), arguments.text("old_text"),
                            arguments.text("new_text"), appId, authorized = { enabled(name) })
                        if (appId != null) onMiniAppWrite?.invoke(appId)
                        ToolResultEnvelope.success(Json.encodeToJsonElement(WorkspaceFile.serializer(), file))
                    }
                    else -> {
                        val version = arguments.text("version") ?: throw ToolInputException("version is required")
                        if (!enabled(name)) throw WorkspaceException(FileFailure.ACCESS_DENIED)
                        currentCoroutineContext().ensureActive()
                        deliver(path, version, arguments.text("connection_id"))
                    }
                }
                if (!enabled(name)) throw WorkspaceException(FileFailure.ACCESS_DENIED)
                currentCoroutineContext().ensureActive()
                return result
            } catch (error: CancellationException) {
                throw error
            } catch (error: WorkspaceException) {
                return ToolResultEnvelope.error(when (error.failure) {
                    FileFailure.ACCESS_DENIED -> ToolErrorCode.PERMISSION_DENIED
                    FileFailure.NOT_FOUND -> ToolErrorCode.NOT_FOUND
                    FileFailure.STALE_VERSION -> ToolErrorCode.STALE_REF
                    FileFailure.AMBIGUOUS_EDIT -> ToolErrorCode.CONFLICT
                    FileFailure.IO_ERROR -> ToolErrorCode.PROVIDER_ERROR
                    else -> ToolErrorCode.INVALID_ARGS
                }, error.failure.name)
            } catch (_: SecurityException) {
                return ToolResultEnvelope.error(ToolErrorCode.PERMISSION_DENIED, FileFailure.ACCESS_DENIED.name)
            } catch (_: IOException) {
                return ToolResultEnvelope.error(ToolErrorCode.PROVIDER_ERROR, FileFailure.IO_ERROR.name)
            } catch (limit: LabLimit) {
                return ToolResultEnvelope.error(ToolErrorCode.CONFLICT, limit.reason)
            } catch (error: IllegalArgumentException) {
                return ToolResultEnvelope.error(ToolErrorCode.INVALID_ARGS, error.message ?: "Invalid file arguments")
            }
        }
    }
}

private fun JsonObject.text(name: String): String? {
    if (name !in this) return null
    return (get(name) as? JsonPrimitive)?.takeIf { it.isString }?.content
        ?: throw ToolInputException("$name must be a string")
}

private fun JsonObject.integer(name: String, default: Int): Int {
    if (name !in this) return default
    return (get(name) as? JsonPrimitive)?.takeUnless { it.isString }?.intOrNull
        ?: throw ToolInputException("$name must be an integer")
}

private fun JsonObject.boolean(name: String): Boolean {
    if (name !in this) return false
    return (get(name) as? JsonPrimitive)?.takeUnless { it.isString }?.booleanOrNull
        ?: throw ToolInputException("$name must be a boolean")
}
