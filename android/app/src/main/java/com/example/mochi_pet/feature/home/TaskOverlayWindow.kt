package com.example.mochi_pet.feature.home

import android.content.Context
import android.graphics.PixelFormat
import android.graphics.Rect
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import androidx.compose.runtime.Composable
import androidx.compose.ui.platform.ComposeView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleRegistry
import androidx.lifecycle.setViewTreeLifecycleOwner
import androidx.savedstate.SavedStateRegistryController
import androidx.savedstate.SavedStateRegistryOwner
import androidx.savedstate.setViewTreeSavedStateRegistryOwner
import kotlin.math.abs
import kotlin.math.roundToInt

internal class TaskOverlayWindow(
    private val context: Context,
    type: Int,
    private val onLost: () -> Unit,
) {
    private val windows = context.getSystemService(WindowManager::class.java)
    private var view: ComposeView? = null
    private var target: Rect? = null
    private var dragging = false
    private var dockRight = true
    private val frame = Rect()
    private val params = WindowManager.LayoutParams(
        WindowManager.LayoutParams.WRAP_CONTENT, WindowManager.LayoutParams.WRAP_CONTENT, type,
        WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL,
        PixelFormat.TRANSLUCENT,
    ).apply {
        gravity = Gravity.TOP or Gravity.START
        y = (96 * context.resources.displayMetrics.density).roundToInt()
    }

    fun show(content: @Composable () -> Unit): Boolean {
        if (view != null) return true
        val owner = OverlayOwner()
        val next = ComposeView(context)
        next.setViewTreeLifecycleOwner(owner)
        next.setViewTreeSavedStateRegistryOwner(owner)
        next.setContent(content)
        next.addOnAttachStateChangeListener(object : View.OnAttachStateChangeListener {
            override fun onViewAttachedToWindow(v: View) = Unit
            override fun onViewDetachedFromWindow(v: View) {
                owner.lifecycle.currentState = Lifecycle.State.DESTROYED
                if (view === v) {
                    view = null
                    target = null
                    dragging = false
                    onLost()
                }
            }
        })
        next.viewTreeObserver.addOnGlobalLayoutListener { if (view === next) position() }
        view = next
        return try {
            windows.addView(next, params)
            true
        } catch (_: RuntimeException) {
            view = null
            owner.lifecycle.currentState = Lifecycle.State.DESTROYED
            false
        }
    }

    fun avoid(rect: Rect) { target = Rect(rect); position() }

    fun drag(dx: Float, dy: Float) {
        dragging = true
        target = null
        position(dx.roundToInt(), dy.roundToInt())
    }

    fun snap() {
        dragging = false
        val current = view ?: return
        val left = if (current.layoutDirection == View.LAYOUT_DIRECTION_RTL)
            frame.width() - current.width - params.x else params.x
        dockRight = left + current.width / 2 >= frame.width() / 2
        position()
    }

    fun dismiss() {
        val current = view ?: return
        view = null
        target = null
        dragging = false
        try {
            windows.removeViewImmediate(current)
        } catch (_: IllegalArgumentException) {
            // Android may have already removed a revoked window.
        }
    }

    private fun position(dx: Int = 0, dy: Int = 0) {
        val current = view ?: return
        if (!current.isLaidOut) return
        current.getWindowVisibleDisplayFrame(frame)
        if (frame.isEmpty) return
        val maxX = (frame.width() - current.width).coerceAtLeast(0)
        val maxY = (frame.height() - current.height).coerceAtLeast(0)
        val rtl = current.layoutDirection == View.LAYOUT_DIRECTION_RTL
        val currentLeft = if (rtl) maxX - params.x else params.x
        var left = if (dragging) (currentLeft + dx).coerceIn(0, maxX) else if (dockRight) maxX else 0
        var top = (params.y + dy).coerceIn(0, maxY)
        val avoid = target
        if (!dragging && avoid != null) {
            // Node bounds are screen-relative; window offsets exclude system bars.
            fun covers(px: Int, py: Int): Boolean {
                val sx = frame.left + px
                val sy = frame.top + py
                return avoid.intersects(sx, sy, sx + current.width, sy + current.height)
            }
            if (covers(left, top)) {
                val opposite = maxX - left
                if (!covers(opposite, top)) {
                    left = opposite
                    dockRight = !dockRight
                } else {
                    val above = avoid.top - frame.top - current.height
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
            windows.updateViewLayout(current, params)
        } catch (_: RuntimeException) {
            current.post {
                if (view === current) { dismiss(); onLost() }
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
