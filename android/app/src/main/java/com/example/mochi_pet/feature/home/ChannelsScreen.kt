package com.example.mochi_pet.feature.home

import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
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
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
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
import com.example.mochi_pet.platform.channels.ConversationRuntime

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
    val tasks by model.tasks.collectAsStateWithLifecycle()
    val feedback by model.feedback.collectAsStateWithLifecycle()
    val runtimeError by model.runtimeError.collectAsStateWithLifecycle()
    val saving by model.saving.collectAsStateWithLifecycle()
    var editing by remember { mutableStateOf<ChannelConnection?>(null) }
    var showEditor by remember { mutableStateOf(false) }
    var deleting by remember { mutableStateOf<ChannelConnection?>(null) }
    LazyColumn(Modifier.fillMaxWidth().testTag("channels-screen"),
        verticalArrangement = Arrangement.spacedBy(12.dp)) {
        item {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically) {
                Text("Channels", style = MaterialTheme.typography.titleLarge)
                Button({ editing = null; showEditor = true }, enabled = !saving) { Text("Add channel") }
            }
        }
        item { Text("Mochi must be online. Android may interrupt background connections.",
            style = MaterialTheme.typography.bodySmall) }
        if (feedback != null) item { Text(requireNotNull(feedback), color = MaterialTheme.colorScheme.primary) }
        runtimeError?.let { error -> item { Text(error, color = MaterialTheme.colorScheme.error) } }
        if (connections.isEmpty()) item { Text("No channels yet") }
        items(connections, key = { it.id }) { connection ->
            Surface(shape = RoundedCornerShape(18.dp), color = MaterialTheme.colorScheme.surfaceVariant) {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        ToolGlyphIcon(ToolGlyph.CHANNELS, Modifier.size(20.dp))
                        MaterialText(connection.name, Modifier.weight(1f),
                            style = MaterialTheme.typography.titleMedium)
                        Text(channelPlatformLabel(connection.kind.name), style = MaterialTheme.typography.labelSmall)
                    }
                    MaterialText(connection.accountId, style = MaterialTheme.typography.bodySmall)
                    Text(links[connection.id]?.phase ?: if (connection.enabled) "Connecting" else "Paused")
                    links[connection.id]?.error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("Receive messages", Modifier.weight(1f))
                        Switch(connection.enabled, { model.setEnabled(connection.id, it) }, enabled = !saving)
                    }
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        TextButton({ editing = connection; showEditor = true }, enabled = !saving) { Text("Edit") }
                        TextButton({ deleting = connection }, enabled = !saving) { Text("Remove") }
                    }
                    val pending = tasks.count { it.source.connectionId == connection.id && it.status in ConversationRuntime.unfinished }
                    if (pending > 0) Text("${localizeUiText("Queued")}: $pending", style = MaterialTheme.typography.labelSmall)
                }
            }
        }
        val shownTasks = tasks.filter { it.status in ConversationRuntime.unfinished } +
            tasks.filterNot { it.status in ConversationRuntime.unfinished }.takeLast(20)
        items(shownTasks, key = { "task:${it.id}" }) { task ->
            ConversationTaskRow(ConversationTaskChip(task.id,
                if (task.source.local) "Local" else connections.firstOrNull { it.id == task.source.connectionId }?.name ?: task.source.connectionName,
                task.status.name, task.delivery.name, task.error ?: task.step, sourceLocal = task.source.local),
                model::cancelTask, model::retryDelivery)
        }
    }
    if (showEditor) ChannelEditor(editing, model) { model.cancelLogin(); showEditor = false }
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
private fun ChannelEditor(connection: ChannelConnection?, model: ChannelsViewModel, onDismiss: () -> Unit) {
    var name by remember(connection?.id) { mutableStateOf(connection?.name.orEmpty()) }
    var kind by remember(connection?.id) { mutableStateOf(connection?.kind ?: ChannelKind.FEISHU) }
    var appId by remember(connection?.id) { mutableStateOf(connection?.accountId.orEmpty()) }
    var owner by remember(connection?.id) { mutableStateOf(connection?.ownerId.orEmpty()) }
    var secret by remember { mutableStateOf("") }
    var consent by remember { mutableStateOf(false) }
    var code by remember { mutableStateOf("") }
    val saving by model.saving.collectAsStateWithLifecycle()
    val feedback by model.feedback.collectAsStateWithLifecycle()
    val qr by model.qr.collectAsStateWithLifecycle()
    val verification by model.verification.collectAsStateWithLifecycle()
    DisposableEffect(Unit) { onDispose { model.cancelLogin() } }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(if (connection == null) "Add channel" else "Edit") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                if (connection == null) FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    ChannelKind.entries.forEach { platform ->
                        FilterChip(kind == platform, { kind = platform }, enabled = !saving,
                            label = { Text(channelPlatformLabel(platform.name)) })
                    }
                }
                OutlinedTextField(name, { name = it }, label = { Text("Connection name") },
                    singleLine = true, enabled = !saving, modifier = Modifier.testTag("channel-name"))
                if (kind != ChannelKind.WECHAT) {
                    OutlinedTextField(appId, { appId = it }, label = { Text("App ID") },
                        singleLine = true, enabled = connection == null && !saving)
                    OutlinedTextField(secret, { secret = it }, label = { Text("App secret") },
                        singleLine = true, visualTransformation = PasswordVisualTransformation(), enabled = !saving)
                    OutlinedTextField(owner, { owner = it }, label = { Text("Owner ID") }, singleLine = true, enabled = !saving)
                    Text(if (kind == ChannelKind.FEISHU) "Use the owner's Feishu open_id; enable private-message events in the bot console."
                        else "Use the owner's DingTalk senderStaffId and enable Stream robot messages.",
                        style = MaterialTheme.typography.bodySmall)
                    if (connection != null) Text("Leave the secret empty to keep the saved credential.",
                        style = MaterialTheme.typography.bodySmall)
                }
                Text("All bound channels share Mochi's history and enabled tools. Only bind your own private chats.",
                    style = MaterialTheme.typography.bodySmall)
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Checkbox(consent, { consent = it }, enabled = !saving)
                    Text("Shared history")
                }
                if (kind == ChannelKind.WECHAT) {
                    Button({ model.loginWeChat(name, connection?.id) }, enabled = consent && name.isNotBlank() && !saving) {
                        Text("Connect through WeChat QR login")
                    }
                    qr?.let {
                        Image(it.asImageBitmap(), localizeUiText("Scan with WeChat and confirm"),
                            Modifier.fillMaxWidth().heightIn(max = 260.dp))
                        Text("Scan with WeChat and confirm")
                    }
                    if (verification) OutlinedTextField(code, { code = it; model.setVerificationCode(it) },
                        label = { Text("Verification code") }, singleLine = true)
                    if (saving) TextButton(model::cancelLogin) { Text("Cancel login") }
                }
                feedback?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
            }
        },
        confirmButton = {
            if (kind != ChannelKind.WECHAT || connection != null) TextButton(
                onClick = { model.save(ChannelDraft(connection?.id, name, kind, appId, secret, owner)) },
                enabled = consent && name.isNotBlank() && appId.isNotBlank() && owner.isNotBlank() &&
                    (connection != null || secret.isNotBlank()) && !saving,
            ) { Text("Save") }
        },
        dismissButton = { TextButton(onDismiss) { Text("Done") } },
    )
}

@Composable
internal fun ConversationTaskRow(task: ConversationTaskChip, onCancel: (String) -> Unit, onRetry: ((String) -> Unit)? = null) {
    Surface(shape = RoundedCornerShape(12.dp), color = MaterialTheme.colorScheme.surfaceVariant,
        modifier = Modifier.fillMaxWidth().testTag("conversation-task-${task.id}")) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                MaterialText(if (task.sourceLocal) localizeUiText("Local") else task.source,
                    Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis,
                    style = MaterialTheme.typography.labelMedium)
                Text(task.status, style = MaterialTheme.typography.labelSmall)
                if (task.status in setOf("QUEUED", "RUNNING", "PAUSING", "PAUSED")) {
                    TextButton({ onCancel(task.id) }) { Text("Stop") }
                }
                if (task.delivery == "FAILED" && onRetry != null) {
                    TextButton({ onRetry(task.id) }) { Text("Retry reply") }
                }
            }
            if (task.step.isNotBlank()) Text(task.step, style = MaterialTheme.typography.bodySmall)
            if (task.delivery != "NONE") Text(task.delivery, style = MaterialTheme.typography.labelSmall)
        }
    }
}
