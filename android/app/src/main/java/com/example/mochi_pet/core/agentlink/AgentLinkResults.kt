package com.example.mochi_pet.core.agentlink

import kotlinx.coroutines.flow.StateFlow
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.longOrNull

@Serializable
data class AgentLinkReceipt(
    val chatId: String,
    val taskId: String,
    val source: String,
    val state: String,
    val revision: Long,
    val updatedAt: Long,
    val resultText: String = "",
    val resultTruncated: Boolean = false,
) {
    val terminal: Boolean get() = state in setOf("completed", "failed", "cancelled", "interrupted")
    val actionable: Boolean get() = terminal || state == "waitingApproval"
}

@Serializable
data class FollowedAgentLinkTask(
    val machineId: String,
    val chatId: String,
    val taskId: String,
    val title: String,
    val receipt: AgentLinkReceipt? = null,
    val viewedRevision: Long = -1,
    val announcedRevision: Long = -1,
) {
    val key: String get() = "${machineId.length}:$machineId:${chatId.length}:$chatId:$taskId"
    val unread: Boolean get() = receipt?.let { it.actionable && it.revision > viewedRevision } == true
    val pendingAnnouncement: Boolean get() = receipt?.let { it.actionable && it.revision > announcedRevision } == true
    val link: AgentLinkChatLink get() = AgentLinkChatLink(machineId, chatId, title, taskId = taskId)
}

data class AgentLinkResultState(
    val tasks: List<FollowedAgentLinkTask> = emptyList(),
    val canAnnounce: Boolean = false,
    val error: String? = null,
    val readableMachineIds: Set<String> = emptySet(),
) {
    val pendingReports: List<FollowedAgentLinkTask> get() =
        tasks.filter { it.pendingAnnouncement && it.machineId in readableMachineIds }
            .sortedWith(compareBy<FollowedAgentLinkTask> {
                if (it.receipt?.state in setOf("waitingApproval", "failed", "interrupted")) 0 else 1
            }.thenByDescending { it.receipt?.updatedAt })
}

data class AgentLinkResultVersion(val key: String, val revision: Long)
data class AgentLinkBriefing(val text: String, val versions: List<AgentLinkResultVersion>)

interface AgentLinkResultRepository {
    val state: StateFlow<AgentLinkResultState>
    suspend fun load()
    suspend fun follow(task: FollowedAgentLinkTask)
    suspend fun receive(key: String, receipt: AgentLinkReceipt)
    suspend fun acknowledge(versions: List<AgentLinkResultVersion>, viewed: Boolean, announced: Boolean)
    suspend fun clear()
    fun availability(allowed: Boolean, error: String? = null, readableMachineIds: Set<String> = emptySet())
}

fun AgentLinkResultState.briefing(chinese: Boolean): AgentLinkBriefing? {
    if (!canAnnounce) return null
    val pending = pendingReports
    if (pending.isEmpty()) return null
    val batch = pending.take(3)
    val text = buildString {
        append(if (chinese) "先报个远端进展。" else "A quick remote update. ")
        batch.forEach { task ->
            val receipt = checkNotNull(task.receipt)
            append(task.title.reportExcerpt(40))
            append(if (chinese) "：" else ": ")
            append(when (receipt.state) {
                "waitingApproval" -> if (chinese) "需要你确认。" else "needs your approval. "
                "failed" -> if (chinese) "执行失败。" else "failed. "
                "interrupted" -> if (chinese) "执行中断，结果尚未确认。" else "was interrupted; the outcome is unconfirmed. "
                "cancelled" -> if (chinese) "已取消。" else "was cancelled. "
                else -> if (chinese) "远端执行已结束。" else "the remote run ended. "
            })
            if (receipt.resultText.isNotBlank()) {
                append(if (chinese) "远端回复摘录：" else "Remote answer excerpt: ")
                append(receipt.resultText.reportExcerpt(120))
                append(if (chinese) "。" else ". ")
            }
        }
        if (pending.size > batch.size) {
            val remaining = pending.size - batch.size
            append(if (chinese) "还有${remaining}项更新留在待汇报列表。" else "$remaining more updates remain in the list.")
        }
    }
    return AgentLinkBriefing(text, batch.map { AgentLinkResultVersion(it.key, checkNotNull(it.receipt).revision) })
}

private fun String.reportExcerpt(limit: Int): String {
    val text = replace(Regex("\\s+"), " ").trim()
    return if (text.codePointCount(0, text.length) <= limit) text
    else text.substring(0, text.offsetByCodePoints(0, limit)) + "..."
}

fun parseAgentLinkReceipt(data: JsonObject, expected: FollowedAgentLinkTask): AgentLinkReceipt {
    check((data["online"] as? JsonPrimitive)?.takeIf { !it.isString }?.booleanOrNull == true) { "Remote observation is not live" }
    val task = data["task"] as? JsonObject ?: error("Missing task receipt")
    fun text(name: String): String = (task[name] as? JsonPrimitive)?.takeIf { it.isString }?.content
        ?: error("Invalid task receipt field")
    val receipt = AgentLinkReceipt(
        chatId = text("chatId"), taskId = text("taskId"), source = text("source"),
        state = text("state"),
        revision = (task["revision"] as? JsonPrimitive)?.takeIf { !it.isString }?.longOrNull
            ?.takeIf { it >= 0 } ?: error("Invalid task revision"),
        updatedAt = (task["updatedAt"] as? JsonPrimitive)?.takeIf { !it.isString }?.longOrNull
            ?.takeIf { it >= 0 } ?: error("Invalid task timestamp"),
        resultText = text("resultText"),
        resultTruncated = (task["resultTruncated"] as? JsonPrimitive)?.takeIf { !it.isString }?.booleanOrNull
            ?: error("Invalid task truncation flag"),
    )
    check(receipt.chatId == expected.chatId && receipt.taskId == expected.taskId && receipt.source == "mochi") {
        "Task receipt identity or provenance mismatch"
    }
    check(receipt.state in setOf("starting", "queued", "running", "waitingApproval", "completed", "failed", "cancelled", "interrupted")) {
        "Unsupported task state"
    }
    // The bridge bounds Unicode code points; supplementary characters use two UTF-16 units.
    check(receipt.resultText.codePointCount(0, receipt.resultText.length) <= 2000) { "Task result is too large" }
    return receipt
}
