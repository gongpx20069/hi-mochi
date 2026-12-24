package com.example.mochi_pet.feature.home

import androidx.compose.material3.AlertDialog
import androidx.compose.material3.TextButton
import androidx.compose.runtime.*
import com.example.mochi_pet.core.tools.ExtensionProviderSummary
import com.example.mochi_ui.ExtensionCard
import com.example.mochi_ui.ExtensionHeading

enum class WorkBuddyAction { INSTALL, CONNECT, ENABLE, DISABLE, ENABLE_FILES, DISABLE_FILES, DISCONNECT }

@Composable
internal fun WorkBuddyCard(summary: ExtensionProviderSummary, disabled: Boolean, action: (WorkBuddyAction) -> Unit) {
    var confirm by remember { mutableStateOf(false) }
    val status = when {
        !summary.installed -> "Optional extension · not installed"
        !summary.trusted -> "Installed package could not be trusted"
        !summary.connected -> "Installed · connection required"
        !summary.enabled -> "Connected - not enabled"
        else -> "Connected"
    }
    ExtensionCard {
        ExtensionHeading("WorkBuddy", localizeUiText(status)) {
            CapabilitySwitch(summary.enabled, { action(if (it) WorkBuddyAction.ENABLE else WorkBuddyAction.DISABLE) },
                enabled = !disabled && summary.connected && summary.tools.isNotEmpty())
        }
        CapabilitySummary("Send desktop requests and read replies from your WorkBuddy PC assistant.")
        summary.tools.firstOrNull { it.name == "workbuddy_files" }?.let { files ->
            ExtensionHeading(localizeUiText("Task files"), localizeUiText("Read text or download requested task files")) {
                CapabilitySwitch(files.enabled,
                    { action(if (it) WorkBuddyAction.ENABLE_FILES else WorkBuddyAction.DISABLE_FILES) },
                    enabled = !disabled && summary.enabled)
            }
            CapabilitySummary("Downloads may upload desktop files to Tencent and create share links. Files are fetched only when requested.")
        }
        ToolConnectionRow(
            hasConnection = summary.connected,
            connectLabel = if (summary.trusted) "Connect WorkBuddy" else "Install extension",
            detail = status, enabled = !disabled, tag = "workbuddy-connection",
            onConnect = { action(if (summary.trusted) WorkBuddyAction.CONNECT else WorkBuddyAction.INSTALL) },
        ) { close ->
            TextButton({ close(); confirm = true }, enabled = !disabled) { Text("Disconnect") }
        }
    }
    if (confirm) AlertDialog(
        onDismissRequest = { confirm = false },
        title = { Text("Disconnect WorkBuddy?") },
        text = { Text("Remove local credentials and stop following replies. Desktop tasks may still run.") },
        confirmButton = { TextButton({ confirm = false; action(WorkBuddyAction.DISCONNECT) }) { Text("Disconnect") } },
        dismissButton = { TextButton({ confirm = false }) { Text("Cancel") } },
    )
}
