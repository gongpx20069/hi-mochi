package com.example.mochi_pet.feature.home

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.TextButton
import androidx.compose.material3.Text as MaterialText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.example.mochi_pet.MochiApplication
import com.example.mochi_pet.core.channels.ChannelConnection
import com.example.mochi_pet.core.channels.ChannelDraft
import com.example.mochi_pet.core.channels.ChannelKind
import com.example.mochi_pet.platform.channels.ChannelLinkState

internal val channelPlatforms = listOf(ChannelKind.WECHAT, ChannelKind.FEISHU, ChannelKind.DINGTALK)

internal fun defaultChannelName(kind: ChannelKind, connections: List<ChannelConnection>): String {
    val base = channelPlatformLabel(kind.name)
    val used = connections.mapTo(hashSetOf()) { it.name.trim() }
    return generateSequence(1) { it + 1 }.map { "$base $it" }.first { it !in used }
}

internal fun channelPlatformLabel(platform: String): String = localizeUiText(when (platform) {
    "FEISHU" -> "Feishu"
    "DINGTALK" -> "DingTalk"
    "WECHAT" -> "WeChat"
    else -> "Local"
})

@Composable
internal fun ChannelsScreen() {
    val app = LocalContext.current.applicationContext as MochiApplication
    val model: ChannelsViewModel = viewModel(factory = remember(app) {
        viewModelFactory { initializer { ChannelsViewModel(app.conversationRuntime) } }
    })
    val connections by model.connections.collectAsStateWithLifecycle()
    val links by model.links.collectAsStateWithLifecycle()
    val tasks by model.taskCards.collectAsStateWithLifecycle()
    val feedback by model.feedback.collectAsStateWithLifecycle()
    val runtimeError by model.runtimeError.collectAsStateWithLifecycle()
    val saving by model.saving.collectAsStateWithLifecycle()
    var editing by remember { mutableStateOf<ChannelConnection?>(null) }
    var showEditor by remember { mutableStateOf(false) }
    var deleting by remember { mutableStateOf<ChannelConnection?>(null) }
    ChannelsSurface(connections, links, tasks, saving, feedback, runtimeError,
        onAdd = { editing = null; showEditor = true },
        onEdit = { editing = it; showEditor = true }, onRemove = { deleting = it },
        onEnabled = model::setEnabled, onCancel = model::cancelTask, onRetry = model::retryDelivery)
    if (showEditor) ChannelEditor(editing, connections, model) { model.cancelLogin(); showEditor = false }
    deleting?.let { connection ->
        AlertDialog(
            onDismissRequest = { deleting = null },
            title = { Text("Remove channel?") },
            text = { Text("Cancel its unfinished tasks and remove credentials. History is retained; pending replies will not be redirected.") },
            confirmButton = { TextButton({ model.remove(connection.id); deleting = null }) { Text("Remove") } },
            dismissButton = { TextButton({ deleting = null }) { Text("Cancel") } },
        )
    }
}

