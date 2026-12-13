package com.example.mochi_pet.core.presentation

import com.example.mochi_pet.core.agent.tool.AgentTool
import com.example.mochi_pet.core.agent.tool.ToolErrorCode
import com.example.mochi_pet.core.agent.tool.ToolExecutionContext
import com.example.mochi_pet.core.agent.tool.ToolInputException
import com.example.mochi_pet.core.agent.tool.ToolResultEnvelope
import com.example.mochi_pet.core.resources.AgentResources
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.decodeFromJsonElement
import kotlinx.serialization.json.put

class PresentCardTool(
    private val present: suspend (CardPresentation) -> Boolean,
) : AgentTool {
    override val name = NAME
    override val schema: JsonObject get() = AgentResources.toolDefinition(name)

    override suspend fun execute(arguments: JsonObject, context: ToolExecutionContext): ToolResultEnvelope {
        val input = Json.decodeFromJsonElement<Arguments>(arguments)
        require(input.type in setOf("content", "insight")) { "Unsupported card type" }
        require(input.title.isNotBlank() && input.title.length <= 80) { "title must contain 1-80 characters" }
        require(input.body.isNotBlank() && input.body.length <= 2000) { "body must contain 1-2000 characters" }
        require(input.items.size <= 8 && input.items.all {
            it.title.isNotBlank() && it.title.length <= 160 && it.detail.length <= 320
        }) { "items must contain at most 8 bounded title/detail pairs" }
        require(!arguments.containsKey("html") || input.html != null) { "html must be a string when supplied" }
        require(input.html == null || !arguments.containsKey("items")) { "html and items are mutually exclusive" }
        val html = input.html?.let(CardHtml::parse)
        require(input.evidenceTools.size <= 16 && input.evidenceTools.distinct().size == input.evidenceTools.size &&
            input.evidenceTools.all { name -> context.cardEvidence.any { it.toolName == name } }
        ) { "evidence_tools must reference distinct successful tools from this run" }
        val evidence = context.cardEvidence.filter {
            it.toolName !in NON_CONTENT_TOOLS && (input.evidenceTools.isEmpty() || it.toolName in input.evidenceTools)
        }
        if (input.type == "content" && evidence.isEmpty()) {
            throw ToolInputException("Card facts require successful same-run tool evidence")
        }
        val card = CardPresentation(
            type = if (input.type == "insight") CardType.INSIGHT else CardType.CONTENT,
            placement = CardPlacement.HOME,
            title = input.title.trim(),
            body = input.body.trim(),
            items = input.items.map { CardItem(title = it.title.trim(), detail = it.detail.trim().ifEmpty { null }) },
            sources = if (input.type == "content") cardSources(evidence) else emptyList(),
            html = html,
        )
        currentCoroutineContext().ensureActive()
        if (!present(card)) {
            return ToolResultEnvelope.error(ToolErrorCode.PERMISSION_DENIED, "Companion presentation is no longer available.")
        }
        return ToolResultEnvelope.success(buildJsonObject {
            put("presentation", "displayed")
        })
    }

    @Serializable
    private data class Arguments(
        val title: String,
        val body: String,
        val type: String = "content",
        val items: List<Item> = emptyList(),
        val html: String? = null,
        @SerialName("evidence_tools") val evidenceTools: List<String> = emptyList(),
    )

    @Serializable
    private data class Item(val title: String, val detail: String = "")

    companion object {
        const val NAME = "present_card"
        private val NON_CONTENT_TOOLS = setOf(
            NAME, "tool_search", "load_skill", "navigate_mochi_ui", "request_user_assistance",
        )
    }
}
