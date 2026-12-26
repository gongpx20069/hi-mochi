package com.example.mochi_pet.core.agent.tool

import com.example.mochi_pet.core.database.PlannerNotFoundException
import com.example.mochi_pet.core.schedule.AgentScheduleNotFoundException
import com.example.mochi_pet.core.model.MochiSurface
import java.time.DateTimeException
import java.time.LocalDate
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.serialization.Serializable
import kotlinx.serialization.Transient
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

@Serializable
data class ToolResultEnvelope(
    val status: String,
    val code: String? = null,
    val message: String? = null,
    val data: JsonElement? = null,
    @Transient
    val modelImages: List<ModelImageAttachment> = emptyList(),
    val reason: ToolErrorReason? = null,
    @Transient val snapshotAppId: String? = null,
) {
    companion object {
        fun success(
            data: JsonElement? = null,
            modelImages: List<ModelImageAttachment> = emptyList(),
            snapshotAppId: String? = null,
        ): ToolResultEnvelope =
            ToolResultEnvelope(
                status = "ok",
                data = data,
                modelImages = modelImages,
                snapshotAppId = snapshotAppId,
            )

        fun error(
            code: ToolErrorCode,
            message: String,
            reason: ToolErrorReason? = null,
        ): ToolResultEnvelope =
            ToolResultEnvelope(
                status = "error",
                code = code.name,
                message = message,
                reason = reason,
            )
    }

}

data class ModelImageAttachment(
    val mimeType: String,
    val bytes: ByteArray,
)

class ModelImageRelay {
    private var image: ModelImageAttachment? = null
    private var handedToSubagent = false
    var ambiguous = false
        private set

    @Synchronized
    fun invalidateForMultipleImages() {
        ambiguous = true
        image = null
    }

    @Synchronized
    fun offer(candidate: ModelImageAttachment) {
        if (!ambiguous && !handedToSubagent && image == null) {
            image = candidate
        }
    }

    @Synchronized
    fun takeForSubagent(): ModelImageAttachment? {
        if (handedToSubagent) {
            return null
        }
        val available = image ?: return null
        handedToSubagent = true
        image = null
        return available
    }
}

enum class ToolErrorCode {
    INVALID_ARGS,
    UNKNOWN_TOOL,
    NOT_FOUND,
    STALE_REF,
    CONFLICT,
    PERMISSION_DENIED,
    CANCELLED,
    PROVIDER_ERROR,
    TIMEOUT,
    INTERNAL_ERROR,
}

@Serializable
enum class ToolErrorReason(val code: ToolErrorCode) {
    BROWSER_INVALID_ARGUMENTS(ToolErrorCode.INVALID_ARGS),
    BROWSER_INVALID_URL(ToolErrorCode.INVALID_ARGS),
    BROWSER_INVALID_MODE(ToolErrorCode.INVALID_ARGS),
    BROWSER_INVALID_SCROLL_DIRECTION(ToolErrorCode.INVALID_ARGS),
    BROWSER_INVALID_SCROLL_AMOUNT(ToolErrorCode.INVALID_ARGS),
    BROWSER_INVALID_REFERENCE(ToolErrorCode.INVALID_ARGS),
    BROWSER_PENDING_OBSERVATION(ToolErrorCode.CONFLICT),
    BROWSER_MODE_CHANGE_LIMIT(ToolErrorCode.CONFLICT),
    BROWSER_MODE_LOCKED(ToolErrorCode.CONFLICT),
    BROWSER_RELOAD_BLOCKED(ToolErrorCode.CONFLICT),
    BROWSER_HISTORY_CHANGED(ToolErrorCode.CONFLICT),
    BROWSER_SESSION_ENDED(ToolErrorCode.CONFLICT),
    BROWSER_STATE_CONFLICT(ToolErrorCode.CONFLICT),
    BROWSER_FORM_RESUBMISSION_BLOCKED(ToolErrorCode.CONFLICT),
    BROWSER_STALE_REFERENCE(ToolErrorCode.STALE_REF),
    BROWSER_URL_BLOCKED(ToolErrorCode.PERMISSION_DENIED),
    BROWSER_NAVIGATION_FAILED(ToolErrorCode.PROVIDER_ERROR),
    BROWSER_PAGE_UNREADABLE(ToolErrorCode.PROVIDER_ERROR),
    BROWSER_RENDERER_STOPPED(ToolErrorCode.PROVIDER_ERROR),
}

data class ToolExecutionContext(
    val currentDate: LocalDate,
    val currentSurface: MochiSurface,
    val modelImageInputAllowed: Boolean = false,
    val modelImageRelay: ModelImageRelay = ModelImageRelay(),
    val toolDirectory: ToolDirectorySnapshot? = null,
    val cardEvidence: List<com.example.mochi_pet.core.presentation.CardToolEvidence> = emptyList(),
    // Opaque active profile identity, never a model argument or result.
    val appVisionProvider: String? = null,
)

data class ToolDirectorySnapshot(
    val descriptions: Map<String, String>,
    val suppliedNames: Set<String>,
)

class ToolInputException(message: String) : IllegalArgumentException(message)

interface AgentTool {
    val name: String
    val schema: JsonObject

    suspend fun execute(
        arguments: JsonObject,
        context: ToolExecutionContext,
    ): ToolResultEnvelope
}

