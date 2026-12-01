package com.example.mochi_pet.feature.home

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.IconButton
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
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.example.mochi_pet.core.settings.ProviderPreset
import com.example.mochi_pet.core.settings.AppLanguage
import java.util.Locale

@Composable
internal fun ProviderOnboarding(
    state: ProviderSettingsUiState,
    onAction: (ProviderProfileAction) -> Unit,
    onSettings: (SettingsPart) -> Unit,
) {
    val recommended = if (AppLanguage.resolveContentLocale().language == Locale.CHINESE.language) {
        ProviderPreset.MODELSCOPE
    } else {
        ProviderPreset.GROQ
    }
    var preset by rememberSaveable { mutableStateOf<ProviderPreset?>(null) }
    var chooseProvider by remember { mutableStateOf(false) }
    var showHelp by rememberSaveable { mutableStateOf(false) }
    DisposableEffect(Unit) { onDispose { onAction(ProviderProfileAction.CancelCheck) } }
    BoxWithConstraints(Modifier.fillMaxSize().testTag("provider-onboarding"), contentAlignment = Alignment.TopCenter) {
        val compact = maxHeight < 600.dp
        Column(
            Modifier.widthIn(max = 420.dp).fillMaxWidth().verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp, vertical = if (compact) 12.dp else 24.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
        if (!state.isLoading && !state.loadFailed) {
            TextButton(
                onClick = { showHelp = true },
                modifier = Modifier.align(Alignment.Start).heightIn(min = 48.dp).testTag("onboarding-help")
                    .semantics { contentDescription = localizeUiText("Learn about Personal Agent") },
                contentPadding = PaddingValues(horizontal = 4.dp),
            ) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    ToolGlyphIcon(ToolGlyph.HELP, Modifier.size(20.dp), MaterialTheme.colorScheme.onSurfaceVariant)
                    Text("Personal Agent", style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        }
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
                Column(horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.padding(bottom = 8.dp)) {
                    CompanionCharacter(ChatPipelineStage.IDLE,
                        Modifier.width(if (compact) 128.dp else 148.dp).aspectRatio(280f / 240f).testTag("onboarding-character"))
                    Text("Connect an AI to Mochi", style = MaterialTheme.typography.headlineSmall,
                        fontWeight = FontWeight.SemiBold, textAlign = TextAlign.Center,
                        color = MaterialTheme.colorScheme.onSurface)
                    Text("Chat, research, and get things done.\nStart with the AI service you choose.",
                        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                        textAlign = TextAlign.Center, modifier = Modifier.testTag("onboarding-intro"))
                }
                Surface(
                    color = MaterialTheme.colorScheme.surface,
                    shape = RoundedCornerShape(20.dp),
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = .3f)),
                ) {
                    Column(
                        Modifier.fillMaxWidth().background(Brush.linearGradient(
                            listOf(MaterialTheme.colorScheme.primary.copy(alpha = .09f), Color.Transparent),
                        )).padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                            Surface(color = MaterialTheme.colorScheme.secondary.copy(alpha = .12f), shape = RoundedCornerShape(12.dp)) {
                                Box(Modifier.size(40.dp), contentAlignment = Alignment.Center) {
                                    Text(if (recommended == ProviderPreset.MODELSCOPE) "M" else "G", style = MaterialTheme.typography.titleLarge,
                                        fontWeight = FontWeight.SemiBold, color = MaterialTheme.colorScheme.secondary)
                                }
                            }
                            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                    Text(recommended.title, style = MaterialTheme.typography.titleSmall,
                                        fontWeight = FontWeight.SemiBold, color = MaterialTheme.colorScheme.onSurface)
                                    RecommendationLabel()
                                }
                                Text("Start with free inference", style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                        }
                        Text(if (recommended == ProviderPreset.MODELSCOPE) {
                            "Free inference is subject to account credits, model availability and rate limits. A linked, real-name verified Alibaba Cloud account is required."
                        } else {
                            "Free-tier requests and tokens are limited. Availability depends on your region and account; check Groq Console for current limits."
                        },
                            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        Button(onClick = { preset = recommended },
                            shape = RoundedCornerShape(14.dp),
                            modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).testTag("onboarding-recommended-provider")) {
                            Text(if (recommended == ProviderPreset.MODELSCOPE) "Connect ModelScope" else "Connect Groq")
                        }
                    }
                }
                OutlinedButton(onClick = { chooseProvider = true }, shape = RoundedCornerShape(14.dp),
                    modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) {
                    Text("Use another AI service")
                }
            }
        }
        TextButton(onClick = { onSettings(SettingsPart.SHARE) }) { Text("Import existing connections") }
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp),
            modifier = Modifier.testTag("onboarding-key-storage")) {
            ToolGlyphIcon(ToolGlyph.LOCK, Modifier.size(14.dp), MaterialTheme.colorScheme.onSurfaceVariant)
            Text("API keys are encrypted on this device.", style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        }
    }
    if (showHelp) PersonalAgentHelpDialog { showHelp = false }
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

@Composable
private fun PersonalAgentHelpDialog(onDismiss: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        modifier = Modifier.testTag("personal-agent-help"),
        shape = RoundedCornerShape(24.dp),
        containerColor = MaterialTheme.colorScheme.surfaceContainerHigh.copy(alpha = .92f),
        title = {
            Row(verticalAlignment = Alignment.Top) {
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text("Personal Agent", style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Text("Your personal AI assistant", style = MaterialTheme.typography.titleLarge)
                }
                IconButton(onClick = onDismiss, modifier = Modifier.size(48.dp)
                    .semantics { contentDescription = localizeUiText("Close") }) {
                    ToolGlyphIcon(ToolGlyph.CLOSE, Modifier.size(20.dp))
                }
            }
        },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(16.dp)) {
                Text("More than answers: help with your tasks, using tools.",
                    style = MaterialTheme.typography.bodySmall)
                PersonalAgentHelpSection("LLM: understanding and reasoning",
                    "Large language models such as GPT understand questions, reason and generate content. They provide a core capability of an Agent.")
                PersonalAgentHelpSection("Mochi: bringing these capabilities together",
                    "Mochi connects your chosen model, memory, Skills and Tools to help with tasks, within the capabilities and permissions you have enabled.")
                Surface(
                    color = MaterialTheme.colorScheme.primary.copy(alpha = .06f),
                    shape = RoundedCornerShape(14.dp),
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = .15f)),
                ) {
                    Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text("For example", style = MaterialTheme.typography.labelSmall)
                        Text("Look up weekend camping tips on Xiaohongshu and summarize some practical advice.", style = MaterialTheme.typography.bodySmall)
                        Text("Mochi uses the enabled browser Tool to read accessible content, then the model summarizes it. If sign-in is needed, you will be asked to complete it.",
                            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
                PersonalAgentHelpSection("Connecting AI means choosing Mochi's model",
                    "The model provides reasoning; Mochi coordinates tools and execution. You can change services instead of being tied to one provider.")
                Text("Products such as Doubao and ChatGPT can also offer tools or Agent features. This is not a simple divide between chatting and taking action.",
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        },
        confirmButton = {
            Button(onClick = onDismiss, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) { Text("Got it") }
        },
    )
}

@Composable
private fun PersonalAgentHelpSection(title: String, description: String) {
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(title, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
        Text(description, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}
