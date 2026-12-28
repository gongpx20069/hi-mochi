package com.example.mochi_pet.platform.media

import android.os.Build
import android.text.InputType
import android.view.accessibility.AccessibilityNodeInfo
import android.view.accessibility.AccessibilityNodeInfo.AccessibilityAction
import com.example.mochi_pet.core.apps.AppUiAction
import com.example.mochi_pet.core.apps.AppUiRole
import java.util.Locale

internal data class AppUiControl(val label: String, val actions: List<String>, val role: AppUiRole?)

internal val nativeMovement = buildMap {
    put(AppUiAction.SCROLL_UP, AccessibilityAction.ACTION_SCROLL_UP)
    put(AppUiAction.SCROLL_DOWN, AccessibilityAction.ACTION_SCROLL_DOWN)
    put(AppUiAction.SCROLL_LEFT, AccessibilityAction.ACTION_SCROLL_LEFT)
    put(AppUiAction.SCROLL_RIGHT, AccessibilityAction.ACTION_SCROLL_RIGHT)
    if (Build.VERSION.SDK_INT >= 32) {
        put(AppUiAction.DRAG_START, AccessibilityAction.ACTION_DRAG_START)
        put(AppUiAction.DRAG_DROP, AccessibilityAction.ACTION_DRAG_DROP)
        put(AppUiAction.DRAG_CANCEL, AccessibilityAction.ACTION_DRAG_CANCEL)
    }
}

internal object AppUiSemantics {
    private val dismissText = Regex(
        "关闭(?:按钮|广告|弹窗|浮窗|浮层|窗口|提示)?|取消|暂不|暂不开启|暂不打开|稍后|稍后再说|以后再说|" +
            "跳过(?:广告)?|[×✕✖]|close(?: (?:ad|advertisement|popup|dialog|window|button))?|dismiss|cancel|not now|maybe later|skip ad",
        RegexOption.IGNORE_CASE,
    )
    private val dismissTokens = setOf("close", "dismiss", "cancel", "skip")
    private val iconTokens = dismissTokens + setOf(
        "iv", "img", "image", "btn", "button", "icon", "view", "tv", "layout", "container", "area", "real",
        "ad", "ads", "popup", "dialog", "splash", "interstitial", "tt", "ks", "gdt",
    )
    private val search = Regex("search|搜索|搜歌|查找", RegexOption.IGNORE_CASE)
    private val searchContainer = Regex("(?:^|_)search_?(?:box|bar|field|input|container|entry)$", RegexOption.IGNORE_CASE)
    private val wordBoundary = Regex("([a-z])([A-Z])")
    private val sendLabel = Regex("发送(?:消息)?|傳送|發送(?:訊息)?|send(?: message)?", RegexOption.IGNORE_CASE)
    private val messageField = Regex("消息|聊天|訊息|\\b(?:chat|msg|message|composer)\\b", RegexOption.IGNORE_CASE)

    fun isMessageField(node: AccessibilityNodeInfo): Boolean =
        node.isMultiLine || messageField.containsMatchIn(metadata(node).replace('_', ' ')) ||
            node.inputType and InputType.TYPE_MASK_VARIATION in setOf(
                InputType.TYPE_TEXT_VARIATION_SHORT_MESSAGE, InputType.TYPE_TEXT_VARIATION_LONG_MESSAGE)

    fun ownLabel(node: AccessibilityNodeInfo): String =
        listOfNotNull(node.text?.toString(), node.contentDescription?.toString()).distinct().joinToString(" ").take(500)

    private fun metadata(node: AccessibilityNodeInfo): String =
        "${node.viewIdResourceName.orEmpty().substringAfterLast('/')} ${node.hintText?.toString().orEmpty()}"
            .replace(wordBoundary, "$1_$2")

