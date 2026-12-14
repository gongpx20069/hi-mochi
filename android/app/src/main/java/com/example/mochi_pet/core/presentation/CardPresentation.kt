package com.example.mochi_pet.core.presentation

import java.time.LocalDate
import java.util.UUID
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

enum class CardType(val wireName: String) {
    DAILY_BRIEFING("daily_briefing"),
    AGENDA_TIMELINE("agenda_timeline"),
    TODO_FOCUS("todo_focus"),
    CONTENT("content"),
    RESEARCH_SUMMARY("research_summary"),
    COMPARISON("comparison"),
    INSIGHT("insight"),
    PROGRESS("progress"),
}

enum class CardPlacement(val wireName: String) {
    AUTO("auto"),
    HOME("home"),
    INLINE("inline"),
    DEFERRED("deferred"),
}

enum class CardActionType(val wireName: String) {
    OPEN_TODAY("open_today"),
    OPEN_CALENDAR("open_calendar"),
    OPEN_TALK("open_talk"),
    COMPLETE_TODO("complete_todo"),
    OPEN_SOURCE("open_source"),
    EXPAND("expand"),
    DISMISS("dismiss"),
}

data class CardToolEvidence(val toolName: String, val sources: List<CardSourceLink>) {
    companion object {
        fun from(toolName: String, data: JsonObject): CardToolEvidence {
            val links = linkedMapOf<String, CardSourceLink>()
            data.collectSourceLinks(links, toolName, 0)
            return CardToolEvidence(toolName, links.values.toList())
        }
    }
}

data class CardMetric(val label: String, val value: String)

data class CardItem(
    val id: String? = null,
    val title: String,
    val detail: String? = null,
)

data class CardSourceLink(
    val title: String,
    val url: String,
    val source: String? = null,
)

data class CardPresentation(
    val id: String = UUID.randomUUID().toString(),
    val type: CardType,
    val placement: CardPlacement,
    val title: String,
    val subtitle: String? = null,
    val body: String? = null,
    val hero: String? = null,
    val metrics: List<CardMetric> = emptyList(),
    val items: List<CardItem> = emptyList(),
    val sources: List<CardSourceLink> = emptyList(),
    val actions: List<CardAction> = emptyList(),
    val html: CardHtml? = null,
)

data class CardAction(
    val type: CardActionType,
    val label: String,
    val targetId: String? = null,
    val date: LocalDate? = null,
    val url: String? = null,
)

internal fun cardSources(evidence: List<CardToolEvidence>): List<CardSourceLink> {
    val links = linkedMapOf<String, CardSourceLink>()
    for (item in evidence) {
        for (link in item.sources) {
            links.putIfAbsent(link.url, link)
            if (links.size >= MAX_SOURCES) return links.values.toList()
        }
    }
    return links.values.toList()
}

private fun JsonElement.collectSourceLinks(
    links: MutableMap<String, CardSourceLink>,
    source: String,
    depth: Int,
) {
    if (links.size >= MAX_SOURCES || depth > MAX_SOURCE_DEPTH) return
    when (this) {
        is JsonObject -> {
            val url = URL_FIELDS.firstNotNullOfOrNull(::string)
                ?.takeIf { it.startsWith("https://", ignoreCase = true) }
            if (url != null) {
                links.putIfAbsent(url, CardSourceLink(
                    title = TITLE_FIELDS.firstNotNullOfOrNull(::string)?.take(160) ?: url,
                    url = url,
                    source = source,
                ))
            }
            for (value in values) {
                if (links.size >= MAX_SOURCES) break
                value.collectSourceLinks(links, source, depth + 1)
            }
        }
        is JsonArray -> for (element in this) {
            if (links.size >= MAX_SOURCES) break
            element.collectSourceLinks(links, source, depth + 1)
        }
        is JsonPrimitive -> Unit
    }
}

private fun JsonObject.string(name: String): String? =
    (this[name] as? JsonPrimitive)?.takeIf { it.isString }?.content?.trim()?.takeIf { it.isNotEmpty() }

private const val MAX_SOURCES = 6
private const val MAX_SOURCE_DEPTH = 8
private val URL_FIELDS = listOf("url", "href", "link", "web_url", "public_url")
private val TITLE_FIELDS = listOf("title", "name", "filename")
