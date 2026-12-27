package com.example.mochi_pet.platform.media

import android.os.Build
import android.view.accessibility.AccessibilityNodeInfo
import android.view.accessibility.AccessibilityWindowInfo
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

internal fun AppAccessibilityService.selectedRoot(): AccessibilityNodeInfo? {
    val candidates = windows
    val focused = candidates.filter { it.isFocused }
    if (focused.size > 1 || focused.any { it.type != AccessibilityWindowInfo.TYPE_APPLICATION }) return null
    // A missing focused root is not permission to inspect a window behind it.
    focused.singleOrNull()?.let { return it.root }
    val active = candidates.filter { it.isActive && it.type == AccessibilityWindowInfo.TYPE_APPLICATION }
    if (active.size > 1) return null
    val root = rootInActiveWindow ?: return null
    if (candidates.any { it.type == AccessibilityWindowInfo.TYPE_APPLICATION } && active.isEmpty()) return null
    if (active.isNotEmpty() && active.single().id != root.windowId) return null
    return root
}

internal class AppWindowTrace {
    private val attempts = mutableListOf<JsonObject>()

    fun record(service: AppAccessibilityService, target: String, root: AccessibilityNodeInfo, elapsed: Long, reason: String?) {
        val windows = service.windows
        val active = service.rootInActiveWindow
        fun metadata(node: AccessibilityNodeInfo) = buildJsonObject {
            put("windowId", node.windowId)
            put("visible", node.isVisibleToUser)
            put("children", node.childCount)
            val type = node.className?.toString()
            put("rootType", when (type) {
                "android.widget.FrameLayout", "android.widget.LinearLayout", "android.view.View",
                "android.view.ViewGroup", "android.webkit.WebView" -> type
                else -> "other"
            })
        }
        attempts += buildJsonObject {
            put("elapsedMs", elapsed)
            put("result", reason ?: "readable")
            put("selected", metadata(root))
            if (active?.packageName?.toString() == target) put("activeRoot", metadata(active))
            put("windowCount", windows.size)
            put("windows", buildJsonArray {
                for (window in windows.take(8)) {
                    add(buildJsonObject {
                        put("id", window.id)
                        put("type", window.type)
                        put("focused", window.isFocused)
                        put("active", window.isActive)
                        if (window.type == AccessibilityWindowInfo.TYPE_APPLICATION) {
                            val candidate = if (window.id == root.windowId) root else window.root
                            if (candidate?.packageName?.toString() == target) put("targetRoot", metadata(candidate))
                        }
                    })
                }
            })
        }
    }

    fun result() = buildJsonObject {
        put("api", Build.VERSION.SDK_INT)
        put("retries", attempts.size - 1)
        put("attempts", JsonArray(attempts))
    }
}
