package com.example.mochi_pet.core.browser

import com.example.mochi_pet.core.agent.tool.AgentTool
import com.example.mochi_pet.core.agent.tool.ToolErrorCode
import com.example.mochi_pet.core.agent.tool.ToolExecutionContext
import com.example.mochi_pet.core.agent.tool.ToolResultEnvelope
import com.example.mochi_pet.core.agent.tool.optionalInt
import com.example.mochi_pet.core.agent.tool.optionalString
import com.example.mochi_pet.core.agent.tool.requiredEnum
import com.example.mochi_pet.core.agent.tool.requiredString
import com.example.mochi_pet.core.resources.AgentResources
import com.example.mochi_pet.platform.browser.AgentBrowserRuntime
import com.example.mochi_pet.platform.browser.PageCondition
import com.example.mochi_pet.platform.browser.PageRule
import com.example.mochi_pet.platform.browser.ReplyEvent
import com.example.mochi_pet.platform.browser.ReplyFollowUps
import com.example.mochi_pet.platform.browser.ReplyWatch
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.first
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.put
import okhttp3.HttpUrl.Companion.toHttpUrl

internal fun JsonObject.followUpRule(): PageRule? {
    require(keys.all { it in setOf("operation", "condition", "label", "threshold", "peer", "sent", "minutes") }) {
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
    return PageRule(requiredEnum<PageCondition>("condition"), optionalString("label").orEmpty(), optionalString("threshold"))
}

internal class BrowserFollowUpTool(
    private val browser: AgentBrowserRuntime,
    private val manager: ReplyFollowUps,
    private val originalTask: String,
    private val event: ReplyEvent?,
) : AgentTool {
    override val name = "browser_follow_up"
    override val schema = AgentResources.toolDefinition(name)

    override suspend fun execute(arguments: JsonObject, context: ToolExecutionContext): ToolResultEnvelope = try {
        val operation = arguments.requiredString("operation")
        require(event == null || operation == "create") { "A continuation can only re-arm its own condition." }
        val data = when (operation) {
            "create" -> {
                val rule = arguments.followUpRule()
                val peer = if (rule == null) arguments.requiredString("peer") else ""
                val sent = if (rule == null) arguments.requiredString("sent").replace(Regex("\\s+"), " ") else ""
                val minutes = arguments.optionalInt("minutes") ?: 360
                require(minutes in 1..1440) { "Use a deadline of 1-1440 minutes." }
                require(rule != null || (peer.length in 1..100 && peer.none(Char::isISOControl) && sent.length in 1..1000)) {
                    "Provide the visible recipient and last sent message."
                }
                val target = browser.bindFollowUp(peer, sent, rule)
                require(event == null || (event.rule == rule && event.peer == peer && event.url == target.url)) {
                    "A continuation cannot change conditions, recipients or sites."
                }
                val deadline = minOf(System.currentTimeMillis() + minutes * 60_000L, event?.expiresAt ?: Long.MAX_VALUE)
                summary(manager.register(target, originalTask, deadline))
            }
            "list" -> buildJsonObject { put("tasks", JsonArray(manager.watches.first().map(::summary))) }
            "cancel", "check" -> {
                val id = arguments.requiredString("id")
                if (operation == "cancel") manager.stop(id) else manager.refresh(id)
                buildJsonObject { put("active", manager.watches.first().any { it.id == id }) }
            }
            else -> throw IllegalArgumentException("Unsupported follow-up operation")
        }
        ToolResultEnvelope.success(data)
    } catch (error: CancellationException) {
        throw error
    } catch (error: IllegalArgumentException) {
        throw error
    } catch (error: IllegalStateException) {
        ToolResultEnvelope.error(ToolErrorCode.CONFLICT, error.message ?: "Cannot follow this conversation.")
    } catch (_: Exception) {
        ToolResultEnvelope.error(ToolErrorCode.PROVIDER_ERROR, "Follow-up failed. Check the task center; do not resend.")
    }

    private fun summary(item: ReplyWatch) = buildJsonObject {
        put("id", item.id)
        put("host", item.target.url.toHttpUrl().host)
        val rule = item.target.rule
        put("condition", rule?.condition?.name?.lowercase() ?: "reply")
        if (rule == null) put("peer", item.target.peer) else {
            if (rule.label.isNotEmpty()) put("label", rule.label)
            rule.threshold?.let { put("threshold", it) }
            put("observed_fields", item.target.baseline.size)
        }
        put("expires_at", java.time.Instant.ofEpochMilli(item.expiresAt).toString())
        put("needs_attention", item.unavailable)
    }
}
