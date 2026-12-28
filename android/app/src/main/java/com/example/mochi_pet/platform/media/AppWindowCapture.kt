package com.example.mochi_pet.platform.media

import android.accessibilityservice.AccessibilityService
import android.app.AlertDialog
import android.app.KeyguardManager
import android.graphics.Bitmap
import android.graphics.Rect
import android.os.Build
import android.os.PowerManager
import android.view.Display
import android.view.WindowManager
import android.view.accessibility.AccessibilityNodeInfo
import android.view.accessibility.AccessibilityWindowInfo
import androidx.annotation.RequiresApi
import com.example.mochi_pet.MochiApplication
import com.example.mochi_pet.core.agent.tool.ModelImageAttachment
import com.example.mochi_pet.core.agent.tool.ToolErrorCode
import com.example.mochi_pet.core.images.ImageNormalizer
import com.example.mochi_pet.core.media.MediaFailure
import com.example.mochi_pet.core.settings.AppLanguage
import java.io.ByteArrayOutputStream
import kotlin.coroutines.resume
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.asExecutor
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

internal suspend fun AppAccessibilityService.captureAppWindow(
    packageName: String,
    provider: String,
    checkActive: suspend () -> Unit,
): ModelImageAttachment = withContext(Dispatchers.Main.immediate) {
    if (Build.VERSION.SDK_INT < 34) denied("App vision needs Android 14 or later.")
    try {
        val settings = (application as MochiApplication).providerSettingsRepository
        suspend fun inspect(): CaptureTarget {
            val active = withContext(Dispatchers.IO) { settings.loadRuntimeConfig() }
            if (!active.imageInputEnabled || active.contextIdentity != provider) denied()
            val endpoint = active.endpoint.toHttpUrlOrNull()?.takeIf { it.isHttps } ?: denied()
            checkActive()
            return inspectWindow(packageName, "${endpoint.host}:${endpoint.port}")
        }
        captureWithConsent(
            inspect = ::inspect,
            consent = { target -> confirmCapture(packageName, target.destination) },
            capture = { windowId -> captureOnly(windowId) },
        )
    } catch (error: CancellationException) {
        throw error
    } catch (error: MediaFailure) {
        throw error
    } catch (_: Exception) {
        denied()
    }
}

internal data class CaptureTarget(val windowId: Int, val destination: String, val controls: List<String>)

internal suspend fun captureWithConsent(
    inspect: suspend () -> CaptureTarget,
    consent: suspend (CaptureTarget) -> Boolean,
    capture: suspend (Int) -> ModelImageAttachment,
): ModelImageAttachment {
    val target = inspect()
    if (!consent(target)) denied("Screen sharing was not approved. Do not retry.")
    if (inspect() != target) denied()
    currentCoroutineContext().ensureActive()
    val image = capture(target.windowId)
    if (inspect() != target) denied()
    return image
}

@RequiresApi(34)
private fun AppAccessibilityService.inspectWindow(packageName: String, destination: String): CaptureTarget {
    val lock = getSystemService(KeyguardManager::class.java)
    if (AppAccessibilityService.current() !== this || !appCanBeSelected(this, packageName) ||
        lock.isDeviceLocked || lock.isKeyguardLocked || !getSystemService(PowerManager::class.java).isInteractive
    ) denied()
    clearCache()
    val window = windows.singleOrNull { it.isActive && it.isFocused } ?: denied()
    if (window.type != AccessibilityWindowInfo.TYPE_APPLICATION || window.displayId != Display.DEFAULT_DISPLAY ||
        window.isInPictureInPictureMode || window.childCount != 0 || window.id < 0
    ) denied()
    val root = window.root?.takeIf { it.isVisibleToUser && it.windowId == window.id } ?: denied()
    val controls = inspectCaptureTree(root, packageName)
    if (lock.isDeviceLocked || lock.isKeyguardLocked ||
        windows.singleOrNull { it.isActive && it.isFocused }?.id != window.id
    ) denied()
    return CaptureTarget(window.id, destination, controls)
}

private val opaqueViews = setOf("android.webkit.WebView", "android.view.SurfaceView", "android.view.TextureView")

@RequiresApi(34)
internal fun inspectCaptureTree(root: AccessibilityNodeInfo, packageName: String): List<String> {
    val queue = ArrayDeque<AccessibilityNodeInfo>().apply { add(root) }
    val controls = mutableListOf<String>()
    var hasVisibleLabel = false
    var remaining = 1_000
    while (queue.isNotEmpty()) {
        val node = queue.removeFirst()
        if (--remaining < 0 || node.childCount > remaining - queue.size ||
            node.windowId != root.windowId || node.packageName?.toString() != packageName ||
            node.isAccessibilityDataSensitive || AppUiSemantics.privateNode(node) ||
            node.className?.toString() in opaqueViews
        ) denied()
        val label = listOfNotNull(node.text, node.contentDescription, node.hintText, node.stateDescription)
            .joinToString(" ")
        if (label.length > 200 || AppUiPrivacy.privateScreen(label) || AppUiPrivacy.redact(label) != label) denied()
        if (node.isVisibleToUser && label.isNotBlank()) hasVisibleLabel = true
        val bounds = Rect().also(node::getBoundsInScreen)
        controls += "${node.className}|${node.viewIdResourceName}|$bounds|$label"
        repeat(node.childCount) { index -> queue.addLast(node.getChild(index) ?: denied()) }
    }
    if (!hasVisibleLabel) denied()
    return controls
}

