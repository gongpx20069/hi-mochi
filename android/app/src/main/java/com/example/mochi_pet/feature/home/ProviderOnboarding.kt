package com.example.mochi_pet.feature.home

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.example.mochi_pet.core.settings.ProviderPreset

@Composable
internal fun ProviderOnboarding(
    state: ProviderSettingsUiState,
    onAction: (ProviderProfileAction) -> Unit,
    onSettings: (SettingsPart) -> Unit,
) {
    var preset by rememberSaveable { mutableStateOf<ProviderPreset?>(null) }
    var chooseProvider by remember { mutableStateOf(false) }
    DisposableEffect(Unit) { onDispose { onAction(ProviderProfileAction.CancelCheck) } }
    Column(
        Modifier.fillMaxSize().testTag("provider-onboarding").verticalScroll(rememberScrollState()).padding(16.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        when {
            state.isLoading -> {
                CircularProgressIndicator()
                Text("Loading AI connections...")
            }
            state.loadFailed -> {
                Text("AI connections could not be loaded. Stored settings have not been replaced.")
                Button(onClick = { onAction(ProviderProfileAction.Reload) }) { Text("Retry") }
            }
            state.profiles.profiles.isNotEmpty() -> {
                Text("Continue with your AI", style = MaterialTheme.typography.headlineSmall)
                Text("Choose a saved connection, or complete its settings. You do not need to register again.",
                    style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                ProviderConnectionsSection(state, onAction)
            }
            else -> {
                CompanionCharacter(ChatPipelineStage.IDLE, Modifier.fillMaxWidth().height(116.dp))
                Text("Connect an AI to Mochi", style = MaterialTheme.typography.headlineSmall, textAlign = TextAlign.Center)
                Text("Chat, research, and get things done with the AI service you choose.",
                    style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
                    textAlign = TextAlign.Center)
                Surface(color = MaterialTheme.colorScheme.primaryContainer, shape = MaterialTheme.shapes.large) {
                    Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Text("ModelScope · Recommended to get started", style = MaterialTheme.typography.titleMedium)
                        Text("Free inference is subject to account credits, model availability and rate limits. A linked, real-name verified Alibaba Cloud account is required.",
                            style = MaterialTheme.typography.bodySmall)
                        Button(onClick = { preset = ProviderPreset.MODELSCOPE },
                            modifier = Modifier.fillMaxWidth().testTag("onboarding-modelscope")) { Text("Connect ModelScope") }
                    }
                }
                OutlinedButton(onClick = { chooseProvider = true }, modifier = Modifier.fillMaxWidth()) {
                    Text("Use another AI service")
                }
            }
        }
        TextButton(onClick = { onSettings(SettingsPart.SHARE) }) { Text("Import existing connections") }
        Text("Your API key is encrypted on this device. Calendar, Skills and Tools remain available.",
            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center)
    }
    if (chooseProvider) AlertDialog(
        onDismissRequest = { chooseProvider = false },
        title = { Text("Choose an AI service") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                ProviderPreset.entries.forEach { option ->
                    TextButton(onClick = { preset = option; chooseProvider = false }, modifier = Modifier.fillMaxWidth()) {
                        Text(option.title)
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = { chooseProvider = false }) { Text("Cancel") } },
    )
    preset?.let { selected ->
        ProviderConnectionDialog(
            profile = null, state = state, initialPreset = selected, verifyBeforeSave = true,
            onDismiss = { onAction(ProviderProfileAction.CancelCheck); preset = null },
            onSave = { onAction(ProviderProfileAction.Connect(it)) },
        )
    }
}
