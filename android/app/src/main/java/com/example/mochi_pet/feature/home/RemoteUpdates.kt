package com.example.mochi_pet.feature.home

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text as MaterialText
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.Alignment
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.mochi_pet.core.agentlink.FollowedAgentLinkTask
import com.example.mochi_pet.core.agent.PendingUpdate

@Composable
internal fun CompanionTaskUpdates(
    state: ConversationUiState,
    onOpen: (FollowedAgentLinkTask) -> Unit,
    onCancel: (String) -> Unit,
    onAcknowledge: () -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        RemoteUpdates(state.pendingRemoteReports, onOpen, onAcknowledge, compact = true)
        CompanionTaskQueue(state, onCancel)
    }
}

@Composable
internal fun RemoteUpdates(
    tasks: List<PendingUpdate>,
    onOpen: (FollowedAgentLinkTask) -> Unit,
    onAcknowledge: () -> Unit,
    compact: Boolean = false,
) {
    if (tasks.isEmpty()) return
    var expanded by rememberSaveable { mutableStateOf(false) }
    Surface(
        modifier = Modifier.widthIn(max = if (compact) 320.dp else 600.dp)
            .fillMaxWidth().testTag("remote-updates")
            .clickable(role = Role.Button) { expanded = true },
        shape = RoundedCornerShape(18.dp),
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.secondary.copy(alpha = .3f)),
    ) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("Pending updates", modifier = Modifier.weight(1f),
                    fontWeight = FontWeight.SemiBold, color = MaterialTheme.colorScheme.secondary)
                TextButton(onClick = onAcknowledge, modifier = Modifier.testTag("acknowledge-remote-updates")) {
                    Text("All noted", style = MaterialTheme.typography.labelMedium)
                }
            }
            tasks.take(2).forEach { task ->
                MaterialText(
                    "${task.title} · ${localizeUiText(remoteUpdateStatus(task))}",
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    style = MaterialTheme.typography.bodySmall,
                )
            }
            if (!compact || tasks.size > 2) {
                MaterialText(
                    "${localizeUiText("View updates")} (${tasks.size})",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.secondary,
                )
            }
        }
    }
    if (expanded) {
        AlertDialog(
            onDismissRequest = { expanded = false },
            title = { Text("Pending updates") },
            text = {
                LazyColumn(Modifier.heightIn(max = 400.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
                    items(tasks, key = { it.key }) { task ->
                        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            MaterialText(task.title, fontWeight = FontWeight.SemiBold)
                            Text(remoteUpdateStatus(task))
                            task.result.takeIf(String::isNotBlank)?.let { MaterialText(it) }
                            if (task !is FollowedAgentLinkTask) return@Column
                            if (task.receipt?.resultTruncated == true) {
                                Text("Result excerpt shortened. Open AgentLink for the full answer.")
                            }
                            Text("Remote run state is not verification that your request was fulfilled.",
                                style = MaterialTheme.typography.bodySmall)
                            TextButton({ expanded = false; onOpen(task) }) { Text("Open or continue in AgentLink") }
                        }
                    }
                }
            },
            confirmButton = { TextButton({ expanded = false }) { Text("Close") } },
        )
    }
}

private fun remoteUpdateStatus(task: PendingUpdate): String = if (task.source == "workbuddy") "New WorkBuddy message"
else if (task !is FollowedAgentLinkTask) "Follow-up" else when (task.state) {
    "completed" -> "Remote run ended"
    "waitingApproval" -> "Waiting for your approval"
    "failed" -> "Failed"
    "cancelled" -> "Cancelled"
    else -> "Outcome unconfirmed"
}
