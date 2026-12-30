package com.example.mochi_pet.core.channels

import androidx.room.withTransaction
import com.example.mochi_pet.core.database.MochiDatabase
import com.example.mochi_pet.core.database.entity.AgentMemoryEntity
import com.example.mochi_pet.core.database.entity.AgentMemoryFtsEntity
import com.example.mochi_pet.core.database.entity.ConversationTaskEntity
import com.example.mochi_pet.core.memory.MemoryLexicalSearch
import com.example.mochi_pet.core.settings.ApiKeyCipher
import com.example.mochi_pet.core.settings.EncryptedSecret
import java.time.Clock
import java.time.Duration
import java.util.UUID
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

enum class ConversationTaskStatus {
    QUEUED, RUNNING, PAUSING, PAUSED, COMPLETED, FAILED, CANCELLED, INTERRUPTED, EXPIRED,
}

enum class ConversationDeliveryStatus { NONE, PENDING, SENDING, SENT, FAILED, UNKNOWN, REPORT_PENDING }

enum class ReplyOwner { HOST, CLIENT }

enum class ConversationPolicy(
    val replyOwner: ReplyOwner,
    val allowHostUi: Boolean,
    val allowAppControl: Boolean,
    val includePendingReports: Boolean,
) {
    HOST(ReplyOwner.HOST, true, true, true),
    EXTERNAL_SINGLE_TURN(ReplyOwner.CLIENT, false, false, false),
}

data class ConversationSource(
    val connectionId: String? = null,
    val connectionName: String = "",
    val platform: String = "local",
    val accountId: String = "",
    val connectionRevision: Long = 0,
    val conversationId: String = "",
    val senderId: String = "",
    val messageId: String = "",
    val replyContext: String = "",
    val policy: ConversationPolicy = ConversationPolicy.HOST,
) {
    val local get() = connectionId == null
    val replyEvent get() = local && messageId.startsWith("follow-up:")

    override fun toString(): String =
        "ConversationSource(platform=$platform, local=$local, replyContext=<redacted>)"
}

data class ConversationTask(
    val id: String,
    val source: ConversationSource,
    val query: String,
    val createdAt: Long,
    val status: ConversationTaskStatus,
    val reply: String? = null,
    val error: String? = null,
    val delivery: ConversationDeliveryStatus = ConversationDeliveryStatus.NONE,
    val step: String = "",
    val updatedAt: Long = createdAt,
    val deliveryPartsSent: Int = 0,
    val deliveryPartsTotal: Int = 0,
)

data class ConversationTaskSummary(
    val id: String,
    val connectionId: String?,
    val connectionName: String,
    val createdAt: Long,
    val status: ConversationTaskStatus,
    val delivery: ConversationDeliveryStatus,
    val error: String?,
    val step: String,
    val deliveryPartsSent: Int,
    val deliveryPartsTotal: Int,
    val requestPreview: String = "",
    val replyEvent: Boolean = false,
) {
    val local get() = connectionId == null
}

data class CompletedLocalReply(val id: String, val query: String, val reply: String)

data class FollowUpUpdate(
    val id: String,
    override val title: String,
    override val result: String,
    override val updatedAt: Long,
) : com.example.mochi_pet.core.agent.PendingUpdate {
    override val source get() = "follow_up"
    override val key get() = "follow_up:$id"
    override val revision get() = updatedAt
    override val state get() = "completed"
}

interface ConversationTaskStore {
    suspend fun find(source: ConversationSource): ConversationTask?
    val tasks: Flow<List<ConversationTaskSummary>>
    fun connectionTasks(connectionId: String): Flow<List<ConversationTaskSummary>>
    suspend fun summary(id: String): ConversationTaskSummary?
    suspend fun queued(): List<ConversationTaskSummary>
    suspend fun pendingDeliveryIds(afterId: String = ""): List<String>
    suspend fun recentLocalReplies(): List<CompletedLocalReply>
    suspend fun admit(query: String, source: ConversationSource, imageId: String? = null, fileId: String? = null): ConversationTask
    suspend fun get(id: String): ConversationTask?
    suspend fun updateStatus(id: String, status: ConversationTaskStatus, step: String = "", error: String? = null)
    suspend fun complete(id: String, reply: String)
    suspend fun saveAppControlReport(id: String, text: String): String
    suspend fun delivery(id: String, status: ConversationDeliveryStatus, error: String? = null)
    suspend fun prepareDelivery(id: String, parts: Int)
    suspend fun confirmDeliveryPart(id: String, part: Int)
    suspend fun recoverInterrupted()
}

