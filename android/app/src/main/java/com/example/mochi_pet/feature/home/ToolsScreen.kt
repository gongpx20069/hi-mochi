package com.example.mochi_pet.feature.home

import androidx.compose.ui.platform.testTag
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import com.example.mochi_pet.core.mcp.TENCENT_DOCS_SERVER_ID
import com.example.mochi_pet.core.mcp.DingTalkService
import com.example.mochi_pet.core.mcp.DINGTALK_SERVER_ID
import com.example.mochi_pet.core.tools.BuiltInToolSummary
import com.example.mochi_pet.core.tools.ManualMcpServerInput
import com.example.mochi_pet.core.tools.McpAuthMode
import com.example.mochi_pet.core.tools.McpServerSummary
import com.example.mochi_pet.core.tools.ExtensionProviderSummary
import com.example.mochi_pet.core.agentlink.AgentLinkUiAction
import com.example.mochi_pet.core.extensions.ExtensionActivityTarget
import com.example.mochi_pet.core.update.ExtensionApk

private val MOCHI_BUILT_IN_TOOL_NAMES = setOf(
    "deliver_message_to_channel",
    "camera_capture",
    "recall_memory",
    "manage_mochi_calendar",
    "manage_mochi_schedule",
    "follow_up",
    "get_current_location",
    "get_current_weather",
    "navigate_mochi_ui",
    "run_sandboxed_javascript",
)

@Composable
private fun BuiltInToolGroupCard(
    title: String,
    subtitle: String,
    tools: List<BuiltInToolSummary>,
    expanded: Boolean,
    disabled: Boolean,
    onToggleExpanded: () -> Unit,
    onSetEnabled: (String, Boolean) -> Unit,
    onOpenJournalSettings: () -> Unit = {},
) {
    PlannerCard {
        CapabilityTitle(title)
        CapabilitySummary("$subtitle · ${tools.size} tools")
        TextButton(
            onClick = onToggleExpanded,
            modifier = Modifier.fillMaxWidth(),
        ) {
            Text(
                if (expanded) {
                    "Hide tools (${tools.size})"
                } else {
                    "Show tools (${tools.size})"
                },
            )
        }
        AnimatedVisibility(visible = expanded) {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                tools.forEach { tool ->
                    BuiltInToolRow(
                        onOpenJournalSettings = onOpenJournalSettings,
                        tool = tool,
                        disabled = disabled,
                        onSetEnabled = onSetEnabled,
                    )
                }
            }
        }
    }
}

@Composable
private fun BuiltInToolCard(
    tool: BuiltInToolSummary,
    disabled: Boolean,
    onSetEnabled: (String, Boolean) -> Unit,
) {
    PlannerCard {
        BuiltInToolRow(
            tool = tool,
            disabled = disabled,
            onSetEnabled = onSetEnabled,
        )
    }
}

@Composable
internal fun BuiltInToolRow(
    tool: BuiltInToolSummary,
    disabled: Boolean,
    onSetEnabled: (String, Boolean) -> Unit,
    onOpenJournalSettings: () -> Unit = {},
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(modifier = Modifier.weight(1f)) {
            CapabilityTitle(tool.displayName)
            CapabilitySummary(tool.description, maxLines = 2)
            Text(
                text = tool.name,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                style = MaterialTheme.typography.labelSmall,
                fontFamily = FontFamily.Monospace,
            )
        }
        if (tool.name == "recall_memory") {
            com.example.mochi_pet.feature.journal.JournalManagedControl(tool.enabled, onOpenJournalSettings)
        } else CapabilitySwitch(
            checked = tool.enabled,
            onCheckedChange = { onSetEnabled(tool.name, it) },
            enabled = !disabled,
        )
    }
}

