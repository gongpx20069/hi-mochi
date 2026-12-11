package com.example.mochi_pet.core.channels

import com.example.mochi_pet.core.database.dao.AgentMemoryDao
import com.example.mochi_pet.core.database.dao.ConversationTaskDao
import java.time.LocalDate
import java.time.ZoneId
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map

data class ChannelHistorySource(val id: String, val name: String, val platform: String)

data class ChannelMessageSummary(
    val id: String,
    val taskId: String,
    val connectionId: String,
    val sourceName: String,
    val platform: String,
    val createdAt: Long,
    val preview: String,
    val status: String?,
)

data class ChannelMessageContent(
    val role: String, val content: String, val createdAt: Long,
    val imageId: String? = null, val fileId: String? = null,
)
data class ChannelMessageCursor(val createdAt: Long, val id: String)
data class ChannelMessageFilter(
    val connectionId: String? = null,
    val from: LocalDate? = null,
    val through: LocalDate? = null,
) {
    init { require(from == null || through == null || !from.isAfter(through)) }
}
data class ChannelMessagePage(val messages: List<ChannelMessageSummary> = emptyList(), val hasNext: Boolean = false)
data class ChannelMessageDetail(val messages: List<ChannelMessageContent>, val receipt: ConversationTaskSummary?)

interface ChannelMessageHistory {
    fun sources(): Flow<List<ChannelHistorySource>>
    fun page(filter: ChannelMessageFilter, cursor: ChannelMessageCursor?): Flow<ChannelMessagePage>
    fun detail(message: ChannelMessageSummary): Flow<ChannelMessageDetail>
}

class RoomChannelMessageHistory(
    private val memories: AgentMemoryDao,
    private val tasks: ConversationTaskDao,
    private val zone: ZoneId = ZoneId.systemDefault(),
) : ChannelMessageHistory {
    override fun sources() = memories.observeChannelSources().distinctUntilChanged()

    override fun page(filter: ChannelMessageFilter, cursor: ChannelMessageCursor?): Flow<ChannelMessagePage> {
        val start = filter.from?.atStartOfDay(zone)?.toInstant()?.toEpochMilli() ?: Long.MIN_VALUE
        val end = filter.through?.plusDays(1)?.atStartOfDay(zone)?.toInstant()?.toEpochMilli() ?: Long.MAX_VALUE
        val before = cursor?.createdAt ?: Long.MAX_VALUE
        val beforeId = cursor?.id.orEmpty()
        val rows = if (filter.connectionId == null) {
            memories.observeChannelMessages(start, end, before, beforeId)
        } else {
            memories.observeConnectionMessages(filter.connectionId, start, end, before, beforeId)
        }
        return rows.map { ChannelMessagePage(it.take(20), it.size > 20) }.distinctUntilChanged()
    }

    override fun detail(message: ChannelMessageSummary): Flow<ChannelMessageDetail> =
        combine(
            memories.observeChannelConversation(message.taskId, message.connectionId),
            tasks.observeSummary(message.taskId),
        ) { messages, receipt -> ChannelMessageDetail(messages, receipt) }.distinctUntilChanged()
}
