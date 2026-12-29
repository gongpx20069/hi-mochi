package com.example.mochi_pet.feature.home

import android.Manifest
import android.app.AlarmManager
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.LocalActivity
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.core.app.ActivityCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import androidx.core.net.toUri
import androidx.lifecycle.compose.LifecycleResumeEffect
import com.example.mochi_pet.core.settings.AgentSettings
import com.example.mochi_pet.core.tools.ToolCatalogSummary
import com.example.mochi_pet.core.voice.VoiceInputTrigger
import com.example.mochi_pet.platform.media.appAssistanceGranted
import com.example.mochi_pet.platform.media.mediaNotificationAccessGranted
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first

@Composable
internal fun PermissionAwareVoiceTriggers(
    triggers: Flow<VoiceInputTrigger>,
    setupVisible: Boolean?,
    onTrigger: (VoiceInputTrigger) -> Unit,
) {
    val currentSetup by rememberUpdatedState(setupVisible)
    val currentTrigger by rememberUpdatedState(onTrigger)
    LaunchedEffect(triggers) {
        triggers.collect { trigger ->
            if (!snapshotFlow { currentSetup }.filterNotNull().first()) currentTrigger(trigger)
        }
    }
}

internal enum class SetupPermission(val title: String, val hint: String, val runtime: String? = null, val basic: Boolean = true) {
    NOTIFICATIONS("Notifications", "Receive replies and reminders."),
    MICROPHONE("Microphone", "Use voice input.", Manifest.permission.RECORD_AUDIO),
    OVERLAY("Overlay permission", "See tasks in the background."),
    LOCATION("Device location", "Find weather and nearby places.", Manifest.permission.ACCESS_COARSE_LOCATION),
    CAMERA("Camera", "Take photos for Mochi.", Manifest.permission.CAMERA),
    PLAYER("Player control", "Control music playback.", basic = false),
    APP_CONTROL("Cross-app actions", "Operate your selected apps.", basic = false),
    REMINDERS("Timely reminders", "Reduce reminder delays.", basic = false),
}

internal fun shouldOfferPermissionSetup(settings: AgentSettings, permissions: List<SetupPermission>,
    granted: (SetupPermission) -> Boolean): Boolean =
    !settings.permissionSetupCompleted && permissions.any { it.basic && !granted(it) }

internal fun setupPermissions(settings: AgentSettings, catalog: ToolCatalogSummary): List<SetupPermission> {
    fun enabled(vararg names: String) = catalog.builtInTools.any { it.enabled && it.name in names }
    return buildList {
        add(SetupPermission.NOTIFICATIONS)
        add(SetupPermission.MICROPHONE)
        if (settings.taskOverlayEnabled) add(SetupPermission.OVERLAY)
        if (enabled("get_current_location", "get_current_weather")) add(SetupPermission.LOCATION)
        if (enabled("camera_capture")) add(SetupPermission.CAMERA)
        if (catalog.media.enabled && catalog.media.tools.any { it.enabled && it.name != "media_volume" }) add(SetupPermission.PLAYER)
        if (catalog.appControl.enabled && catalog.appControl.tools.any { it.enabled }) add(SetupPermission.APP_CONTROL)
        if (enabled("manage_mochi_calendar", "manage_mochi_schedule")) add(SetupPermission.REMINDERS)
    }
}

internal fun setupPermissionGranted(context: Context, permission: SetupPermission): Boolean = when (permission) {
    SetupPermission.NOTIFICATIONS -> NotificationManagerCompat.from(context).areNotificationsEnabled()
    SetupPermission.OVERLAY -> Settings.canDrawOverlays(context)
    SetupPermission.PLAYER -> mediaNotificationAccessGranted(context)
    SetupPermission.APP_CONTROL -> appAssistanceGranted(context)
    SetupPermission.REMINDERS -> Build.VERSION.SDK_INT < 31 || context.getSystemService(AlarmManager::class.java).canScheduleExactAlarms()
    else -> ContextCompat.checkSelfPermission(context, requireNotNull(permission.runtime)) == PackageManager.PERMISSION_GRANTED
}

internal fun setupPermissionIntent(context: Context, permission: SetupPermission): Intent {
    val packageUri = "package:${context.packageName}".toUri()
    return when (permission) {
        SetupPermission.NOTIFICATIONS -> Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName)
        SetupPermission.OVERLAY -> Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, packageUri)
        SetupPermission.PLAYER -> Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS)
        SetupPermission.APP_CONTROL -> Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)
        SetupPermission.REMINDERS -> if (Build.VERSION.SDK_INT >= 31) Intent(Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM, packageUri)
            else Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName)
        else -> Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, packageUri)
    }
}