    fun privateNode(node: AccessibilityNodeInfo): Boolean {
        val variation = node.inputType and InputType.TYPE_MASK_VARIATION
        val password = when (node.inputType and InputType.TYPE_MASK_CLASS) {
            InputType.TYPE_CLASS_TEXT -> variation in setOf(InputType.TYPE_TEXT_VARIATION_PASSWORD,
                InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD, InputType.TYPE_TEXT_VARIATION_WEB_PASSWORD)
            InputType.TYPE_CLASS_NUMBER -> variation == InputType.TYPE_NUMBER_VARIATION_PASSWORD
            else -> false
        }
        return node.isPassword || password || (Build.VERSION.SDK_INT >= 34 && node.isAccessibilityDataSensitive) ||
            AppUiPrivacy.privateScreen(metadata(node)) ||
            AppUiPrivacy.privateScreen(node.text?.toString().orEmpty()) ||
            AppUiPrivacy.privateScreen(node.contentDescription?.toString().orEmpty())
    }

    fun describe(node: AccessibilityNodeInfo, web: Boolean = false): AppUiControl? {
        if (privateNode(node)) return null
        if (web) {
            if (node.isEditable || node.childCount != 0) return null
            if (node.isEnabled && node.isClickable && !node.isCheckable &&
                listOfNotNull(node.text, node.contentDescription).any { it.isNotBlank() }) {
                describe(node)?.takeIf { it.role == AppUiRole.DISMISS }?.let {
                    return it.copy(actions = listOf("click"))
                }
            }
            if (node.className?.toString() !in
                setOf("android.widget.TextView", "android.widget.Button", "android.view.View")) return null
            val text = ownLabel(node)
            if (text.isBlank() || AppUiPrivacy.blocked("$text ${metadata(node)}")) return null
            return AppUiControl(AppUiPrivacy.redact(text), emptyList(), null)
        }
        val raw = label(node)
        val tokens = node.viewIdResourceName.orEmpty().substringAfterLast('/').replace(wordBoundary, "$1_$2")
            .lowercase(Locale.ROOT).split('_')
        val ownLabels = listOfNotNull(node.text?.toString(), node.contentDescription?.toString()).filter { it.isNotBlank() }
        if (node.isEnabled && node.isClickable && !node.isEditable && node.childCount == 0 &&
            ownLabels.isNotEmpty() && ownLabels.all { sendLabel.matches(it.trim()) } &&
            !AppUiPrivacy.blocked(tokens.filterNot { it == "send" }.joinToString(" ")) &&
            !AppUiPrivacy.blocked(node.hintText?.toString().orEmpty())) {
            return AppUiControl(ownLabels.first(), listOf("click"), AppUiRole.SEND)
        }
        val dismissal = (ownLabels.isNotEmpty() && ownLabels.all { dismissText.matches(it.trim()) }) ||
            (ownLabels.isEmpty() && singleChildLabel(node)?.let { dismissText.matches(it.trim()) } == true) ||
            (raw.isBlank() && node.childCount <= 1 &&
                tokens.any { it in dismissTokens } && tokens.all { it in iconTokens } &&
                ("skip" !in tokens || tokens.any { it in setOf("ad", "ads", "popup", "dialog", "splash", "interstitial") }))
        val role = when {
            dismissal -> AppUiRole.DISMISS
            isSearch(node) -> AppUiRole.SEARCH
            else -> null
        }
        if (role != AppUiRole.DISMISS && dismissText.matches(raw.trim())) return null
        val safeIcon = tokens.any { it in dismissTokens } && tokens.all { it in iconTokens }
        if (AppUiPrivacy.blocked(node.hintText?.toString().orEmpty()) ||
            (!(dismissal && safeIcon) && AppUiPrivacy.blocked(metadata(node))) ||
            (!dismissal && (AppUiPrivacy.blocked(raw) || ownLabels.any(AppUiPrivacy::blocked)))) return null
        val fieldLabel = node.hintText?.toString().orEmpty().ifBlank { raw }.ifBlank {
            if (node.isEditable && isMessageField(node)) "Message" else ""
        }
        val ordinaryField = node.isEditable && role != AppUiRole.DISMISS &&
            (role == AppUiRole.SEARCH || fieldLabel.isNotBlank()) &&
            (node.inputType and InputType.TYPE_MASK_CLASS) in setOf(InputType.TYPE_NULL, InputType.TYPE_CLASS_TEXT) &&
            (node.inputType and InputType.TYPE_MASK_VARIATION) in setOf(
                InputType.TYPE_TEXT_VARIATION_NORMAL, InputType.TYPE_TEXT_VARIATION_SHORT_MESSAGE,
                InputType.TYPE_TEXT_VARIATION_LONG_MESSAGE, InputType.TYPE_TEXT_VARIATION_FILTER,
                InputType.TYPE_TEXT_VARIATION_PERSON_NAME,
            )
        if (node.isEditable && !ordinaryField) return null
        val actions = buildList {
            if (node.isEnabled && node.isClickable && (raw.isNotBlank() || role != null)) add("click")
            if (node.isEnabled && node.isLongClickable && raw.isNotBlank() && !node.isEditable && !dismissal) add("long_click")
            if (node.isEnabled && ordinaryField) add("input")
            if (node.isEnabled && node.isScrollable) {
                if (node.actionList.any { it.id == AccessibilityNodeInfo.ACTION_SCROLL_FORWARD }) add("scroll_forward")
                if (node.actionList.any { it.id == AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD }) add("scroll_backward")
            }
            if (node.isEnabled && !node.isEditable && role == null) {
                for ((action, native) in nativeMovement) {
                    if (action.name.startsWith("DRAG_") && raw.isBlank()) continue
                    if (native in node.actionList) add(action.name.lowercase())
                }
            }
        }
        if (raw.isBlank() && actions.isEmpty()) return null
        val display = when (role) {
            AppUiRole.DISMISS -> raw.ifBlank { "Close" }
            AppUiRole.SEND -> raw
            AppUiRole.SEARCH -> if (!node.isEditable && ownLabel(node).isBlank() && inheritsSearch(node)) {
                "Search"
            } else {
                "Search: ${raw.ifBlank { node.hintText?.toString().orEmpty() }}"
            }
            null -> if (node.isEditable) fieldLabel else raw.ifBlank { "Scrollable content" }
        }
        return AppUiControl(AppUiPrivacy.redact(display), actions, role)
    }

