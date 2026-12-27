package com.example.mochi_pet.platform.media

import android.app.KeyguardManager
import android.content.ActivityNotFoundException
import android.os.SystemClock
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

internal class AppTurnTargets {
    private val visited = mutableSetOf<String>()

    fun check(target: String) {
        if (target !in visited && visited.size >= 5)
            throw MediaFailure(ToolErrorCode.CONFLICT, "Five distinct apps already used. Start a new task for another app.")
    }

    fun enter(target: String) {
        check(target)
        visited += target
    }
}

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
    private val targets = AppTurnTargets()
    private var lastTarget: String? = null
    private var needsRead = false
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
        owner.ensureActive()
    }

    private fun pause() {
        paused.value = true
        needsRead = true
        service?.invalidateControls()
        render()
    }

    fun resume() {
        paused.value = false
        render()
    }

    suspend fun handoff() {
        pause()
        if (kotlinx.coroutines.withTimeoutOrNull(60_000) { awaitReady() } == null) {
            stop(true)
            owner.ensureActive()
        }
    }

    fun observed() { needsRead = false }

    fun checkDispatch() {
        owner.ensureActive()
        if (paused.value || needsRead || returning)
            throw MediaFailure(ToolErrorCode.CONFLICT, "User takeover. Read the current app before continuing; do not replay.")
    }

    suspend fun prepareLaunch(platform: AndroidMediaPlatform, access: AppAccessibilityService, next: String) {
        checkDispatch()
        targets.check(next)
        val current = lastTarget ?: return
        if (target == null && current == next) return
        if (current == next) throw MediaFailure(ToolErrorCode.CONFLICT, "App already selected. Read it instead of relaunching.")
        if (target != null && (access !== service || access.focusedPackage() != current))
            throw MediaFailure(ToolErrorCode.CONFLICT, "Foreground changed. No app opened.")
        access.invalidateControls()
        if (!withConfirmation { access.confirmSwitch(next) })
            throw MediaFailure(ToolErrorCode.PERMISSION_DENIED, "App switch not approved. Do not retry.")
        checkDispatch()
        if (target != null && access.focusedPackage() != current)
            throw MediaFailure(ToolErrorCode.CONFLICT, "Foreground changed during approval. No app opened.")
        // Keep the existing foreground-only launcher and revoke the old overlay before switching.
        if (!finish(platform)) throw MediaFailure(ToolErrorCode.CONFLICT, "Mochi did not resume. No new app opened.")
        awaitReady()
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
                throw MediaFailure(ToolErrorCode.CONFLICT, "Use app_navigate open to request an authorized switch.")
            }
            return
        }
        if (!launching) {
            if (lastTarget != null && lastTarget != packageName)
                throw MediaFailure(ToolErrorCode.CONFLICT, "Request an app switch with app_navigate open.")
            access.rootFor(packageName)
        }
        targets.check(packageName)
        val bubble = AppControlOverlay(
            access,
            onPause = ::pause,
            onResume = ::resume,
            onStop = { stop(false) },
            onReturn = { stop(false) },
            onLost = { stop(true) },
        )
        if (!bubble.show()) {
            throw MediaFailure(ToolErrorCode.PERMISSION_DENIED, "Cannot show Mochi controls. No action was taken.")
        }
        targets.enter(packageName)
        used = true
        overlay = bubble
        service = access
        target = packageName
        lastTarget = packageName
        access.avoidTarget = bubble::avoid
        access.serviceInfo = access.serviceInfo.apply { packageNames = arrayOf(packageName) }
        render()
        monitor = main.launch {
            var deadline = SystemClock.elapsedRealtime() + if (launching) 8_500 else 750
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
    selectedRoot()?.packageName?.toString()
} catch (_: SecurityException) {
    null
}

internal suspend fun requireAppTurn(): AppControlTurn =
    currentCoroutineContext()[AppControlTurn]
        ?: throw MediaFailure(ToolErrorCode.PERMISSION_DENIED, "App Control requires a local Mochi conversation.")
