package com.example.mochi_pet.core.channels

import com.example.mochi_pet.core.database.MochiDatabase
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.contentOrNull

class ChannelDestinations(
    private val database: MochiDatabase,
    private val connections: ChannelConnections,
    private val tasks: ConversationTaskStore,
) {
    suspend fun route(sourceTaskId: String?, destination: String?): ConversationTask? {
        if (destination == null) return sourceTaskId?.let { tasks.get(it) }?.takeUnless { it.source.local }
        val connection = connections.connections.value
            .singleOrNull { it.enabled && it.id == destination }
            ?: throw IllegalArgumentException("Select an available Channel ID from connection_id's description.")
        val routeId = database.conversationTaskDao().latestRoute(connection.id, connection.revision)
            ?: throw IllegalArgumentException("Send a message from the bound owner first; no authorized reply context is available.")
        return checkNotNull(tasks.get(routeId)) { "Reply context expired; send a new owner message first." }
    }

    fun validate(source: ConversationSource, requireEnabled: Boolean = false): ChannelConnection =
        checkNotNull(connections.connections.value.singleOrNull {
            (!requireEnabled || it.enabled) && it.id == source.connectionId && it.revision == source.connectionRevision &&
                it.accountId == source.accountId && it.ownerId == source.senderId
        }) { "Channel authorization changed." }

    suspend fun describe(schema: JsonObject): JsonObject {
        val function = schema["function"]?.jsonObject ?: return schema
        if (function["name"]?.jsonPrimitive?.contentOrNull !in setOf("deliver_file", "deliver_message_to_channel")) return schema
        val parameters = function["parameters"]?.jsonObject ?: return schema
        val properties = parameters["properties"]?.jsonObject ?: return schema
        val destination = properties["connection_id"]?.jsonObject ?: return schema
        val routes = database.conversationTaskDao().availableRoutes()
            .mapTo(hashSetOf()) { it.connectionId to it.connectionRevision }
        val available = connections.connections.value.filter { it.enabled && (it.id to it.revision) in routes }
        val description = buildString {
            append(destination.getValue("description").jsonPrimitive.content)
            if (available.isEmpty()) append("\nNo destinations available.") else {
                append("\nAvailable destinations (use the exact ID; names are JSON strings):")
                for (connection in available.sortedBy { it.id }) {
                    append("\n- ").append(connection.id).append(": ").append(connection.kind.name)
                        .append(" / ").append(JsonPrimitive(connection.name))
                }
            }
        }
        val updated = JsonObject(destination + ("description" to JsonPrimitive(description)))
        return JsonObject(schema + ("function" to JsonObject(function + ("parameters" to
            JsonObject(parameters + ("properties" to JsonObject(properties + ("connection_id" to updated))))))))
    }
}
