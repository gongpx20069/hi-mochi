package com.example.mochi_pet.feature.home

import com.example.mochi_pet.core.agentlink.AgentLinkChatLink
import com.example.mochi_pet.core.agentlink.FollowedAgentLinkTask
import com.example.mochi_pet.core.extensions.TermuxTaskView
import com.example.mochi_pet.core.schedule.AgentSchedule
import com.example.mochi_pet.core.schedule.AgentScheduleResult
import com.example.mochi_pet.core.schedule.AgentScheduleType
import com.example.mochi_pet.core.tasks.AgentTaskView
import com.example.mochi_pet.core.tasks.TaskStatus
import com.example.mochi_pet.platform.browser.PageCondition
import java.time.Instant
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

internal enum class TaskFilter(val label: String) {
    ALL("All tasks"), ACTIVE("In progress"), ATTENTION("Needs attention"), PLANNED("Schedules"), HISTORY("Finished"),
}

internal sealed interface TaskReference {
    data class WorkBuddy(val reply: String) : TaskReference
    data class Reply(val watch: com.example.mochi_pet.platform.followup.Watch) : TaskReference
    data class Agent(val value: AgentTaskView) : TaskReference
    data class Schedule(val value: AgentSchedule) : TaskReference
    data class Shell(val value: TermuxTaskView) : TaskReference
    data class Remote(val link: AgentLinkChatLink, val taskId: String?, val result: FollowedAgentLinkTask? = null) : TaskReference
}

internal data class DashboardTask(
    val key: String,
    val title: String,
    val source: String,
    val status: TaskStatus?,
    val statusLabel: String,
    val reference: TaskReference,
    val time: Instant? = null,
    val attention: Boolean = status == TaskStatus.FAILED,
    val unread: Boolean = false,
) {
    val active: Boolean get() = status in setOf(TaskStatus.QUEUED, TaskStatus.RUNNING, TaskStatus.PAUSED, TaskStatus.STOPPING)
    fun matches(filter: TaskFilter): Boolean = when (filter) {
        TaskFilter.ALL -> true
        TaskFilter.ACTIVE -> active
        TaskFilter.ATTENTION -> attention
        TaskFilter.PLANNED -> reference is TaskReference.Schedule
        TaskFilter.HISTORY -> status in setOf(TaskStatus.SUCCEEDED, TaskStatus.FAILED, TaskStatus.CANCELLED) ||
            (reference as? TaskReference.Remote)?.result?.receipt?.terminal == true
    }
}

