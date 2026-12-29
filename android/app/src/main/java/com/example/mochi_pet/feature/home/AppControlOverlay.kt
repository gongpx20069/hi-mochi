package com.example.mochi_pet.feature.home

import android.accessibilityservice.AccessibilityService
import android.graphics.Rect
import android.view.WindowManager
import androidx.annotation.MainThread
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.unit.dp
import com.example.mochi_pet.MochiApplication
import com.example.mochi_pet.R
import com.example.mochi_pet.core.settings.AgentSettings
import com.example.mochi_pet.core.settings.AppLanguage
import com.example.mochi_pet.ui.theme.MochiTheme
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.flowOf

internal class AppControlOverlay(
    private val service: AccessibilityService,
    private val onPause: () -> Unit,
    private val onResume: () -> Unit,
    private val onStop: () -> Unit,
    private val onReturn: () -> Unit,
    private val onLost: () -> Unit,
) {
    private val app get() = service.application as? MochiApplication
    private val settings = (app?.agentSettingsRepository?.settings ?: flowOf(AgentSettings()))
        .catch { emit(AgentSettings()) }
    private val window = TaskOverlayWindow(service, WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY) {
        app?.chatTaskOverlay?.setControlVisible(false)
        onLost()
    }
    private var stage by mutableStateOf(ChatPipelineStage.TOOL)
    private var paused by mutableStateOf(false)
    private var returning by mutableStateOf(false)

    @MainThread
    fun show(): Boolean {
        val shown = window.show {
            val settings by settings.collectAsState(initial = AgentSettings())
            MochiTheme(settings.appearance.isDark(isSystemInDarkTheme())) { Bubble() }
        }
        if (shown) app?.chatTaskOverlay?.setControlVisible(true)
        return shown
    }

    @MainThread
    fun update(stage: ChatPipelineStage, paused: Boolean, returning: Boolean) {
        this.stage = stage
        this.paused = paused
        this.returning = returning
    }

    @MainThread
    fun avoid(rect: Rect) = window.avoid(rect)

    @MainThread
    fun dismiss() {
        window.dismiss()
        app?.chatTaskOverlay?.setControlVisible(false)
    }

    @Composable
    private fun Bubble() {
        val strings = remember(LocalConfiguration.current) { AppLanguage.localizedContext(service) }
        val status = when {
            returning -> strings.getString(R.string.app_control_overlay_returning)
            paused -> strings.getString(R.string.app_control_overlay_paused)
            stage == ChatPipelineStage.IDLE -> strings.getString(R.string.app_control_overlay_ready)
            else -> localizeUiText(stage.displayText(), strings.resources.configuration.locales[0].language)
        }
        var expanded by remember { mutableStateOf(false) }
        LaunchedEffect(paused) { if (paused) expanded = true }
        TaskOverlayCapsule(
            stage = if (paused || returning) ChatPipelineStage.IDLE else stage,
            tone = if (paused) TaskOverlayTone.PAUSED else TaskOverlayTone.RUNNING,
            title = status,
            subtitle = strings.getString(if (paused) R.string.app_control_overlay_handoff else R.string.app_control_overlay_warning),
            onClick = { expanded = !expanded },
            onDrag = window::drag,
            onDragEnd = window::snap,
            clickLabel = strings.getString(if (expanded) R.string.app_control_overlay_collapse else R.string.app_control_overlay_expand),
            expanded = expanded,
            controls = if (!expanded) null else ({
                Row(Modifier.fillMaxWidth()) {
                    TextButton(onClick = if (paused) onResume else onPause, modifier = Modifier.weight(1f),
                        enabled = !returning, contentPadding = PaddingValues(2.dp)) {
                        Text(strings.getString(if (paused) R.string.app_control_overlay_resume else R.string.app_control_overlay_pause))
                    }
                    TextButton(onClick = onStop, modifier = Modifier.weight(1f), contentPadding = PaddingValues(2.dp)) {
                        Text(strings.getString(R.string.app_control_overlay_stop), color = MaterialTheme.colorScheme.error)
                    }
                    TextButton(onClick = onReturn, modifier = Modifier.weight(1f), enabled = !returning,
                        contentPadding = PaddingValues(2.dp)) { Text(strings.getString(R.string.app_control_overlay_return)) }
                }
            }),
        )
    }
}
