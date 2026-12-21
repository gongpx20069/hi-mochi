package com.example.mochi_pet.platform.browser

import com.example.mochi_pet.core.agent.tool.optionalString
import com.example.mochi_pet.core.agent.tool.requiredEnum
import com.example.mochi_pet.core.agent.tool.requiredString
import com.example.mochi_pet.platform.followup.FollowUps
import com.example.mochi_pet.platform.followup.InputPlan
import com.example.mochi_pet.core.followup.Observation
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.decodeFromJsonElement
import kotlinx.serialization.json.put
import okhttp3.HttpUrl.Companion.toHttpUrl

internal fun JsonObject.followUpRule(): PageRule? {
    if ("conditions" in this) {
        require(size == 1) {
            "Use conditions or shorthand fields, not both."
        }
        val expression = getValue("conditions") as? JsonObject ?: throw IllegalArgumentException("Expected a condition object.")
        return PageRule(PageCondition.CUSTOM, expression = expression)
    }
    require(keys.all { it in setOf("condition", "label", "threshold", "peer", "sent") }) {
        "Use only the supported condition fields, not URLs, scripts or selectors."
    }
    for (field in listOf("condition", "label", "peer", "sent")) {
        require(field !in this || (this[field] as? JsonPrimitive)?.isString == true) { "$field must be text." }
    }
    require("threshold" !in this || (this["threshold"] as? JsonPrimitive)?.isString == false) { "Use a numeric threshold." }
    if ((optionalString("condition") ?: "reply") == "reply") {
        require("label" !in this && "threshold" !in this) { "Use peer and sent for a specific reply." }
        return null
    }
    require("peer" !in this && "sent" !in this) { "Use label instead of peer or sent for page conditions." }
    val condition = requiredEnum<PageCondition>("condition")
    require(condition in setOf(PageCondition.UNREAD, PageCondition.TEXT_CHANGED, PageCondition.NUMBER_BELOW,
        PageCondition.BUTTON_ENABLED, PageCondition.NEW_ITEM)) { "Use conditions for custom comparisons." }
    return PageRule(condition, optionalString("label").orEmpty(), optionalString("threshold"))
}

internal suspend fun FollowUps.forgetSite(site: String?) = forget { target ->
    val pages = when (target) {
        is ReplyTarget -> listOf(target)
        is InputPlan -> target.inputs.mapNotNull { it.page }
    }
    pages.any {
        val host = it.url.toHttpUrl().host
        site == null || host == site || host.endsWith(".$site")
    }
}

internal class BrowserFollowUpObserver(
    private val bindPage: suspend (String, String, PageRule?) -> ReplyTarget,
    private val read: suspend (ReplyTarget) -> JsonObject?,
) {
    suspend fun bindInput(arguments: JsonObject): ReplyTarget {
        val fields = arguments["fields"] ?: return bind(arguments)
        require(arguments.size == 1 && fields is JsonObject && fields.size in 1..8)
        return bindPage("", "", PageRule(PageCondition.FIELDS, fields = Json.decodeFromJsonElement(fields)))
    }

    suspend fun bind(arguments: JsonObject): ReplyTarget {
        val rule = arguments.followUpRule()
        val peer = if (rule == null) arguments.requiredString("peer") else ""
        val sent = if (rule == null) arguments.requiredString("sent").replace(Regex("\\s+"), " ") else ""
        require(rule != null || (peer.length in 1..100 && peer.none(Char::isISOControl) && sent.length in 1..1000)) {
            "Provide the visible recipient and last sent message."
        }
        return bindPage(peer, sent, rule)
    }

    fun sameSubject(previous: ReplyTarget, target: ReplyTarget) =
        previous.url == target.url && previous.peer == target.peer && previous.rule == target.rule

    suspend fun observe(target: ReplyTarget): Observation {
        val sample = read(target) ?: return Observation.Busy
        val expected = if (target.rule == null) "reply" else "changed"
        return when (sample["state"]?.jsonPrimitive?.content) {
            "sample" -> Observation.Progress(requireNotNull(sample["values"] as? JsonObject))
            "waiting" -> Observation.Waiting
            "ambiguous" -> Observation.Ambiguous
            expected -> sample["preview"]?.jsonPrimitive?.content?.takeIf { it.isNotBlank() && it.length <= 1000 }
                ?.let { Observation.Match(it) } ?: Observation.Unavailable
            else -> Observation.Unavailable
        }
    }

    fun describe(target: ReplyTarget) = buildJsonObject {
        put("host", target.url.toHttpUrl().host)
        val rule = target.rule
        if (rule?.expression != null) put("conditions", rule.expression)
        else put("condition", rule?.condition?.name?.lowercase() ?: "reply")
        if (rule == null) put("peer", target.peer) else {
            if (rule.label.isNotEmpty()) put("label", rule.label)
            rule.threshold?.let { put("threshold", it) }
            put("observed_fields", target.baseline.size)
        }
    }
}
