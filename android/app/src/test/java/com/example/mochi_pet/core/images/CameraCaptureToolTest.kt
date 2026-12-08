package com.example.mochi_pet.core.images

import com.example.mochi_pet.core.agent.tool.ModelImageAttachment
import com.example.mochi_pet.core.agent.tool.ToolExecutionContext
import com.example.mochi_pet.core.model.MochiSurface
import java.time.LocalDate
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class CameraCaptureToolTest {
    private val context = ToolExecutionContext(LocalDate.of(2026, 1, 1), MochiSurface.Conversation, true)
    private val args = buildJsonObject { put("facing", "back") }

    @Test fun `valid front and back execute directly without assistance and return transient images`() = runBlocking {
        val captured = mutableListOf<CameraFacing>()
        val tool = CameraCaptureTool({ facing ->
            captured += facing
            ModelImageAttachment("image/jpeg", byteArrayOf(1, 2))
        }, { true })
        for (facing in listOf("front", "back")) {
            val result = tool.execute(buildJsonObject { put("facing", facing) }, context)
            assertEquals("ok", result.status)
            assertEquals(1, result.modelImages.size)
            assertEquals(JsonPrimitive(facing), result.data?.let { it as kotlinx.serialization.json.JsonObject }?.get("facing"))
        }
        assertEquals(listOf(CameraFacing.FRONT, CameraFacing.BACK), captured)
    }

    @Test fun `disabled invalid and consumed image gates never open camera`() = runBlocking {
        var calls = 0
        val camera = CameraCapture { calls++; error("Camera should not open") }
        assertEquals("PERMISSION_DENIED", CameraCaptureTool(camera, { false }).execute(args, context).code)
        val enabled = CameraCaptureTool(camera, { true })
        assertEquals("PERMISSION_DENIED", enabled.execute(args, context.copy(modelImageInputAllowed = false)).code)
        for (input in listOf(buildJsonObject {}, buildJsonObject { put("facing", "side") },
            buildJsonObject { put("facing", "back"); put("confirm", false) })) {
            assertEquals("INVALID_ARGS", enabled.execute(input, context).code)
        }
        assertEquals(0, calls)
    }

    @Test fun `permission failure is explicit and task cancellation propagates`() = runBlocking {
        val denied = CameraCaptureTool({ throw CameraFailure(
            com.example.mochi_pet.core.agent.tool.ToolErrorCode.PERMISSION_DENIED, "Camera permission is required.",
        ) }, { true })
        assertEquals("PERMISSION_DENIED", denied.execute(args, context).code)
        val cancelled = CameraCaptureTool({ throw CancellationException() }, { true })
        assertTrue(runCatching { cancelled.execute(args, context) }.exceptionOrNull() is CancellationException)
    }
}