@Composable
internal fun PermissionSetupDialog(permissions: List<SetupPermission>, onDismiss: () -> Unit) {
    val context = LocalContext.current
    val activity = LocalActivity.current
    var granted by remember(permissions) { mutableStateOf(permissions.associateWith { setupPermissionGranted(context, it) }) }
    var pending by rememberSaveable { mutableStateOf(false) }
    var requested by rememberSaveable { mutableStateOf(emptyList<String>()) }
    var detail by rememberSaveable { mutableStateOf<SetupPermission?>(null) }
    var background by rememberSaveable { mutableStateOf(false) }
    var more by rememberSaveable { mutableStateOf(false) }
    var error by remember { mutableStateOf(false) }
    fun refresh() { granted = permissions.associateWith { setupPermissionGranted(context, it) } }
    val runtime = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {
        pending = false
        refresh()
    }
    val external = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) {
        pending = false
        refresh()
    }
    fun open(intent: Intent) {
        if (pending) return
        error = false
        try {
            pending = true
            external.launch(intent)
        } catch (_: ActivityNotFoundException) {
            pending = false
            error = true
        } catch (_: SecurityException) {
            pending = false
            error = true
        }
    }
    fun request(permission: SetupPermission) {
        if (pending) return
        val name = if (permission == SetupPermission.NOTIFICATIONS && Build.VERSION.SDK_INT >= 33 &&
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) Manifest.permission.POST_NOTIFICATIONS else permission.runtime
        if (name == null || (name in requested && activity != null && !ActivityCompat.shouldShowRequestPermissionRationale(activity, name))) {
            open(setupPermissionIntent(context, permission))
        } else {
            requested = requested + name
            pending = true
            runtime.launch(name)
        }
    }
    LifecycleResumeEffect(permissions) {
        refresh()
        onPauseOrDispose { }
    }
    val onRequest: (SetupPermission) -> Unit = { permission ->
        if (permission == SetupPermission.PLAYER || permission == SetupPermission.APP_CONTROL) detail = permission
        else request(permission)
    }
    AlertDialog(
        modifier = Modifier.testTag("permission-setup"),
        onDismissRequest = { if (!pending) onDismiss() },
        title = { Text("Permissions and background") },
        text = {
            Column(Modifier.heightIn(max = 520.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text("Enable what you need. You can skip.", style = MaterialTheme.typography.bodySmall)
                Surface(shape = RoundedCornerShape(20.dp), color = MaterialTheme.colorScheme.surface) {
                    Column(Modifier.fillMaxWidth().padding(14.dp)) {
                        Text("Basic permissions", Modifier.padding(bottom = 6.dp),
                            style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        PermissionSetupRows(permissions.filter { it.basic }, granted, !pending, onRequest)
                    }
                }
                Surface(shape = RoundedCornerShape(20.dp), color = MaterialTheme.colorScheme.surface) {
                    Column(Modifier.fillMaxWidth()) {
                        Row(Modifier.fillMaxWidth().testTag("permission-more")
                            .semantics { stateDescription = localizeUiText(if (more) "Expanded" else "Collapsed") }
                            .clickable(enabled = !pending, role = Role.Button, onClick = { more = !more })
                            .padding(14.dp),
                            verticalAlignment = Alignment.CenterVertically) {
                            Text("More capabilities", Modifier.weight(1f),
                                style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold)
                            ToolGlyphIcon(ToolGlyph.CHEVRON, Modifier.size(20.dp).rotate(if (more) -90f else 90f),
                                color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        if (more) Column(Modifier.padding(horizontal = 14.dp).padding(bottom = 8.dp)) {
                            PermissionSetupRows(permissions.filterNot { it.basic }, granted, !pending, onRequest)
                            if (permissions.any { !it.basic }) HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.4f))
                            PermissionSetupRow("Background operation", "Reduce background interruptions.", false, !pending, "permission-background",
                                onClick = { background = true }, action = "View")
                        }
                    }
                }
                if (error) Text("Open Mochi's app settings manually.", color = MaterialTheme.colorScheme.error)
            }
        },
        confirmButton = { TextButton(onClick = onDismiss, enabled = !pending) { Text("Done") } },
        dismissButton = { TextButton(onClick = onDismiss, enabled = !pending) { Text("Skip for now") } },
    )
    detail?.let { permission ->
        AlertDialog(
            onDismissRequest = { detail = null },
            title = { Text(permission.title) },
            text = { Text(if (permission == SetupPermission.PLAYER)
                "Uses notification access for music, not message contents. Track details may reach your AI."
                else "Uses accessibility for selected apps. Screen text may reach your AI.") },
            confirmButton = {
                TextButton(onClick = { detail = null; request(permission) }) { Text("Open settings") }
            },
            dismissButton = { TextButton(onClick = { detail = null }) { Text("Cancel") } },
        )
    }
    if (background) AlertDialog(
        onDismissRequest = { background = false },
        title = { Text("Background operation") },
        text = { Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("Allow background activity and auto-start in your phone's settings.")
            Text("Huawei: App launch > Mochi > Manage manually; allow all three options.")
            Text("Xiaomi/Redmi: Battery saver > No restrictions; enable background auto-start.")
            Text("If available, allow background pop-up windows. This does not guarantee uninterrupted tasks.",
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        } },
        confirmButton = { TextButton(onClick = {
            background = false
            open(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, "package:${context.packageName}".toUri()))
        }) { Text("Open settings") } },
        dismissButton = { TextButton(onClick = { background = false }) { Text("Cancel") } },
    )
}

@Composable
private fun PermissionSetupRows(permissions: List<SetupPermission>, granted: Map<SetupPermission, Boolean>,
    enabled: Boolean, onRequest: (SetupPermission) -> Unit) {
    permissions.forEachIndexed { index, permission ->
        if (index > 0) HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.4f))
        PermissionSetupRow(permission.title, permission.hint, granted[permission] == true, enabled,
            "permission-${permission.name}", onClick = { onRequest(permission) })
    }
}

@Composable
private fun PermissionSetupRow(title: String, hint: String, granted: Boolean, enabled: Boolean, tag: String,
    onClick: () -> Unit, action: String = "Enable") {
    Row(Modifier.fillMaxWidth().testTag(tag).padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold)
            Text(hint, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        if (granted) {
            Surface(color = MaterialTheme.colorScheme.primary.copy(alpha = 0.1f), shape = RoundedCornerShape(8.dp)) {
                Text("Allowed", Modifier.padding(horizontal = 8.dp, vertical = 5.dp),
                    style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary)
            }
        } else {
            FilledTonalButton(onClick = onClick, enabled = enabled,
                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 0.dp)) {
                Text(action, style = MaterialTheme.typography.labelMedium)
            }
        }
    }
}