@Composable
internal fun ChannelsSurface(
    connections: List<ChannelConnection>,
    links: Map<String, ChannelLinkState>,
    tasks: List<ConversationTaskChip>,
    saving: Boolean = false,
    feedback: String? = null,
    runtimeError: String? = null,
    onAdd: () -> Unit,
    onEdit: (ChannelConnection) -> Unit,
    onRemove: (ChannelConnection) -> Unit,
    onEnabled: (String, Boolean) -> Unit,
    onCancel: (String) -> Unit,
    onRetry: (String) -> Unit,
) {
    var history by rememberSaveable { mutableStateOf(false) }
    var historyConnection by rememberSaveable { mutableStateOf<String?>(null) }
    var managing by rememberSaveable { mutableStateOf<String?>(null) }
    val orderedConnections = remember(connections) { connections.sortedBy { channelPlatforms.indexOf(it.kind) } }
    BackHandler(history) { history = false }
    val pendingCounts = remember(tasks) {
        tasks.filter { it.status in unfinishedConversationStatuses }.groupingBy { it.connectionId }.eachCount()
    }
    val historyTasks = remember(tasks, historyConnection, history) {
        if (!history) return@remember emptyList()
        val selected = tasks.filter { !it.sourceLocal && (historyConnection == null || it.connectionId == historyConnection) }
        selected.filter { it.status in unfinishedConversationStatuses } +
            selected.filterNot { it.status in unfinishedConversationStatuses }.takeLast(20).asReversed()
    }
    LazyColumn(Modifier.fillMaxSize().testTag("channels-screen"),
        state = remember(history, historyConnection) { LazyListState() },
        verticalArrangement = Arrangement.spacedBy(12.dp)) {
        item {
            Row(Modifier.fillMaxWidth().testTag("channel-header"), horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically) {
                Text(if (history) "Channel activity" else "Channels",
                    modifier = Modifier.weight(1f), style = MaterialTheme.typography.titleLarge)
                TextButton({
                    if (history) history = false else { historyConnection = null; history = true }
                }, Modifier.testTag("channel-activity")) { Text(if (history) "Back" else "View activity") }
            }
        }
        if (feedback != null) item { Text(requireNotNull(feedback), color = MaterialTheme.colorScheme.primary) }
        runtimeError?.let { error -> item { Text(error, color = MaterialTheme.colorScheme.error) } }
        if (history) {
            item {
                historyConnection?.let { id ->
                    connections.firstOrNull { it.id == id }?.let {
                        MaterialText(it.name, style = MaterialTheme.typography.titleMedium)
                    }
                    TextButton({ historyConnection = null }) { Text("All channels") }
                }
                Text("Active tasks and the latest 20 completed tasks. Messages remain in Mochi.",
                    style = MaterialTheme.typography.bodySmall)
            }
            if (historyTasks.isEmpty()) item { Text("No channel activity yet") }
            items(historyTasks, key = { "task:${it.id}" }) {
                ConversationTaskRow(it, onCancel, onRetry)
            }
            return@LazyColumn
        }
        item {
            Text("Chat with Mochi from the apps you already use.", style = MaterialTheme.typography.bodyMedium)
        }
        if (connections.isEmpty()) item {
            Surface(shape = RoundedCornerShape(24.dp), color = MaterialTheme.colorScheme.surfaceVariant) {
                Column(Modifier.fillMaxWidth().padding(20.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
                    ToolGlyphIcon(ToolGlyph.CHANNELS, Modifier.size(32.dp))
                    Text("Connect your first channel", style = MaterialTheme.typography.titleMedium)
                    Text("A channel is a message doorway to Mochi. Ask questions, look things up, or add reminders from WeChat, Feishu, or DingTalk.")
                    Text("Replies return to the same chat and also appear in Mochi. Channels share your configured model, history, and enabled tools.",
                        style = MaterialTheme.typography.bodySmall)
                    Button(onAdd, enabled = !saving, modifier = Modifier.fillMaxWidth()) { Text("Add channel") }
                    Text("Removing connections does not delete conversation history.",
                        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        }
        items(orderedConnections, key = { it.id }) { connection ->
            Surface(shape = RoundedCornerShape(20.dp), color = MaterialTheme.colorScheme.surfaceVariant) {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Surface(shape = CircleShape, color = MaterialTheme.colorScheme.primaryContainer) {
                            Box(Modifier.size(40.dp), contentAlignment = Alignment.Center) {
                                ToolGlyphIcon(ToolGlyph.CHANNELS, Modifier.size(20.dp))
                            }
                        }
                        Column(Modifier.weight(1f)) {
                            MaterialText(connection.name, maxLines = 2, overflow = TextOverflow.Ellipsis,
                                style = MaterialTheme.typography.titleMedium)
                            Text(channelPlatformLabel(connection.kind.name), style = MaterialTheme.typography.labelSmall)
                        }
                        Switch(connection.enabled, { onEnabled(connection.id, it) }, enabled = !saving,
                            modifier = Modifier.testTag("channel-receive-${connection.id}")
                                .semantics { contentDescription = localizeUiText("Receive messages") + ": " + connection.name })
                    }
                    Text(if (connection.enabled) links[connection.id]?.phase ?: "Connecting" else "Paused",
                        style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary)
                    if (connection.enabled) links[connection.id]?.error?.let {
                        Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
                    }
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        TextButton({ historyConnection = connection.id; history = true },
                            modifier = Modifier.testTag("channel-activity-${connection.id}")) {
                            val pending = pendingCounts[connection.id] ?: 0
                            Text(if (pending == 0) "View activity" else "${localizeUiText("Active tasks")}: $pending")
                        }
                        TextButton({ managing = if (managing == connection.id) null else connection.id },
                            enabled = !saving, modifier = Modifier.testTag("channel-manage-${connection.id}")) {
                            Text(if (managing == connection.id) "Done" else "Manage")
                        }
                    }
                    if (managing == connection.id) {
                        MaterialText(connection.accountId, style = MaterialTheme.typography.bodySmall)
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            TextButton({ onEdit(connection) }, enabled = !saving) { Text("Edit") }
                            TextButton({ onRemove(connection) }, enabled = !saving) {
                                Text("Remove", color = MaterialTheme.colorScheme.error)
                            }
                        }
                    }
                }
            }
        }
        if (connections.isNotEmpty()) item {
            Button(onAdd, enabled = !saving, modifier = Modifier.fillMaxWidth()) { Text("Add channel") }
        }
        item { Text("Mochi must be online. Android may interrupt background connections.",
            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
    }
}

@Composable
private fun ChannelEditor(
    connection: ChannelConnection?,
    connections: List<ChannelConnection>,
    model: ChannelsViewModel,
    onDismiss: () -> Unit,
) {
    val saving by model.saving.collectAsStateWithLifecycle()
    val feedback by model.feedback.collectAsStateWithLifecycle()
    val qr by model.qr.collectAsStateWithLifecycle()
    val verification by model.verification.collectAsStateWithLifecycle()
    DisposableEffect(Unit) { onDispose { model.cancelLogin() } }
    ChannelEditorForm(connection, connections, saving, feedback, qr, verification, model::save,
        model::loginWeChat, model::setVerificationCode, model::cancelLogin, onDismiss)
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun ChannelEditorForm(
    connection: ChannelConnection?,
    connections: List<ChannelConnection>,
    saving: Boolean,
    feedback: String?,
    qr: android.graphics.Bitmap?,
    verification: Boolean,
    onSave: (ChannelDraft) -> Unit,
    onLogin: (String, String?) -> Unit,
    onVerification: (String) -> Unit,
    onCancelLogin: () -> Unit,
    onDismiss: () -> Unit,
) {
    var kind by remember(connection?.id) { mutableStateOf(connection?.kind ?: ChannelKind.WECHAT) }
    var name by remember(connection?.id) { mutableStateOf(connection?.name ?: defaultChannelName(kind, connections)) }
    var customName by remember(connection?.id) { mutableStateOf(connection != null) }
    var appId by remember(connection?.id) { mutableStateOf(connection?.accountId.orEmpty()) }
    var owner by remember(connection?.id) { mutableStateOf(connection?.ownerId.orEmpty()) }
    var secret by remember { mutableStateOf("") }
    var consent by remember { mutableStateOf(connection != null) }
    var code by remember { mutableStateOf("") }
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
    ) {
        Column(Modifier.imePadding().verticalScroll(rememberScrollState()).padding(horizontal = 20.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(if (connection == null) "Add channel" else "Edit",
                    modifier = Modifier.weight(1f), style = MaterialTheme.typography.titleLarge)
                TextButton(onDismiss) { Text("Done") }
            }
            if (connection == null) FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                channelPlatforms.forEach { platform ->
                    FilterChip(kind == platform, {
                        kind = platform
                        if (!customName) name = defaultChannelName(platform, connections)
                    }, enabled = !saving,
                        label = { Text(channelPlatformLabel(platform.name)) })
                }
            }
            OutlinedTextField(name, { name = it; customName = true }, label = { Text("Connection name") },
                supportingText = { Text("Named automatically. Change it anytime.") },
                isError = name.isBlank() || name.length > 100,
                singleLine = true, enabled = !saving, modifier = Modifier.fillMaxWidth().testTag("channel-name"))
            if (kind != ChannelKind.WECHAT) {
                OutlinedTextField(appId, { appId = it }, label = { Text("App ID") },
                    singleLine = true, enabled = connection == null && !saving, modifier = Modifier.fillMaxWidth())
                OutlinedTextField(secret, { secret = it }, label = { Text("App secret") },
                    singleLine = true, visualTransformation = PasswordVisualTransformation(), enabled = !saving,
                    modifier = Modifier.fillMaxWidth())
                OutlinedTextField(owner, { owner = it }, label = { Text("Owner ID") }, singleLine = true,
                    enabled = !saving, modifier = Modifier.fillMaxWidth())
                Text(if (kind == ChannelKind.FEISHU) "Use the owner's Feishu open_id; enable private-message events in the bot console."
                    else "Use the owner's DingTalk senderStaffId and enable Stream robot messages.",
                    style = MaterialTheme.typography.bodySmall)
                if (connection != null) Text("Leave the secret empty to keep the saved credential.",
                    style = MaterialTheme.typography.bodySmall)
            }
            Text("All bound channels share Mochi's history and enabled tools. Only bind your own private chats.",
                style = MaterialTheme.typography.bodySmall)
            Row(verticalAlignment = Alignment.CenterVertically) {
                Checkbox(consent, { consent = it }, enabled = !saving,
                    modifier = Modifier.semantics { contentDescription = localizeUiText("Shared history") })
                Text("Shared history")
            }
            if (kind == ChannelKind.WECHAT) {
                Button({ onLogin(name, connection?.id) },
                    enabled = consent && name.isNotBlank() && name.length <= 100 && !saving,
                    modifier = Modifier.fillMaxWidth()) {
                    Text("Connect through WeChat QR login")
                }
                qr?.let {
                    Image(it.asImageBitmap(), localizeUiText("Scan with WeChat and confirm"),
                        Modifier.fillMaxWidth().heightIn(max = 260.dp))
                    Text("Scan with WeChat and confirm")
                }
                if (verification) OutlinedTextField(code, { code = it; onVerification(it) },
                    label = { Text("Verification code") }, singleLine = true)
                if (saving) TextButton(onCancelLogin) { Text("Cancel login") }
            }
            feedback?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
            if (kind != ChannelKind.WECHAT || connection != null) Button(
                onClick = { onSave(ChannelDraft(connection?.id, name, kind, appId, secret, owner)) },
                enabled = consent && name.isNotBlank() && name.length <= 100 && appId.isNotBlank() && owner.isNotBlank() &&
                    (connection != null || secret.isNotBlank()) && !saving,
                modifier = Modifier.fillMaxWidth(),
            ) { Text("Save") }
        }
    }
}

@Composable
internal fun ConversationTaskRow(
    task: ConversationTaskChip,
    onCancel: (String) -> Unit,
    onRetry: ((String) -> Unit)? = null,
    onDismiss: ((String) -> Unit)? = null,
) {
    Surface(shape = RoundedCornerShape(12.dp), color = MaterialTheme.colorScheme.surfaceVariant,
        modifier = Modifier.fillMaxWidth().testTag("conversation-task-${task.id}")) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                MaterialText(if (task.sourceLocal) localizeUiText("Local") else task.source,
                    Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis,
                    style = MaterialTheme.typography.labelMedium)
                Text(task.status, style = MaterialTheme.typography.labelSmall)
            }
            if (task.step.isNotBlank()) Text(task.step, style = MaterialTheme.typography.bodySmall)
            if (task.delivery != "NONE") Text(task.delivery, style = MaterialTheme.typography.labelSmall)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                if (task.status in unfinishedConversationStatuses) {
                    TextButton({ onCancel(task.id) }) { Text("Stop") }
                } else if (task.needsAttention && onDismiss != null) {
                    TextButton({ onDismiss(task.id) }, Modifier.testTag("dismiss-task-${task.id}")) { Text("Dismiss notice") }
                }
                if (task.delivery == "FAILED" && onRetry != null) {
                    TextButton({ onRetry(task.id) }) { Text("Retry reply") }
                }
            }
        }
    }
}
