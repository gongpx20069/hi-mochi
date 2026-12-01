package com.example.mochi_pet.core.memory

import com.example.mochi_pet.core.resources.AgentResources
import com.example.mochi_pet.core.agent.tool.AgentTool
import com.example.mochi_pet.core.agent.tool.ToolErrorCode
import com.example.mochi_pet.core.agent.tool.ToolExecutionContext
import com.example.mochi_pet.core.agent.tool.ToolInputException
import com.example.mochi_pet.core.agent.tool.ToolResultEnvelope
import java.time.DateTimeException
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.decodeFromJsonElement
import kotlinx.serialization.json.encodeToJsonElement
import kotlinx.serialization.json.jsonObject

const val RECALL_MEMORY_TOOL = "recall_memory"
const val MEMORY_RECALL_SKILL = "builtin:memory-recall"

class RecallMemoryTool(private val store: MemoryRecallStore) : AgentTool {
    override val name = RECALL_MEMORY_TOOL
    override val schema = AgentResources.toolDefinition(name)

    override suspend fun execute(arguments: JsonObject, context: ToolExecutionContext): ToolResultEnvelope {
        val access = store.access()
        if (!access.enabled) return denied()
        val result = try {
            val request = Json.decodeFromJsonElement<RecallRequest>(arguments)
            require(request.offset in 0..2_000_000) { "Invalid offset" }
            when (request.operation) {
                "search" -> {
                    require(arguments.keys.none { it in setOf("ref", "neighbors") }) { "ref/neighbors are read-only arguments" }
                    require(request.source in setOf("journals", "conversations")) { "Invalid source" }
                    require(request.query.length <= 200 && request.limit in 1..10 && request.offset <= MAX_RECALL_SEARCH_OFFSET) { "Invalid search size" }
                    require(request.query.isNotBlank() || (request.start != null && request.end != null)) { "Supply keywords or both date bounds" }
                    require(listOfNotNull(request.start, request.end).all { it.length in 10..40 }) { "Invalid date bounds" }
                    store.search(request)
                }
                "read" -> {
                    require(arguments.keys.all { it in setOf("operation", "ref", "offset", "neighbors") }) { "Unexpected read argument" }
                    require(request.ref != null && request.ref.length in 1..160 && request.neighbors in 0..1) { "Invalid read reference/context" }
                    store.read(request)
                }
                else -> throw IllegalArgumentException("operation must be search or read")
            }
        } catch (_: SerializationException) {
            throw ToolInputException("Invalid recall_memory arguments")
        } catch (_: DateTimeException) {
            throw ToolInputException("Use valid dates or datetimes with an explicit UTC offset")
        } catch (error: RecallUnavailable) {
            return ToolResultEnvelope.error(if (error.changed) ToolErrorCode.CONFLICT else ToolErrorCode.NOT_FOUND,
                "Saved record is unavailable or changed. Search again.")
        } catch (error: IllegalArgumentException) {
            throw ToolInputException(error.message ?: "Invalid recall request")
        }
        currentCoroutineContext().ensureActive()
        if (store.access() != access) return denied()
        return ToolResultEnvelope.success(Json.encodeToJsonElement(result).jsonObject)
    }

    private fun denied() = ToolResultEnvelope.error(ToolErrorCode.PERMISSION_DENIED,
        "Memory recall is managed by Daily journal in Settings. It is off or changed during this request.")
}
