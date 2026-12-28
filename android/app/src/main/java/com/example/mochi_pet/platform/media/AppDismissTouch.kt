package com.example.mochi_pet.platform.media

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.graphics.Path
import android.graphics.PointF
import android.graphics.Rect
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.view.Display
import android.view.accessibility.AccessibilityNodeInfo
import android.view.accessibility.AccessibilityWindowInfo
import com.example.mochi_pet.core.agent.tool.ToolErrorCode
import com.example.mochi_pet.core.apps.AppUiRole
import com.example.mochi_pet.core.media.MediaFailure
import kotlin.coroutines.resume
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull

internal fun dismissalTouchPoint(
    node: AccessibilityNodeInfo,
    windows: List<AccessibilityWindowInfo>,
): PointF {
    fun blocked(): Nothing = throw MediaFailure(ToolErrorCode.CONFLICT,
        "Dismiss control is not safely touchable. Read the current screen or request manual help.")
    if (!node.isVisibleToUser || AppUiSemantics.describe(node, web = true)?.role != AppUiRole.DISMISS) blocked()
    val window = windows.singleOrNull { it.isFocused } ?: blocked()
    if (window.type != AccessibilityWindowInfo.TYPE_APPLICATION || window.id != node.windowId ||
        window.root?.packageName != node.packageName ||
        (Build.VERSION.SDK_INT >= 30 && window.displayId != Display.DEFAULT_DISPLAY)) blocked()
    val bounds = Rect().also(node::getBoundsInScreen)
    if (!bounds.intersect(Rect().also(window::getBoundsInScreen)) || bounds.isEmpty) blocked()
    val point = PointF(bounds.exactCenterX(), bounds.exactCenterY())
    if (windows.any { other ->
        other.id != window.id && other.layer > window.layer &&
            Rect().also(other::getBoundsInScreen).contains(point.x.toInt(), point.y.toInt())
    }) blocked()
    return point
}

internal suspend fun AccessibilityService.touchDismissControl(node: AccessibilityNodeInfo): Boolean {
    currentCoroutineContext().ensureActive()
    val point = dismissalTouchPoint(node, windows)
    val gesture = GestureDescription.Builder().addStroke(GestureDescription.StrokeDescription(
        Path().apply { moveTo(point.x, point.y) }, 0, 80,
    )).build()
    val completed = withTimeoutOrNull(1_500) {
        suspendCancellableCoroutine { continuation ->
            if (!continuation.isActive) return@suspendCancellableCoroutine
            val callback = object : AccessibilityService.GestureResultCallback() {
                override fun onCompleted(gestureDescription: GestureDescription) {
                    if (continuation.isActive) continuation.resume(true)
                }
                override fun onCancelled(gestureDescription: GestureDescription) {
                    if (continuation.isActive) continuation.resume(false)
                }
            }
            if (!dispatchGesture(gesture, callback, Handler(Looper.getMainLooper())) && continuation.isActive)
                continuation.resume(false)
        }
    }
    if (completed != true) throw MediaFailure(ToolErrorCode.CONFLICT,
        "Dismiss touch did not complete. Check accessibility access and inspect the screen; do not replay automatically.")
    return true
}
