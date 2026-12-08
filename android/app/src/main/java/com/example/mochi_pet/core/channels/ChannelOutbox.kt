package com.example.mochi_pet.core.channels

import java.util.logging.Logger
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

class ChannelOutbox(
    private val store: ConversationTaskStore,
    private val connections: ChannelConnections,
    private val transport: (ChannelKind) -> ChannelTransport,
) {
    private val mutex = Mutex()

    suspend fun deliver(id: String, retry: Boolean = false) = mutex.withLock {
        val receipt = store.summary(id) ?: if (retry) error("Task no longer exists") else return@withLock
        if (receipt.local) return@withLock
        if (retry) {
            check(receipt.delivery == ConversationDeliveryStatus.FAILED && receipt.deliveryPartsSent == 0) {
                "An uncertain delivery cannot be retried without checking the original conversation."
            }
            store.delivery(id, ConversationDeliveryStatus.PENDING)
        } else if (receipt.delivery != ConversationDeliveryStatus.PENDING) return@withLock
        var dispatched = false
        var confirmed = 0
        suspend fun recordFailure() {
            store.delivery(id, if (dispatched || confirmed > 0) ConversationDeliveryStatus.UNKNOWN
                else ConversationDeliveryStatus.FAILED,
                if (dispatched || confirmed > 0) "Reply was not confirmed. Check the original conversation before sending again."
                else "Reply was not sent. Check connection credentials and the original conversation before retrying.")
        }
        try {
            val task = checkNotNull(store.get(id)) { "Task no longer exists" }
            val connection = authorizedConnection(task.source)
            val credentials = connections.credentials(connection.id)
            val parts = splitChannelReply(requireNotNull(task.reply))
            store.prepareDelivery(id, parts.size)
            val message = ChannelInbound(connection.id, task.source.messageId, task.source.conversationId,
                task.source.senderId, task.query, task.source.replyContext)
            val sender = transport(connection.kind)
            parts.forEachIndexed { index, text ->
                sender.send(connection, credentials, message, text, index) {
                    authorizedConnection(task.source)
                    store.delivery(id, ConversationDeliveryStatus.SENDING)
                    dispatched = true
                }
                confirmed++
                store.confirmDeliveryPart(id, confirmed)
            }
            store.delivery(id, ConversationDeliveryStatus.SENT)
        } catch (error: CancellationException) {
            withContext(NonCancellable) { recordFailure() }
            throw error
        } catch (error: Exception) {
            recordFailure()
            Logger.getLogger("MochiChannels").warning("Reply delivery failed: ${error.javaClass.simpleName}")
        }
    }

    private fun authorizedConnection(source: ConversationSource): ChannelConnection {
        val live = connections.connections.value.singleOrNull { it.id == source.connectionId }
        check(live != null && live.revision == source.connectionRevision &&
            live.accountId == source.accountId && live.ownerId == source.senderId) {
            "Channel was removed or its authorization changed."
        }
        return live
    }
}
