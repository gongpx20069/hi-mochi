package com.example.mochi_pet.feature.home

import android.content.Intent
import android.provider.Settings
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Switch
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.core.net.toUri
import androidx.lifecycle.compose.LifecycleResumeEffect
import com.example.mochi_pet.BuildConfig
import com.example.mochi_pet.core.update.AppUpdate
import com.example.mochi_pet.core.update.AppUpdateCheck
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

@Composable
internal fun TaskOverlaySettings(state: AgentSettingsUiState, onEnabled: (Boolean) -> Unit) {
    val context = LocalContext.current
    var allowed by remember { mutableStateOf(Settings.canDrawOverlays(context)) }
    var error by remember { mutableStateOf(false) }
    LifecycleResumeEffect(Unit) {
        allowed = Settings.canDrawOverlays(context)
        onPauseOrDispose { }
    }
    PlannerCard {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text("Background task overlay", Modifier.weight(1f), style = MaterialTheme.typography.titleSmall)
            Switch(checked = state.settings.taskOverlayEnabled, onCheckedChange = onEnabled,
                enabled = !state.isLoading && !state.isSavingTaskOverlay,
                modifier = Modifier.testTag("task-overlay-switch"))
        }
        Text("Show Mochi while a chat task runs in another app. Tap to return; hold to hide without stopping the task.",
            style = MaterialTheme.typography.bodySmall)
        if (state.settings.taskOverlayEnabled && !allowed) {
            Text("Allow display over other apps to show the overlay. Tasks and notifications still work without it.",
                style = MaterialTheme.typography.bodySmall)
            OutlinedButton(onClick = {
                error = false
                try {
                    context.startActivity(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, "package:${context.packageName}".toUri()))
                } catch (_: android.content.ActivityNotFoundException) {
                    error = true
                } catch (_: SecurityException) {
                    error = true
                }
            }) { Text("Allow display over other apps") }
        }
        if (error) Text("Open Android settings to allow display over other apps.", color = MaterialTheme.colorScheme.error)
    }
}

@Composable
internal fun AppUpdateSettings(check: suspend () -> AppUpdateCheck, onUpdate: (AppUpdate) -> Unit) {
    val scope = rememberCoroutineScope()
    var checking by remember { mutableStateOf(false) }
    var result by remember { mutableStateOf<AppUpdateCheck?>(null) }
    val context = LocalContext.current
    var copied by remember { mutableStateOf(false) }
    PlannerCard {
        Text(localizeUiText("Current version: %s").format(BuildConfig.VERSION_NAME))
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(enabled = !checking, onClick = {
                checking = true
                result = null
                scope.launch {
                    try {
                        result = check()
                    } catch (error: CancellationException) {
                        throw error
                    } catch (_: Exception) {
                        result = AppUpdateCheck.Unavailable
                    } finally {
                        checking = false
                    }
                }
            }) { Text(if (checking) "Checking for updates..." else "Check for updates") }
            OutlinedButton(onClick = {
                context.getSystemService(android.content.ClipboardManager::class.java)
                    .setPrimaryClip(android.content.ClipData.newPlainText("Mochi", "Mochi ${BuildConfig.VERSION_NAME}"))
                copied = true
            }) { Text(if (copied) "Copied" else "Copy version") }
        }
        val message = when (result) {
            AppUpdateCheck.Current -> "You are using the latest version."
            AppUpdateCheck.Unavailable -> "Could not check for updates. Check your connection and try again."
            AppUpdateCheck.MirrorPending -> "An update is available, but the download source is not ready. Try again later."
            else -> null
        }
        message?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
        (result as? AppUpdateCheck.Available)?.update?.let { update ->
            Text(localizeUiText("New version: %s").format(update.version))
            OutlinedButton(onClick = { onUpdate(update) }) { Text("View update") }
        }
    }
}
