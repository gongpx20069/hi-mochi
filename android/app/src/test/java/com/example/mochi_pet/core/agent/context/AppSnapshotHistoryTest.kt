package com.example.mochi_pet.core.agent.context

import com.example.mochi_pet.core.agent.llm.OpenAiChatMessage
import com.example.mochi_pet.core.agent.tool.AgentToolJson
import com.example.mochi_pet.core.agent.tool.ToolResultEnvelope
import com.example.mochi_pet.core.apps.AppUiElement
import com.example.mochi_pet.core.apps.AppUiSnapshot
import com.example.mochi_pet.core.apps.compact
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AppSnapshotHistoryTest {
    private val context = AgentRunContext(emptyList())

    private fun page(scope: String, count: Int = 30, app: String = "reader", tool: String = "app_click") {
        val elements = List(count) { index ->
            AppUiElement("$scope.$index", if (index == 2) "Price $scope" else "Item $index", listOf("click"))
        } + AppUiElement("", "Product details", emptyList())
        val result = ToolResultEnvelope.success(buildJsonObject {
            put("app_id", app)
            put("snapshot", AppUiSnapshot(elements, false).compact())
        })
        context.appendTool(OpenAiChatMessage("tool", AgentToolJson.encode(result), toolCallId = scope), tool, result)
    }

    @Test fun `only changed rows travel and old refs expire without losing price or tool pairing`() {
        page("a")
        page("b", 29)
        val delta = context.messages().last().content.orEmpty()
        assertTrue(delta.length * 3 < context.trajectory.last().content.orEmpty().length)
        assertTrue("\"count\":29" in delta && "b.2" in delta && "b.1\"" !in delta && "textUnchanged" in delta)
        val failure = OpenAiChatMessage("tool", "failed", toolCallId = "error")
        context.append(failure)
        page("c")
        val messages = context.messages()
        assertEquals(listOf("a", "b", "error", "c"), messages.map { it.toolCallId })
        val expired = messages.first().content.orEmpty()
        assertTrue("Price a" in expired && "Product details" in expired && "expired" in expired)
        assertFalse("a.2" in expired)
        assertTrue("controls" in messages[1].content.orEmpty())
        assertEquals(failure, messages[2])
    }

    @Test fun `removing delta base restores full result and explicit reads and app changes are independent`() {
        page("a")
        page("b")
        context.commit(TrajectorySummary("done", emptyList()), context.trajectory.takeLast(1))
        assertTrue("b.0" in context.messages().last().content.orEmpty())
        page("c", app = "other")
        assertTrue("c.0" in context.messages().last().content.orEmpty())
        page("d", app = "other", tool = "app_read")
        assertTrue("d.0" in context.messages().last().content.orEmpty())
    }
}
