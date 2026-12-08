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
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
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
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.mochi_ui.mochiColor

@Composable
internal fun CompanionTaskQueue(state: ConversationUiState, onCancel: (String) -> Unit) {
    val tasks = remember(state.tasks) { companionQueueTasks(state.tasks) }
    val current = tasks.firstOrNull { it.executing }
    val waiting = remember(tasks, current?.id) { tasks.filterNot { it.id == current?.id } }
    var selectedId by rememberSaveable { mutableStateOf<String?>(null) }
    var confirmStop by rememberSaveable(selectedId) { mutableStateOf(false) }
    AnimatedVisibility(
        visible = tasks.isNotEmpty(),
        enter = fadeIn(tween(220)) + slideInVertically(tween(220)) { it / 4 },
        exit = fadeOut(tween(160)) + slideOutVertically(tween(160)) { it / 4 },
    ) {
        Surface(
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp).testTag("companion-task-queue"),
            shape = RoundedCornerShape(16.dp),
            color = mochiColor(Color(0xFF211C28), MaterialTheme.colorScheme.surface),
        ) {
            BoxWithConstraints(Modifier.fillMaxWidth().padding(horizontal = 4.dp)) {
                val pinnedWidth = if (waiting.isEmpty()) 220.dp else maxWidth * .55f
                Row(
                    Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.Top,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    if (current != null) {
                        CompanionTaskChip(current, Modifier.padding(bottom = 8.dp).widthIn(max = pinnedWidth), active = true) {
                            selectedId = current.id
                        }
                    }
                    if (waiting.isNotEmpty()) {
                        WaitingTaskPager(waiting, Modifier.weight(1f)) { selectedId = it }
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

@Composable
private fun WaitingTaskPager(tasks: List<ConversationTaskChip>, modifier: Modifier, onSelect: (String) -> Unit) {
    val pager = rememberPagerState(pageCount = { tasks.size })
    Column(modifier.clipToBounds()) {
        HorizontalPager(
            state = pager,
            modifier = Modifier.fillMaxWidth().testTag("companion-queue-items"),
            pageSpacing = 6.dp,
            key = { tasks[it].id },
            userScrollEnabled = tasks.size > 1,
        ) { index ->
            val task = tasks[index]
            CompanionTaskChip(task, Modifier.fillMaxWidth()) { onSelect(task.id) }
        }
        Box(Modifier.fillMaxWidth().height(8.dp)) {
            if (tasks.size > 1) {
                val selected = pager.settledPage.coerceIn(tasks.indices)
                val start = (selected - 2).coerceIn(0, (tasks.size - 5).coerceAtLeast(0))
                Row(
                    Modifier.align(Alignment.Center).testTag("companion-queue-pages").semantics {
                        stateDescription = "${localizeUiText("Queued")}: ${selected + 1}/${tasks.size}"
                    },
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    repeat(minOf(tasks.size, 5)) { offset ->
                        Box(
                            Modifier.size(3.dp).background(
                                if (start + offset == selected) MaterialTheme.colorScheme.primary
                                else MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = .35f),
                                CircleShape,
                            ),
                        )
                    }
                }
            }
        }
    }
}

@Composable
internal fun CompanionBrowserFrame(
    state: ConversationUiState,
    onCancel: (String) -> Unit,
    browser: @Composable () -> Unit,
) {
    Column(Modifier.fillMaxSize()) {
        Box(Modifier.weight(1f).fillMaxWidth()) { browser() }
        CompanionTaskQueue(state, onCancel)
    }
}

@Composable
private fun CompanionTaskChip(
    task: ConversationTaskChip,
    modifier: Modifier,
    active: Boolean = false,
    onClick: () -> Unit,
) {
    val source = if (task.sourceLocal) localizeUiText("Local") else task.source
    Surface(
        onClick = onClick,
        modifier = modifier.heightIn(min = 48.dp).testTag("companion-task-${task.id}").semantics {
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
            if (active) TaskActivityDot()
            MaterialText(source, maxLines = 1, overflow = TextOverflow.Ellipsis,
                modifier = Modifier.widthIn(max = 56.dp),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant)
            if (task.requestPreview.isNotBlank()) {
                MaterialText(task.requestPreview, maxLines = 1, overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f, fill = false).widthIn(max = 120.dp),
                    style = MaterialTheme.typography.labelSmall)
            }
            if (task.status == "PAUSED") {
                MaterialText("\u2161", Modifier.clearAndSetSemantics {}, maxLines = 1,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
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