    private fun singleChildLabel(node: AccessibilityNodeInfo): String? {
        var current = node
        repeat(3) {
            if (current.childCount != 1) return null
            val child = current.getChild(0) ?: return null
            if (child.windowId != node.windowId || child.packageName != node.packageName || !child.isVisibleToUser || child.isPassword ||
                child.isClickable || child.isLongClickable || child.isEditable ||
                child.className?.toString()?.endsWith("WebView") == true) return null
            ownLabel(child).takeIf(String::isNotBlank)?.let { return it }
            current = child
        }
        return null
    }
    private fun isSearch(node: AccessibilityNodeInfo): Boolean {
        if (search.containsMatchIn("${node.viewIdResourceName} ${node.hintText} ${ownLabel(node)}")) return true
        return inheritsSearch(node)
    }

    private fun inheritsSearch(node: AccessibilityNodeInfo): Boolean {
        if (!node.isClickable && !node.isEditable) return false
        if (!node.isEditable && ownLabel(node).isNotBlank()) return false
        var parent = node.parent
        repeat(4) {
            val current = parent ?: return false
            if (current.windowId != node.windowId || current.packageName != node.packageName ||
                !current.isVisibleToUser || current.isClickable) return false
            if (searchContainer.containsMatchIn(current.viewIdResourceName.orEmpty().substringAfterLast('/'))) return true
            parent = current.parent
        }
        return false
    }

    private fun label(node: AccessibilityNodeInfo): String {
        val own = ownLabel(node)
        if (own.isNotBlank() || node.isEditable || (!node.isClickable && !node.isLongClickable)) return own
        val children = ArrayDeque<AccessibilityNodeInfo>()
        for (i in 0 until node.childCount) node.getChild(i)?.let(children::addLast)
        val labels = mutableListOf<String>()
        var count = 0
        while (children.isNotEmpty() && count++ < 20) {
            val child = children.removeFirst()
            if (child.windowId != node.windowId || child.packageName != node.packageName ||
                !child.isVisibleToUser || child.isPassword || child.isEditable ||
                child.className?.toString()?.endsWith("WebView") == true) continue
            ownLabel(child).takeIf(String::isNotBlank)?.let(labels::add)
            for (i in 0 until child.childCount) child.getChild(i)?.let(children::addLast)
        }
        return labels.distinct().joinToString(" ").take(500)
    }
}
