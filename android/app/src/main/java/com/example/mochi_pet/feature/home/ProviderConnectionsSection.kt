package com.example.mochi_pet.feature.home

import com.example.mochi_pet.core.agent.llm.ApiProtocol

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.Alignment
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.SecureFlagPolicy
import com.example.mochi_pet.core.settings.ProviderPreset
import com.example.mochi_pet.core.settings.ProviderProfileInput
import com.example.mochi_pet.core.settings.ProviderProfileSummary
import com.example.mochi_pet.core.settings.ProviderSettingsInput
import com.example.mochi_pet.core.settings.ProviderSettingsSummary

sealed interface ProviderProfileAction {
    class Save(val input: ProviderProfileInput) : ProviderProfileAction
    class Connect(val input: ProviderProfileInput) : ProviderProfileAction
    data object CancelCheck : ProviderProfileAction
    data object Reload : ProviderProfileAction
    data class Activate(val id: String) : ProviderProfileAction
    data class Delete(val id: String) : ProviderProfileAction
}

internal enum class SettingsPart(val title: String, val description: String) {
    SHARE("Share and import", "Choose what to share, or add trusted connections."),
    AI("AI connections", "Save multiple providers and choose the connection Mochi uses."),
    SPEECH("Speech and wake", "Configure recognition, reply voices, and hands-free wake."),
    CONVERSATION("Conversation and persona", "Control conversation context and Mochi's personality."),
    DISPLAY("Display and language", "Choose the appearance, app language, and fullscreen standby behavior."),
    ABOUT("About and updates", "View the installed version and check for updates."),
}

private val modelScopeModels = mapOf(
    "Qwen/Qwen3.8-Flash-Next" to "Qwen3.8-Flash-Next (recommended)",
    "deepseek-ai/DeepSeek-V4.1-Flash" to "DeepSeek-V4.1-Flash",
    "ZhipuAI/GLM-5.2" to "GLM-5.2",
)

@Composable
internal fun RecommendationLabel() {
    Surface(color = MaterialTheme.colorScheme.primary.copy(alpha = .12f), shape = RoundedCornerShape(6.dp)) {
        Text("Recommended", Modifier.padding(horizontal = 6.dp, vertical = 3.dp),
            style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary)
    }
}

@Composable
internal fun SettingsPartHeading(
    part: SettingsPart,
    expanded: Boolean,
    connectionName: String? = null,
    isConfigured: Boolean = false,
    hasLoadError: Boolean = false,
    onToggle: () -> Unit,
) {
    val accent = if (hasLoadError) MaterialTheme.colorScheme.error else Color(0xFFA8D5B3)
    val highlighted = isConfigured || hasLoadError
    val title = if (connectionName == null) localizeUiText(part.title) else
        localizeUiText("%s (%s)").format(localizeUiText(part.title), localizeUiText(connectionName))
    Surface(
        color = if (highlighted) accent.copy(alpha = .10f).compositeOver(MaterialTheme.colorScheme.surface)
            else MaterialTheme.colorScheme.surface,
        border = BorderStroke(1.dp, if (highlighted) accent.copy(alpha = .35f)
            else MaterialTheme.colorScheme.outline.copy(alpha = if (expanded) .6f else .3f)),
        shape = MaterialTheme.shapes.medium,
        modifier = Modifier.fillMaxWidth().testTag("settings-part-${part.title}")
            .clickable(role = Role.Button, onClick = onToggle)
            .semantics {
                stateDescription = listOfNotNull(
                    localizeUiText(if (expanded) "Expanded" else "Collapsed"),
                    if (hasLoadError) localizeUiText("Could not load connections")
                    else if (isConfigured) localizeUiText("Configured") else null,
                ).joinToString(" · ")
            },
    ) {
        Row(Modifier.padding(16.dp), horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    if (part == SettingsPart.SPEECH) RecommendationLabel()
                    androidx.compose.material3.Text(title, fontWeight = FontWeight.Bold,
                        style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.onSurface)
                }
                Text(if (hasLoadError) "Could not load connections" else part.description,
                    style = MaterialTheme.typography.bodySmall,
                    color = if (hasLoadError) accent else MaterialTheme.colorScheme.onSurfaceVariant)
            }
            if (isConfigured && !hasLoadError) Box(Modifier.size(6.dp).background(accent, CircleShape))
            Text(if (expanded) "−" else "+", style = MaterialTheme.typography.titleMedium)
        }
    }
}

