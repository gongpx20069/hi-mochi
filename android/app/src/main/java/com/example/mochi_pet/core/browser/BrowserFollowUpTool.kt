package com.example.mochi_pet.core.browser

import com.example.mochi_pet.core.agent.tool.AgentTool
import com.example.mochi_pet.core.agent.tool.ToolErrorCode
import com.example.mochi_pet.core.agent.tool.ToolExecutionContext
import com.example.mochi_pet.core.agent.tool.ToolResultEnvelope
import com.example.mochi_pet.core.agent.tool.optionalInt
import com.example.mochi_pet.core.agent.tool.requiredString
import com.example.mochi_pet.core.resources.AgentResources
import com.example.mochi_pet.platform.browser.AgentBrowserRuntime
import com.example.mochi_pet.platform.browser.ReplyEvent
import com.example.mochi_pet.platform.browser.ReplyFollowUps
import com.example.mochi_pet.platform.browser.ReplyWatch
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.first
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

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
        require(event == null || operation == "create") { "A continuation can only re-arm its own conversation." }
        val data = when (operation) {
            "create" -> {
                val peer = arguments.requiredString("peer").trim()
                val sent = arguments.requiredString("sent").trim().replace(Regex("\\s+"), " ")
                val minutes = arguments.optionalInt("minutes") ?: 360
                require(peer.length in 1..100 && peer.none(Char::isISOControl) && sent.length in 1..1000 &&
                    minutes in 1..1440) { "Provide the visible recipient, last message and a deadline of 1-1440 minutes." }
                val target = browser.bindReply(peer, sent)
                require(event == null || (event.peer == peer && event.url == target.url)) {
                    "A continuation cannot change recipients or sites."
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
        put("peer", item.target.peer)
        put("expires_at", java.time.Instant.ofEpochMilli(item.expiresAt).toString())
        put("needs_attention", item.unavailable)
    }
}
