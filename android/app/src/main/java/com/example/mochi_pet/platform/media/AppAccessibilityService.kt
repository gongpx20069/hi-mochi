package com.example.mochi_pet.platform.media

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.AccessibilityServiceInfo
import android.app.KeyguardManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.graphics.Rect
import android.os.Bundle
import android.os.SystemClock
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityManager
import android.view.accessibility.AccessibilityNodeInfo
import android.view.accessibility.AccessibilityWindowInfo
import android.util.Log
import com.example.mochi_pet.core.agent.tool.ToolErrorCode
import com.example.mochi_pet.core.apps.AppUiAction
import com.example.mochi_pet.core.apps.AppUiElement
import com.example.mochi_pet.core.apps.AppUiRole
import com.example.mochi_pet.core.apps.AppUiSnapshot
import com.example.mochi_pet.core.apps.ordinaryAppText
import com.example.mochi_pet.core.media.MediaFailure
import java.lang.ref.WeakReference
import java.security.SecureRandom
import java.text.Normalizer

internal val DEFAULT_MUSIC_APPS = setOf("com.miui.player", "com.tencent.qqmusic", "com.netease.cloudmusic")
private val protectedPackages = setOf("android", "com.android.settings", "com.android.permissioncontroller",
    "com.google.android.permissioncontroller", "com.android.packageinstaller", "com.google.android.packageinstaller",
    "com.miui.securitycenter")

internal fun appCanBeSelected(context: Context, packageName: String): Boolean =
    packageName != context.packageName && packageName !in protectedPackages

data class SelectableApp(val packageName: String, val label: String, val music: Boolean)

fun selectableApps(context: Context): List<SelectableApp> =
    context.packageManager.queryIntentActivities(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER), 0)
        .filter { it.activityInfo.enabled && it.activityInfo.exported && appCanBeSelected(context, it.activityInfo.packageName) }
        .distinctBy { it.activityInfo.packageName }
        .map { SelectableApp(it.activityInfo.packageName, it.loadLabel(context.packageManager).toString().take(100),
            it.activityInfo.packageName in DEFAULT_MUSIC_APPS || it.activityInfo.applicationInfo.category == ApplicationInfo.CATEGORY_AUDIO) }
        .sortedWith(compareByDescending<SelectableApp> { it.music }.thenBy { it.label })

fun appAssistanceGranted(context: Context): Boolean =
    context.getSystemService(AccessibilityManager::class.java)
        .getEnabledAccessibilityServiceList(AccessibilityServiceInfo.FEEDBACK_ALL_MASK)
        .any { ComponentName(it.resolveInfo.serviceInfo.packageName, it.resolveInfo.serviceInfo.name) ==
            ComponentName(context, AppAccessibilityService::class.java) }

internal object AppUiPrivacy {
    private val sensitive = Regex(
        "登录|登陆|注册|验证码|密码|密钥|助记词|银行卡|收银|支付|付款|充值|购买|订购|订阅|注销|开通|续费|广告|领金币|赚钱|签到|下载|安装|卸载|删除|发送|發送|傳送|发表|发布|授权|允许|同意|确认|确定|提交|" +
            "转账|汇款|下单|结算|立即买|付费|打赏|分享|转发|拨打|拨号|呼叫|清空|移除|绑定|解绑|红包|投币|权限|保存更改|退出账号|" +
            "log.?in|log.?out|sign.?(in|out|up)|register|password|secret|api.?key|token|payment|purchase|check.?out|subscribe|advert|install|delete|send|publish|grant|allow|agree|confirm|submit|" +
            "buy|place.?order|transfer|withdraw|donate|recharge|download|remove|erase|share|permission|accept|authorize|sponsored|" +
            "\\b(pay|post|call|dial|ok|yes|ad|ads|reward|redeem|upgrade|approve|order|continue)\\b",
        RegexOption.IGNORE_CASE,
    )
    private val privateScreen = Regex(
        "密码|口令|账号与安全|银行卡号|身份证号|助记词|私钥|验证码|动态码|校验码|安全码|支付详情|收银台|API.?Key|secret.?key|private.?key|password|" +
            "passcode|one.?time|verification.?code|security.?code|credit.?card|card.?number|authenticator|\\b(otp|pin|cvv|cvc|2fa|checkout)\\b",
        RegexOption.IGNORE_CASE,
    )
    private val invisible = Regex("[\\p{Cf}\\p{Cc}]")
    private val link = Regex("(?:https?://|www\\.)\\S+", RegexOption.IGNORE_CASE)
    private val email = Regex("[A-Za-z0-9._%+-]+@[A-Za-z0-9.-]+\\.[A-Za-z]{2,}")
    private val number = Regex("(?<!\\p{Nd})\\+?\\p{Nd}[\\p{Nd} -]{2,}\\p{Nd}(?!\\p{Nd})")
    private val token = Regex("[A-Za-z0-9_+/=-]{24,}")
    private fun normalize(text: String) = Normalizer.normalize(text, Normalizer.Form.NFKC)
        .replace(invisible, "").replace('_', ' ')
    fun blocked(text: String): Boolean = normalize(text).let { sensitive.containsMatchIn(it) || privateScreen.containsMatchIn(it) }
    fun privateScreen(text: String): Boolean = privateScreen.containsMatchIn(normalize(text))
    fun redact(text: String): String = text.replace(invisible, " ")
        .replace(link, "[link]")
        .replace(email, "[redacted]")
        .replace(number, "[redacted]")
        .replace(token, "[redacted]")
        .take(200)
}