@Composable
internal fun ProviderConnectionsSection(
    state: ProviderSettingsUiState,
    onAction: (ProviderProfileAction) -> Unit,
) {
    var editing by remember { mutableStateOf<ProviderProfileSummary?>(null) }
    var showEditor by remember { mutableStateOf(false) }
    var deleting by remember { mutableStateOf<ProviderProfileSummary?>(null) }
    var submitted by remember { mutableStateOf(false) }
    LaunchedEffect(state.isSaving, state.feedback) {
        if (submitted && !state.isSaving && state.feedback == "AI connection saved") {
            showEditor = false
            submitted = false
        }
    }
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text("Switching connections cancels running Agent tasks, including their child agents and scheduled runs. Future schedules remain enabled.")
        if (state.profiles.profiles.isEmpty()) {
            Text("Add your first AI connection. Official endpoints are filled in for you; your API key stays encrypted on this device.")
        } else if (state.profiles.active == null) {
            Text("No active AI connection. Choose a saved connection to continue.")
        }
        state.profiles.profiles.forEach { profile ->
            Surface(
                color = if (state.profiles.activeId == profile.id) MaterialTheme.colorScheme.primaryContainer
                    else MaterialTheme.colorScheme.surfaceContainer,
                shape = MaterialTheme.shapes.medium,
                modifier = Modifier.fillMaxWidth().testTag("provider-profile-${profile.id}"),
            ) {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    androidx.compose.material3.Text(profile.name, fontWeight = FontWeight.Bold)
                    Text(if (state.profiles.activeId == profile.id) "Currently selected" else "Saved connection")
                    androidx.compose.material3.Text(
                        "${profile.preset.title} · ${profile.settings.model}",
                        style = MaterialTheme.typography.bodySmall,
                    )
                    androidx.compose.material3.Text(
                        profile.settings.endpoint, style = MaterialTheme.typography.bodySmall, maxLines = 2,
                    )
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedButton(
                            enabled = !state.isSaving && state.profiles.activeId != profile.id && profile.settings.isReady,
                            onClick = { onAction(ProviderProfileAction.Activate(profile.id)) },
                        ) { Text("Use") }
                        TextButton(
                            enabled = !state.isSaving,
                            onClick = { editing = profile; submitted = false; showEditor = true },
                        ) { Text("Edit") }
                        TextButton(enabled = !state.isSaving, onClick = { deleting = profile }) { Text("Delete") }
                    }
                    if (!profile.settings.isReady) Text("Edit this connection to complete its settings.")
                }
            }
        }
        Button(
            onClick = { editing = null; submitted = false; showEditor = true },
            enabled = !state.isLoading && !state.isSaving,
            modifier = Modifier.fillMaxWidth(),
        ) { Text("Add AI connection") }
        state.feedback?.let { Text(it) }
        if (state.isSaving) Text("Applying connection change...")
    }
    if (showEditor) {
        ProviderConnectionDialog(
            profile = editing, state = state,
            onDismiss = { if (!state.isSaving) showEditor = false },
            onSave = { submitted = true; onAction(ProviderProfileAction.Save(it)) },
        )
    }
    deleting?.let { profile ->
        AlertDialog(
            onDismissRequest = { deleting = null },
            title = { Text("Delete AI connection") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    androidx.compose.material3.Text(profile.name)
                    Text(if (state.profiles.activeId == profile.id) {
                        "This cancels running Agent tasks and removes this connection and key. No other connection will be selected automatically."
                    } else "This removes only this saved connection and its encrypted key.")
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    onAction(ProviderProfileAction.Delete(profile.id))
                    deleting = null
                }) { Text("Delete") }
            },
            dismissButton = { TextButton(onClick = { deleting = null }) { Text("Cancel") } },
        )
    }
}

