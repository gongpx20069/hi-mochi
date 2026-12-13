package com.example.mochi_pet.core.channels

import com.example.mochi_pet.core.database.MochiDatabase
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

class ChannelDestinations(
    private val database: MochiDatabase,
    private val connections: ChannelConnections,
    private val tasks: ConversationTaskStore,
) {
    suspend fun route(sourceTaskId: String?, destination: String?): ConversationTask? {
        if (destination == null) return sourceTaskId?.let { tasks.get(it) }?.takeUnless { it.source.local }
        val connection = connections.connections.value
            .singleOrNull { it.enabled && it.id == destination }
            ?: throw IllegalArgumentException("Select an available Channel ID from this Tool's tool_search context.")
        val routeId = database.conversationTaskDao().latestRoute(connection.id, connection.revision)
            ?: throw IllegalArgumentException("Send a message from the bound owner first; no authorized reply context is available.")
        return checkNotNull(tasks.get(routeId)) { "Reply context expired; send a new owner message first." }
    }

    fun validate(source: ConversationSource, requireEnabled: Boolean = false): ChannelConnection =
        checkNotNull(connections.connections.value.singleOrNull {
            (!requireEnabled || it.enabled) && it.id == source.connectionId && it.revision == source.connectionRevision &&
                it.accountId == source.accountId && it.ownerId == source.senderId
        }) { "Channel authorization changed." }

    suspend fun discoveryContext(toolName: String): JsonObject? {
        if (toolName !in setOf("deliver_file", "deliver_message_to_channel")) return null
        val routes = database.conversationTaskDao().availableRoutes()
            .mapTo(hashSetOf()) { it.connectionId to it.connectionRevision }
        val available = connections.connections.value.filter { it.enabled && (it.id to it.revision) in routes }
        return buildJsonObject {
            put("available_destinations", JsonArray(available.sortedBy { it.id }.map { connection ->
                buildJsonObject {
                    put("connection_id", connection.id)
                    put("platform", connection.kind.name)
                    put("name", connection.name)
                }
            }))
        }
    }
}
