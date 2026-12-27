package com.example.mochi_pet.feature.home

import android.accessibilityservice.AccessibilityService
import android.content.Context
import android.graphics.PixelFormat
import android.graphics.Rect
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.view.WindowManager.LayoutParams
import androidx.annotation.MainThread
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text as MaterialText
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleRegistry
import androidx.lifecycle.setViewTreeLifecycleOwner
import androidx.savedstate.SavedStateRegistryController
import androidx.savedstate.SavedStateRegistryOwner
import androidx.savedstate.setViewTreeSavedStateRegistryOwner
import com.example.mochi_pet.R
import com.example.mochi_pet.core.settings.AppLanguage
import com.example.mochi_pet.ui.theme.MochiTheme
import kotlin.math.abs
import kotlin.math.roundToInt

internal class AppControlOverlay(
    private val service: AccessibilityService,
    private val onPause: () -> Unit,
    private val onResume: () -> Unit,
    private val onStop: () -> Unit,
    private val onReturn: () -> Unit,
    private val onLost: () -> Unit,
) {
    private val windows = service.getSystemService(Context.WINDOW_SERVICE) as WindowManager
    private var bubble: ComposeView? = null
    private var stage by mutableStateOf(ChatPipelineStage.TOOL)
    private var paused by mutableStateOf(false)
    private var returning by mutableStateOf(false)
    private var target: Rect? = null
    private var dragging = false
    private var dockRight = true
    private val frame = Rect()
    private val params = LayoutParams(
        LayoutParams.WRAP_CONTENT,
        LayoutParams.WRAP_CONTENT,
        LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
        LayoutParams.FLAG_NOT_FOCUSABLE or LayoutParams.FLAG_NOT_TOUCH_MODAL,
        PixelFormat.TRANSLUCENT,
    ).apply {
        gravity = Gravity.TOP or Gravity.START
        y = (96 * service.resources.displayMetrics.density).roundToInt()
    }

    @MainThread
    fun show(): Boolean {
        if (bubble != null) return true
        val owner = OverlayOwner()
        val view = ComposeView(service)
        view.setViewTreeLifecycleOwner(owner)
        view.setViewTreeSavedStateRegistryOwner(owner)
        view.setContent { MochiTheme { Bubble() } }
        view.addOnAttachStateChangeListener(object : View.OnAttachStateChangeListener {
            override fun onViewAttachedToWindow(v: View) = Unit

            override fun onViewDetachedFromWindow(v: View) {
                owner.lifecycle.currentState = Lifecycle.State.DESTROYED
                if (bubble === v) {
                    bubble = null
                    target = null
                    dragging = false
                    onLost()
                }
            }
        })
        view.viewTreeObserver.addOnGlobalLayoutListener {
            if (bubble === view) position()
        }
        bubble = view
        return try {
            windows.addView(view, params)
            true
        } catch (_: RuntimeException) {
            bubble = null
            owner.lifecycle.currentState = Lifecycle.State.DESTROYED
            false
        }
    }

    @MainThread
    fun update(stage: ChatPipelineStage, paused: Boolean, returning: Boolean) {
        this.stage = stage
        this.paused = paused
        this.returning = returning
    }

    @MainThread
    fun avoid(rect: Rect) {
        target = Rect(rect)
        position()
    }

    @MainThread
    fun dismiss() {
        val view = bubble ?: return
        bubble = null
        target = null
        dragging = false
        try {
            windows.removeViewImmediate(view)
        } catch (_: IllegalArgumentException) {
            // The system already removed this accessibility window.
        }
    }

    private fun position(dx: Int = 0, dy: Int = 0) {
        val view = bubble ?: return
        if (!view.isLaidOut) return
        view.getWindowVisibleDisplayFrame(frame)
        if (frame.isEmpty) return
        val maxX = (frame.width() - view.width).coerceAtLeast(0)
        val maxY = (frame.height() - view.height).coerceAtLeast(0)
        // Window offsets start at START; gestures and accessibility bounds use physical screen coordinates.
        val rtl = view.layoutDirection == View.LAYOUT_DIRECTION_RTL
        val currentLeft = if (rtl) maxX - params.x else params.x
        var left = if (dragging) (currentLeft + dx).coerceIn(0, maxX) else if (dockRight) maxX else 0
        var top = (params.y + dy).coerceIn(0, maxY)
        val avoid = target
        if (!dragging && avoid != null) {
            // Accessibility bounds are screen-relative; window offsets start inside the system bars.
            fun covers(px: Int, py: Int): Boolean {
                val sx = frame.left + px
                val sy = frame.top + py
                return avoid.intersects(sx, sy, sx + view.width, sy + view.height)
            }
            if (covers(left, top)) {
                val opposite = maxX - left
                if (!covers(opposite, top)) {
                    left = opposite
                    dockRight = !dockRight
                } else {
                    val above = avoid.top - frame.top - view.height
                    val below = avoid.bottom - frame.top
                    top = listOf(above, below).filter { it in 0..maxY }.minByOrNull { abs(it - top) }
                        ?: if (avoid.centerY() < frame.centerY()) maxY else 0
                }
            }
        }
        val offset = if (rtl) maxX - left else left
        if (params.x == offset && params.y == top) return
        params.x = offset
        params.y = top
        try {
            windows.updateViewLayout(view, params)
        } catch (_: RuntimeException) {
            view.post {
                if (bubble === view) {
                    dismiss()
                    onLost()
                }
            }
        }
    }

    private fun snap() {
        dragging = false
        val view = bubble ?: return
        val left = if (view.layoutDirection == View.LAYOUT_DIRECTION_RTL) frame.width() - view.width - params.x else params.x
        dockRight = left + view.width / 2 >= frame.width() / 2
        position()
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
        androidx.compose.runtime.LaunchedEffect(paused) { if (paused) expanded = true }
        val toggle = if (expanded) R.string.app_control_overlay_collapse else R.string.app_control_overlay_expand
        Surface(
            modifier = Modifier.width(236.dp),
            shape = RoundedCornerShape(22.dp),
            color = MaterialTheme.colorScheme.surfaceContainerHigh,
        ) {
            Column {
                Row(
                    modifier = Modifier.fillMaxWidth()
                        .pointerInput(Unit) {
                            detectDragGestures(
                                onDragStart = {
                                    dragging = true
                                    target = null
                                },
                                onDragEnd = { snap() },
                                onDragCancel = { snap() },
                            ) { change, delta ->
                                change.consume()
                                position(delta.x.roundToInt(), delta.y.roundToInt())
                            }
                        }
                        .clickable(onClickLabel = strings.getString(toggle), role = Role.Button) {
                            expanded = !expanded
                        }
                        .padding(start = 4.dp, end = 10.dp, top = 6.dp, bottom = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    CompanionCharacter(if (paused || returning) ChatPipelineStage.IDLE else stage, Modifier.size(56.dp))
                    Column(Modifier.weight(1f)) {
                        MaterialText(status, style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.Bold)
                        MaterialText(
                            strings.getString(if (paused) R.string.app_control_overlay_handoff else R.string.app_control_overlay_warning),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    MaterialText(if (expanded) "▴" else "▾", Modifier.padding(start = 4.dp))
                }
                if (expanded) {
                    Row(Modifier.fillMaxWidth()) {
                        val action = if (paused) R.string.app_control_overlay_resume else R.string.app_control_overlay_pause
                        TextButton(
                            onClick = if (paused) onResume else onPause,
                            modifier = Modifier.weight(1f),
                            enabled = !returning,
                            contentPadding = PaddingValues(2.dp),
                        ) { MaterialText(strings.getString(action)) }
                        TextButton(
                            onClick = onStop,
                            modifier = Modifier.weight(1f),
                            contentPadding = PaddingValues(2.dp),
                        ) {
                            MaterialText(
                                strings.getString(R.string.app_control_overlay_stop),
                                color = MaterialTheme.colorScheme.error,
                            )
                        }
                        TextButton(
                            onClick = onReturn,
                            modifier = Modifier.weight(1f),
                            enabled = !returning,
                            contentPadding = PaddingValues(2.dp),
                        ) { MaterialText(strings.getString(R.string.app_control_overlay_return)) }
                    }
                }
            }
        }
    }

    private class OverlayOwner : SavedStateRegistryOwner {
        override val lifecycle = LifecycleRegistry(this)
        private val controller = SavedStateRegistryController.create(this)
        override val savedStateRegistry get() = controller.savedStateRegistry

        init {
            controller.performRestore(null)
            lifecycle.currentState = Lifecycle.State.RESUMED
        }
    }
}
