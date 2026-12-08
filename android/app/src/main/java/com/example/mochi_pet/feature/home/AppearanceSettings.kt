package com.example.mochi_pet.feature.home

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.example.mochi_pet.core.settings.AppAppearance

@Composable
internal fun AppearanceSettings(state: AgentSettingsUiState, onSelect: (AppAppearance) -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Text("Appearance", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
        Surface(shape = RoundedCornerShape(20.dp), color = MaterialTheme.colorScheme.surface,
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)) {
            Column(Modifier.padding(5.dp).selectableGroup()) {
                AppAppearance.entries.forEach { appearance ->
                    val selected = state.settings.appearance == appearance
                    val enabled = !state.isLoading && !state.isSavingAppearance
                    Surface(
                        shape = RoundedCornerShape(15.dp),
                        color = if (selected) MaterialTheme.colorScheme.primary.copy(alpha = .09f)
                            else MaterialTheme.colorScheme.surface,
                        border = if (selected) BorderStroke(1.dp, MaterialTheme.colorScheme.primary) else null,
                    ) {
                        Row(Modifier.fillMaxWidth().heightIn(min = 76.dp)
                            .testTag("appearance-${appearance.name}")
                            .selectable(selected, enabled = enabled, role = Role.RadioButton, onClick = { onSelect(appearance) })
                            .padding(horizontal = 12.dp, vertical = 14.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                            RadioButton(selected = selected, onClick = null, enabled = enabled)
                            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(5.dp)) {
                                Row(horizontalArrangement = Arrangement.spacedBy(8.dp),
                                    verticalAlignment = Alignment.CenterVertically) {
                                    Text(when (appearance) {
                                        AppAppearance.DARK -> "Dark"
                                        AppAppearance.LIGHT -> "Light"
                                        AppAppearance.SYSTEM -> "Follow system"
                                    }, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium)
                                    if (appearance == AppAppearance.DARK) {
                                        Text("Default", style = MaterialTheme.typography.labelSmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant)
                                    }
                                }
                                Text(when (appearance) {
                                    AppAppearance.DARK -> "Dark backgrounds can reduce display power use on OLED screens."
                                    AppAppearance.LIGHT -> "A brighter appearance for daytime use."
                                    AppAppearance.SYSTEM -> "Switch automatically with Android's light or dark theme."
                                }, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                        }
                    }
                }
            }
        }
    }
}
