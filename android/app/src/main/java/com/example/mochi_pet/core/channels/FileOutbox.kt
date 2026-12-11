package com.example.mochi_pet.core.channels

import com.example.mochi_pet.core.agent.tool.ToolErrorCode
import com.example.mochi_pet.core.agent.tool.ToolResultEnvelope
import com.example.mochi_pet.core.database.MochiDatabase
import com.example.mochi_pet.core.database.entity.AttachmentDeliveryEntity
import java.util.UUID
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

data class FileDeliverySummary(
    val connectionId: String,
    val connectionName: String,
    val platform: String,
    val state: ConversationDeliveryStatus,
)

/** Source provenance is immutable; only an explicit destination chooses a different owner-bound route. */
class FileOutbox(
    private val database: MochiDatabase,
    private val connections: ChannelConnections,
    private val tasks: ConversationTaskStore,
    private val transport: (ChannelKind) -> ChannelTransport,
) {
    private val receipts = database.attachmentDeliveryDao()

    suspend fun recover() {
        receipts.recover()
        receipts.prune(System.currentTimeMillis() - 30L * 24 * 60 * 60 * 1000)
    }

    suspend fun existing(sourceTaskId: String, routeTaskId: String, version: String): ToolResultEnvelope? =
        receipts.existing(sourceTaskId, routeTaskId, version)?.let(::result)

    suspend fun route(sourceTaskId: String?, destination: String?): ConversationTask? {
        val source = sourceTaskId?.let { tasks.get(it) }
        if (destination == null) return source?.takeUnless { it.source.local }
        val connection = connections.connections.value.filter { it.id == destination || it.name == destination }.singleOrNull()
            ?: throw IllegalArgumentException("Select one uniquely named authorized Channel; arbitrary contacts are not supported.")
        val routeId = database.conversationTaskDao().latestRoute(connection.id, connection.revision)
            ?: throw IllegalArgumentException("Send a message from the bound owner first; no authorized reply context is available.")
        return checkNotNull(tasks.get(routeId)) { "Reply context expired; send a new owner message first." }
    }

    suspend fun deliver(
        sourceTaskId: String,
        route: ConversationTask,
        attachmentId: String,
        file: ChannelFile,
        authorized: suspend () -> Boolean,
    ): ToolResultEnvelope {
        val connection = validate(route.source)
        val previous = receipts.existing(sourceTaskId, route.id, file.version)
        if (previous != null) return result(previous)
        receipts.prune(System.currentTimeMillis() - 30L * 24 * 60 * 60 * 1000)
        check(receipts.count() < 5000) { "Attachment receipt storage is full." }
        val receipt = AttachmentDeliveryEntity(UUID.randomUUID().toString(), attachmentId, sourceTaskId,
            route.id, connection.id, connection.revision, file.version, "PENDING", System.currentTimeMillis())
        if (receipts.insert(receipt) == -1L) {
            return result(checkNotNull(receipts.existing(sourceTaskId, route.id, file.version)))
        }
        var claimed = false
        try {
            check(authorized()) { "File delivery was disabled." }
            val credentials = connections.credentials(connection.id)
            val message = ChannelInbound(connection.id, route.source.messageId, route.source.conversationId,
                route.source.senderId, route.query, route.source.replyContext)
            transport(connection.kind).sendFile(connection, credentials, message, file, receipt.id) {
                currentCoroutineContext().ensureActive()
                validate(route.source)
                check(authorized()) { "File delivery was disabled." }
                val source = tasks.get(sourceTaskId)
                check(source != null && source.status in setOf(ConversationTaskStatus.RUNNING, ConversationTaskStatus.PAUSED,
                    ConversationTaskStatus.PAUSING)) { "The requesting task was cancelled or ended." }
                check(receipts.claim(receipt.id) == 1) { "Attachment delivery was already claimed." }
                claimed = true
            }
            check(claimed) { "Transport did not claim attachment dispatch." }
            receipts.finish(receipt.id, "SENT")
            return result(receipt.copy(state = "SENT"))
        } catch (error: CancellationException) {
            withContext(NonCancellable) { receipts.finish(receipt.id, if (claimed) "UNKNOWN" else "FAILED") }
            throw error
        } catch (error: Exception) {
            val state = if (claimed) "UNKNOWN" else "FAILED"
            receipts.finish(receipt.id, state)
            return ToolResultEnvelope.error(ToolErrorCode.PROVIDER_ERROR,
                if (state == "UNKNOWN") "DELIVERY_UNKNOWN: check the original chat; never resend this file blindly."
                else if (error is ChannelTransportException && error.message?.startsWith("UNSUPPORTED_FORMAT:") == true)
                    "UNSUPPORTED_FORMAT: this platform cannot deliver this file type. No message was sent."
                else "DELIVERY_FAILED: no message was sent. Check the authorized connection and platform capabilities.")
        }
    }

    private fun validate(source: ConversationSource): ChannelConnection =
        checkNotNull(connections.connections.value.singleOrNull {
            it.id == source.connectionId && it.revision == source.connectionRevision &&
                it.accountId == source.accountId && it.ownerId == source.senderId
        }) { "Channel authorization changed." }

    private fun result(receipt: AttachmentDeliveryEntity): ToolResultEnvelope =
        ToolResultEnvelope.success(buildJsonObject {
            put("attachment_id", receipt.attachmentId); put("delivery_id", receipt.id)
            put("delivery", receipt.state); put("connection_id", receipt.connectionId)
            put("source_task_id", receipt.sourceTaskId)
            put("notice", if (receipt.state == "SENT") "Platform acknowledged the file message."
                else "This file delivery already exists. Do not blindly resend; check the original chat.")
        })
}
