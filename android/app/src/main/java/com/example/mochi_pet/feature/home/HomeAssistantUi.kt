package com.example.mochi_pet.feature.home

import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import com.example.mochi_pet.core.tools.ExtensionProviderSummary
import com.example.mochi_ui.ExtensionCard
import com.example.mochi_ui.ExtensionHeading

sealed interface HomeAssistantUiAction {
    data object Install : HomeAssistantUiAction
    data object Configure : HomeAssistantUiAction
    data object Disconnect : HomeAssistantUiAction
    data class Enable(val enabled: Boolean) : HomeAssistantUiAction
    data class EnableTool(val name: String, val enabled: Boolean) : HomeAssistantUiAction
}

@Composable
internal fun HomeAssistantProviderCard(
    summary: ExtensionProviderSummary,
    disabled: Boolean,
    onAction: (HomeAssistantUiAction) -> Unit,
) {
    var expanded by remember { mutableStateOf(false) }
    var disconnect by remember { mutableStateOf(false) }
    val status = when {
        !summary.installed -> "Optional extension · not installed"
        !summary.trusted -> "Installed package could not be trusted"
        !summary.connected -> "Installed · connection required"
        !summary.enabled -> "Connected - not enabled"
        else -> "Connected"
    }
    ExtensionCard {
        ExtensionHeading("Home Assistant", localizeUiText(status)) {
            CapabilitySwitch(summary.enabled, { onAction(HomeAssistantUiAction.Enable(it)) },
                enabled = summary.connected && summary.tools.isNotEmpty() && !disabled)
        }
        CapabilitySummary("Connect to your existing Home Assistant MCP Server. Multiple named instances; foreground Main Agent only.")
        CapabilitySummary("Choose allowed tools in connection settings, then explicitly enable them here. Device data may go to your model Provider.")
        summary.detail?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error) }
        ToolConnectionRow(
            hasConnection = summary.trusted && (summary.connected || summary.detail != null),
            connectLabel = if (!summary.installed || !summary.trusted) "Install extension" else "Connect Home Assistant",
            detail = status, enabled = !disabled, tag = "homeassistant-connection",
            onConnect = {
                onAction(if (!summary.installed || !summary.trusted) HomeAssistantUiAction.Install else HomeAssistantUiAction.Configure)
            },
        ) { close ->
            TextButton({ close(); onAction(HomeAssistantUiAction.Configure) }, enabled = !disabled) { Text("Manage connections") }
            TextButton({ close(); disconnect = true }, enabled = !disabled) { Text("Disconnect") }
        }
        if (summary.tools.isNotEmpty()) {
            TextButton({ expanded = !expanded }) { Text(if (expanded) "Hide tools" else "Show tools") }
            if (expanded) summary.tools.forEach { tool ->
                ExtensionToolRow(tool, disabled || !summary.enabled) { name, enabled ->
                    onAction(HomeAssistantUiAction.EnableTool(name, enabled))
                }
            }
        }
    }
    if (disconnect) AlertDialog(
        onDismissRequest = { disconnect = false },
        title = { Text("Disconnect Home Assistant?") },
        text = { Text("Remove all locally saved HA connections. Already dispatched actions cannot be undone. Revoke unused sessions or tokens in HA Profile > Security.") },
        confirmButton = { TextButton({ disconnect = false; onAction(HomeAssistantUiAction.Disconnect) }) { Text("Disconnect") } },
        dismissButton = { TextButton({ disconnect = false }) { Text("Cancel") } },
    )
}