class AppAccessibilityService : AccessibilityService() {
    private data class Handle(
        val node: AccessibilityNodeInfo, val fingerprint: String, val actions: List<String>,
        val owner: String, val packageName: String, val created: Long, val web: Boolean,
    )
    private val handles = mutableMapOf<String, Handle>()
    private data class Draft(val owner: String, val editor: AccessibilityNodeInfo, val text: String)
    private var draft: Draft? = null
    private var pendingInput: Draft? = null
    private data class Drag(val owner: String, val target: String, val window: Int)
    private var drag: Drag? = null
    private val random = SecureRandom()
    internal var lastChangeAt: Long = 0L
        private set
    internal var avoidTarget: ((Rect) -> Unit)? = null
    internal fun invalidateControls() { handles.clear(); draft = null; pendingInput = null; drag = null }

    internal fun verifyInput(owner: String): Boolean {
        val expected = pendingInput ?: return false
        pendingInput = null
        return handles.values.any {
            it.owner == owner && expected.owner == owner && it.node == expected.editor &&
                it.node.windowId == expected.editor.windowId && "input" in it.actions &&
                !it.node.isShowingHintText && it.node.text?.toString() == expected.text
        }
    }

    override fun onServiceConnected() { connected = WeakReference(this) }
    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        if (event != null && (event.eventType == AccessibilityEvent.TYPE_WINDOWS_CHANGED ||
                event.packageName?.toString()?.let { serviceInfo?.packageNames?.contains(it) } == true)) {
            lastChangeAt = SystemClock.elapsedRealtime()
        }
        if (event?.eventType == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED ||
            event?.eventType == AccessibilityEvent.TYPE_WINDOWS_CHANGED) {
            handles.clear()
            drag = null
        }
    }
    override fun onInterrupt() { invalidateControls() }
    override fun onDestroy() {
        invalidateControls()
        if (current() === this) connected = null
        super.onDestroy()
    }

    private fun requireAvailable() {
        if (current() !== this || getSystemService(KeyguardManager::class.java).isKeyguardLocked) {
            throw MediaFailure(ToolErrorCode.PERMISSION_DENIED, "App assistance is unavailable or the phone is locked.")
        }
    }

    internal fun foregroundProblem(): String {
        val all = windows
        val applications = all.filter { it.type == AccessibilityWindowInfo.TYPE_APPLICATION }
        return when {
            all.count { it.isFocused } > 1 -> "ambiguous_focus: Multiple focused windows. Wait for the transition."
            all.any { it.isFocused && it.type != AccessibilityWindowInfo.TYPE_APPLICATION } ->
                "obscured: A non-app window has focus. Let the user handle it."
            applications.isEmpty() -> "no_window: Android exposed no application window to accessibility. Foreground unknown."
            applications.none { it.isFocused } -> "No focused application window was exposed. Foreground unknown."
            applications.singleOrNull { it.isFocused }?.root == null -> "no_root: The focused application window has no readable root."
            else -> "The selected app was not observed in the foreground."
        }
    }

    internal fun rootFor(packageName: String): AccessibilityNodeInfo {
        requireAvailable()
        val root = selectedRoot()
        if (root == null) {
            invalidateControls()
            Log.w("MochiAppUi", "foreground_window_unavailable")
            throw MediaFailure(ToolErrorCode.CONFLICT, foregroundProblem())
        }
        if (root.packageName?.toString() != packageName) {
            Log.w("MochiAppUi", "foreground_window_not_selected_app")
            invalidateControls()
            throw MediaFailure(ToolErrorCode.CONFLICT, "The selected app is not in the foreground. No other app was read or operated.")
        }
        return root
    }

    internal suspend fun execute(packageName: String, action: AppUiAction, ref: String?, text: String?, owner: String): AppUiSnapshot? {
        if (action == AppUiAction.RETURN) {
            requireAvailable()
            invalidateControls()
            return null
        }
        val root = rootFor(packageName)
        if (action == AppUiAction.READ) return snapshot(root, packageName, owner)
        if (action == AppUiAction.BACK) {
            snapshot(root, packageName, owner)
            invalidateControls()
            if (!performGlobalAction(GLOBAL_ACTION_BACK)) throw MediaFailure(ToolErrorCode.CONFLICT, "Android did not accept Back.")
            return null
        }
        val handle = handles[ref] ?: staleControl("reference_invalidated", "Read the app again; this control reference expired.")
        handles.clear()
        val node = handle.node
        if (handle.owner != owner || handle.packageName != packageName ||
            SystemClock.elapsedRealtime() - handle.created > 30_000) {
            staleControl("reference_owner_or_expiry", "The app control changed. Read again before choosing an action.")
        }
        if (!node.refresh() || node.windowId != root.windowId || !node.isVisibleToUser || node.isPassword ||
            node.packageName?.toString() != packageName) {
            staleControl("reference_node_unavailable", "The app control changed. Read again before choosing an action.")
        }
        if (fingerprint(node, AppUiSemantics.describe(node, handle.web)) != handle.fingerprint) {
            staleControl("reference_control_changed", "The app control changed. Read again before choosing an action.")
        }
        if (action.name.lowercase() !in handle.actions) throw MediaFailure(ToolErrorCode.PERMISSION_DENIED, "This control does not permit that action.")
        if (action == AppUiAction.INPUT && (text.isNullOrBlank() || !ordinaryAppText(text))) {
            throw MediaFailure(ToolErrorCode.PERMISSION_DENIED, "Enter sensitive information yourself.")
        }
        snapshot(root, packageName, owner)
        val stillAvailable = handles.values.any { it.node == node && it.fingerprint == handle.fingerprint && action.name.lowercase() in it.actions }
        handles.clear()
        if (!stillAvailable) staleControl("reference_not_in_snapshot", "The screen changed or a sensitive screen appeared. No action was taken.")
        draft = null
        pendingInput = null
        val source = Drag(owner, packageName, root.windowId)
        if (action == AppUiAction.DRAG_DROP || action == AppUiAction.DRAG_CANCEL) {
            if (drag != source) staleControl("drag_expired", "No matching drag in this window.")
        }
        drag = null
        avoidTarget?.invoke(Rect().also(node::getBoundsInScreen))
        val accepted = when (action) {
            AppUiAction.CLICK -> if (handle.web) touchDismissControl(node) else node.performAction(AccessibilityNodeInfo.ACTION_CLICK)
            AppUiAction.LONG_CLICK -> node.performAction(AccessibilityNodeInfo.ACTION_LONG_CLICK)
            AppUiAction.INPUT -> node.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, Bundle().apply {
                putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, requireNotNull(text))
            })
            AppUiAction.SCROLL_FORWARD -> node.performAction(AccessibilityNodeInfo.ACTION_SCROLL_FORWARD)
            AppUiAction.SCROLL_BACKWARD -> node.performAction(AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD)
            else -> node.performAction(nativeMovement.getValue(action).id)
        }
        if (!accepted) throw MediaFailure(ToolErrorCode.CONFLICT, "The app did not accept the action. Read current state; do not replay automatically.")
        if (action == AppUiAction.DRAG_START) drag = source
        if (action == AppUiAction.INPUT) {
            pendingInput = Draft(owner, node, requireNotNull(text))
            if (AppUiSemantics.isMessageField(node)) draft = pendingInput
        }
        return null
    }

    internal fun snapshot(root: AccessibilityNodeInfo, packageName: String, owner: String): AppUiSnapshot {
        handles.clear()
        data class Entry(val node: AccessibilityNodeInfo, val web: Boolean, val listKey: String?)
        val queue = ArrayDeque<Entry>().apply { add(Entry(root, false, null)) }
        val nodes = mutableListOf<Entry>()
        var visited = 0
        var visibleChild = false
        while (queue.isNotEmpty() && visited++ < 1_000) {
            val (node, web, inheritedList) = queue.removeFirst()
            if (node.packageName?.toString() != packageName || node.windowId != root.windowId) continue
            // A layout container can be invisible while its children are on screen.
            val visible = node.isVisibleToUser
            if (!visible && node.childCount == 0) continue
            if (visible && node !== root) visibleChild = true
            val webRoot = node.className?.toString()?.endsWith("WebView") == true
            if (AppUiSemantics.privateNode(node) ||
                ((web || webRoot) && (node.isEditable || node.className?.toString()?.endsWith("EditText") == true))) {
                throw MediaFailure(ToolErrorCode.PERMISSION_DENIED, "This screen may contain private authentication or payment data. Handle it yourself.")
            }
            val listKey = if (visible && node.isScrollable && !web && !webRoot) {
                "${node.windowId}:${node.hashCode()}:${node.viewIdResourceName}:${node.className}:${Rect().also(node::getBoundsInScreen)}"
            } else inheritedList
            if (visible && !webRoot) nodes += Entry(node, web, listKey)
            if (node.childCount > 1000 - visited - queue.size) {
                throw MediaFailure(ToolErrorCode.CONFLICT, "The app screen is too complex to inspect safely.")
            }
            for (i in 0 until node.childCount) node.getChild(i)?.let { queue.add(Entry(it, web || webRoot, listKey)) }
        }
        if (queue.isNotEmpty()) {
            Log.w("MochiAppUi", "foreground_window_traversal_limit")
            throw MediaFailure(ToolErrorCode.CONFLICT, "The app screen is too complex to inspect safely.")
        }
        val scope = random.nextLong().ushr(16).toString(36)
        val editor = nodes.singleOrNull { !it.web && it.node.isEditable }?.node
        val canSend = editor != null && draft?.let {
            it.owner == owner && it.editor == editor && it.editor.windowId == root.windowId &&
                it.text == editor.text?.toString() && !editor.isShowingHintText &&
                AppUiSemantics.describe(editor)?.let { field ->
                    field.role != AppUiRole.SEARCH && "input" in field.actions
                } == true
        } == true
        val elements = nodes.mapNotNull { (node, web, listKey) ->
            val control = AppUiSemantics.describe(node, web) ?: return@mapNotNull null
            if (control.role == AppUiRole.SEND && !canSend) return@mapNotNull null
            val actions = control.actions.filter {
                when (it) {
                    "drag_start" -> drag == null
                    "drag_drop", "drag_cancel" -> drag == Drag(owner, packageName, root.windowId)
                    else -> true
                }
            }
            val key = if (actions.isEmpty()) "" else "$scope.${handles.size}"
            if (actions.isNotEmpty()) handles[key] = Handle(node, fingerprint(node, control), actions, owner, packageName, SystemClock.elapsedRealtime(), web)
            val kind = when {
                node.isCheckable -> if (node.className?.endsWith("Switch") == true) "switch" else "checkbox"
                node.isEditable -> "input"
                node.isScrollable -> "list"
                node.className?.endsWith("Button") == true -> "button"
                node.className?.endsWith("ImageView") == true -> "image"
                node.className?.endsWith("TextView") == true -> "text"
                else -> "other"
            }
            AppUiElement(key, control.label, actions, control.role, listKey, kind, node.isChecked.takeIf { node.isCheckable })
        }
        val selected = elements.filter { it.actions.isNotEmpty() }.take(60) +
            elements.filter { it.actions.isEmpty() }.take(20)
        var remaining = 4800
        val bounded = selected.takeWhile { remaining -= it.label.length; remaining >= 0 }
        handles.keys.retainAll(bounded.map { it.ref }.toSet())
        val reason = when {
            bounded.isNotEmpty() -> null
            !root.isVisibleToUser && root.childCount == 0 -> "root_not_visible"
            root.childCount == 0 && AppUiSemantics.ownLabel(root).isBlank() -> "empty_accessibility_tree"
            !visibleChild && root.childCount > 0 -> "no_visible_children"
            else -> "no_eligible_elements"
        }
        return AppUiSnapshot(bounded, bounded.size < elements.size, reason)
    }

    private fun fingerprint(node: AccessibilityNodeInfo, control: AppUiControl? = AppUiSemantics.describe(node)): String =
        "${node.viewIdResourceName}|${node.className}|${node.isEditable}|${node.isClickable}|${node.isChecked}|${node.inputType}|${node.hintText}|" +
            "${node.text?.toString()?.hashCode()}|${node.contentDescription?.toString()?.hashCode()}|$control"

    private fun staleControl(marker: String, message: String): Nothing {
        Log.w("MochiAppUi", marker)
        throw MediaFailure(ToolErrorCode.STALE_REF, message)
    }

    internal fun returnToMochi(): Boolean {
        requireAvailable()
        val launch = packageManager.getLaunchIntentForPackage(this.packageName) ?: return false
        startActivity(launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP))
        return true
    }

    companion object {
        private var connected: WeakReference<AppAccessibilityService>? = null
        internal fun current(): AppAccessibilityService? = connected?.get()
    }
}
