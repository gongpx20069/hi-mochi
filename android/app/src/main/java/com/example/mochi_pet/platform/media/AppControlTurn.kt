package com.example.mochi_pet.platform.media

import android.app.KeyguardManager
import android.content.ActivityNotFoundException
import android.os.SystemClock
import android.view.accessibility.AccessibilityWindowInfo
import com.example.mochi_pet.core.agent.AgentPipelineStage
import com.example.mochi_pet.core.agent.tool.ToolErrorCode
import com.example.mochi_pet.core.media.MediaFailure
import com.example.mochi_pet.feature.home.AppControlOverlay
import com.example.mochi_pet.feature.home.ChatPipelineStage
import com.example.mochi_pet.feature.home.toUiStage
import kotlin.coroutines.AbstractCoroutineContextElement
import kotlin.coroutines.CoroutineContext
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Owned by one local queue entry, not by the Activity or a single tool call. */
internal class AppControlTurn(private val owner: Job) : AbstractCoroutineContextElement(Key) {
    companion object Key : CoroutineContext.Key<AppControlTurn>

    private val main = CoroutineScope(owner + Dispatchers.Main.immediate)
    private val paused = MutableStateFlow(false)
    private var overlay: AppControlOverlay? = null
    private var service: AppAccessibilityService? = null
    private var monitor: Job? = null
    private var stage = ChatPipelineStage.TOOL
    private var returning = false
    private var confirming = false
    private var target: String? = null
    @Volatile var used = false
        private set
    @Volatile var interrupted = false
        private set

    fun progress(value: AgentPipelineStage) {
        if (used) main.launch {
            stage = value.toUiStage()
            render()
        }
    }

    private fun render() = overlay?.update(stage, paused.value, returning)

    suspend fun awaitReady() {
        paused.first { !it }
        currentCoroutineContext().ensureActive()
    }

    suspend fun <T> withConfirmation(block: suspend () -> T): T {
        confirming = true
        return try {
            block()
        } finally {
            confirming = false
        }
    }

    private fun stop(unexpected: Boolean) {
        if (!returning && owner.isActive) {
            interrupted = unexpected
            owner.cancel()
        }
    }

    fun start(access: AppAccessibilityService, packageName: String, launching: Boolean) {
        owner.ensureActive()
        if (overlay != null) {
            if (access !== service || target != packageName || returning) {
                throw MediaFailure(ToolErrorCode.CONFLICT, "Return to Mochi before changing apps.")
            }
            return
        }
        val bubble = AppControlOverlay(
            access,
            onPause = {
                paused.value = true
                access.invalidateControls()
                render()
            },
            onResume = {
                paused.value = false
                render()
            },
            onStop = { stop(false) },
            onReturn = { stop(false) },
            onLost = { stop(true) },
        )
        if (!bubble.show()) {
            throw MediaFailure(ToolErrorCode.PERMISSION_DENIED, "Cannot show Mochi controls. No action was taken.")
        }
        used = true
        overlay = bubble
        service = access
        target = packageName
        access.avoidTarget = bubble::avoid
        access.serviceInfo = access.serviceInfo.apply { packageNames = arrayOf(packageName) }
        render()
        monitor = main.launch {
            var deadline = SystemClock.elapsedRealtime() + if (launching) 5_000 else 750
            while (isActive) {
                delay(250)
                if (AppAccessibilityService.current() !== access ||
                    access.getSystemService(KeyguardManager::class.java).isKeyguardLocked
                ) {
                    stop(true)
                    break
                }
                if (confirming || access.focusedPackage() == packageName) {
                    deadline = SystemClock.elapsedRealtime() + 750
                } else if (SystemClock.elapsedRealtime() >= deadline) {
                    stop(true)
                    break
                }
            }
        }
    }

    suspend fun finish(platform: AndroidMediaPlatform): Boolean = withContext(NonCancellable + Dispatchers.Main.immediate) {
        if (overlay == null) return@withContext platform.isResumed.value
        returning = true
        monitor?.cancel()
        try {
            paused.value = false
            render()
            service?.avoidTarget = null
            service?.invalidateControls()
            service?.takeIf { it === AppAccessibilityService.current() }?.let { access ->
                access.serviceInfo = access.serviceInfo.apply { packageNames = arrayOf(access.packageName) }
            }
            if (!platform.isResumed.value) {
                try {
                    platform.requestReturn()
                } catch (_: ActivityNotFoundException) {
                    android.util.Log.w("MochiAppUi", "return_activity_missing")
                } catch (_: SecurityException) {
                    android.util.Log.w("MochiAppUi", "return_activity_denied")
                } catch (_: MediaFailure) {
                    android.util.Log.w("MochiAppUi", "return_device_unavailable")
                }
                kotlinx.coroutines.withTimeoutOrNull(3_000) { platform.isResumed.first { it } }
            }
            if (!platform.isResumed.value) platform.notifyReturn()
            platform.isResumed.value
        } finally {
            overlay?.dismiss()
            overlay = null
            service = null
            target = null
            returning = false
        }
    }
}

internal fun AppAccessibilityService.focusedPackage(): String? = try {
    val window = windows.singleOrNull { it.isFocused && it.type == AccessibilityWindowInfo.TYPE_APPLICATION }
    val root = if (window == null) rootInActiveWindow else window.root
    root?.packageName?.toString()
} catch (_: SecurityException) {
    null
}

internal suspend fun requireAppTurn(): AppControlTurn =
    currentCoroutineContext()[AppControlTurn]
        ?: throw MediaFailure(ToolErrorCode.PERMISSION_DENIED, "App Control requires a local Mochi conversation.")
