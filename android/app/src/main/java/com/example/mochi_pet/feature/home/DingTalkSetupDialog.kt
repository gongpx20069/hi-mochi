package com.example.mochi_pet.feature.home

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp

sealed interface DingTalkUiAction {
    data object Connect : DingTalkUiAction
    data object Disconnect : DingTalkUiAction
    data object OpenGuide : DingTalkUiAction
    data object Cancel : DingTalkUiAction
    data object DismissConnectionError : DingTalkUiAction
}

@Composable
internal fun DingTalkSetupDialog(onAction: (DingTalkUiAction) -> Unit, onDismiss: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("DingTalk") },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Text("Sign in through DingTalk Workspace to connect documents and chat with one account. Authorization and MCP requests go directly to official DingTalk services; no personal server or computer is required.")
                Text("Your organization must enable CLI access. Mochi does not request administrator approval automatically.")
                TextButton(onClick = { onAction(DingTalkUiAction.OpenGuide) }) { Text("Open DingTalk Workspace guide") }
                Text("Chat tools start off. Enable the tools and the DingTalk Workspace Skill separately. Sending requires your explicit instruction or confirmation of the recipient and message; spoken confirmation is supported. Enabling a tool is not permission to send.")
                Text("This version supports document tools, conversation listing, ordinary message history, and personal text messaging. Encrypted messages and background message subscriptions are not supported.")
                Text("Tokens are encrypted on this device and excluded from sharing. Sign-in replaces legacy marketplace connections only after successful discovery. Disconnect removes local credentials; revoke access in DingTalk to remove server-side authorization.")
            }
        },
        confirmButton = {
            TextButton(onClick = { onDismiss(); onAction(DingTalkUiAction.Connect) }) { Text("Connect DingTalk") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}