@Composable
internal fun ToolsSurface(
    state: ToolsUiState,
    onSetBuiltInEnabled: (String, Boolean) -> Unit,
    onConnectNotion: () -> Unit,
    onDisconnectNotion: () -> Unit,
    onFeishuAction: (FeishuUiAction) -> Unit,
    onDingTalkAction: (DingTalkUiAction) -> Unit,
    onOpenTencentDocsTokenPage: () -> Unit,
    onConfigureTencentDocs: (String) -> Unit,
    onDisconnectTencentDocs: () -> Unit,
    onOpenAmapConsole: () -> Unit,
    onConfigureAmap: (String, String) -> Unit,
    onDisconnectAmap: () -> Unit,
    onSetAmapEnabled: (Boolean) -> Unit,
    onSetAgentBrowserEnabled: (Boolean) -> Unit,
    onSetMediaEnabled: (Boolean) -> Unit,
    onSetMediaAppPackages: (Set<String>) -> Unit = {},
    onSetAppControlEnabled: (Boolean) -> Unit = {},
    onManageBrowser: () -> Unit,
    onAgentLinkAction: (AgentLinkUiAction) -> Unit,
    onInstallExtension: (ExtensionApk) -> Unit,
    onConfigureMijia: () -> Unit,
    onDisconnectMijia: () -> Unit,
    onSetMijiaEnabled: (Boolean) -> Unit,
    onSetMijiaToolEnabled: (String, Boolean) -> Unit,
    onTermuxAction: (TermuxUiAction) -> Unit,
    onWebdavAction: (WebdavUiAction) -> Unit,
    onHomeAssistantAction: (HomeAssistantUiAction) -> Unit,
    onWorkBuddyAction: (WorkBuddyAction) -> Unit,
    onAddServer: (ManualMcpServerInput) -> Unit,
    restActions: RestApiActions,
    onRemoveServer: (String) -> Unit,
    onSetServerEnabled: (String, Boolean) -> Unit,
    onSetToolEnabled: (String, String, Boolean) -> Unit,
    onOpenJournalSettings: () -> Unit = {},
    onOpenExtension: (ExtensionActivityTarget) -> Unit = {},
) {
    var showAddServer by remember { mutableStateOf(false) }
    var showAddTool by remember { mutableStateOf(false) }
    var showRestConnection by remember { mutableStateOf(false) }
    var showFeishuSetup by remember { mutableStateOf(false) }
    var dingTalkSetup by remember { mutableStateOf(false) }
    var showTencentDocsToken by remember { mutableStateOf(false) }
    var showAmapCredentials by remember { mutableStateOf(false) }
    var amapToolsExpanded by rememberSaveable {
        mutableStateOf(false)
    }
    var browserToolsExpanded by rememberSaveable {
        mutableStateOf(false)
    }
    var mijiaToolsExpanded by rememberSaveable {
        mutableStateOf(false)
    }
    var mochiToolsExpanded by rememberSaveable {
        mutableStateOf(false)
    }
    var fileToolsExpanded by rememberSaveable { mutableStateOf(false) }
    val mochiTools = state.catalog.builtInTools.filter {
        it.name in MOCHI_BUILT_IN_TOOL_NAMES
    }
    val otherBuiltInTools = state.catalog.builtInTools.filterNot {
        it.name in MOCHI_BUILT_IN_TOOL_NAMES || it.name in com.example.mochi_pet.core.files.FILE_TOOL_NAMES
    }
    val fileTools = state.catalog.builtInTools.filter { it.name in com.example.mochi_pet.core.files.FILE_TOOL_NAMES }
    Column(modifier = Modifier.fillMaxSize()) {
        SurfaceHeader(
            title = "Tools",
            subtitle = "Choose what Mochi may call",
        )
        state.feedback?.let {
            Text(
                text = it,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                style = MaterialTheme.typography.bodySmall,
                modifier = Modifier.padding(bottom = 8.dp),
            )
        }
        if (state.isLoading) {
            Box(
                modifier = Modifier.fillMaxWidth().padding(12.dp),
                contentAlignment = Alignment.Center,
            ) {
                CircularProgressIndicator()
            }
        }
        LazyColumn(
            modifier = Modifier.weight(1f).testTag("tools-list"),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            item {
                Text(
                    text = "Built-in",
                    color = MaterialTheme.colorScheme.onSurface,
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold,
                )
            }
            if (mochiTools.isNotEmpty()) {
                item {
                    BuiltInToolGroupCard(
                        title = "Mochi Built-ins",
                        subtitle = "Memory, schedules, follow-ups, camera, weather, navigation, sandbox, and channel messages",
                        tools = mochiTools,
                        expanded = mochiToolsExpanded,
                        disabled = state.isLoading,
                        onToggleExpanded = {
                            mochiToolsExpanded = !mochiToolsExpanded
                        },
                        onSetEnabled = onSetBuiltInEnabled,
                        onOpenJournalSettings = onOpenJournalSettings,
                    )
                }
            }
            if (fileTools.isNotEmpty()) {
                item {
                    BuiltInToolGroupCard(
                        title = "File Management",
                        subtitle = "Browse, search, read, write, and deliver files",
                        tools = fileTools,
                        expanded = fileToolsExpanded,
                        disabled = state.isLoading,
                        onToggleExpanded = { fileToolsExpanded = !fileToolsExpanded },
                        onSetEnabled = onSetBuiltInEnabled,
                    )
                }
            }
            items(
                items = otherBuiltInTools,
                key = { it.name },
            ) { tool ->
                BuiltInToolCard(
                    tool = tool,
                    disabled = state.isLoading,
                    onSetEnabled = onSetBuiltInEnabled,
                )
            }
            item {
                PlannerCard {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            CapabilityTitle("Agent Browser")
                            CapabilitySummary(
                                text = "Private per-turn WebView · " +
                                    "${state.catalog.agentBrowser.tools.size} tools",
                            )
                        }

                        CapabilitySwitch(
                            checked = state.catalog.agentBrowser.enabled,
                            onCheckedChange = onSetAgentBrowserEnabled,
                            enabled = !state.isLoading,
                        )
                    }
                    ToolSettingsRow(
                        title = "Websites and logins",
                        detail = "Manage websites and saved logins",
                        icon = ToolGlyph.WEBSITES,
                        enabled = !state.isLoading,
                        tag = "browser-websites-settings",
                        onClick = onManageBrowser,
                    )
                    TextButton(
                        onClick = {
                            browserToolsExpanded = !browserToolsExpanded
                        },
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Text(
                            if (browserToolsExpanded) {
                                "Hide tools " +
                                    "(${state.catalog.agentBrowser.tools.size})"
                            } else {
                                "Show tools " +
                                    "(${state.catalog.agentBrowser.tools.size})"
                            },
                        )
                    }
                    AnimatedVisibility(visible = browserToolsExpanded) {
                        Column(
                            verticalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            state.catalog.agentBrowser.tools.forEach { tool ->
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement =
                                        Arrangement.SpaceBetween,
                                    verticalAlignment =
                                        Alignment.CenterVertically,
                                ) {
                                    Column(modifier = Modifier.weight(1f)) {
                                        CapabilityTitle(tool.displayName)
                                        CapabilitySummary(
                                            text = tool.description,
                                            maxLines = 2,
                                        )
                                        Text(
                                            text = tool.name,
                                            color = MaterialTheme.colorScheme
                                                .onSurfaceVariant,
                                            style =
                                                MaterialTheme.typography.labelSmall,
                                            fontFamily = FontFamily.Monospace,
                                        )
                                    }
                                    CapabilitySwitch(
                                        checked = tool.enabled,
                                        onCheckedChange = {
                                            onSetBuiltInEnabled(tool.name, it)
                                        },
                                        enabled =
                                            state.catalog.agentBrowser.enabled &&
                                                !state.isLoading,
                                    )
                                }
                            }
                        }
                    }
                }
            }
            item {
                AppControlProviderCard(
                    summary = state.catalog.appControl,
                    disabled = state.isLoading,
                    onSetEnabled = onSetAppControlEnabled,
                    onSetAppPackages = onSetMediaAppPackages,
                    onSetToolEnabled = onSetBuiltInEnabled,
                )
            }
            item {
                MediaProviderCard(
                    summary = state.catalog.media,
                    disabled = state.isLoading,
                    onSetEnabled = onSetMediaEnabled,
                    onSetToolEnabled = onSetBuiltInEnabled,
                )
            }
            item {
                    PlannerCard {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                CapabilityTitle("Amap Maps")
                                CapabilitySummary(
                                    text = if (state.catalog.amap.connected) {
                                        "Connected · 6 map and merchant tools"
                                    } else {
                                        "Web Service Key required"
                                    },
                                )
                            }
                            if (state.catalog.amap.connected) {
                                CapabilitySwitch(
                                    checked = state.catalog.amap.enabled,
                                    onCheckedChange = onSetAmapEnabled,
                                    enabled = !state.isLoading,
                                )
                            }
                        }
                        ToolConnectionRow(
                            hasConnection = state.catalog.amap.connected,
                            connectLabel = "Configure Amap",
                            detail = if (state.catalog.amap.connected) "Connected" else "Web Service Key required",
                            enabled = !state.isLoading,
                            tag = "amap-connection",
                            onConnect = { showAmapCredentials = true },
                        ) { close ->
                            TextButton({ close(); onDisconnectAmap() }, enabled = !state.isLoading) { Text("Disconnect") }
                        }
                        if (state.catalog.amap.tools.isNotEmpty()) {
                            TextButton(
                                onClick = {
                                    amapToolsExpanded = !amapToolsExpanded
                                },
                                modifier = Modifier.fillMaxWidth(),
                            ) {
                                Text(
                                    if (amapToolsExpanded) {
                                        "Hide tools " +
                                            "(${state.catalog.amap.tools.size})"
                                    } else {
                                        "Show tools " +
                                            "(${state.catalog.amap.tools.size})"
                                    },
                                )
                            }
                            AnimatedVisibility(visible = amapToolsExpanded) {
                                Column(
                                    verticalArrangement =
                                        Arrangement.spacedBy(10.dp),
                                ) {
                                    state.catalog.amap.tools.forEach { tool ->
                                        Row(
                                            modifier = Modifier.fillMaxWidth(),
                                            horizontalArrangement =
                                                Arrangement.SpaceBetween,
                                            verticalAlignment =
                                                Alignment.CenterVertically,
                                        ) {
                                            Column(
                                                modifier = Modifier.weight(1f),
                                            ) {
                                                CapabilityTitle(tool.displayName)
                                                CapabilitySummary(
                                                    text = tool.description,
                                                    maxLines = 2,
                                                )
                                                Text(
                                                    text = tool.name,
                                                    color = MaterialTheme
                                                        .colorScheme
                                                        .onSurfaceVariant,
                                                    style = MaterialTheme
                                                        .typography.labelSmall,
                                                    fontFamily =
                                                        FontFamily.Monospace,
                                                )
                                            }
                                            CapabilitySwitch(
                                                checked = tool.enabled,
                                                onCheckedChange = {
                                                    onSetBuiltInEnabled(
                                                        tool.name,
                                                        it,
                                                    )
                                                },
                                                enabled =
                                                    state.catalog.amap
                                                        .connected &&
                                                        !state.isLoading,
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            item {
                Spacer(modifier = Modifier.height(4.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = "Connected tools",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold,
                    )
                    OutlinedButton(
                        onClick = { showAddTool = true },
                        enabled = !state.isLoading,
                    ) {
                        Text("Add tool")
                    }
                }
            }
            items(
                items = state.catalog.servers,
                key = McpServerSummary::id,
            ) { server ->
                McpServerCard(
                    server = server,
                    disabled = state.isLoading,
                    connectionError = state.dingTalkConnectionError.takeIf { server.id == DINGTALK_SERVER_ID },
                    onConnect = {
                        when {
                            server.id == DINGTALK_SERVER_ID -> dingTalkSetup = true
                            server.id == com.example.mochi_pet.core.mcp.FEISHU_SERVER_ID -> showFeishuSetup = true
                            server.id == TENCENT_DOCS_SERVER_ID -> showTencentDocsToken = true
                            else -> onConnectNotion()
                        }
                    },
                    onDisconnect = {
                        when {
                            server.id == DINGTALK_SERVER_ID -> onDingTalkAction(DingTalkUiAction.Disconnect)
                            server.id == com.example.mochi_pet.core.mcp.FEISHU_SERVER_ID -> onFeishuAction(FeishuUiAction.Disconnect)
                            server.id == TENCENT_DOCS_SERVER_ID -> onDisconnectTencentDocs()
                            else -> onDisconnectNotion()
                        }
                    },
                    onRemove = { onRemoveServer(server.id) },
                    onSetEnabled = {
                        onSetServerEnabled(server.id, it)
                    },
                    onSetToolEnabled = { remoteName, enabled ->
                        onSetToolEnabled(server.id, remoteName, enabled)
                    },
                )
                if (server.id == com.example.mochi_pet.core.mcp.FEISHU_SERVER_ID &&
                    state.awaitingFeishuAuthorization
                ) {
                    TextButton(onClick = { onFeishuAction(FeishuUiAction.Cancel) }) {
                        Text("Cancel Feishu authorization")
                    }
                }
                if (state.connectingDingTalk && server.id == DINGTALK_SERVER_ID) {
                    TextButton(onClick = { onDingTalkAction(DingTalkUiAction.Cancel) }) { Text("Cancel connection") }
                }
            }
            items(state.catalog.restConnections, key = { "rest-${it.connection.id}" }) { connection ->
                RestApiConnectionCard(connection, restActions)
            }
            item {
                Spacer(modifier = Modifier.height(4.dp))
                Text(
                    text = "Extensions",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold,
                )
            }
            item {
                HeadsetExtensionCard(
                    disabled = state.isLoading || state.isDownloadingApk,
                    onInstall = onInstallExtension,
                    onOpen = onOpenExtension,
                )
            }
            item {
                MijiaExtensionCard(
                    summary = state.catalog.mijia,
                    toolsExpanded = mijiaToolsExpanded,
                    disabled = state.isLoading || state.isDownloadingApk,
                    onToggleTools = {
                        mijiaToolsExpanded = !mijiaToolsExpanded
                    },
                    onInstall = { onInstallExtension(ExtensionApk.MIJIA) },
                    onConfigure = onConfigureMijia,
                    onDisconnect = onDisconnectMijia,
                    onSetEnabled = onSetMijiaEnabled,
                    onSetToolEnabled = onSetMijiaToolEnabled,
                )
            }
            item {
                TermuxProviderCard(
                    summary = state.catalog.termux,
                    disabled = state.isLoading || state.isDownloadingApk,
                    onAction = onTermuxAction,
                )
            }
            item {
                WebdavProviderCard(state.catalog.webdav, state.isLoading || state.isDownloadingApk, onWebdavAction)
            }
            item {
                HomeAssistantProviderCard(state.catalog.homeAssistant, state.isLoading || state.isDownloadingApk, onHomeAssistantAction)
            }
            item {
                WorkBuddyCard(state.catalog.workBuddy, state.isLoading || state.isDownloadingApk, onWorkBuddyAction)
            }
            item {
                AgentLinkProviderCard(
                    state = state.catalog.agentLink,
                    loading = state.isLoading || state.isDownloadingApk,
                    onAction = onAgentLinkAction,
                )
            }
        }
    }
    if (showAddTool) {
        AddToolDialog(
            onMcp = { showAddTool = false; showAddServer = true },
            onRest = { showAddTool = false; showRestConnection = true },
            onDismiss = { showAddTool = false },
        )
    }
    if (showRestConnection) {
        RestConnectionDialog(null, restActions) { showRestConnection = false }
    }
    if (showAddServer) {
        AddMcpServerDialog(
            onDismiss = { showAddServer = false },
            onConfirm = {
                onAddServer(it)
                showAddServer = false
            },
        )
    }
    if (showFeishuSetup) {
        FeishuSetupDialog(onAction = onFeishuAction, onDismiss = { showFeishuSetup = false })
    }
    if (dingTalkSetup) {
        DingTalkSetupDialog(onDingTalkAction, onDismiss = { dingTalkSetup = false })
    }
    if (state.showDingTalkConnectionError) {
        state.dingTalkConnectionError?.let { message ->
            AlertDialog(
                onDismissRequest = { onDingTalkAction(DingTalkUiAction.DismissConnectionError) },
                title = { Text("DingTalk connection failed") },
                text = { Text(message, modifier = Modifier.verticalScroll(rememberScrollState())) },
                confirmButton = {
                    TextButton(onClick = { onDingTalkAction(DingTalkUiAction.DismissConnectionError) }) { Text("Close") }
                },
            )
        }
    }
    if (showTencentDocsToken) {
        TencentDocsTokenDialog(
            onGetToken = onOpenTencentDocsTokenPage,
            onDismiss = { showTencentDocsToken = false },
            onConfirm = { token ->
                onConfigureTencentDocs(token)
                showTencentDocsToken = false
            },
        )
    }
    if (showAmapCredentials) {
        AmapCredentialsDialog(
            onOpenConsole = onOpenAmapConsole,
            onDismiss = { showAmapCredentials = false },
            onConfirm = { webServiceKey, securityKey ->
                onConfigureAmap(webServiceKey, securityKey)
                showAmapCredentials = false
            },
        )
    }
}

@Composable
internal fun MijiaExtensionCard(
    summary: ExtensionProviderSummary,
    toolsExpanded: Boolean,
    disabled: Boolean,
    onToggleTools: () -> Unit,
    onInstall: () -> Unit,
    onConfigure: () -> Unit,
    onDisconnect: () -> Unit,
    onSetEnabled: (Boolean) -> Unit,
    onSetToolEnabled: (String, Boolean) -> Unit,
) {
    var confirmDisconnect by remember { mutableStateOf(false) }
    com.example.mochi_ui.ExtensionCard {
        com.example.mochi_ui.ExtensionHeading(
            title = localizeUiText("Mi Home"),
            status = localizeUiText(when {
                        !summary.installed ->
                            "Optional unofficial extension · not installed"
                        !summary.trusted ->
                            "Installed package could not be trusted"
                        summary.connected && !summary.enabled ->
                            "Connected - not enabled"
                        summary.connected ->
                            "${summary.selectedDeviceCount} selected devices"
                        summary.status == "authorization_expired" ->
                            "Authorization expired"
                        else -> "Installed · connection required"
            }),
        ) {
            if (summary.connected) {
                CapabilitySwitch(
                    checked = summary.enabled,
                    onCheckedChange = onSetEnabled,
                    enabled = !disabled,
                )
            }
        }
        CapabilitySummary(
            text = "Lights, switches, climate and air devices, curtains, " +
                "sensors, televisions, camera event images, scales, and scenes.",
        )
        summary.detail?.let { detail ->
            Text(
                text = detail,
                color = MaterialTheme.colorScheme.error,
                style = MaterialTheme.typography.bodySmall,
            )
        }
        ToolConnectionRow(
            hasConnection = summary.connected && summary.trusted,
            connectLabel = when {
                !summary.installed -> "Install extension"
                !summary.trusted -> "Get trusted extension"
                summary.status == "authorization_expired" -> "Reconnect Mi Home"
                else -> "Connect Mi Home"
            },
            detail = when {
                !summary.installed -> "Optional extension · not installed"
                !summary.trusted -> "Installed package could not be trusted"
                summary.connected -> "Connected"
                summary.status == "authorization_expired" -> "Authorization expired"
                else -> "Installed · connection required"
            },
            enabled = !disabled,
            tag = "mijia-connection",
            onConnect = if (!summary.installed || !summary.trusted) onInstall else onConfigure,
        ) { close ->
            Text(
                text = buildString {
                    summary.accountLabel?.let { append(it); append(" · ") }
                    append(summary.selectedHomeCount)
                    append(" homes · ")
                    append(summary.selectedDeviceCount)
                    append(" devices")
                },
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                style = MaterialTheme.typography.bodySmall,
            )
            summary.versionName?.let { Text("Extension $it", style = MaterialTheme.typography.bodySmall) }
            CapabilityAction({ close(); onConfigure() }, enabled = !disabled) { Text("Manage") }
            TextButton({ close(); confirmDisconnect = true }, enabled = !disabled) {
                Text("Disconnect")
            }
        }
        if (summary.tools.isNotEmpty()) {
            TextButton(
                onClick = onToggleTools,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Text(
                    if (toolsExpanded) {
                        "Hide tools (${summary.tools.size})"
                    } else {
                        "Show tools (${summary.tools.size})"
                    },
                )
            }
            AnimatedVisibility(visible = toolsExpanded) {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    summary.tools.forEach { tool ->
                        ExtensionToolRow(tool, disabled || !summary.enabled, onSetToolEnabled)
                    }
                }
            }
        }
    }
    if (confirmDisconnect) AlertDialog(
                        onDismissRequest = { confirmDisconnect = false },
                        title = { Text("Disconnect Mi Home?") },
                        text = { Text("You will need to authorize Mi Home again before using its tools.") },
                        confirmButton = { TextButton({
                            confirmDisconnect = false
                            onDisconnect()
                        }) { Text("Disconnect") } },
                        dismissButton = { TextButton({ confirmDisconnect = false }) { Text("Cancel") } },
                    )
}

@Composable
private fun McpServerCard(
    server: McpServerSummary,
    disabled: Boolean,
    onConnect: () -> Unit,
    onDisconnect: () -> Unit,
    onRemove: () -> Unit,
    onSetEnabled: (Boolean) -> Unit,
    onSetToolEnabled: (String, Boolean) -> Unit,
    connectionError: String? = null,
) {
    val dingTalk = server.id == DINGTALK_SERVER_ID
    var toolsExpanded by rememberSaveable(server.id) {
        mutableStateOf(false)
    }
    PlannerCard {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(modifier = Modifier.weight(1f)) {
                CapabilityTitle(server.name, localize = dingTalk)
                CapabilitySummary(
                    text = when {
                        server.connected -> "Connected"
                        connectionError != null -> "Connection failed"
                        server.authMode == McpAuthMode.OAUTH ->
                            "Authorization required"
                        server.authMode == McpAuthMode.TOKEN ->
                            "Personal token required"
                        else -> "Ready"
                    },
                )
                MaterialText(
                    text = server.endpoint,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    style = MaterialTheme.typography.labelSmall,
                    maxLines = 1,
                )
            }
            if (server.connected) {
                CapabilitySwitch(
                    checked = server.enabled,
                    onCheckedChange = onSetEnabled,
                    enabled = !disabled,
                )
            }
        }
        connectionError?.let {
            Text(
                text = it,
                color = MaterialTheme.colorScheme.error,
                style = MaterialTheme.typography.bodySmall,
                modifier = Modifier.testTag("mcp-error-${server.id}"),
            )
        }
        val manual = server.authMode in setOf(McpAuthMode.NONE, McpAuthMode.BEARER)
        ToolConnectionRow(
            hasConnection = server.connected || manual,
            connectLabel = if (dingTalk) "Connect DingTalk" else when (server.authMode) {
                McpAuthMode.OAUTH -> if (server.id == com.example.mochi_pet.core.mcp.FEISHU_SERVER_ID) "Connect Feishu" else "Connect Notion"
                McpAuthMode.TOKEN -> "Configure token"
                else -> "Connection settings"
            },
            detail = when {
                server.connected -> "Connected"
                connectionError != null -> "Connection failed"
                manual -> "Ready"
                server.authMode == McpAuthMode.OAUTH -> "Authorization required"
                else -> "Personal token required"
            },
            enabled = !disabled && (server.connected || server.authMode != McpAuthMode.TOKEN ||
                server.id == TENCENT_DOCS_SERVER_ID || dingTalk),
            tag = "mcp-connection-${server.id}",
            onConnect = onConnect,
        ) { close ->
            TextButton(
                onClick = {
                    close()
                    when (server.authMode) {
                        McpAuthMode.OAUTH, McpAuthMode.TOKEN -> onDisconnect()
                        else -> onRemove()
                    }
                },
                enabled = !disabled,
            ) { Text(if (manual) "Remove server" else "Disconnect") }
        }
        if (server.tools.isNotEmpty()) {
            TextButton(
                onClick = { toolsExpanded = !toolsExpanded },
                modifier = Modifier.fillMaxWidth(),
            ) {
                Text(
                    if (toolsExpanded) {
                        "Hide tools (${server.tools.size})"
                    } else {
                        "Show tools (${server.tools.size})"
                    },
                )
            }
            AnimatedVisibility(visible = toolsExpanded) {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    server.tools.forEachIndexed { index, tool ->
                        if (dingTalk) {
                            val service = DingTalkService.forTool(tool.remoteName)
                            if (index == 0 || service != DingTalkService.forTool(server.tools[index - 1].remoteName)) {
                                service?.let { CapabilityTitle(it.label) }
                            }
                        }
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement =
                                Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                CapabilityTitle(tool.remoteName, localize = false)
                                CapabilitySummary(
                                    text = tool.description.ifBlank {
                                        tool.alias
                                    },
                                    localize = false,
                                    maxLines = 2,
                                )
                            }
                            CapabilitySwitch(
                                checked = tool.enabled,
                                onCheckedChange = {
                                    onSetToolEnabled(tool.remoteName, it)
                                },
                                enabled = server.connected && !disabled,
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun TencentDocsTokenDialog(
    onGetToken: () -> Unit,
    onDismiss: () -> Unit,
    onConfirm: (String) -> Unit,
) {
    var token by remember { mutableStateOf("") }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Connect Tencent Docs") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(
                    text = "Open the official Tencent Docs page, copy your " +
                        "personal MCP token, then paste it below.",
                    style = MaterialTheme.typography.bodySmall,
                )
                OutlinedButton(
                    onClick = onGetToken,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text("Get personal token")
                }
                OutlinedTextField(
                    value = token,
                    onValueChange = { token = it },
                    label = { Text("Tencent Docs MCP token") },
                    visualTransformation = PasswordVisualTransformation(),
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        },
        confirmButton = {
            TextButton(
                onClick = { onConfirm(token) },
                enabled = token.isNotBlank(),
            ) {
                Text("Connect")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("Cancel")
            }
        },
    )
}

@Composable
private fun AmapCredentialsDialog(
    onOpenConsole: () -> Unit,
    onDismiss: () -> Unit,
    onConfirm: (String, String) -> Unit,
) {
    var webServiceKey by remember { mutableStateOf("") }
    var securityKey by remember { mutableStateOf("") }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Connect Amap Maps") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(
                    text = "In the Amap console, add a key for the Web Service " +
                        "platform, not Android. Web Service keys do not need " +
                        "release or debug SHA1 fingerprints. The optional " +
                        "Security Key is not a SHA1; enter it only when " +
                        "digital signatures are enabled.",
                    style = MaterialTheme.typography.bodySmall,
                )
                OutlinedButton(
                    onClick = onOpenConsole,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text("Open Amap console")
                }
                OutlinedTextField(
                    value = webServiceKey,
                    onValueChange = { webServiceKey = it },
                    modifier = Modifier.fillMaxWidth(),
                    label = { Text("Web Service Key") },
                    visualTransformation = PasswordVisualTransformation(),
                    singleLine = true,
                )
                OutlinedTextField(
                    value = securityKey,
                    onValueChange = { securityKey = it },
                    modifier = Modifier.fillMaxWidth(),
                    label = { Text("Security Key (optional)") },
                    visualTransformation = PasswordVisualTransformation(),
                    singleLine = true,
                )
            }
        },
        confirmButton = {
            Button(
                onClick = { onConfirm(webServiceKey, securityKey) },
                enabled = webServiceKey.isNotBlank(),
            ) {
                Text("Connect")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("Cancel")
            }
        },
    )
}

