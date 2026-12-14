package com.example.mochi_pet.core.agentlink

import kotlinx.coroutines.flow.StateFlow
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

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
data class AgentLinkReport(val tasks: List<FollowedAgentLinkTask>, val remainingCount: Int = 0) {
    val versions: List<AgentLinkResultVersion> get() =
        tasks.map { AgentLinkResultVersion(it.key, checkNotNull(it.receipt).revision) }

    fun contextData(): String = buildJsonArray {
        tasks.forEach { task ->
            val receipt = checkNotNull(task.receipt)
            add(buildJsonObject {
                put("title", task.title)
                put("state", receipt.state)
                put("result", receipt.resultText)
                put("result_truncated", receipt.resultTruncated)
            })
        }
    }.toString()

    fun isReadable(state: AgentLinkResultState): Boolean =
        state.canAnnounce && tasks.all { task ->
            task.machineId in state.readableMachineIds && state.tasks.any { it.key == task.key }
        }
}

interface AgentLinkResultRepository {
    val state: StateFlow<AgentLinkResultState>
    suspend fun load()
    suspend fun follow(task: FollowedAgentLinkTask)
    suspend fun receive(key: String, receipt: AgentLinkReceipt)
    suspend fun acknowledge(versions: List<AgentLinkResultVersion>, viewed: Boolean, announced: Boolean)
    suspend fun clear()
    fun availability(allowed: Boolean, error: String? = null, readableMachineIds: Set<String> = emptySet())
}

fun AgentLinkResultState.pendingReport(): AgentLinkReport? =
    if (canAnnounce) pendingReports.takeIf { it.isNotEmpty() }?.let(::AgentLinkReport) else null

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