@Composable
internal fun ProviderConnectionDialog(
    profile: ProviderProfileSummary?,
    state: ProviderSettingsUiState,
    onDismiss: () -> Unit,
    onSave: (ProviderProfileInput) -> Unit,
    initialPreset: ProviderPreset = ProviderPreset.OPENAI,
    verifyBeforeSave: Boolean = false,
) {
    val original = profile?.settings ?: ProviderSettingsSummary()
    var preset by remember(profile) { mutableStateOf(profile?.preset ?: initialPreset) }
    var name by remember(profile) { mutableStateOf(profile?.name ?: initialPreset.title) }
    var endpoint by remember(profile) { mutableStateOf(profile?.settings?.endpoint ?: preset.endpoint) }
    var model by remember(profile) { mutableStateOf(original.model) }
    var version by remember(profile) { mutableStateOf(original.apiVersion) }
    var timeout by remember(profile) { mutableStateOf(original.timeoutSeconds.toString()) }
    var images by remember(profile) { mutableStateOf(original.imageInputEnabled) }
    var apiProtocol by remember(profile) { mutableStateOf(profile?.settings?.apiProtocol ?: preset.defaultApiProtocol) }
    var chooseApiProtocol by remember { mutableStateOf(false) }
    var key by remember(profile) { mutableStateOf("") }
    var choosePreset by remember { mutableStateOf(false) }
    var chooseModel by remember(profile, preset) { mutableStateOf(false) }
    var customModel by remember(profile, preset) {
        mutableStateOf(model.isNotBlank() && model !in modelScopeModels)
    }
    var customModelDraft by remember(profile, preset) {
        mutableStateOf(if (model !in modelScopeModels) model else "")
    }
    var advanced by remember { mutableStateOf(false) }
    var linkError by remember(preset) { mutableStateOf<String?>(null) }
    val uriHandler = LocalUriHandler.current
    val openGuide: (String) -> Unit = { url ->
        linkError = null
        try {
            uriHandler.openUri(url)
        } catch (_: IllegalArgumentException) {
            linkError = "Could not open the official page. Install or enable a browser and try again."
        }
    }
    AlertDialog(
        properties = DialogProperties(securePolicy = SecureFlagPolicy.SecureOn),
        onDismissRequest = onDismiss,
        title = { Text(if (profile == null) "Add AI connection" else "Edit AI connection") },
        text = {
            Column(
                Modifier.verticalScroll(rememberScrollState()).testTag("provider-editor"),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                OutlinedTextField(name, { name = it }, label = { Text("Connection name") },
                    enabled = !state.isSaving, singleLine = true, modifier = Modifier.fillMaxWidth())
                Column {
                    OutlinedButton(onClick = { choosePreset = true }, enabled = !state.isSaving) { Text(preset.title) }
                    DropdownMenu(expanded = choosePreset, onDismissRequest = { choosePreset = false }) {
                        ProviderPreset.entries.forEach { option ->
                            DropdownMenuItem(text = { Text(option.title) }, onClick = {
                                if (option != preset) {
                                    if (name == preset.title) name = option.title
                                    preset = option
                                    apiProtocol = option.defaultApiProtocol
                                    endpoint = option.endpoint
                                    model = ""
                                    key = ""
                                }
                                choosePreset = false
                            })
                        }
                    }
                }
                if (preset != ProviderPreset.MODELSCOPE) {
                    Text("Official presets use provider APIs, not Coding Plans. Free quotas, billing, and regional availability depend on your account; endpoints remain editable.")
                }
                ProviderSetupGuide(preset, openGuide)
                if (preset == ProviderPreset.MODELSCOPE) {
                    Text("Free inference is subject to account credits, model availability and rate limits. A linked, real-name verified Alibaba Cloud account is required.",
                        style = MaterialTheme.typography.bodySmall)
                }
                if (verifyBeforeSave) {
                    Text("Verification sends a fixed test with a simulated tool, uses a small amount of provider quota, and never reads your conversations or executes real Tools.",
                        style = MaterialTheme.typography.bodySmall)
                }
                linkError?.let { Text(it, color = MaterialTheme.colorScheme.error) }
                if (preset != ProviderPreset.MODELSCOPE) {
                    ProviderEndpointFields(preset, endpoint, apiProtocol, state.isSaving) { endpoint = it }
                    if (preset.documentation.isNotEmpty()) TextButton(onClick = { openGuide(preset.documentation) }) {
                        Text("Open official API guide")
                    }
                } else {
                    ProviderSecretField(key, { key = it }, preset, original.hasApiKey, state.isSaving)
                    Column {
                        OutlinedButton(
                            onClick = { chooseModel = true },
                            enabled = !state.isSaving,
                            modifier = Modifier.fillMaxWidth().testTag("modelscope-model-picker"),
                        ) {
                            Text(
                                if (customModel) "Custom model" else modelScopeModels[model] ?: "Choose a model",
                                modifier = Modifier.weight(1f),
                            )
                        }
                        DropdownMenu(expanded = chooseModel, onDismissRequest = { chooseModel = false }) {
                            modelScopeModels.forEach { (id, label) ->
                                DropdownMenuItem(
                                    text = { Text(label) },
                                    enabled = !state.isSaving,
                                    modifier = Modifier.testTag("modelscope-model-$id"),
                                    onClick = { model = id; customModel = false; chooseModel = false },
                                )
                            }
                            DropdownMenuItem(
                                text = { Text("Custom model") },
                                enabled = !state.isSaving,
                                modifier = Modifier.testTag("modelscope-model-custom"),
                                onClick = { model = customModelDraft; customModel = true; chooseModel = false },
                            )
                        }
                    }
                }

                if (preset != ProviderPreset.MODELSCOPE || customModel) {
                    OutlinedTextField(
                        model, { model = it; customModelDraft = it }, enabled = !state.isSaving,
                        label = { Text(if (preset == ProviderPreset.AZURE) "Deployment name" else "Model name") },
                        supportingText = { Text(if (preset == ProviderPreset.MODELSCOPE) {
                            "Paste the full model ID from the model library."
                        } else "Enter a model available to your account that supports tool calling.") },
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
                if (preset == ProviderPreset.AZURE && apiProtocol == ApiProtocol.CHAT_COMPLETIONS) OutlinedTextField(
                    version, { version = it }, enabled = !state.isSaving,
                    label = { Text("Azure API version") }, modifier = Modifier.fillMaxWidth(),
                )
                if (preset != ProviderPreset.MODELSCOPE) {
                    ProviderSecretField(key, { key = it }, preset, original.hasApiKey, state.isSaving)
                    Text("Changing provider or endpoint host requires a new API key.")
                }
                TextButton(onClick = { advanced = !advanced }) { Text("Advanced connection settings") }
                if (advanced) {
                    if (preset == ProviderPreset.MODELSCOPE) {
                        ProviderEndpointFields(preset, endpoint, apiProtocol, state.isSaving) { endpoint = it }
                        Text("Changing provider or endpoint host requires a new API key.")
                    }
                    Column {
                        Text("API protocol")
                        OutlinedButton(
                            onClick = { chooseApiProtocol = true },
                            enabled = !state.isSaving,
                            modifier = Modifier.testTag("provider-api-protocol"),
                        ) { Text(if (apiProtocol == ApiProtocol.RESPONSES) "Responses" else "Chat Completions") }
                        DropdownMenu(expanded = chooseApiProtocol, onDismissRequest = { chooseApiProtocol = false }) {
                            ApiProtocol.entries.forEach { option ->
                                DropdownMenuItem(
                                    text = { Text(if (option == ApiProtocol.RESPONSES) "Responses" else "Chat Completions") },
                                    onClick = { apiProtocol = option; chooseApiProtocol = false },
                                )
                            }
                        }
                    }
                    Text("Responses supports reasoning with tools. Choose only a protocol supported by this endpoint and model; Mochi never switches automatically.")
                    OutlinedTextField(timeout, { timeout = it.filter(Char::isDigit) },
                        label = { Text("Timeout seconds") }, enabled = !state.isSaving,
                        supportingText = { Text("Per AI request, including chat, voice and scheduled agents. Task and Tool deadlines still apply.") })
                    Row {
                        Text("Multimodal input", modifier = Modifier.weight(1f))
                        Switch(images, { images = it }, enabled = !state.isSaving)
                    }
                    Text("Enable image input only when this model supports images. This setting is saved separately for each connection.")
                }
                state.feedback?.let { Text(it, color = MaterialTheme.colorScheme.error) }
            }
        },
        confirmButton = {
            Button(
                enabled = !state.isSaving && name.isNotBlank() && endpoint.isNotBlank() && model.isNotBlank() &&
                    (original.hasApiKey || key.isNotBlank()),
                onClick = {
                    onSave(ProviderProfileInput(
                        id = profile?.id, name = name, preset = preset,
                        settings = ProviderSettingsInput(
                            providerType = preset.protocol, endpoint = endpoint, model = model,
                            apiVersion = version, timeoutSeconds = timeout.toIntOrNull() ?: 0,
                            maxResponseBytes = original.maxResponseBytes, imageInputEnabled = images,
                            apiKeyReplacement = key,
                            apiProtocol = apiProtocol,
                        ),
                    ))
                },
            ) { Text(if (verifyBeforeSave) {
                if (state.isSaving) "Checking connection..." else "Verify and start"
            } else if (state.isSaving) "Saving..." else "Save connection") }
        },
        dismissButton = { TextButton(onClick = onDismiss, enabled = !state.isSaving || verifyBeforeSave) { Text("Cancel") } },
    )
}

@Composable
private fun ProviderEndpointFields(
    preset: ProviderPreset,
    endpoint: String,
    apiProtocol: ApiProtocol,
    isSaving: Boolean,
    onChange: (String) -> Unit,
) {
    OutlinedTextField(
        endpoint, onChange, enabled = !isSaving,
        label = { Text(if (preset == ProviderPreset.AZURE) "Azure resource endpoint" else "API endpoint") },
        supportingText = { Text(if (preset == ProviderPreset.AZURE) {
            "Azure Portal → Azure OpenAI → Keys and Endpoint"
        } else if (apiProtocol == ApiProtocol.RESPONSES) {
            "Mochi uses /responses for this connection."
        } else "Mochi appends /chat/completions when needed.") },
        modifier = Modifier.fillMaxWidth(),
    )
    if (preset.endpoint.isNotEmpty()) TextButton(
        onClick = { onChange(preset.endpoint) }, enabled = !isSaving,
    ) { Text("Restore official endpoint") }
}

@Composable
private fun ProviderSecretField(
    key: String,
    onChange: (String) -> Unit,
    preset: ProviderPreset,
    hasApiKey: Boolean,
    isSaving: Boolean,
) {
    OutlinedTextField(
        key, onChange, enabled = !isSaving,
        label = { Text(if (preset == ProviderPreset.MODELSCOPE) "ModelScope Access Token" else "API key") },
        supportingText = { Text(if (hasApiKey) "Leave blank to keep the stored key." else "Encrypted using Android Keystore.") },
        visualTransformation = PasswordVisualTransformation(),
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
        modifier = Modifier.fillMaxWidth(),
    )
}

@Composable
private fun ProviderSetupGuide(preset: ProviderPreset, openGuide: (String) -> Unit) {
    when (preset) {
        ProviderPreset.GROQ -> {
            Text("Groq setup", fontWeight = FontWeight.Bold)
            Text("1. Register or sign in to Groq Console. Check that the service is available in your region.")
            TextButton(onClick = { openGuide("https://console.groq.com/") }) { Text("Register / sign in to Groq") }
            Text("2. Open API Keys, create a key, and paste it into API key below. Do not use your login password.")
            TextButton(onClick = { openGuide("https://console.groq.com/keys") }) { Text("Create Groq API key") }
            Text("3. Choose a model available to your account with Tool Use support. Copy its exact Model ID below; enable multimodal input only if it supports images.")
            TextButton(onClick = { openGuide("https://console.groq.com/docs/models") }) { Text("Browse Groq models") }
            Text("Free-tier requests and tokens are limited. Check reset times in Groq Console; Mochi does not retry quota errors, switch providers, or upgrade billing automatically.")
            TextButton(onClick = { openGuide("https://console.groq.com/settings/limits") }) { Text("Check Groq limits") }
        }
        ProviderPreset.MODELSCOPE -> {
            Text("ModelScope setup", fontWeight = FontWeight.Bold)
            Text("1. Register or sign in to ModelScope, then bind your Alibaba Cloud account from the avatar menu.")
            TextButton(onClick = { openGuide("https://www.modelscope.cn/") }) { Text("Register / sign in to ModelScope") }
            TextButton(onClick = { openGuide("https://www.modelscope.cn/docs/accounts/aliyun-binding-and-authorization") }) {
                Text("Alibaba Cloud binding guide")
            }
            Text("2. Get an Access Token from that ModelScope account and paste it below.")
            TextButton(onClick = { openGuide("https://modelscope.cn/my/myaccesstoken") }) { Text("Create ModelScope Access Token") }
            Text("3. Choose a recommended model below, or choose Custom model and copy an API-enabled, tool-capable model's full ID from the model library.")
            TextButton(onClick = { openGuide("https://www.modelscope.cn/models") }) { Text("Browse ModelScope models") }
        }
        ProviderPreset.AGNES -> {
            Text("Agnes-AI still documents this API endpoint. Use an API key from its developer dashboard and a tool-capable model from the current guide; older Quickstart model examples may be retired.")
            TextButton(onClick = { openGuide("https://wiki.agnes-ai.com/en/docs/agnes-30-flash") }) {
                Text("Current Agnes model guide")
            }
        }
        else -> Unit
    }
}