@Composable
private fun AddMcpServerDialog(
    onDismiss: () -> Unit,
    onConfirm: (ManualMcpServerInput) -> Unit,
) {
    var name by remember { mutableStateOf("") }
    var endpoint by remember { mutableStateOf("") }
    var bearerToken by remember { mutableStateOf("") }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Add MCP server") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    text = "Only public HTTPS Streamable HTTP MCP endpoints " +
                        "are accepted.",
                    style = MaterialTheme.typography.bodySmall,
                )
                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it },
                    label = { Text("Name") },
                    singleLine = true,
                )
                OutlinedTextField(
                    value = endpoint,
                    onValueChange = { endpoint = it },
                    label = { Text("Endpoint") },
                    placeholder = { Text("https://example.com/mcp") },
                    singleLine = true,
                )
                OutlinedTextField(
                    value = bearerToken,
                    onValueChange = { bearerToken = it },
                    label = { Text("Bearer token (optional)") },
                    visualTransformation = PasswordVisualTransformation(),
                    singleLine = true,
                )
            }
        },
        confirmButton = {
            TextButton(
                onClick = {
                    onConfirm(
                        ManualMcpServerInput(
                            name = name,
                            endpoint = endpoint,
                            bearerToken = bearerToken.ifBlank { null },
                        ),
                    )
                },
                enabled = name.isNotBlank() && endpoint.isNotBlank(),
            ) {
                Text("Add")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("Cancel")
            }
        },
    )
}
