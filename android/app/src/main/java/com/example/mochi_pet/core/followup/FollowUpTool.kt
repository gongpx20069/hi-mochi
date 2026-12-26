package com.example.mochi_pet.core.followup

import com.example.mochi_pet.core.agent.tool.AgentTool
import com.example.mochi_pet.core.agent.tool.ToolErrorCode
import com.example.mochi_pet.core.agent.tool.ToolExecutionContext
import com.example.mochi_pet.core.agent.tool.ToolResultEnvelope
import com.example.mochi_pet.core.agent.tool.requiredString
import com.example.mochi_pet.core.resources.AgentResources
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.first
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.put

internal class FollowUpTool<T>(
    private val manager: FollowUpManager<T>,
    private val originalTask: String,
    private val continuation: Renewal<T>? = null,
    private val request: FollowUpRequest? = null,
    private val miniApps: com.example.mochi_pet.core.lab.MiniAppStore? = null,
) : AgentTool {
    class Renewal<T>(val source: String, val expiresAt: Long, val intervalMinutes: Int, val permits: (T) -> Boolean)

    override val name = "follow_up"
    override val schema = AgentResources.toolDefinition(name)
    private val observer = manager.observer

    override suspend fun execute(arguments: JsonObject, context: ToolExecutionContext): ToolResultEnvelope = try {
        val operation = arguments.requiredString("operation")
        require(continuation == null || operation == "create") { "A continuation can only re-arm its own condition." }
        val data = when (operation) {
            "create" -> {
                val source = when {
                    "inputs" in arguments -> {
                        require("source" !in arguments)
                        "inputs"
                    }
                    "source" in arguments -> arguments.requiredString("source")
                    else -> "browser"
                }
                require(continuation == null || continuation.source == source) { "A continuation cannot change source." }
                check(observer.enabled(source)) { "Enable follow-up and the required source tools first." }
                fun minutes(key: String, minimum: Int): Int? {
                    if (key !in arguments) return null
                    val value = arguments[key] as? JsonPrimitive
                    val number = value?.takeUnless { it.isString }?.intOrNull
                    require(number != null && number in minimum..MAX_DURATION_MINUTES) {
                        "$key must be a whole number from $minimum to $MAX_DURATION_MINUTES."
                    }
                    return number
                }
                val interval = minutes("interval_minutes", 15) ?: continuation?.intervalMinutes ?: DEFAULT_INTERVAL_MINUTES
                require(continuation == null || interval == continuation.intervalMinutes) { "Keep the original check interval." }
                val duration = minutes("minutes", 1)
                val now = manager.now()
                val deadline = if (duration == null && continuation != null) continuation.expiresAt
                    else minOf(now + (duration ?: DEFAULT_DURATION_MINUTES) * 60_000L, continuation?.expiresAt ?: Long.MAX_VALUE)
                require(deadline > now + interval * 60_000L) { "Allow time for at least one check before expiry." }
                val details = if ("context" in arguments) arguments.requiredString("context") else null
                require(details == null || details.length <= 1000) { "Keep context within 1000 characters." }
                val linked = if ("miniapp_id" in arguments) {
                    require(continuation == null && miniApps != null && request != null) { "Lab requires a local request" }
                    request.copy(installation = miniApps.installation(arguments.requiredString("miniapp_id")))
                } else request
                val target = observer.bind(source, JsonObject(arguments - setOf("operation", "source", "minutes", "interval_minutes", "context", "miniapp_id")))
                require(continuation == null || continuation.permits(target)) { "A continuation cannot change its target." }
                summary(manager.register(target, originalTask, deadline, interval, details, linked))
            }
            "list" -> {
                require(arguments.size == 1) { "List takes no additional fields." }
                buildJsonObject { put("tasks", JsonArray(manager.watches.first().map(::summary))) }
            }
            "cancel", "check" -> {
                if (operation == "check" && "source" in arguments) {
                    require(arguments.keys == setOf("operation", "source", "target_id")) { "Use source and target_id." }
                    observer.checkSubscription(arguments.requiredString("source"), arguments.requiredString("target_id"))
                } else {
                    val id = arguments.requiredString("id")
                    require(arguments.size == 2) { "Only provide the operation and id." }
                    if (operation == "cancel") manager.stop(id) else manager.refresh(id)
                    buildJsonObject {
                        val active = manager.watches.first().any { it.id == id }
                        put("active", active)
                        put("outcome", if (operation == "cancel") "cancelled" else if (active) "waiting" else "ended")
                    }
                }
            }
            else -> throw IllegalArgumentException("Unsupported follow-up operation")
        }
        ToolResultEnvelope.success(data)
    } catch (error: CancellationException) {
        throw error
    } catch (error: IllegalArgumentException) {
        throw error
    } catch (error: IllegalStateException) {
        ToolResultEnvelope.error(ToolErrorCode.CONFLICT, error.message ?: "Cannot register this follow-up.")
    } catch (_: Exception) {
        ToolResultEnvelope.error(ToolErrorCode.PROVIDER_ERROR, "Follow-up failed. Check the task center; do not resend.")
    }

    private fun summary(item: FollowUpWatch<T>) = buildJsonObject {
        observer.describe(item.target).forEach { (key, value) -> put(key, value) }
        put("source", observer.source(item.target))
        put("id", item.id)
        put("active", true)
        put("interval_minutes", item.intervalMinutes)
        put("expires_at", followUpTime(item.expiresAt))
        put("needs_attention", item.unavailable)
    }
}