class RoomConversationTaskStore(
    private val database: MochiDatabase,
    private val cipher: ApiKeyCipher,
    private val clock: Clock = Clock.systemUTC(),
) : ConversationTaskStore {
    private val dao = database.conversationTaskDao()
    private val memories = database.agentMemoryDao()

    override val tasks = dao.observeTasks().distinctUntilChanged()
    override fun connectionTasks(connectionId: String) = dao.observeConnectionTasks(connectionId).distinctUntilChanged()
    override suspend fun summary(id: String) = dao.summary(id)
    fun observeSummary(id: String) = dao.observeSummary(id)
    override suspend fun queued() = dao.queued()
    override suspend fun pendingDeliveryIds(afterId: String) = dao.pendingDeliveryIds(afterId)
    override suspend fun recentLocalReplies() = dao.recentLocalReplies().asReversed()
    override suspend fun find(source: ConversationSource): ConversationTask? {
        if (source.local) return null
        val key = JsonArray(listOf(source.connectionId!!, source.platform, source.accountId, source.messageId)
            .map(::JsonPrimitive)).toString()
        return dao.findReceipt(key)?.toDomain()
    }

    override suspend fun get(id: String): ConversationTask? {
        validateIdentifier(id, "Task ID", required = true)
        return database.withTransaction { dao.get(id)?.toDomain() }
    }

    override suspend fun admit(query: String, source: ConversationSource, imageId: String?, fileId: String?): ConversationTask {
        require(query.isNotBlank() && query.length <= MAX_TEXT_CHARS) {
            "Request must contain between 1 and $MAX_TEXT_CHARS characters"
        }
        validateSource(source)
        require(fileId == null || fileId.matches(Regex("[a-f0-9-]{36}"))) { "Invalid private file reference" }
        require(imageId == null || (
            imageId.matches(Regex("[a-f0-9]{8}-[a-f0-9]{4}-[a-f0-9]{4}-[a-f0-9]{4}-[a-f0-9]{12}")))) {
            "Requests must attach a valid private image reference"
        }
        return database.withTransaction {
            val now = clock.millis()
            expireQueued(now)
            // History rows retain their source/status after the bounded receipt is retired.
            dao.pruneReceipts(now - RECEIPT_RETENTION_MILLIS)
            val dedupeKey = when {
                source.replyEvent -> source.messageId
                source.local -> null
                else -> JsonArray(
                    listOf(source.connectionId!!, source.platform, source.accountId, source.messageId)
                        .map(::JsonPrimitive),
                ).toString()
            }
            dedupeKey?.let { key -> dao.findReceipt(key)?.let { return@withTransaction it.toDomain() } }
            check(dao.count() < MAX_RETAINED_TASKS) {
                "Conversation receipt storage is full; retained receipts expire after 30 days"
            }
            check(dao.pendingCount() < MAX_PENDING_TASKS) { "Conversation queue is full (64 pending requests)" }
            source.connectionId?.let {
                check(dao.pendingCount(it) < MAX_PENDING_PER_CONNECTION) {
                    "Channel queue is full (16 pending requests per connection)"
                }
            }
            val secret = source.replyContext.takeIf(String::isNotEmpty)?.let(cipher::encrypt)
            check(secret == null || (secret.ciphertext.isNotBlank() && secret.iv.isNotBlank())) {
                "Reply context encryption failed"
            }
            val task = ConversationTaskEntity(
                id = UUID.randomUUID().toString(), dedupeKey = dedupeKey,
                connectionId = source.connectionId, connectionName = source.connectionName,
                platform = source.platform, accountId = source.accountId,
                connectionRevision = source.connectionRevision, conversationId = source.conversationId,
                senderId = source.senderId, messageId = source.messageId,
                replyCiphertext = secret?.ciphertext, replyIv = secret?.iv,
                query = query, createdAt = now, updatedAt = now,
                status = ConversationTaskStatus.QUEUED.name, reply = null, error = null,
                delivery = ConversationDeliveryStatus.NONE.name, deliveryError = null, step = "",
                interactionPolicy = source.policy.name,
            )
            dao.insert(task)
            if (!source.replyEvent) {
                memories.insertMemoryRows(listOf(task.memory("user", query, now, source).copy(imageId = imageId, fileId = fileId)))
            }
            task.toDomain()
        }
    }

    override suspend fun updateStatus(
        id: String,
        status: ConversationTaskStatus,
        step: String,
        error: String?,
    ) {
        require(status != ConversationTaskStatus.COMPLETED) { "Use complete to save a successful reply" }
        validateProgress(step, error)
        database.withTransaction {
            val task = requireTask(id)
            val previous = task.validStatus()
            if (previous in TERMINAL_STATUSES) return@withTransaction
            if (status == ConversationTaskStatus.RUNNING &&
                clock.millis() - task.createdAt >= QUEUE_TTL_MILLIS &&
                previous == ConversationTaskStatus.QUEUED
            ) {
                changeStatus(task, ConversationTaskStatus.EXPIRED, "", "Request expired before execution")
                return@withTransaction
            }
            val allowed = status in TERMINAL_STATUSES || status == previous || when (status) {
                ConversationTaskStatus.RUNNING -> previous in setOf(ConversationTaskStatus.QUEUED, ConversationTaskStatus.PAUSED)
                ConversationTaskStatus.PAUSING -> previous == ConversationTaskStatus.RUNNING
                ConversationTaskStatus.PAUSED -> previous in setOf(ConversationTaskStatus.RUNNING, ConversationTaskStatus.PAUSING)
                else -> false
            }
            check(allowed) { "Invalid conversation task status transition" }
            changeStatus(task, status, step, error)
        }
    }

    override suspend fun complete(id: String, reply: String) {
        require(reply.isNotBlank() && reply.length <= MAX_TEXT_CHARS) {
            "Reply must contain between 1 and $MAX_TEXT_CHARS characters"
        }
        database.withTransaction {
            val task = requireTask(id)
            if (task.validStatus() in TERMINAL_STATUSES) return@withTransaction
            val source = task.sourceMetadata()
            if (!source.replyEvent) {
                val searchText = MemoryLexicalSearch.searchableText(task.query)
                check(memories.promoteTaskInput("${task.id}:user", searchText) == 1) {
                    "Conversation input is missing or corrupt"
                }
                memories.insertSearchRows(listOf(AgentMemoryFtsEntity(memoryId = "${task.id}:user", searchText = searchText)))
                memories.insertAll(listOf(task.memory(
                    role = "assistant", text = reply,
                    time = maxOf(clock.millis(), task.createdAt + 1), source = source,
                )))
            }
            dao.update(task.copy(
                status = ConversationTaskStatus.COMPLETED.name, reply = reply, error = null, step = "",
                updatedAt = clock.millis(),
                delivery = when {
                    source.replyEvent -> ConversationDeliveryStatus.REPORT_PENDING
                    source.local -> ConversationDeliveryStatus.NONE
                    else -> ConversationDeliveryStatus.PENDING
                }.name,
                deliveryPartsTotal = if (source.local) 0 else splitChannelReply(reply).size,
            ))
        }
    }

    override suspend fun saveAppControlReport(id: String, text: String): String = database.withTransaction {
        require(text.isNotBlank() && text.length <= MAX_TEXT_CHARS)
        val task = requireTask(id)
        val source = task.sourceMetadata()
        check(source.local && !source.replyEvent)
        // Cancellation can race with an already committed reply. Never replace it with a stop notice.
        if (task.validStatus() == ConversationTaskStatus.COMPLETED) return@withTransaction checkNotNull(task.reply)
        check(task.validStatus() in setOf(ConversationTaskStatus.CANCELLED, ConversationTaskStatus.FAILED,
            ConversationTaskStatus.INTERRUPTED))
        memories.appControlReport("$id:assistant")?.let { return@withTransaction it }
        val report = task.memory("assistant", text, maxOf(clock.millis(), task.createdAt + 1), source)
            .copy(type = "app_control_report", taskStatus = task.status, searchText = "")
        memories.insertMemoryRows(listOf(report))
        text
    }

    override suspend fun delivery(id: String, status: ConversationDeliveryStatus, error: String?) {
        validateProgress("", error)
        database.withTransaction {
            val task = requireTask(id)
            check(task.validStatus() == ConversationTaskStatus.COMPLETED && task.connectionId != null) {
                "Only completed channel replies can be delivered"
            }
            val previous = task.validDelivery()
            if (previous == ConversationDeliveryStatus.SENT) return@withTransaction
            check(status != ConversationDeliveryStatus.NONE) { "Channel delivery cannot be cleared" }
            check(previous != ConversationDeliveryStatus.UNKNOWN) { "An uncertain delivery cannot be retried" }
            check(status != ConversationDeliveryStatus.PENDING ||
                previous == ConversationDeliveryStatus.FAILED && task.deliveryPartsSent == 0) {
                "Only a failed unsent reply can be retried"
            }
            check(status != ConversationDeliveryStatus.SENT ||
                previous == ConversationDeliveryStatus.SENDING && task.deliveryPartsSent == task.deliveryPartsTotal) {
                "Delivery must be claimed before it can be marked sent"
            }
            dao.update(task.copy(delivery = status.name, deliveryError = error, updatedAt = clock.millis()))
        }
    }

    override suspend fun prepareDelivery(id: String, parts: Int) = database.withTransaction {
        val task = requireTask(id)
        check(parts > 0 && task.validDelivery() == ConversationDeliveryStatus.PENDING && task.deliveryPartsSent == 0)
        check(task.deliveryPartsTotal == 0 || task.deliveryPartsTotal == parts) { "Reply partition changed" }
        if (task.deliveryPartsTotal == 0) dao.update(task.copy(deliveryPartsTotal = parts))
    }

    override suspend fun confirmDeliveryPart(id: String, part: Int) = database.withTransaction {
        val task = requireTask(id)
        check(task.validDelivery() == ConversationDeliveryStatus.SENDING &&
            part == task.deliveryPartsSent + 1 && part <= task.deliveryPartsTotal) { "Invalid reply acknowledgement" }
        dao.update(task.copy(deliveryPartsSent = part, updatedAt = clock.millis()))
    }

    override suspend fun recoverInterrupted() {
        database.withTransaction {
            dao.interrupted().forEach { task ->
                val status = task.validStatus()
                task.validDelivery()
                val recovered = if (status !in TERMINAL_STATUSES) {
                    memories.updateTaskStatus(task.id, ConversationTaskStatus.INTERRUPTED.name)
                    task.copy(status = ConversationTaskStatus.INTERRUPTED.name,
                        error = "Execution interrupted; it was not replayed", step = "")
                } else task
                dao.update(recovered.copy(
                    delivery = if (task.delivery == ConversationDeliveryStatus.SENDING.name) {
                        ConversationDeliveryStatus.UNKNOWN.name
                    } else task.delivery,
                    updatedAt = clock.millis(),
                ))
            }
            expireQueued(clock.millis())
            dao.pruneReceipts(clock.millis() - RECEIPT_RETENTION_MILLIS)
        }
    }

    private suspend fun expireQueued(now: Long) {
        dao.expiredQueued(now - QUEUE_TTL_MILLIS).forEach {
            changeStatus(it, ConversationTaskStatus.EXPIRED, "", "Request expired before execution")
        }
    }

    private suspend fun changeStatus(task: ConversationTaskEntity, status: ConversationTaskStatus, step: String, error: String?) {
        dao.update(task.copy(status = status.name, step = step, error = error, updatedAt = clock.millis()))
        memories.updateTaskStatus(task.id, status.name)
    }

    private suspend fun requireTask(id: String): ConversationTaskEntity {
        validateIdentifier(id, "Task ID", required = true)
        return checkNotNull(dao.get(id)) { "Conversation task does not exist" }
    }

    private fun ConversationTaskEntity.toDomain(): ConversationTask {
        check((replyCiphertext == null) == (replyIv == null)) { "Stored reply context is corrupt" }
        val source = sourceMetadata().copy(
            replyContext = if (replyCiphertext == null) "" else {
                check(replyCiphertext.isNotBlank() && !replyIv.isNullOrBlank()) { "Stored reply context is corrupt" }
                try {
                    cipher.decrypt(EncryptedSecret(replyCiphertext, replyIv))
                } catch (_: Exception) {
                    throw IllegalStateException("Stored reply context cannot be decrypted")
                }
            },
        )
        validateSource(source)
        check(query.isNotBlank() && query.length <= MAX_TEXT_CHARS) { "Stored conversation request is corrupt" }
        check(reply == null || (reply.isNotBlank() && reply.length <= MAX_TEXT_CHARS)) { "Stored conversation reply is corrupt" }
        val state = validStatus()
        check((state == ConversationTaskStatus.COMPLETED) == (reply != null)) { "Stored conversation result is corrupt" }
        return ConversationTask(id, source, query, createdAt, state, reply, error ?: deliveryError,
            validDelivery(), step, updatedAt, deliveryPartsSent, deliveryPartsTotal)
    }

    private fun ConversationTaskEntity.sourceMetadata() = ConversationSource(
        connectionId, connectionName, platform, accountId, connectionRevision,
        conversationId, senderId, messageId,
        policy = ConversationPolicy.valueOf(interactionPolicy),
    )

    private fun ConversationTaskEntity.memory(role: String, text: String, time: Long, source: ConversationSource) =
        AgentMemoryEntity(
            id = "$id:$role", turnId = id, role = role,
            type = if (role == "user") "pending_user_msg" else "assistant_msg",
            content = text,
            searchText = if (role == "user") "" else MemoryLexicalSearch.searchableText(text),
            createdAtEpochMillis = time, taskId = id, sourceConnectionId = connectionId,
            sourceName = connectionName, sourcePlatform = platform,
            sourceProvenance = source.provenance(),
            taskStatus = if (role == "user") status else ConversationTaskStatus.COMPLETED.name,
        )

    companion object {
        const val MAX_TEXT_CHARS = 20_000
        const val MAX_PENDING_TASKS = 64
        const val MAX_PENDING_PER_CONNECTION = 16
        const val MAX_RETAINED_TASKS = 5_000
        val QUEUE_TTL_MILLIS: Long = Duration.ofMinutes(30).toMillis()
        val RECEIPT_RETENTION_MILLIS: Long = Duration.ofDays(30).toMillis()
    }
}

