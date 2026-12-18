package com.example.mochi_pet.core.followup

import com.example.mochi_pet.core.agent.tool.AgentTool
import com.example.mochi_pet.core.agent.tool.ToolErrorCode
import com.example.mochi_pet.core.agent.tool.ToolExecutionContext
import com.example.mochi_pet.core.agent.tool.ToolResultEnvelope
import com.example.mochi_pet.core.agent.tool.requiredString
import com.example.mochi_pet.core.resources.AgentResources
import java.time.Instant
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
) : AgentTool {
    class Renewal<T>(val source: String, val expiresAt: Long, val permits: (T) -> Boolean)

    override val name = "follow_up"
    override val schema = AgentResources.toolDefinition(name)
    private val observer = manager.observer

    override suspend fun execute(arguments: JsonObject, context: ToolExecutionContext): ToolResultEnvelope = try {
        val operation = arguments.requiredString("operation")
        require(continuation == null || operation == "create") { "A continuation can only re-arm its own condition." }
        val data = when (operation) {
            "create" -> {
                val source = if ("source" in arguments) arguments.requiredString("source") else "browser"
                require(continuation == null || continuation.source == source) { "A continuation cannot change source." }
                check(observer.enabled(source)) { "Enable follow-up and the required source tools first." }
                val minutes = if ("minutes" !in arguments) 360 else {
                    val value = arguments["minutes"] as? JsonPrimitive
                    requireNotNull(value?.takeUnless { it.isString }?.intOrNull) { "Use whole minutes." }
                }
                require(minutes in 1..1440) { "Use a deadline of 1-1440 minutes." }
                val deadline = minOf(System.currentTimeMillis() + minutes * 60_000L, continuation?.expiresAt ?: Long.MAX_VALUE)
                val target = observer.bind(source, JsonObject(arguments - setOf("operation", "source", "minutes")), deadline)
                require(continuation == null || continuation.permits(target)) { "A continuation cannot change its target." }
                summary(manager.register(target, originalTask, deadline))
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
                    buildJsonObject { put("active", manager.watches.first().any { it.id == id }) }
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
        put("expires_at", Instant.ofEpochMilli(item.expiresAt).toString())
        put("needs_attention", item.unavailable)
    }
}
