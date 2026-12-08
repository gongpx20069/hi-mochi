package com.example.mochi_pet.core.images

import com.example.mochi_pet.core.agent.tool.AgentTool
import com.example.mochi_pet.core.agent.tool.ModelImageAttachment
import com.example.mochi_pet.core.agent.tool.ToolErrorCode
import com.example.mochi_pet.core.agent.tool.ToolExecutionContext
import com.example.mochi_pet.core.agent.tool.ToolResultEnvelope
import com.example.mochi_pet.core.resources.AgentResources
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

enum class CameraFacing { FRONT, BACK }

class CameraFailure(val code: ToolErrorCode, message: String) : Exception(message)

fun interface CameraCapture {
    suspend fun capture(facing: CameraFacing): ModelImageAttachment
}

class CameraCaptureTool(
    private val camera: CameraCapture,
    private val enabled: suspend () -> Boolean,
) : AgentTool {
    override val name = "camera_capture"
    override val schema = AgentResources.toolDefinition(name)

    override suspend fun execute(arguments: JsonObject, context: ToolExecutionContext): ToolResultEnvelope {
        val facing = (arguments["facing"] as? JsonPrimitive)?.takeIf { it.isString }?.content
        if (arguments.keys != setOf("facing") || facing !in setOf("front", "back")) {
            return ToolResultEnvelope.error(ToolErrorCode.INVALID_ARGS, "facing must be front or back.")
        }
        if (!enabled()) return ToolResultEnvelope.error(ToolErrorCode.PERMISSION_DENIED, "Camera Tool is disabled.")
        if (!context.modelImageInputAllowed) return ToolResultEnvelope.error(
            ToolErrorCode.PERMISSION_DENIED, "Image input is disabled or this request already consumed a Tool image.",
        )
        return try {
            val image = camera.capture(if (facing == "front") CameraFacing.FRONT else CameraFacing.BACK)
            if (!enabled()) return ToolResultEnvelope.error(ToolErrorCode.PERMISSION_DENIED, "Camera Tool is disabled.")
            ToolResultEnvelope.success(buildJsonObject {
                put("facing", facing)
                put("image_available", true)
            }, modelImages = listOf(image))
        } catch (error: CameraFailure) {
            ToolResultEnvelope.error(error.code, requireNotNull(error.message))
        }
    }
}
