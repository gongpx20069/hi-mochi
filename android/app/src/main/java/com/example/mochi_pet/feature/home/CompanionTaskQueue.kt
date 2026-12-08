package com.example.mochi_pet.feature.home

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text as MaterialText
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.mochi_ui.mochiColor

@Composable
internal fun CompanionTaskQueue(state: ConversationUiState, onCancel: (String) -> Unit) {
    val tasks = remember(state.tasks) { companionQueueTasks(state.tasks) }
    var collapsed by rememberSaveable { mutableStateOf(false) }
    var selectedId by rememberSaveable { mutableStateOf<String?>(null) }
    var confirmStop by rememberSaveable(selectedId) { mutableStateOf(false) }
    AnimatedVisibility(
        visible = tasks.isNotEmpty(),
        enter = fadeIn(tween(220)) + slideInVertically(tween(220)) { it / 4 },
        exit = fadeOut(tween(160)) + slideOutVertically(tween(160)) { it / 4 },
    ) {
        Surface(
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 8.dp).testTag("companion-task-queue"),
            shape = RoundedCornerShape(16.dp),
            color = mochiColor(Color(0xFF211C28), MaterialTheme.colorScheme.surface),
        ) {
            Row(
                Modifier.padding(horizontal = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                TextButton(
                    onClick = { collapsed = !collapsed },
                    modifier = Modifier.testTag("companion-queue-toggle").semantics {
                        contentDescription = localizeUiText(if (collapsed) "Expand task queue" else "Collapse task queue")
                    },
                ) {
                    if (collapsed && tasks.any { it.executing }) {
                        TaskActivityDot()
                    }
                    Text("${localizeUiText("Tasks")} ${tasks.size}", maxLines = 1,
                        style = MaterialTheme.typography.labelSmall)
                }
                if (!collapsed) {
                    LazyRow(
                        Modifier.weight(1f).testTag("companion-queue-items"),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        items(tasks, key = { it.id }) { task ->
                            val source = if (task.sourceLocal) localizeUiText("Local") else task.source
                            Surface(
                                onClick = { selectedId = task.id },
                                modifier = Modifier.widthIn(max = 220.dp).heightIn(min = 48.dp)
                                    .testTag("companion-task-${task.id}").semantics {
                                        contentDescription = "$source, ${localizeUiText(task.status)}, ${task.requestPreview}"
                                    },
                                shape = RoundedCornerShape(12.dp),
                                color = MaterialTheme.colorScheme.surface,
                                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                            ) {
                                Row(
                                    Modifier.padding(horizontal = 10.dp, vertical = 8.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                                ) {
                                    if (task.executing) TaskActivityDot()
                                    MaterialText(source, maxLines = 1, overflow = TextOverflow.Ellipsis,
                                        modifier = Modifier.widthIn(max = 72.dp),
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant)
                                    if (task.requestPreview.isNotBlank()) {
                                        MaterialText(task.requestPreview, maxLines = 1, overflow = TextOverflow.Ellipsis,
                                            modifier = Modifier.weight(1f, fill = false).widthIn(max = 120.dp),
                                            style = MaterialTheme.typography.labelSmall)
                                    }
                                    if (task.status == "PAUSED") {
                                        Text("Paused", maxLines = 1, style = MaterialTheme.typography.labelSmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant)
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
    state.tasks.firstOrNull { it.id == selectedId }?.let { task ->
        val waiting = state.taskProgress?.localWaitReason
        val displayed = if (task.sourceLocal && task.status == "QUEUED" && waiting != null) {
            task.copy(step = waiting)
        } else task
        AlertDialog(
            onDismissRequest = { selectedId = null },
            title = { Text(if (confirmStop) "Stop this task?" else "Task details") },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    MaterialText(task.requestPreview)
                    if (confirmStop) {
                        Text("Only this task will stop. Actions already sent to external services cannot be undone.")
                    } else {
                        ConversationTaskRow(displayed, { confirmStop = true }, progress = state.taskProgress)
                    }
                }
            },
            confirmButton = {
                if (confirmStop && task.status in unfinishedConversationStatuses) {
                    TextButton(onClick = { onCancel(task.id); selectedId = null }) { Text("Stop") }
                } else {
                    TextButton(onClick = { selectedId = null }) { Text("Close") }
                }
            },
            dismissButton = {
                if (confirmStop) TextButton(onClick = { confirmStop = false }) { Text("Cancel") }
            },
        )
    }
}

private val ConversationTaskChip.executing: Boolean
    get() = status == "RUNNING" || status == "PAUSING"

@Composable
private fun TaskActivityDot() {
    val transition = rememberInfiniteTransition(label = "companion-task-pulse")
    val alpha = transition.animateFloat(
        .35f, 1f, infiniteRepeatable(tween(800), RepeatMode.Reverse), label = "task-dot-alpha",
    )
    Box(
        Modifier.padding(end = 4.dp).size(6.dp).testTag("companion-activity-dot")
            .graphicsLayer { this.alpha = alpha.value }
            .background(MaterialTheme.colorScheme.primary, CircleShape),
    )
}
