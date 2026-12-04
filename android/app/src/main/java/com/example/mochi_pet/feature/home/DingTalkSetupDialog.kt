package com.example.mochi_pet.feature.home

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.SecureFlagPolicy
import com.example.mochi_pet.core.mcp.DingTalkService

sealed interface DingTalkUiAction {
    class Connect(val service: DingTalkService, val credentialUrl: String) : DingTalkUiAction
    class Disconnect(val service: DingTalkService) : DingTalkUiAction
    data object OpenMarketplace : DingTalkUiAction
    data object Cancel : DingTalkUiAction
}

@Composable
internal fun DingTalkSetupDialog(
    service: DingTalkService,
    onAction: (DingTalkUiAction) -> Unit,
    onDismiss: () -> Unit,
) {
    var credentialUrl by remember(service) { mutableStateOf("") }
    AlertDialog(
        properties = DialogProperties(securePolicy = SecureFlagPolicy.SecureOn),
        onDismissRequest = onDismiss,
        title = { Text(service.label) },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Text("Open the official DingTalk MCP marketplace, sign in, and authorize the matching service. Copy its Streamable HTTP URL, not the marketplace page or an SSE-only URL.")
                TextButton(onClick = { onAction(DingTalkUiAction.OpenMarketplace) }) {
                    Text("Open DingTalk MCP marketplace")
                }
                Text(if (service == DingTalkService.DOCUMENTS) {
                    "Choose DingTalk Docs. Supported document tools are selected after discovery; block deletion starts off. Sheets, slides, chat, and permission changes are not included."
                } else {
                    "Choose DingTalk Group Chat. All discovered tools start off: review and enable each tool yourself. Chat listing, history, and sending are available only if this service actually exposes them."
                })
                OutlinedTextField(
                    value = credentialUrl,
                    onValueChange = { credentialUrl = it },
                    label = { Text("DingTalk Streamable HTTP URL") },
                    visualTransformation = PasswordVisualTransformation(),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                Text("The entire URL is a secret. It is encrypted on this device, hidden from cards and Agent prompts, and excluded from Provider sharing. Never paste it into chat. Reconnect if access expires; disconnect removes local credentials, not DingTalk-side authorization.")
                Text(if (service == DingTalkService.DOCUMENTS) {
                    "Enable DingTalk Docs Knowledge separately in Skills. Reading document content may require download permission; cross-organization content may be unavailable."
                } else {
                    "Enable DingTalk Chat separately in Skills. Sending requires your explicit instruction or confirmation of the recipient and message; spoken confirmation is supported. Enabling a tool is not permission to send."
                })
            }
        },
        confirmButton = {
            TextButton(
                enabled = credentialUrl.isNotBlank(),
                onClick = {
                    val action = DingTalkUiAction.Connect(service, credentialUrl.trim())
                    credentialUrl = ""
                    onDismiss()
                    onAction(action)
                },
            ) { Text("Connect") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}