private suspend fun AppAccessibilityService.confirmCapture(packageName: String, destination: String): Boolean {
    val chinese = AppLanguage.localizedContext(this).resources.configuration.locales[0].language == "zh"
    return confirmAppAction(
        if (chinese) "Mochi · 分享当前应用窗口？" else "Mochi · Share this app window?",
        if (chinese) "将 $packageName 的一张窗口截图发送给你的 AI 服务商（$destination）？" +
            "请先确认窗口中没有隐私信息。服务商可能会保留截图。"
            else "Send one screenshot of $packageName to your AI provider ($destination)? " +
                "Only share if the window contains no private information. The provider may retain it.",
        if (chinese) "仅分享一次" else "Share once",
    )
}

internal suspend fun AppAccessibilityService.confirmSwitch(next: String): Boolean {
    val chinese = AppLanguage.localizedContext(this).resources.configuration.locales[0].language == "zh"
    return confirmAppAction(
        if (chinese) "Mochi · 切换应用？" else "Mochi · Switch apps?",
        if (chinese) "在本次任务中打开 $next？之前的界面信息仍在对话上下文中。"
        else "Open $next in this task? Previous screen information remains in the conversation context.",
        if (chinese) "切换" else "Switch",
    )
}

private suspend fun AppAccessibilityService.confirmAppAction(title: String, message: String, positive: String): Boolean {
    val decision = CompletableDeferred<Boolean>()
    val chinese = AppLanguage.localizedContext(this).resources.configuration.locales[0].language == "zh"
    val dialog = AlertDialog.Builder(this, android.R.style.Theme_DeviceDefault_Dialog_Alert)
        .setTitle(title)
        .setMessage(message)
        .setNegativeButton(if (chinese) "取消" else "Cancel") { _, _ -> decision.complete(false) }
        .setPositiveButton(positive) { _, _ -> decision.complete(true) }
        .setOnDismissListener { decision.complete(false) }
        .create()
    requireNotNull(dialog.window).apply {
        setType(WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY)
        addFlags(WindowManager.LayoutParams.FLAG_SECURE)
    }
    val approved = try {
        dialog.show()
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).filterTouchesWhenObscured = true
        withTimeoutOrNull(30_000) { decision.await() } == true
    } finally {
        dialog.dismiss()
    }
    delay(200) // Allow Android to restore focus before revalidating the window or resuming monitoring.
    return approved
}

@RequiresApi(34)
private suspend fun AppAccessibilityService.captureOnly(windowId: Int): ModelImageAttachment =
    withTimeoutOrNull(5_000) {
        suspendCancellableCoroutine<ModelImageAttachment?> { continuation ->
            if (!continuation.isActive) return@suspendCancellableCoroutine
            // The window-only API excludes overlays and rejects secure windows. Never fall back to display capture.
            takeScreenshotOfWindow(windowId, Dispatchers.Default.asExecutor(), object : AccessibilityService.TakeScreenshotCallback {
                override fun onSuccess(screenshot: AccessibilityService.ScreenshotResult) {
                    val image = try {
                        screenshot.hardwareBuffer.use { buffer ->
                            if (!continuation.isActive || buffer.width.toLong() * buffer.height > 10_000_000L) return@use null
                            val hardware = Bitmap.wrapHardwareBuffer(buffer, screenshot.colorSpace) ?: return@use null
                            val bitmap = try {
                                hardware.copy(Bitmap.Config.ARGB_8888, false)
                            } finally {
                                hardware.recycle()
                            } ?: return@use null
                            try {
                                val bytes = ByteArrayOutputStream()
                                if (!bitmap.compress(Bitmap.CompressFormat.JPEG, 90, bytes)) return@use null
                                ImageNormalizer.normalize(bytes.toByteArray()).image
                            } finally {
                                bitmap.recycle()
                            }
                        }
                    } catch (_: Exception) {
                        null
                    }
                    continuation.resume(image)
                }

                override fun onFailure(errorCode: Int) = continuation.resume(null)
            })
        }
    } ?: denied()

private fun denied(message: String = "App window unavailable, changed, or protected. No image was shared."): Nothing =
    throw MediaFailure(ToolErrorCode.PERMISSION_DENIED, message)
