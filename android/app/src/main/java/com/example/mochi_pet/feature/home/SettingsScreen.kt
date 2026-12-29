package com.example.mochi_pet.feature.home

import androidx.compose.ui.platform.testTag
import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import com.example.mochi_extension.HeadsetContract
import com.example.mochi_pet.R
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.core.content.ContextCompat
import androidx.core.net.toUri
import com.example.mochi_pet.core.mcp.TENCENT_DOCS_SERVER_ID
import com.example.mochi_pet.core.settings.AppLanguage
import com.example.mochi_pet.core.settings.ALLOWED_FOCUS_STANDBY_DELAYS_SECONDS
import com.example.mochi_pet.core.settings.ProviderShareSelection
import com.example.mochi_pet.core.settings.SpeechProvider
import com.example.mochi_pet.core.tools.ToolShareSelection
import com.example.mochi_pet.core.settings.connectionTitle
import com.example.mochi_pet.core.voice.VoiceRuntimeState
import com.example.mochi_pet.core.wake.WakeKeyword
import com.example.mochi_pet.core.wake.WakeRuntimeState
import androidx.compose.material3.RadioButton
import kotlinx.coroutines.launch

@Composable
@androidx.annotation.RequiresApi(37)
private fun LocalNetworkPermissionSettings() {
    val context = LocalContext.current
    val permission = Manifest.permission.ACCESS_LOCAL_NETWORK
    var granted by remember {
        mutableStateOf(ContextCompat.checkSelfPermission(context, permission) == PackageManager.PERMISSION_GRANTED)
    }
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {
        granted = it
    }
    LifecycleResumeEffect(context) {
        granted = ContextCompat.checkSelfPermission(context, permission) == PackageManager.PERMISSION_GRANTED
        onPauseOrDispose { }
    }
    PlannerCard {
        Text("Local network access", fontWeight = FontWeight.Bold)
        Text(
            "Only needed for AI or MCP servers on your local network. Public cloud connections do not need this permission.",
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Text(
            if (granted) "Local network access is allowed."
            else "Local network access is off. Allow it before connecting to a local server.",
            color = if (granted) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.error,
        )
        if (!granted) {
            OutlinedButton(onClick = { launcher.launch(permission) }, modifier = Modifier.fillMaxWidth()) {
                Text("Allow local network access")
            }
        }
        TextButton(onClick = {
            context.startActivity(Intent(
                android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                "package:${context.packageName}".toUri(),
            ))
        }, modifier = Modifier.fillMaxWidth()) {
            Text("Open app permissions")
        }
    }
}

@Composable
internal fun ProviderSettingsSurface(
    state: ProviderSettingsUiState,
    speechState: SpeechSettingsUiState,
    providerShareState: ProviderShareUiState,
    toolsState: ToolsUiState,
    agentSettingsState: AgentSettingsUiState,
    personaState: PersonaUiState,
    wakeState: WakeRuntimeState,
    wakeFeedback: String?,
    onEnableWake: () -> Unit,
    onDisableWake: () -> Unit,
    onProviderAction: (ProviderProfileAction) -> Unit,
    onSpeechAction: (SpeechProfileAction) -> Unit,
    onCreateProviderShareLink: (ProviderShareSelection) -> Unit,
    onReceiveProviderShareLink: (String) -> Unit,
    onSetRecentConversationTurns: (Int) -> Unit,
    onSetFocusStandby: (Boolean, Int) -> Unit,
    onSavePersona: (String, String, String) -> Unit,
    speechVoiceState: SpeechVoiceUiState = SpeechVoiceUiState(),
    playbackState: VoiceRuntimeState = VoiceRuntimeState(),
    onLoadSpeechVoices: (SpeechProvider, String?) -> Unit = { _, _ -> },
    onPreviewSpeechVoice: (SpeechProvider, String, String?) -> Unit = { _, _, _ -> },
    onStopVoicePreview: () -> Unit = {},
    onSelectWakeKeyword: (WakeKeyword?) -> Unit = {},
    journalSettings: @Composable () -> Unit = {},
    focusJournalSettings: Boolean = false,
    onJournalSettingsFocused: () -> Unit = {},
    requestedPart: SettingsPart? = null,
    onPartFocused: () -> Unit = {},
    onSetAppearance: (com.example.mochi_pet.core.settings.AppAppearance) -> Unit = {},
    onSetTaskOverlayEnabled: (Boolean) -> Unit = {},
    aboutSettings: @Composable () -> Unit = {},
) {
    val settingsListState = rememberLazyListState()
    var expandedPart by rememberSaveable { mutableStateOf<SettingsPart?>(null) }
    LaunchedEffect(focusJournalSettings, requestedPart) {
        val target = if (focusJournalSettings) SettingsPart.CONVERSATION else requestedPart
        if (target != null) {
            expandedPart = target
            settingsListState.requestScrollToItem(target.ordinal)
            if (focusJournalSettings) onJournalSettingsFocused() else onPartFocused()
        }
    }
    var recentTurns by remember(agentSettingsState.settings) {
        mutableStateOf(
            agentSettingsState.settings.recentConversationTurns.toString(),
        )
    }
    var focusStandbyEnabled by remember(agentSettingsState.settings) {
        mutableStateOf(agentSettingsState.settings.focusStandbyEnabled)
    }
    var focusStandbyDelaySeconds by remember(agentSettingsState.settings) {
        mutableIntStateOf(
            agentSettingsState.settings.focusStandbyDelaySeconds,
        )
    }
    var soul by remember(personaState.context) {
        mutableStateOf(personaState.context.soul)
    }
    var user by remember(personaState.context) {
        mutableStateOf(personaState.context.user)
    }
    var agents by remember(personaState.context) {
        mutableStateOf(personaState.context.agents)
    }
    var showShareProviders by remember { mutableStateOf(false) }
    var sharedLlmIds by remember { mutableStateOf(emptySet<String>()) }
    var sharedSpeechIds by remember { mutableStateOf(emptySet<String>()) }
    var shareAmap by remember { mutableStateOf(false) }
    var shareTencentDocs by remember { mutableStateOf(false) }
    var sharedManualMcpIds by remember {
        mutableStateOf(emptySet<String>())
    }
    var showReceiveProviders by remember { mutableStateOf(false) }
    var receivedProviderLink by remember { mutableStateOf("") }
    val context = LocalContext.current
    val configuration = LocalConfiguration.current
    var headsetInstalled by remember { mutableStateOf(false) }
    LifecycleResumeEffect(context) {
        headsetInstalled = HeadsetContract.trusted(context)
        onPauseOrDispose { }
    }
    var appLanguage by remember(configuration) { mutableStateOf(AppLanguage.current()) }

    Column(
        modifier = Modifier.fillMaxSize(),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        SurfaceHeader(
            title = "Mochi settings",
            subtitle = "Configure persona, speech, and AI connections independently.",
        )
        val appLanguageSection: LazyListScope.() -> Unit = {
            item {
                AppLanguageSettings(appLanguage) {
                    it.apply(context)
                    appLanguage = it
                }
            }
        }
        val providerShareSection: LazyListScope.() -> Unit = {
            item {
                PlannerCard {
                    Text(
                        text = "Share selected saved AI and speech connections and Tools. Only the current ready connections start selected; other accounts are opt-in.",
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        style = MaterialTheme.typography.bodySmall,
                    )
                    Text(
                        text = "The decryption key is part of the link. Anyone " +
                            "who receives or copies it can use the selected " +
                            "API resources and consume their quota.",
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        style = MaterialTheme.typography.bodySmall,
                    )
                    Text(
                        text = "Feishu/Notion/DingTalk OAuth, Mi Home sessions, Android " +
                            "permissions, persona, memories, and planner data " +
                            "are never included.",
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        style = MaterialTheme.typography.bodySmall,
                    )
                    providerShareState.feedback?.let {
                        Text(
                            text = it,
                            color = if (it == "Shared Providers imported") {
                                MaterialTheme.colorScheme.primary
                            } else {
                                MaterialTheme.colorScheme.error
                            },
                        )
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Button(
                            onClick = {
                                sharedLlmIds = state.profiles.active?.takeIf { it.settings.isReady }
                                    ?.let { setOf(it.id) }.orEmpty()
                                sharedSpeechIds = speechState.profiles.active.takeIf { it.settings.isReady }?.let { setOf(it.id) }.orEmpty()
                                shareAmap = false
                                shareTencentDocs = false
                                sharedManualMcpIds = emptySet()
                                showShareProviders = true
                            },
                            enabled = !providerShareState.isWorking &&
                                (
                                    state.profiles.profiles.any { it.settings.isReady } ||
                                        speechState.profiles.profiles.any { it.settings.isReady } ||
                                        toolsState.catalog.amap.connected ||
                                        toolsState.catalog.servers.any {
                                            it.connected && (!it.builtIn || it.id == TENCENT_DOCS_SERVER_ID)
                                        }
                                    ),
                            modifier = Modifier.weight(1f),
                        ) {
                            Text(
                                if (providerShareState.isWorking) {
                                    "Preparing..."
                                } else {
                                    "Share Providers"
                                },
                            )
                        }
                        OutlinedButton(
                            onClick = { showReceiveProviders = true },
                            enabled = !providerShareState.isWorking,
                            modifier = Modifier.weight(1f),
                        ) {
                            Text("Receive Providers")
                        }
                    }
                }
            }
        }
        val personaSection: LazyListScope.() -> Unit = {
            item {
                Text(
                    text = "Mochi persona",
                    color = MaterialTheme.colorScheme.onSurface,
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold,
                )
            }
            item {
                PlannerCard {
                    Text(
                        text = "Local prompt files can be edited before " +
                            "connecting any AI provider.",
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        style = MaterialTheme.typography.bodySmall,
                    )
                    OutlinedTextField(
                        value = soul,
                        onValueChange = { soul = it },
                        label = { Text("SOUL.md") },
                        supportingText = {
                            Text("Identity, values, and communication style.")
                        },
                        minLines = 4,
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(18.dp),
                    )
                    OutlinedTextField(
                        value = user,
                        onValueChange = { user = it },
                        label = { Text("USER.md") },
                        supportingText = {
                            Text("Stable user facts and preferences.")
                        },
                        minLines = 4,
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(18.dp),
                    )
                    OutlinedTextField(
                        value = agents,
                        onValueChange = { agents = it },
                        label = { Text("AGENTS.md") },
                        supportingText = {
                            Text("Operational rules for Mochi.")
                        },
                        minLines = 4,
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(18.dp),
                    )
                    personaState.feedback?.let {
                        Text(
                            text = it,
                            color =
                                if (it == "Persona files saved") {
                                    MaterialTheme.colorScheme.primary
                                } else {
                                    MaterialTheme.colorScheme.error
                                },
                        )
                    }
                    OutlinedButton(
                        onClick = { onSavePersona(soul, user, agents) },
                        enabled = !personaState.isLoading,
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Text("Save persona files")
                    }
                }
            }
        }
        val focusStandbySection: LazyListScope.() -> Unit = {
            item {
                Text(
                    text = "Fullscreen standby",
                    color = MaterialTheme.colorScheme.onSurface,
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold,
                )
            }
            item {
                PlannerCard {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(
                            modifier = Modifier.weight(1f),
                            verticalArrangement = Arrangement.spacedBy(4.dp),
                        ) {
                            Text(
                                text = "Low-power standby",
                                color = MaterialTheme.colorScheme.onSurface,
                                fontWeight = FontWeight.Bold,
                            )
                            Text(
                                text = "When full screen is idle, show a dim " +
                                    "Mochi, date, and time on pure black.",
                                color =
                                    MaterialTheme.colorScheme.onSurfaceVariant,
                                style = MaterialTheme.typography.bodySmall,
                            )
                        }
                        Switch(
                            checked = focusStandbyEnabled,
                            onCheckedChange = { enabled ->
                                focusStandbyEnabled = enabled
                                onSetFocusStandby(
                                    enabled,
                                    focusStandbyDelaySeconds,
                                )
                            },
                        )
                    }
                    if (focusStandbyEnabled) {
                        Text(
                            text = "Enter standby after",
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            style = MaterialTheme.typography.bodySmall,
                        )
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .horizontalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            FOCUS_STANDBY_DELAY_OPTIONS_SECONDS.forEach {
                                    delaySeconds ->
                                val label = focusStandbyDelayLabel(delaySeconds)
                                if (
                                    delaySeconds ==
                                    focusStandbyDelaySeconds
                                ) {
                                    Button(onClick = { }) {
                                        Text(label)
                                    }
                                } else {
                                    OutlinedButton(
                                        onClick = {
                                            focusStandbyDelaySeconds =
                                                delaySeconds
                                            onSetFocusStandby(
                                                focusStandbyEnabled,
                                                delaySeconds,
                                            )
                                        },
                                    ) {
                                        Text(label)
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
        val speechSection: LazyListScope.() -> Unit = {
            item {
                SpeechConnectionsSection(
                    speechState, speechVoiceState, playbackState, onSpeechAction,
                    onLoadSpeechVoices, onPreviewSpeechVoice, onStopVoicePreview,
                )
            }
        }
        val conversationSection: LazyListScope.() -> Unit = {
            item(key = "daily-journal") { journalSettings() }
            item(key = "background-task-overlay") {
                TaskOverlaySettings(agentSettingsState, onSetTaskOverlayEnabled)
            }
            item {
                Text(
                    text = "Conversation context",
                    color = MaterialTheme.colorScheme.onSurface,
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold,
                )
            }
            item {
                OutlinedTextField(
                    value = recentTurns,
                    onValueChange = {
                        recentTurns = it.filter(Char::isDigit).take(2)
                    },
                    label = { Text("Recent conversation turns") },
                    supportingText = {
                        Text("Default 20; allowed range 1-50.")
                    },
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(18.dp),
                )
            }
            item {
                OutlinedButton(
                    onClick = {
                        onSetRecentConversationTurns(
                            recentTurns.toIntOrNull() ?: 0,
                        )
                    },
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text("Save conversation context")
                }
            }
        }
        val wakeSection: LazyListScope.() -> Unit = {
            item {
                PlannerCard {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "Wake word",
                                color = MaterialTheme.colorScheme.onSurface,
                                fontWeight = FontWeight.Bold,
                            )
                            Text(
                                text = if (wakeState.enabled) {
                                    "${wakeState.keyword.phrase} is ${wakeState.status.name.lowercase()}"
                                } else {
                                    "Say ${wakeState.keyword.phrase} hands-free"
                                },
                                color =
                                    MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        OutlinedButton(
                            onClick = if (wakeState.enabled) {
                                onDisableWake
                            } else {
                                onEnableWake
                            },
                        ) {
                            Text(if (wakeState.enabled) "Disable" else "Enable")
                        }
                    }
                    (listOf<WakeKeyword?>(null) + WakeKeyword.entries).forEach { keyword ->
                        Row(
                            modifier = Modifier.fillMaxWidth().selectable(
                                selected = wakeState.keywordOverride == keyword,
                                role = Role.RadioButton,
                                onClick = { onSelectWakeKeyword(keyword) },
                            ).padding(vertical = 4.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            RadioButton(selected = wakeState.keywordOverride == keyword, onClick = null)
                            Text(when (keyword) {
                                null -> "Follow system"
                                WakeKeyword.ENGLISH -> "English · Hi Mochi"
                                WakeKeyword.CHINESE -> "Chinese · 老莫老莫"
                            })
                        }
                    }
                    wakeState.errorMessage?.let {
                        Text(it, color = MaterialTheme.colorScheme.error)
                    }
                    wakeFeedback?.let {
                        Text(it, color = MaterialTheme.colorScheme.error)
                    }
                }
            }
        }
        LazyColumn(
            modifier = Modifier.weight(1f).testTag("settings-parts"),
            state = settingsListState,
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            SettingsPart.entries.forEach { part ->
                item(key = "part-${part.name}") {
                    val aiLoaded = !state.isLoading && !state.loadFailed
                    val speechLoaded = !speechState.isLoading && !speechState.loadFailed
                    SettingsPartHeading(
                        part, expandedPart == part,
                        connectionName = when (part) {
                            SettingsPart.AI -> state.profiles.active?.preset?.title.takeIf { aiLoaded }
                            SettingsPart.SPEECH -> speechState.summary.provider.connectionTitle.takeIf { speechLoaded }
                            SettingsPart.ABOUT -> com.example.mochi_pet.BuildConfig.VERSION_NAME
                            else -> null
                        },
                        isConfigured = when (part) {
                            SettingsPart.AI -> aiLoaded && state.profiles.active?.settings?.isReady == true
                            SettingsPart.SPEECH -> speechLoaded && speechState.summary.isReady &&
                                speechState.summary.provider != SpeechProvider.SYSTEM
                            else -> false
                        },
                        hasLoadError = when (part) {
                            SettingsPart.AI -> state.loadFailed
                            SettingsPart.SPEECH -> speechState.loadFailed
                            else -> false
                        },
                    ) {
                        expandedPart = part.takeUnless { expandedPart == it }
                        if (expandedPart != null) settingsListState.requestScrollToItem(part.ordinal)
                    }
                }
                if (expandedPart == part) when (part) {
                    SettingsPart.SHARE -> providerShareSection()
                    SettingsPart.AI -> {
                        item { ProviderConnectionsSection(state, onProviderAction) }
                        if (Build.VERSION.SDK_INT >= 37) item { LocalNetworkPermissionSettings() }
                    }
                    SettingsPart.SPEECH -> {
                        speechSection()
                        wakeSection()
                        if (headsetInstalled) item {
                            OutlinedButton(
                                modifier = Modifier.fillMaxWidth(),
                                onClick = {
                                    val setup = Intent().setComponent(HeadsetContract.setup)
                                        .putExtra("languageTag", configuration.locales[0].toLanguageTag())
                                    try {
                                        context.startActivity(setup)
                                    } catch (_: android.content.ActivityNotFoundException) {
                                        headsetInstalled = false
                                        android.widget.Toast.makeText(context, R.string.headset_unavailable, android.widget.Toast.LENGTH_SHORT).show()
                                    }
                                },
                            ) { Text(stringResource(R.string.headset_title)) }
                        }
                    }
                    SettingsPart.CONVERSATION -> { conversationSection(); personaSection() }
                    SettingsPart.DISPLAY -> {
                        item { AppearanceSettings(agentSettingsState, onSetAppearance) }
                        appLanguageSection()
                        focusStandbySection()
                    }
                    SettingsPart.ABOUT -> item { aboutSettings() }
                }
            }
        }
        (
            agentSettingsState.feedback
        )?.let {
            Text(
                text = it,
                color = if (
                    it == "Provider settings saved" ||
                    it == "Agent context settings saved" ||
                    it == "Fullscreen standby settings saved"
                ) {
                    MaterialTheme.colorScheme.primary
                } else {
                    MaterialTheme.colorScheme.error
                },
            )
        }
    }
    if (showShareProviders) {
        val tencentDocs = toolsState.catalog.servers.firstOrNull {
            it.id == TENCENT_DOCS_SERVER_ID
        }
        val manualServers = toolsState.catalog.servers.filter {
            !it.builtIn && it.connected
        }
        AlertDialog(
            onDismissRequest = { showShareProviders = false },
            title = { Text("Choose what to share") },
            text = {
                Column(
                    modifier = Modifier
                        .heightIn(max = 480.dp)
                        .verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Text(
                        "Choose the saved AI and speech connections to share. Only the current ready connections start selected.",
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        style = MaterialTheme.typography.bodySmall,
                    )
                    state.profiles.profiles.forEach { profile ->
                        ShareConnectionOption(
                            title = profile.name,
                            detail = "${profile.preset.title} · ${profile.settings.model}",
                            checked = profile.id in sharedLlmIds,
                            enabled = profile.settings.isReady,
                            onCheckedChange = { checked ->
                                sharedLlmIds = if (checked) sharedLlmIds + profile.id else sharedLlmIds - profile.id
                            },
                        )
                    }
                    Text("Speech connections", fontWeight = FontWeight.Bold)
                    speechState.profiles.profiles.forEach { profile ->
                        ShareConnectionOption(
                            title = profile.name, detail = profile.settings.provider.displayName(),
                            checked = profile.id in sharedSpeechIds, enabled = profile.settings.isReady,
                            onCheckedChange = { checked ->
                                sharedSpeechIds = if (checked) sharedSpeechIds + profile.id else sharedSpeechIds - profile.id
                            },
                        )
                    }
                    Text(
                        "Tool credentials",
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.Bold,
                    )
                    ShareConnectionOption(
                        title = "Amap Maps",
                        detail = "Credential and selected Tools",
                        checked = shareAmap,
                        enabled = toolsState.catalog.amap.connected,
                        onCheckedChange = { shareAmap = it },
                    )
                    ShareConnectionOption(
                        title = "Tencent Docs MCP",
                        detail = "Token and selected Tools",
                        checked = shareTencentDocs,
                        enabled = tencentDocs?.connected == true,
                        onCheckedChange = { shareTencentDocs = it },
                    )
                    manualServers.forEach { server ->
                        ShareConnectionOption(
                            title = server.name,
                            detail = "MCP connection and selected Tools",
                            checked = server.id in sharedManualMcpIds,
                            enabled = true,
                            onCheckedChange = { checked ->
                                sharedManualMcpIds = if (checked) {
                                    sharedManualMcpIds + server.id
                                } else {
                                    sharedManualMcpIds - server.id
                                }
                            },
                        )
                    }
                }
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        onCreateProviderShareLink(
                            ProviderShareSelection(
                                includeLlm = sharedLlmIds.isNotEmpty(),
                                llmProfileIds = sharedLlmIds,
                                includeSpeech = sharedSpeechIds.isNotEmpty(),
                                speechProfileIds = sharedSpeechIds,
                                tools = ToolShareSelection(
                                    includeAmap = shareAmap,
                                    includeTencentDocs = shareTencentDocs,
                                    manualMcpServerIds =
                                        sharedManualMcpIds,
                                ),
                            ),
                        )
                        showShareProviders = false
                    },
                    enabled = sharedLlmIds.isNotEmpty() ||
                        sharedSpeechIds.isNotEmpty() ||
                        shareAmap ||
                        shareTencentDocs ||
                        sharedManualMcpIds.isNotEmpty(),
                ) {
                    Text("Share selected")
                }
            },
            dismissButton = {
                TextButton(onClick = { showShareProviders = false }) {
                    Text("Cancel")
                }
            },
        )
    }
    if (showReceiveProviders) {
        AlertDialog(
            onDismissRequest = {
                showReceiveProviders = false
                receivedProviderLink = ""
            },
            title = { Text("Receive Providers") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(
                        "AI and speech connections are added, not overwritten. Each shared active connection (or first selected one) becomes active. AI changes cancel local Agent tasks; speech changes stop the current voice interaction. Included Tool settings are replaced.",
                    )
                    OutlinedTextField(
                        value = receivedProviderLink,
                        onValueChange = {
                            receivedProviderLink = it.trim().take(32_768)
                        },
                        label = { Text("Mochi Provider link") },
                        placeholder = {
                            Text("mochi://provider/import#v5...")
                        },
                        minLines = 3,
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        onReceiveProviderShareLink(receivedProviderLink)
                        showReceiveProviders = false
                        receivedProviderLink = ""
                    },
                    enabled = listOf("v2", "v3", "v4", "v5").any { receivedProviderLink.startsWith("mochi://provider/import#$it.") },
                ) {
                    Text("Continue")
                }
            },
            dismissButton = {
                TextButton(
                    onClick = {
                        showReceiveProviders = false
                        receivedProviderLink = ""
                    },
                ) {
                    Text("Cancel")
                }
            },
        )
    }
}

@Composable
private fun ShareConnectionOption(
    title: String,
    detail: String,
    checked: Boolean,
    enabled: Boolean,
    onCheckedChange: (Boolean) -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .clickable(enabled = enabled) {
                onCheckedChange(!checked)
            }
            .padding(horizontal = 8.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Checkbox(
            checked = checked,
            onCheckedChange = onCheckedChange,
            enabled = enabled,
        )
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = title,
                fontWeight = FontWeight.Bold,
            )
            Text(
                text = detail,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                style = MaterialTheme.typography.bodySmall,
            )
        }
    }
}

private fun SpeechProvider.displayName(): String =
    when (this) {
        SpeechProvider.SYSTEM -> "Android SpeechRecognizer"
        SpeechProvider.IFLYTEK -> "iFlytek"
        SpeechProvider.AZURE -> "Azure Speech"
        SpeechProvider.DOUBAO -> "Volcengine Doubao Speech"
    }

private val FOCUS_STANDBY_DELAY_OPTIONS_SECONDS =
    ALLOWED_FOCUS_STANDBY_DELAYS_SECONDS.sorted()

private fun focusStandbyDelayLabel(delaySeconds: Int): String =
    if (delaySeconds < 60) {
        "$delaySeconds sec"
    } else {
        "${delaySeconds / 60} min"
    }