internal fun taskDashboard(
    state: TaskCenterUiState,
    agents: List<AgentTaskView>,
    termux: List<TermuxTaskView>,
): List<DashboardTask> = buildList {
    state.workBuddy?.let { update ->
        val waiting = update.result.isEmpty()
        add(DashboardTask(
            update.key, update.title, "WorkBuddy", if (waiting) TaskStatus.QUEUED else TaskStatus.UNKNOWN,
            if (waiting) "Waiting for a reply" else "New WorkBuddy message",
            TaskReference.WorkBuddy(update.result), Instant.ofEpochMilli(update.updatedAt),
            attention = !waiting, unread = !waiting,
        ))
    }
    state.replyWatches.forEach { watch ->
        val checking = state.checkingReply == watch.id
        val web = watch.target as? com.example.mochi_pet.platform.followup.BrowserTarget
        val rule = web?.rule
        add(DashboardTask(
            "reply:${watch.id}", watch.target.title, if (web == null) "Follow-up" else "Browser follow-up",
            if (checking) TaskStatus.RUNNING else TaskStatus.QUEUED,
            when {
                checking -> "Checking"
                watch.unavailable -> if (web == null) "Source unavailable" else "Page unavailable"
                web == null -> "Waiting for conditions"
                rule != null -> when (rule.condition) {
                    PageCondition.UNREAD -> "Waiting for unread messages"
                    PageCondition.TEXT_CHANGED -> "Waiting for text to change"
                    PageCondition.NUMBER_BELOW -> "Waiting for a lower value"
                    PageCondition.BUTTON_ENABLED -> "Waiting for the button to become available"
                    PageCondition.NEW_ITEM -> "Waiting for a new list item"
                    PageCondition.CUSTOM, PageCondition.FIELDS -> "Waiting for web conditions"
                }
                else -> "Waiting for a reply"
            }, TaskReference.Reply(watch), Instant.ofEpochMilli(watch.expiresAt), attention = watch.unavailable,
        ))
    }
    agents.filter { it.scheduleId != null }.forEach { task ->
        val mergedSchedule = task.active && task.actor == "main" &&
            state.schedules.any { it.id == task.scheduleId }
        if (!mergedSchedule) add(DashboardTask(
            "agent:${task.id}", task.title,
            if (task.actor != "main") "Subagent" else if (task.scheduleId != null) "Scheduled Agent" else "Mochi Agent",
            task.status, task.status.label(), TaskReference.Agent(task), task.updatedAt,
        ))
    }
    state.schedules.forEach { schedule ->
        val running = agents.any { it.active && it.actor == "main" && it.scheduleId == schedule.id }
        val status = if (running) TaskStatus.RUNNING else state.scheduleStatuses[schedule.id]
        add(DashboardTask(
            "schedule:${schedule.id}", schedule.name, "Scheduled Agent", status,
            status?.label() ?: when {
                schedule.enabled -> "Scheduled"
                schedule.type == AgentScheduleType.ONCE && schedule.lastResult != null -> "Schedule ended"
                else -> "Paused"
            }, TaskReference.Schedule(schedule),
            schedule.nextRunAt, attention = !running && schedule.lastResult == AgentScheduleResult.FAILED,
        ))
    }
    termux.forEach { task ->
        val status = termuxTaskStatus(task)
        add(DashboardTask("shell:${task.id}", "Shell task", "Termux", status, status.label(),
            TaskReference.Shell(task), attention = status == TaskStatus.FAILED || status == TaskStatus.UNKNOWN))
    }
    state.remoteResults.forEach { result ->
        val status = when (result.receipt?.state) {
            "starting", "queued" -> TaskStatus.QUEUED
            "running" -> TaskStatus.RUNNING
            "completed" -> TaskStatus.SUCCEEDED
            "failed" -> TaskStatus.FAILED
            "cancelled" -> TaskStatus.CANCELLED
            else -> TaskStatus.UNKNOWN
        }
        add(DashboardTask(
            "receipt:${result.key}", result.title, "AgentLink", status,
            when (result.receipt?.state) {
                "completed" -> "Remote run ended"
                "waitingApproval" -> "Waiting for your approval"
                "interrupted" -> "Outcome unconfirmed"
                else -> status.label()
            }, TaskReference.Remote(result.link, result.taskId, result),
            result.receipt?.updatedAt?.let(Instant::ofEpochMilli),
            attention = result.unread || result.receipt?.state in setOf("waitingApproval", "failed", "interrupted"),
            unread = result.unread,
        ))
    }
    state.agentLink.links.forEach { link ->
        val prefix = "remote:${link.machineId.length}:${link.machineId}:${link.chatId.length}:${link.chatId}"
        val followed = state.remoteResults.filter { it.machineId == link.machineId && it.chatId == link.chatId }
        val snapshots = state.remoteTasks.filter { it.link.machineId == link.machineId && it.link.chatId == link.chatId &&
            followed.none { followedTask -> followedTask.taskId == it.id } }
        if (snapshots.isEmpty() && followed.isEmpty()) {
            add(DashboardTask(prefix, link.title, "AgentLink", null,
                if ((link.machineId to link.chatId) in state.checkedChats) "Linked chat" else "Remote status not checked",
                TaskReference.Remote(link, null), state.remoteCheckedAt, attention = link.outcomeUnknown))
        } else snapshots.forEach { task ->
            add(DashboardTask("$prefix:${task.id}", link.title, "AgentLink", task.status, task.status.label(),
                TaskReference.Remote(link, task.id), state.remoteCheckedAt,
                attention = link.outcomeUnknown || task.status == TaskStatus.FAILED))
        }
    }
}.sortedWith(compareByDescending<DashboardTask> { it.active }.thenByDescending { it.attention })

internal fun termuxTaskStatus(task: TermuxTaskView): TaskStatus =
    when (((task.result.data as? JsonObject)?.get("state") as? JsonPrimitive)?.content) {
        "submitted" -> TaskStatus.QUEUED
        "running" -> TaskStatus.RUNNING
        "stopping" -> TaskStatus.STOPPING
        "succeeded" -> TaskStatus.SUCCEEDED
        "failed", "timed_out" -> TaskStatus.FAILED
        "stopped", "cancelled" -> TaskStatus.CANCELLED
        else -> TaskStatus.UNKNOWN
    }

internal fun TaskStatus.label(): String = when (this) {
    TaskStatus.QUEUED -> "Queued"
    TaskStatus.RUNNING -> "Running"
    TaskStatus.PAUSED -> "Paused"
    TaskStatus.SUCCEEDED -> "Completed"
    TaskStatus.FAILED -> "Failed"
    TaskStatus.CANCELLED -> "Cancelled"
    TaskStatus.STOPPING -> "Stop requested"
    TaskStatus.UNKNOWN -> "State unknown"
}
