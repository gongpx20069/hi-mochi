package com.example.mochi_pet.core.presentation

import com.example.mochi_pet.core.agent.tool.ToolExecutionContext
import com.example.mochi_pet.core.agent.tool.ToolRegistry
import com.example.mochi_pet.core.model.MochiSurface
import java.time.LocalDate
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put
import org.junit.Assert.*
import org.junit.Test

class CardPresentationTest {
    private val context = ToolExecutionContext(LocalDate.of(2026, 12, 13), MochiSurface.Face)
    private val evidence = CardToolEvidence("browser_read", json("""{"title":"Official","url":"https://example.com"}"""))

    @Test fun `content requires same-run facts and binds only selected successful source links`() = runBlocking {
        val shown = mutableListOf<CardPresentation>()
        val registry = ToolRegistry(listOf(PresentCardTool { shown += it; true }))
        val arguments = """{"title":"Result","body":"A verified result","evidence_tools":["browser_read"]}"""
        assertEquals("INVALID_ARGS", registry.execute("present_card", arguments, context).code)
        assertTrue(shown.isEmpty())
        assertEquals("ok", registry.execute("present_card", arguments, context.copy(cardEvidence = listOf(
            evidence, CardToolEvidence("other_read", json("""{"url":"https://other.example"}""")),
        ))).status)
        assertEquals(CardPlacement.HOME, shown.single().placement)
        assertEquals("https://example.com", shown.single().sources.single().url)
        assertEquals("A verified result", shown.single().body)
    }

    @Test fun `advice needs no external source and supports bounded list items`() = runBlocking {
        var card: CardPresentation? = null
        val registry = ToolRegistry(listOf(PresentCardTool { card = it; true }))
        assertEquals("ok", registry.execute("present_card",
            """{"type":"insight","title":"Next step","body":"Start small.","items":[{"title":"One step","detail":"Try this"}]}""",
            context).status)
        assertEquals(CardType.INSIGHT, card?.type)
        assertEquals("Try this", card?.items?.single()?.detail)
        assertTrue(card?.sources.orEmpty().isEmpty())
    }

    @Test fun `invalid shapes sizes actions and fabricated evidence never reach presentation`() = runBlocking {
        val registry = ToolRegistry(listOf(PresentCardTool { fail("Invalid card reached UI"); true }))
        for (arguments in listOf(
            """{"type":"insight","title":" ","body":"Answer"}""",
            """{"type":"insight","title":"Title","body":12}""",
            """{"type":"insight","title":"Title","body":"Answer","html":null}""",
            """{"type":"progress","title":"Title","body":"Answer"}""",
            """{"type":"insight","title":"Title","body":"Answer","actions":[{"type":"dismiss"}]}""",
            """{"type":"insight","title":"Title","body":"Answer","items":[{"title":"x","url":"https://example.com"}]}""",
            """{"title":"Title","body":"Answer","evidence_tools":["missing"]}""",
            """{"title":"Title","body":"Answer","evidence_tools":["browser_read","browser_read"]}""",
            """{"type":"insight","title":"${"x".repeat(81)}","body":"Answer"}""",
            """{"type":"insight","title":"Title","body":"${"x".repeat(2001)}"}""",
        )) {
            assertEquals(arguments.take(120), "INVALID_ARGS",
                registry.execute("present_card", arguments, context.copy(cardEvidence = listOf(evidence))).code)
        }
        for (name in listOf("tool_search", "load_skill", "present_card", "navigate_mochi_ui", "request_user_assistance")) {
            assertEquals("INVALID_ARGS", registry.execute("present_card", """{"title":"Title","body":"Answer"}""",
                context.copy(cardEvidence = listOf(evidence.copy(toolName = name)))).code)
        }
    }

    @Test fun `unavailable presentation fails explicitly and cancellation propagates`() = runBlocking {
        val arguments = """{"type":"insight","title":"Title","body":"Answer"}"""
        assertEquals("PERMISSION_DENIED",
            ToolRegistry(listOf(PresentCardTool { false })).execute("present_card", arguments, context).code)
        assertThrows(CancellationException::class.java) {
            runBlocking {
                ToolRegistry(listOf(PresentCardTool { throw CancellationException() }))
                    .execute("present_card", arguments, context)
            }
        }
        Unit
    }

    @Test fun `HTML is validated before presentation and preserves summary and same-run evidence`() = runBlocking {
        val shown = mutableListOf<CardPresentation>()
        val registry = ToolRegistry(listOf(PresentCardTool { shown += it; true }))
        fun arguments(html: String, items: Boolean = false) = buildJsonObject {
            put("title", "Comparison")
            put("body", "Text summary")
            put("html", html)
            if (items) put("items", buildJsonArray {})
        }.toString()
        val valid = arguments("<svg viewBox='0 0 100 100'><rect width='40' height='80'/></svg>")
        assertEquals("INVALID_ARGS", registry.execute("present_card", valid, context).code)
        assertEquals("ok", registry.execute("present_card", valid, context.copy(cardEvidence = listOf(evidence))).status)
        assertNotNull(shown.single().html)
        assertEquals("Text summary", shown.single().body)
        assertEquals("https://example.com", shown.single().sources.single().url)
        for (invalid in listOf(arguments("<script>x</script>"), arguments("<p>x</p>", items = true))) {
            assertEquals("INVALID_ARGS", registry.execute("present_card", invalid, context.copy(cardEvidence = listOf(evidence))).code)
        }
        assertEquals(1, shown.size)
    }

    @Test fun `source extraction ignores unsafe links and bounds nested unique sources`() {
        val results = buildJsonObject {
            put("results", buildJsonArray {
                add(json("""{"url":"javascript:alert(1)"}"""))
                repeat(10) {
                    add(json("""{"name":"Source $it","web_url":"https://example.com/$it"}"""))
                    add(json("""{"url":"https://example.com/$it"}"""))
                }
            })
        }
        val links = cardSources(listOf(CardToolEvidence("remote_read", results)))
        assertEquals(6, links.size)
        assertEquals(6, links.map { it.url }.distinct().size)
        assertTrue(links.all { it.url.startsWith("https://") && it.source == "remote_read" })
        var nested = json("""{"url":"https://hidden.example"}""")
        repeat(9) { nested = buildJsonObject { put("nested", nested) } }
        assertTrue(cardSources(listOf(CardToolEvidence("remote_read", nested))).isEmpty())
    }

    private fun json(value: String): JsonObject = Json.parseToJsonElement(value).jsonObject
}
