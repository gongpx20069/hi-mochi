package com.example.mochi_pet.core.channels

import com.example.mochi_pet.core.agent.tool.AgentTool
import com.example.mochi_pet.core.agent.tool.ToolErrorCode
import com.example.mochi_pet.core.agent.tool.ToolExecutionContext
import com.example.mochi_pet.core.agent.tool.ToolInputException
import com.example.mochi_pet.core.agent.tool.ToolResultEnvelope
import com.example.mochi_pet.core.database.MochiDatabase
import com.example.mochi_pet.core.database.entity.MessageDeliveryEntity
import com.example.mochi_pet.core.resources.AgentResources
import java.security.MessageDigest
import java.util.UUID
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

class MessageOutbox(
    database: MochiDatabase,
    private val connections: ChannelConnections,
    private val tasks: ConversationTaskStore,
    private val transport: (ChannelKind) -> ChannelTransport,
) {
    private val receipts = database.messageDeliveryDao()
    private val destinations = ChannelDestinations(database, connections, tasks)
    private val mutex = Mutex()

    suspend fun recover() {
        receipts.recover()
        receipts.prune(System.currentTimeMillis() - 30L * 24 * 60 * 60_000)
    }

    suspend fun deliver(sourceId: String, destination: String, text: String,
        authorized: suspend () -> Boolean): ToolResultEnvelope = mutex.withLock {
        require(text.isNotBlank() && text.length <= 20_000) { "Message must contain 1-20000 characters." }
        val route = checkNotNull(destinations.route(sourceId, destination))
        val connection = destinations.validate(route.source, requireEnabled = true)
        val hash = MessageDigest.getInstance("SHA-256").digest(text.toByteArray())
            .joinToString("") { "%02x".format(it) }
        receipts.existing(sourceId, connection.id, connection.revision, hash)?.let { return@withLock result(it) }
        val parts = splitChannelReply(text)
        receipts.prune(System.currentTimeMillis() - 30L * 24 * 60 * 60_000)
        check(receipts.count() < 5000) { "Message delivery receipt storage is full." }
        val receipt = MessageDeliveryEntity(UUID.randomUUID().toString(), sourceId, route.id, connection.id,
            connection.revision, hash, "PENDING", 0, parts.size, System.currentTimeMillis())
        check(receipts.insert(receipt) != -1L) { "Message delivery was already prepared." }
        var claimed = false
        var confirmed = 0
        suspend fun finishFailure() {
            receipts.finish(receipt.id, if (claimed) "UNKNOWN" else "FAILED")
        }
        try {
            check(authorized()) { "Message delivery was disabled." }
            val credentials = connections.credentials(connection.id)
            val message = ChannelInbound(connection.id, route.source.messageId, route.source.conversationId,
                route.source.senderId, route.query, route.source.replyContext, deliveryId = receipt.id)
            val sender = transport(connection.kind)
            parts.forEachIndexed { index, part ->
                sender.send(connection, credentials, message, part, index) {
                    currentCoroutineContext().ensureActive()
                    destinations.validate(route.source, requireEnabled = true)
                    check(authorized()) { "Message delivery was disabled." }
                    check(tasks.get(sourceId)?.status in setOf(ConversationTaskStatus.RUNNING,
                        ConversationTaskStatus.PAUSED, ConversationTaskStatus.PAUSING)) { "Source task ended." }
                    if (!claimed) {
                        check(receipts.claim(receipt.id) == 1) { "Message delivery was already claimed." }
                        claimed = true
                    }
                }
                check(claimed) { "Transport did not claim message dispatch." }
                receipts.confirm(receipt.id, ++confirmed)
            }
            receipts.finish(receipt.id, "SENT")
            result(receipt.copy(state = "SENT", partsSent = confirmed))
        } catch (error: CancellationException) {
            withContext(NonCancellable) { finishFailure() }
            throw error
        } catch (error: Exception) {
            finishFailure()
            java.util.logging.Logger.getLogger("MochiChannels")
                .warning("Message delivery failed: ${error.javaClass.simpleName}")
            result(receipt.copy(state = if (claimed) "UNKNOWN" else "FAILED", partsSent = confirmed))
        }
    }

    private fun result(receipt: MessageDeliveryEntity): ToolResultEnvelope =
        if (receipt.state == "SENT") ToolResultEnvelope.success(buildJsonObject {
            put("delivery_id", receipt.id)
            put("connection_id", receipt.connectionId)
            put("delivery", receipt.state)
            put("parts_sent", receipt.partsSent)
            put("notice", "Platform acknowledged the message.")
        }) else ToolResultEnvelope.error(ToolErrorCode.PROVIDER_ERROR,
            if (receipt.state == "FAILED") "DELIVERY_FAILED: no message was sent. Check the channel before requesting another delivery."
            else "DELIVERY_UNKNOWN: delivery is unconfirmed or already in progress. Check the original conversation; do not resend.")
}

class DeliverMessageToChannelTool(
    private val outbox: MessageOutbox,
    private val sourceTaskId: String?,
    private val enabled: suspend () -> Boolean,
) : AgentTool {
    override val name = "deliver_message_to_channel"
    override val schema = AgentResources.toolDefinition(name)

    override suspend fun execute(arguments: JsonObject, context: ToolExecutionContext): ToolResultEnvelope {
        if (arguments.keys.any { it !in setOf("text", "connection_id") }) throw ToolInputException("Unexpected message fields")
        fun required(key: String): String =
            (arguments[key] as? JsonPrimitive)?.takeIf { it.isString }?.content?.takeIf { it.isNotBlank() }
                ?: throw ToolInputException("$key must be a nonblank string")
        val text = required("text")
        val destination = required("connection_id")
        if (!enabled() || sourceTaskId == null) return ToolResultEnvelope.error(
            ToolErrorCode.PERMISSION_DENIED, "Channel delivery requires an enabled Tool and an active foreground task.")
        return try {
            outbox.deliver(sourceTaskId, destination, text, enabled)
        } catch (error: IllegalStateException) {
            ToolResultEnvelope.error(ToolErrorCode.CONFLICT, "Channel or source task is unavailable. Check the channel and its owner reply context.")
        }
    }
}