private val TERMINAL_STATUSES = setOf(
    ConversationTaskStatus.COMPLETED, ConversationTaskStatus.FAILED, ConversationTaskStatus.CANCELLED,
    ConversationTaskStatus.INTERRUPTED, ConversationTaskStatus.EXPIRED,
)

private fun ConversationTaskEntity.validStatus(): ConversationTaskStatus =
    ConversationTaskStatus.entries.firstOrNull { it.name == status }
        ?: error("Stored conversation status is corrupt")

private fun ConversationTaskEntity.validDelivery(): ConversationDeliveryStatus =
    ConversationDeliveryStatus.entries.firstOrNull { it.name == delivery }
        ?: error("Stored conversation delivery status is corrupt")

private fun validateIdentifier(value: String, name: String, required: Boolean = false) {
    require(value.length <= 512 && (!required || value.isNotBlank()) && value.none(Char::isISOControl)) {
        "$name is invalid"
    }
}

private fun validateSource(source: ConversationSource) {
    source.connectionId?.let { validateIdentifier(it, "Connection ID", required = true) }
    validateIdentifier(source.platform, "Platform", required = true)
    validateIdentifier(source.accountId, "Account ID")
    validateIdentifier(source.conversationId, "Conversation ID")
    validateIdentifier(source.senderId, "Sender ID")
    validateIdentifier(source.messageId, "Message ID", required = !source.local)
    require(source.connectionRevision >= 0) { "Connection revision is invalid" }
    require(source.connectionName.length <= 200 && source.connectionName.none(Char::isISOControl)) {
        "Connection display name is invalid"
    }
    require(source.replyContext.length <= if (source.replyEvent) 160_000 else 16_384) { "Reply context is too large" }
    require(source.local == (source.platform == "local")) { "Source platform does not match its connection" }
}

private fun validateProgress(step: String, error: String?) {
    require(step.length <= 512 && (error == null || error.length <= 2_000)) { "Task progress is too large" }
}

private fun ConversationSource.provenance(): String = buildJsonObject {
    put("kind", if (local) "local" else "channel")
    connectionId?.let { put("connection_id", it) }
    put("platform", platform)
    put("account_id", accountId)
    put("connection_revision", connectionRevision)
    put("conversation_id", conversationId)
    put("sender_id", senderId)
    put("message_id", messageId)
    put("display_name_untrusted", connectionName)
}.toString()
