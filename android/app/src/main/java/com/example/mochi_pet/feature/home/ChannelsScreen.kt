package com.example.mochi_pet.feature.home

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Image
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.selection.toggleable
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
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.LocalAbsoluteTonalElevation
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.TextButton
import androidx.compose.material3.Text as MaterialText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.role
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
        onEnabled = model::setEnabled, onCancel = model::cancelTask, onRetry = model::retryDelivery,
        onActivityQuery = model::showActivity)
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
    onActivityQuery: (Boolean, String?) -> Unit = { _, _ -> },
) = CompositionLocalProvider(LocalAbsoluteTonalElevation provides 0.dp) {
    var history by rememberSaveable { mutableStateOf(false) }
    var historyConnection by rememberSaveable { mutableStateOf<String?>(null) }
    LaunchedEffect(history, historyConnection) { onActivityQuery(history, historyConnection) }
    var managing by rememberSaveable { mutableStateOf<String?>(null) }
    val orderedConnections = remember(connections) { connections.sortedBy { channelPlatforms.indexOf(it.kind) } }
    BackHandler(history) { history = false }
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
            Row(Modifier.fillMaxWidth().testTag("channel-header"), horizontalArrangement = Arrangement.spacedBy(4.dp),
                verticalAlignment = Alignment.CenterVertically) {
                if (history) ChannelIconAction(ChannelIcons.Back, "Back", "channel-activity") { history = false }
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(if (history) "Channel activity" else "Channels", style = MaterialTheme.typography.titleLarge)
                    if (!history) Text("Chat with Mochi from the apps you already use.",
                        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                if (!history) {
                    ChannelIconAction(ChannelIcons.History, "View activity", "channel-activity") {
                        historyConnection = null; history = true
                    }
                    ChannelIconAction(ChannelIcons.Add, "Add channel", "channel-add", !saving, accent = true, onClick = onAdd)
                }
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
        if (connections.isEmpty()) item {
            Column(Modifier.fillMaxWidth().padding(vertical = 20.dp),
                horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(16.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                        ChannelPlatformMark(ChannelKind.WECHAT, 48.dp)
                        Icon(ChannelIcons.More, null, tint = MaterialTheme.colorScheme.outline)
                        Surface(shape = RoundedCornerShape(24.dp), color = MaterialTheme.colorScheme.primary) {
                            MochiNavigationMark(Modifier.size(68.dp).padding(9.dp))
                        }
                    }
                    Text("Connect your first channel", style = MaterialTheme.typography.titleMedium)
                    Text("A channel is a message doorway to Mochi. Ask questions, look things up, or add reminders from WeChat, Feishu, or DingTalk.")
                    Text("Replies return to the same chat and also appear in Mochi. Channels share your configured model, history, and enabled tools.",
                        style = MaterialTheme.typography.bodySmall)
                    Button(onAdd, enabled = !saving, modifier = Modifier.fillMaxWidth()) { Text("Add channel") }
                    Row(horizontalArrangement = Arrangement.spacedBy(18.dp)) {
                        channelPlatforms.forEach { kind ->
                            Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                ChannelPlatformMark(kind, 28.dp)
                                Text(channelPlatformLabel(kind.name), style = MaterialTheme.typography.labelSmall)
                            }
                        }
                    }
                    Surface(shape = RoundedCornerShape(16.dp), color = MaterialTheme.colorScheme.surface) {
                        Row(Modifier.padding(16.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                            Icon(ChannelIcons.History, null, tint = MaterialTheme.colorScheme.secondary)
                            Text("Removing connections does not delete conversation history.",
                                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
            }
        }
        if (connections.isNotEmpty()) item {
            FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Text("My connections", style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
                MaterialText(localizeUiText("%d receiving · %d connections").format(connections.count { it.enabled }, connections.size),
                    style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        items(orderedConnections, key = { it.id }) { connection ->
            Surface(shape = RoundedCornerShape(22.dp), color = MaterialTheme.colorScheme.surface,
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.onSurface.copy(alpha = .04f))) {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        ChannelPlatformMark(connection.kind)
                        Column(Modifier.weight(1f)) {
                            MaterialText(connection.name, maxLines = 2, overflow = TextOverflow.Ellipsis,
                                style = MaterialTheme.typography.titleMedium)
                            Text(channelPlatformDetail(connection.kind), style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        ChannelIconAction(ChannelIcons.More, "Manage", "channel-manage-${connection.id}", !saving) {
                            managing = connection.id
                        }
                    }
                    HorizontalDivider(color = MaterialTheme.colorScheme.onSurface.copy(alpha = .05f))
                    FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween,
                        verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        ChannelConnectionStatus(connection, links[connection.id])
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Text("Receive messages", Modifier.weight(1f, fill = false),
                                style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            ChannelReceiveSwitch(connection, saving, onEnabled)
                        }
                    }
                    if (connection.enabled) links[connection.id]?.error?.let {
                        Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
                    }
                }
            }
        }
        if (connections.isNotEmpty()) item {
            val borderColor = MaterialTheme.colorScheme.outline
            Surface(onClick = onAdd, enabled = !saving, shape = RoundedCornerShape(16.dp), color = Color.Transparent,
                modifier = Modifier.fillMaxWidth().drawWithCache {
                    val stroke = Stroke(1.dp.toPx(), pathEffect = PathEffect.dashPathEffect(floatArrayOf(6.dp.toPx(), 4.dp.toPx())))
                    onDrawBehind { drawRoundRect(borderColor, cornerRadius = CornerRadius(16.dp.toPx()), style = stroke) }
                }) {
                Row(Modifier.padding(14.dp), horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally),
                    verticalAlignment = Alignment.CenterVertically) {
                    Icon(ChannelIcons.Add, null, Modifier.size(18.dp), tint = MaterialTheme.colorScheme.secondary)
                    Text("Add channel", color = MaterialTheme.colorScheme.secondary, style = MaterialTheme.typography.labelLarge)
                }
            }
        }
        item { Text("Mochi must be online. Android may interrupt background connections.",
            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
    }
    connections.firstOrNull { it.id == managing }?.let { connection ->
        ChannelManagementSheet(connection, links[connection.id], saving, onEnabled,
            onEdit = { managing = null; onEdit(connection) },
            onRemove = { managing = null; onRemove(connection) },
            onActivity = { managing = null; historyConnection = connection.id; history = true },
            onDismiss = { managing = null })
    }
}

@Composable
private fun ChannelConnectionStatus(connection: ChannelConnection, link: ChannelLinkState?) {
    val connected = connection.enabled && link?.phase == "Connected"
    val color = if (connected) Color(0xFFB2CBBD) else MaterialTheme.colorScheme.onSurfaceVariant
    Row(Modifier.heightIn(min = 40.dp), verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        Box(Modifier.size(5.dp).background(color, CircleShape))
        Text(if (connection.enabled) link?.phase ?: "Connecting" else "Paused",
            style = MaterialTheme.typography.labelSmall, color = color)
    }
}

@Composable
private fun ChannelReceiveSwitch(connection: ChannelConnection, saving: Boolean, onEnabled: (String, Boolean) -> Unit) {
    Switch(connection.enabled, { onEnabled(connection.id, it) }, enabled = !saving,
        colors = SwitchDefaults.colors(checkedThumbColor = Color(0xFF342441), checkedTrackColor = Color(0xFFC5AFD9),
            uncheckedThumbColor = Color(0xFFBDB1C6), uncheckedTrackColor = Color(0xFF514756), uncheckedBorderColor = Color.Transparent),
        modifier = Modifier.testTag("channel-receive-${connection.id}")
            .semantics { contentDescription = localizeUiText("Receive messages") + ": " + connection.name })
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ChannelManagementSheet(
    connection: ChannelConnection,
    link: ChannelLinkState?,
    saving: Boolean,
    onEnabled: (String, Boolean) -> Unit,
    onEdit: () -> Unit,
    onRemove: () -> Unit,
    onActivity: () -> Unit,
    onDismiss: () -> Unit,
) {
    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = 20.dp, vertical = 12.dp)
            .testTag("channel-management"),
            verticalArrangement = Arrangement.spacedBy(14.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("Manage connection", Modifier.weight(1f), style = MaterialTheme.typography.titleLarge)
                ChannelIconAction(ChannelIcons.Close, "Close", "channel-management-close", onClick = onDismiss)
            }
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                ChannelPlatformMark(connection.kind)
                Column(Modifier.weight(1f)) {
                    MaterialText(connection.name, style = MaterialTheme.typography.titleMedium)
                    Text(channelPlatformDetail(connection.kind), style = MaterialTheme.typography.bodySmall)
                }
            }
            ChannelConnectionStatus(connection, link)
            MaterialText(connection.accountId, style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant)
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("Receive messages", Modifier.weight(1f))
                ChannelReceiveSwitch(connection, saving, onEnabled)
            }
            HorizontalDivider()
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("Connection name", Modifier.weight(1f))
                TextButton(onEdit, enabled = !saving) { Text("Edit") }
            }
            HorizontalDivider()
            Surface(onClick = onActivity, color = Color.Transparent, modifier = Modifier.testTag("channel-activity-${connection.id}")) {
                Row(Modifier.fillMaxWidth().padding(vertical = 12.dp), verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    Icon(ChannelIcons.History, null, Modifier.size(20.dp), tint = MaterialTheme.colorScheme.secondary)
                    Text("View activity", Modifier.weight(1f))
                    ToolGlyphIcon(ToolGlyph.CHEVRON)
                }
            }
            Text("Pausing receipt keeps authorization and does not cancel accepted tasks.",
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            TextButton(onRemove, enabled = !saving, modifier = Modifier.fillMaxWidth()) {
                Text("Remove", color = MaterialTheme.colorScheme.error)
            }
        }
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
    LaunchedEffect(model) { model.savedConnections.collect { onDismiss() } }
    ChannelEditorForm(connection, connections, saving, feedback, qr, verification, model::save,
        model::loginWeChat, model::setVerificationCode, model::cancelLogin, onDismiss)
}

private enum class ChannelSetupStep { PLATFORM, CONFIGURE, QR }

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
    var editingName by remember { mutableStateOf(connection != null) }
    var step by remember { mutableStateOf(if (connection == null) ChannelSetupStep.PLATFORM else ChannelSetupStep.CONFIGURE) }
    val validName = name.isNotBlank() && name.length <= 100
    val back: () -> Unit = {
        if (step == ChannelSetupStep.QR) { onCancelLogin(); code = "" }
        step = if (connection == null) ChannelSetupStep.PLATFORM else ChannelSetupStep.CONFIGURE
    }
    BackHandler(step != ChannelSetupStep.PLATFORM && connection == null) { back() }
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
    ) {
        Column(Modifier.fillMaxWidth().imePadding().verticalScroll(rememberScrollState())
            .padding(horizontal = 20.dp, vertical = 12.dp).testTag("channel-editor"),
            verticalArrangement = Arrangement.spacedBy(14.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (step != ChannelSetupStep.PLATFORM && (connection == null || step == ChannelSetupStep.QR)) {
                    ChannelIconAction(ChannelIcons.Back, "Back", "channel-setup-back", onClick = back)
                }
                Text(if (step == ChannelSetupStep.QR) "Scan with WeChat and confirm"
                    else if (connection != null) "Edit"
                    else if (step == ChannelSetupStep.CONFIGURE) "Configure connection" else "Add channel",
                    modifier = Modifier.weight(1f), style = MaterialTheme.typography.titleLarge)
                ChannelIconAction(ChannelIcons.Close, "Close", "channel-setup-close", onClick = onDismiss)
            }
            if (step == ChannelSetupStep.PLATFORM) {
                Text("Choose where to chat. Your messages reach the same Mochi.",
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    channelPlatforms.forEach { platform ->
                        Surface(
                            onClick = {
                                if (kind != platform) { appId = ""; secret = ""; owner = "" }
                                kind = platform
                                if (!customName) name = defaultChannelName(platform, connections)
                            },
                            enabled = !saving,
                            shape = RoundedCornerShape(15.dp),
                            color = if (kind == platform) MaterialTheme.colorScheme.secondary.copy(alpha = .14f)
                                else MaterialTheme.colorScheme.surface,
                            border = BorderStroke(1.dp, if (kind == platform) MaterialTheme.colorScheme.secondary.copy(alpha = .65f)
                                else MaterialTheme.colorScheme.outline.copy(alpha = .4f)),
                            modifier = Modifier.weight(1f).semantics { selected = kind == platform; role = Role.RadioButton },
                        ) {
                            Column(Modifier.padding(horizontal = 4.dp, vertical = 14.dp),
                                horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                ChannelPlatformMark(platform, 32.dp)
                                Text(channelPlatformLabel(platform.name), style = MaterialTheme.typography.labelMedium)
                            }
                        }
                    }
                }
            }
            if (step == ChannelSetupStep.PLATFORM) {
                Surface(shape = RoundedCornerShape(14.dp), color = MaterialTheme.colorScheme.background) {
                    Row(Modifier.fillMaxWidth().padding(14.dp), verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(5.dp)) {
                            Text(if (customName) "Connection name" else "Your connection name",
                                style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            MaterialText(name, style = MaterialTheme.typography.titleSmall, modifier = Modifier.testTag("channel-generated-name"))
                        }
                        TextButton({ editingName = !editingName }, enabled = !saving,
                            modifier = Modifier.testTag("channel-edit-name")) { Text(if (editingName) "Done" else "Edit") }
                    }
                }
                if (!editingName) Text("Named automatically. Change it anytime.", style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
            } else {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    ChannelPlatformMark(kind)
                    MaterialText(name, style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
                }
            }
            if (editingName && step != ChannelSetupStep.QR) {
                OutlinedTextField(name, { name = it; customName = true }, label = { Text("Connection name") },
                    isError = !validName, singleLine = true, enabled = !saving,
                    modifier = Modifier.fillMaxWidth().testTag("channel-name"))
            }
            if (step == ChannelSetupStep.CONFIGURE && kind != ChannelKind.WECHAT) {
                OutlinedTextField(appId, { appId = it }, label = { Text("App ID") },
                    singleLine = true, enabled = connection == null && !saving,
                    modifier = Modifier.fillMaxWidth().testTag("channel-app-id"))
                OutlinedTextField(secret, { secret = it }, label = { Text("App secret") },
                    singleLine = true, visualTransformation = PasswordVisualTransformation(), enabled = !saving,
                    modifier = Modifier.fillMaxWidth().testTag("channel-secret"))
                OutlinedTextField(owner, { owner = it }, label = { Text("Owner ID") }, singleLine = true,
                    enabled = !saving, modifier = Modifier.fillMaxWidth().testTag("channel-owner"))
                Text(if (kind == ChannelKind.FEISHU) "Use the owner's Feishu open_id; enable private-message events in the bot console."
                    else "Use the owner's DingTalk senderStaffId and enable Stream robot messages.",
                    style = MaterialTheme.typography.bodySmall)
                if (connection != null) Text("Leave the secret empty to keep the saved credential.",
                    style = MaterialTheme.typography.bodySmall)
            }
            if (step == ChannelSetupStep.PLATFORM) {
                Text(if (kind == ChannelKind.WECHAT) "Scan with WeChat. No app key is needed."
                    else "Next, enter the app credentials and your own account identity.",
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Row(Modifier.fillMaxWidth().toggleable(consent, enabled = !saving, role = Role.Checkbox, onValueChange = { consent = it })
                    .semantics { contentDescription = localizeUiText("Shared history") },
                    verticalAlignment = Alignment.CenterVertically) {
                    Checkbox(consent, null, enabled = !saving)
                    Text("All bound channels share Mochi's history and enabled tools. Only bind your own private chats.",
                        modifier = Modifier.weight(1f), style = MaterialTheme.typography.bodySmall)
                }
                Button({
                    if (kind == ChannelKind.WECHAT) {
                        step = ChannelSetupStep.QR
                        onLogin(name, null)
                    } else step = ChannelSetupStep.CONFIGURE
                }, enabled = consent && validName && !saving,
                    modifier = Modifier.fillMaxWidth().testTag("channel-setup-next"), shape = RoundedCornerShape(14.dp)) {
                    Text(if (kind == ChannelKind.WECHAT) "Next · Scan with WeChat" else "Next · Configure connection")
                }
            }
            if (step == ChannelSetupStep.QR) {
                qr?.let {
                    Image(remember(it) { it.asImageBitmap() }, localizeUiText("Scan with WeChat and confirm"),
                        Modifier.fillMaxWidth().heightIn(max = 260.dp))
                }
                if (saving && qr == null) Box(Modifier.fillMaxWidth().padding(20.dp), contentAlignment = Alignment.Center) {
                    CircularProgressIndicator(Modifier.size(32.dp))
                }
                if (saving) Text("Waiting for login", style = MaterialTheme.typography.bodySmall)
                if (verification) OutlinedTextField(code, { code = it; onVerification(it) },
                    label = { Text("Verification code") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                if (saving) TextButton(onCancelLogin) { Text("Cancel login") }
                else Button({ onLogin(name, connection?.id) }, enabled = consent && validName,
                    modifier = Modifier.fillMaxWidth()) { Text("Connect through WeChat QR login") }
            }
            if (step != ChannelSetupStep.PLATFORM) feedback?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
            if (step == ChannelSetupStep.CONFIGURE) Button(
                onClick = { onSave(ChannelDraft(connection?.id, name, kind, appId, secret, owner)) },
                enabled = consent && validName && appId.isNotBlank() && owner.isNotBlank() &&
                    (connection != null || secret.isNotBlank()) && !saving,
                modifier = Modifier.fillMaxWidth().testTag("channel-save"), shape = RoundedCornerShape(14.dp),
            ) { Text("Save") }
            if (step == ChannelSetupStep.CONFIGURE && connection?.kind == ChannelKind.WECHAT) {
                TextButton({ step = ChannelSetupStep.QR; onLogin(name, connection.id) },
                    enabled = consent && validName && !saving, modifier = Modifier.fillMaxWidth()) {
                    Text("Connect through WeChat QR login")
                }
            }
        }
    }
}

@Composable
internal fun ConversationTaskRow(
    task: ConversationTaskChip,
    onCancel: (String) -> Unit,
    onRetry: ((String) -> Unit)? = null,
    onDismiss: ((String) -> Unit)? = null,
    progress: com.example.mochi_pet.platform.channels.ConversationProgress? = null,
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
            val step = if (progress?.taskId == task.id && task.status in unfinishedConversationStatuses)
                progress.detail.orEmpty() else task.step
            if (step.isNotBlank()) Text(step, style = MaterialTheme.typography.bodySmall)
            if (task.delivery != "NONE") Text(task.delivery, style = MaterialTheme.typography.labelSmall)
            if (task.deliveryPartsTotal > 1) {
                Text("${localizeUiText("Confirmed reply parts")}: ${task.deliveryPartsSent}/${task.deliveryPartsTotal}",
                    style = MaterialTheme.typography.labelSmall)
            }
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                if (task.status in unfinishedConversationStatuses) {
                    TextButton({ onCancel(task.id) }) { Text("Stop") }
                } else if (task.needsAttention && onDismiss != null) {
                    TextButton({ onDismiss(task.id) }, Modifier.testTag("dismiss-task-${task.id}")) { Text("Dismiss notice") }
                }
                if (task.delivery == "FAILED" && task.deliveryPartsSent == 0 && onRetry != null) {
                    TextButton({ onRetry(task.id) }) { Text("Retry reply") }
                }
            }
        }
    }
}