class ToolRegistry(
    tools: List<AgentTool>,
    private val availableNames: (suspend (Set<String>) -> Set<String>)? = null,
    val prepareSchema: suspend (JsonObject) -> JsonObject = { it },
    val discoveryContext: suspend (String) -> JsonObject? = { null },
    private val isAvailable: suspend (String) -> Boolean = { true },
) {
    private val toolsByName: Map<String, AgentTool>

    init {
        val duplicateNames = tools.groupBy(AgentTool::name)
            .filterValues { it.size > 1 }
            .keys
        require(duplicateNames.isEmpty()) {
            "Duplicate tool names: ${duplicateNames.sorted().joinToString()}"
        }
        toolsByName = tools.associateBy(AgentTool::name)
    }

    private val sourceSchemas = toolsByName.mapValues { (_, tool) -> tool.schema }

    val schemas: List<JsonObject> = sourceSchemas.values.toList()

    val names: Set<String> = toolsByName.keys

    internal fun withTool(tool: AgentTool): ToolRegistry = ToolRegistry(
        toolsByName.values + tool,
        availableNames = { requested ->
            val existing = requested - tool.name
            (availableNames?.invoke(existing) ?: existing.filterTo(mutableSetOf()) { isAvailable(it) }) + tool.name
        },
        prepareSchema = prepareSchema,
        discoveryContext = discoveryContext,
        isAvailable = { it == tool.name || isAvailable(it) },
    )

    suspend fun availableSchemas(): List<JsonObject> {
        currentCoroutineContext().ensureActive()
        val snapshot = availableNames?.invoke(names) ?: names.filterTo(mutableSetOf()) { isAvailable(it) }
        currentCoroutineContext().ensureActive()
        return sourceSchemas.filterKeys { it in snapshot }.values.toList()
    }

    suspend fun execute(
        name: String,
        arguments: JsonObject,
        context: ToolExecutionContext,
    ): ToolResultEnvelope {
        currentCoroutineContext().ensureActive()
        val tool = toolsByName[name]
            ?: return ToolResultEnvelope.error(
                ToolErrorCode.UNKNOWN_TOOL,
                "Unknown tool: $name",
            )
        if (!isAvailable(name)) {
            return ToolResultEnvelope.error(ToolErrorCode.PERMISSION_DENIED, "Tool is disabled or unavailable: $name")
        }
        currentCoroutineContext().ensureActive()
        return try {
            tool.execute(arguments, context)
        } catch (error: com.example.mochi_pet.core.model.PlannerConflictException) {
            ToolResultEnvelope.error(ToolErrorCode.CONFLICT, requireNotNull(error.message))
        } catch (error: PlannerNotFoundException) {
            ToolResultEnvelope.error(
                ToolErrorCode.NOT_FOUND,
                error.message ?: "Planner item not found",
            )
        } catch (error: AgentScheduleNotFoundException) {
            ToolResultEnvelope.error(
                ToolErrorCode.NOT_FOUND,
                error.message ?: "Agent schedule not found",
            )
        } catch (error: ToolInputException) {
            ToolResultEnvelope.error(
                ToolErrorCode.INVALID_ARGS,
                error.message ?: "Invalid tool arguments",
            )
        } catch (error: DateTimeException) {
            ToolResultEnvelope.error(
                ToolErrorCode.INVALID_ARGS,
                error.message ?: "Invalid date or time",
            )
        } catch (error: SerializationException) {
            ToolResultEnvelope.error(
                ToolErrorCode.INVALID_ARGS,
                error.message ?: "Invalid JSON arguments",
            )
        } catch (error: IllegalArgumentException) {
            ToolResultEnvelope.error(
                ToolErrorCode.INVALID_ARGS,
                error.message ?: "Invalid tool arguments",
            )
        }
    }

    suspend fun execute(
        name: String,
        argumentsJson: String,
        context: ToolExecutionContext,
    ): ToolResultEnvelope {
        val arguments = try {
            AgentToolJson.format.parseToJsonElement(argumentsJson).jsonObject
        } catch (error: SerializationException) {
            return ToolResultEnvelope.error(
                ToolErrorCode.INVALID_ARGS,
                "Tool arguments must be a JSON object",
            )
        } catch (error: IllegalArgumentException) {
            return ToolResultEnvelope.error(
                ToolErrorCode.INVALID_ARGS,
                "Tool arguments must be a JSON object",
            )
        }
        return execute(name, arguments, context)
    }
}

object AgentToolJson {
    val format: Json = Json {
        encodeDefaults = true
        explicitNulls = false
        ignoreUnknownKeys = false
    }

    fun encode(result: ToolResultEnvelope): String =
        format.encodeToString(ToolResultEnvelope.serializer(), result)
}

fun functionToolSchema(
    name: String,
    description: String,
    properties: JsonObject,
    required: List<String>,
): JsonObject =
    buildJsonObject {
        put("type", "function")
        put(
            "function",
            buildJsonObject {
                put("name", name)
                put("description", description)
                put(
                    "parameters",
                    buildJsonObject {
                        put("type", "object")
                        put("properties", properties)
                        put(
                            "required",
                            kotlinx.serialization.json.JsonArray(
                                required.map {
                                    kotlinx.serialization.json.JsonPrimitive(it)
                                },
                            ),
                        )
                    },
                )
            },
        )
    }
