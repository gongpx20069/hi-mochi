package com.example.mochi_pet.feature.home

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Button
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.example.mochi_pet.core.settings.AppAppearance
import com.example.mochi_pet.core.settings.AppLanguage

@Composable
internal fun AppearanceSettings(state: AgentSettingsUiState, onSelect: (AppAppearance) -> Unit) {
    DisplayChoices("Appearance") {
        AppAppearance.entries.forEach { appearance ->
            DisplayChoice(
                title = when (appearance) {
                    AppAppearance.DARK -> "Dark"
                    AppAppearance.LIGHT -> "Light"
                    AppAppearance.SYSTEM -> "Follow system"
                },
                selected = state.settings.appearance == appearance,
                onClick = { onSelect(appearance) },
                modifier = Modifier.testTag("appearance-${appearance.name}"),
                enabled = !state.isLoading && !state.isSavingAppearance,
                badge = if (appearance == AppAppearance.DARK) "Default" else null,
                description = when (appearance) {
                    AppAppearance.DARK -> "Dark backgrounds can reduce display power use on OLED screens."
                    AppAppearance.LIGHT -> "A brighter appearance for daytime use."
                    AppAppearance.SYSTEM -> "Switch automatically with Android's light or dark theme."
                },
            )
        }
    }
}

@Composable
internal fun AppLanguageSettings(selected: AppLanguage, onSelect: (AppLanguage) -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Text("App language", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
        PlannerCard {
            Text(
                "Chinese system languages use Chinese; all other system languages use English.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).selectableGroup(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                AppLanguage.entries.forEach { language ->
                    val modifier = Modifier.testTag("language-${language.name}")
                        .semantics { this.selected = selected == language }
                    val title = when (language) {
                        AppLanguage.SYSTEM -> "Follow system"
                        AppLanguage.CHINESE -> "Chinese"
                        AppLanguage.ENGLISH -> "English"
                    }
                    if (selected == language) {
                        Button(onClick = {}, modifier = modifier) { Text(title) }
                    } else {
                        OutlinedButton(onClick = { onSelect(language) }, modifier = modifier) { Text(title) }
                    }
                }
            }
        }
    }
}

@Composable
private fun DisplayChoices(title: String, content: @Composable () -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Text(title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
        Surface(shape = RoundedCornerShape(20.dp), color = MaterialTheme.colorScheme.surface,
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)) {
            Column(Modifier.padding(5.dp).selectableGroup()) { content() }
        }
    }
}

@Composable
private fun DisplayChoice(
    title: String,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    description: String? = null,
    badge: String? = null,
) {
    Surface(
        shape = RoundedCornerShape(15.dp),
        color = if (selected) MaterialTheme.colorScheme.primary.copy(alpha = .09f)
            else MaterialTheme.colorScheme.surface,
        border = if (selected) BorderStroke(1.dp, MaterialTheme.colorScheme.primary) else null,
    ) {
        Row(modifier.fillMaxWidth().heightIn(min = 76.dp)
            .selectable(selected, enabled = enabled, role = Role.RadioButton, onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 14.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            RadioButton(selected = selected, onClick = null, enabled = enabled)
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(5.dp)) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically) {
                    Text(title, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium)
                    badge?.let {
                        Text(it, style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
                description?.let {
                    Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        }
    }
}
