package com.example.mochi_pet.platform.wake

import com.example.mochi_pet.platform.execution.MochiForegroundService

import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.res.Resources
import android.app.KeyguardManager
import android.os.PowerManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.database.ContentObserver
import android.content.pm.PackageManager
import android.provider.Settings
import android.service.voice.VoiceInteractionService
import androidx.core.content.ContextCompat
import androidx.core.content.edit
import com.example.mochi_pet.core.wake.WakeCaptureStatus
import com.example.mochi_pet.core.wake.WakeKeyword
import com.example.mochi_pet.core.wake.WakeRuntime
import com.example.mochi_pet.core.wake.WakeRuntimeEvent
import com.example.mochi_pet.core.wake.WakeRuntimeState
import com.example.mochi_pet.core.wake.reduceWakeRuntimeState
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

class AndroidWakeRuntime(
    context: Context,
) : WakeRuntime, AutoCloseable {
    private val applicationContext = context.applicationContext
    private val preferences = applicationContext.getSharedPreferences(
        WAKE_PREFERENCES_NAME,
        Context.MODE_PRIVATE,
    )
    @Volatile var acceptsMediaKeys = true
        private set
    private var externalAssistant: ComponentName? = null
    private var observingAssistant = false
    private val assistantSetting = if (Build.VERSION.SDK_INT >= 31) "voice_interaction_service" else "assistant"
    private val assistantObserver = object : ContentObserver(Handler(Looper.getMainLooper())) {
        override fun onChange(selfChange: Boolean) { externalAssistant?.let(::observeExternalAssistant) }
    }
    private val assistantPackage = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            if (!intent.getBooleanExtra(Intent.EXTRA_REPLACING, false)) {
                externalAssistant?.let(::observeExternalAssistant)
            }
        }
    }
    private val mutableState = MutableStateFlow(
        WakeRuntimeState(
            keyword = readWakeKeyword(applicationContext),
            keywordOverride = readWakeKeywordOverride(applicationContext),
        ),
    )
    private val receiver = object : BroadcastReceiver() {
        override fun onReceive(
            context: Context?,
            intent: Intent?,
        ) {
            if (intent?.action == Intent.ACTION_LOCALE_CHANGED) {
                refreshKeyword()
                return
            }
            if (intent?.action != MochiForegroundService.ACTION_STATE_CHANGED) {
                return
            }
            if (intent.getStringExtra(MochiForegroundService.EXTRA_KEYWORD) != mutableState.value.keyword.name) return
            val status = intent.getStringExtra(
                MochiForegroundService.EXTRA_STATUS,
            )?.let(WakeCaptureStatus::valueOf)
                ?: WakeCaptureStatus.ERROR
            if (!shouldBeEnabled && status != WakeCaptureStatus.DISABLED) {
                sendAction(MochiForegroundService.ACTION_STOP)
                return
            }
            if (status in setOf(WakeCaptureStatus.STARTING, WakeCaptureStatus.LISTENING) && !canCapture) {
                sendAction(MochiForegroundService.ACTION_PAUSE)
                return
            }
            val event = when (status) {
                WakeCaptureStatus.DISABLED -> WakeRuntimeEvent.Disabled
                WakeCaptureStatus.STARTING -> WakeRuntimeEvent.Starting
                WakeCaptureStatus.LISTENING -> WakeRuntimeEvent.Listening
                WakeCaptureStatus.PAUSED -> WakeRuntimeEvent.Paused(
                    triggerSource = intent.getStringExtra(
                        MochiForegroundService.EXTRA_TRIGGER_SOURCE,
                    ),
                )
                WakeCaptureStatus.ERROR -> WakeRuntimeEvent.Failed(
                    message = intent.getStringExtra(
                        MochiForegroundService.EXTRA_ERROR,
                    ) ?: "Wake capture failed",
                )
            }
            mutableState.value = reduceWakeRuntimeState(
                mutableState.value,
                event,
            )
            if (
                status == WakeCaptureStatus.PAUSED ||
                status == WakeCaptureStatus.DISABLED ||
                status == WakeCaptureStatus.ERROR
            ) {
                val callbacks = pauseCallbacks.toList()
                pauseCallbacks.clear()
                callbacks.forEach { it() }
            }
        }
    }
    private val pauseCallbacks = mutableListOf<() -> Unit>()
    @Volatile private var captureAllowed = false

    internal val canCapture: Boolean
        get() = captureAllowed && shouldBeEnabled &&
            applicationContext.getSystemService(PowerManager::class.java).isInteractive &&
            !applicationContext.getSystemService(KeyguardManager::class.java).isKeyguardLocked

    override val state: StateFlow<WakeRuntimeState> = mutableState.asStateFlow()
    override val shouldBeEnabled: Boolean
        get() = preferences.getBoolean(KEY_ENABLED, true)

    init {
        ContextCompat.registerReceiver(
            applicationContext,
            receiver,
            IntentFilter(MochiForegroundService.ACTION_STATE_CHANGED).apply {
                addAction(Intent.ACTION_LOCALE_CHANGED)
            },
            ContextCompat.RECEIVER_NOT_EXPORTED,
        )
        sendAction(MochiForegroundService.ACTION_QUERY_STATE)
        preferences.getString(KEY_EXTERNAL_ASSISTANT, null)?.let(ComponentName::unflattenFromString)
            ?.let(::observeExternalAssistant)
    }

    internal fun observeExternalAssistant(component: ComponentName) {
        val installed = applicationContext.packageManager.checkSignatures(applicationContext.packageName, component.packageName) ==
            PackageManager.SIGNATURE_MATCH
        if (externalAssistant != component || !installed) stopAssistantObservation()
        externalAssistant = component.takeIf { installed }
        preferences.edit { putString(KEY_EXTERNAL_ASSISTANT, externalAssistant?.flattenToString()) }
        if (installed && !observingAssistant) {
            applicationContext.contentResolver.registerContentObserver(Settings.Secure.getUriFor(assistantSetting), false, assistantObserver)
            ContextCompat.registerReceiver(applicationContext, assistantPackage, IntentFilter().apply {
                addAction(Intent.ACTION_PACKAGE_REMOVED)
                addAction(Intent.ACTION_PACKAGE_REPLACED)
                addDataScheme("package")
                addDataSchemeSpecificPart(component.packageName, android.os.PatternMatcher.PATTERN_LITERAL)
            }, ContextCompat.RECEIVER_NOT_EXPORTED)
            observingAssistant = true
        }
        val selected = installed && if (Build.VERSION.SDK_INT >= 31) {
            VoiceInteractionService.isActiveService(applicationContext, component)
        } else {
            Settings.Secure.getString(applicationContext.contentResolver, assistantSetting)
                ?.let(ComponentName::unflattenFromString) == component
        }
        if (acceptsMediaKeys == selected) {
            acceptsMediaKeys = !selected
            if (state.value.enabled) sendAction(MochiForegroundService.ACTION_QUERY_STATE)
        }
    }

    private fun stopAssistantObservation() {
        if (!observingAssistant) return
        applicationContext.contentResolver.unregisterContentObserver(assistantObserver)
        applicationContext.unregisterReceiver(assistantPackage)
        observingAssistant = false
    }

    override fun enable() {
        preferences.edit { putBoolean(KEY_ENABLED, true) }
        mutableState.value = reduceWakeRuntimeState(
            mutableState.value,
            if (canCapture) WakeRuntimeEvent.Starting else WakeRuntimeEvent.Paused(),
        )
        if (canCapture) sendAction(MochiForegroundService.ACTION_START, foreground = true)
    }

    override fun disable() {
        preferences.edit { putBoolean(KEY_ENABLED, false) }
        sendAction(MochiForegroundService.ACTION_STOP)
        mutableState.value = reduceWakeRuntimeState(
            mutableState.value,
            WakeRuntimeEvent.Disabled,
        )
    }

    override fun selectKeyword(keyword: WakeKeyword?) {
        if (keyword == mutableState.value.keywordOverride) return
        preferences.edit {
            if (keyword == null) remove(KEY_WAKE_KEYWORD) else putString(KEY_WAKE_KEYWORD, keyword.name)
        }
        refreshKeyword()
    }

    private fun refreshKeyword() {
        val keyword = readWakeKeyword(applicationContext)
        val changed = keyword != mutableState.value.keyword
        mutableState.value = mutableState.value.copy(
            keyword = keyword,
            keywordOverride = readWakeKeywordOverride(applicationContext),
            status = if (changed && mutableState.value.status == WakeCaptureStatus.LISTENING) {
                WakeCaptureStatus.STARTING
            } else mutableState.value.status,
        )
        if (changed && mutableState.value.enabled) sendAction(MochiForegroundService.ACTION_SET_KEYWORD)
    }

    override fun pause(onPaused: () -> Unit) {
        if (!mutableState.value.enabled) {
            onPaused()
            return
        }
        if (mutableState.value.status == WakeCaptureStatus.PAUSED) {
            sendAction(MochiForegroundService.ACTION_PAUSE)
            onPaused()
            return
        }
        pauseCallbacks += onPaused
        sendAction(MochiForegroundService.ACTION_PAUSE)
    }

    override fun setCaptureAllowed(allowed: Boolean) {
        if (captureAllowed == allowed) return
        captureAllowed = allowed
        if (allowed) resume() else pause()
    }

    override fun resume() {
        if (mutableState.value.enabled && shouldBeEnabled && canCapture) {
            sendAction(MochiForegroundService.ACTION_START, foreground = true)
        }
    }

    override fun close() {
        stopAssistantObservation()
        pauseCallbacks.clear()
        applicationContext.unregisterReceiver(receiver)
    }

    private fun sendAction(
        action: String,
        foreground: Boolean = false,
    ) {
        val intent = Intent(applicationContext, MochiForegroundService::class.java)
            .setAction(action)
        try {
            if (foreground) {
                ContextCompat.startForegroundService(applicationContext, intent)
            } else {
                applicationContext.startService(intent)
            }
        } catch (error: SecurityException) {
            mutableState.value = reduceWakeRuntimeState(
                mutableState.value,
                WakeRuntimeEvent.Failed(
                    "Android blocked wake-word microphone access",
                ),
            )
        } catch (error: IllegalStateException) {
            mutableState.value = reduceWakeRuntimeState(
                mutableState.value,
                WakeRuntimeEvent.Failed(
                    "Wake-word service cannot start in the current state",
                ),
            )
        }
    }

    private companion object {
        const val KEY_ENABLED = "enabled"
    }
}

private const val WAKE_PREFERENCES_NAME = "mochi_wake_preferences"
private const val KEY_EXTERNAL_ASSISTANT = "external_assistant"
private const val KEY_WAKE_KEYWORD = "keyword"

internal fun hasExternalVoiceEntry(context: Context): Boolean =
    context.getSharedPreferences(WAKE_PREFERENCES_NAME, Context.MODE_PRIVATE).contains(KEY_EXTERNAL_ASSISTANT)

private fun readWakeKeywordOverride(context: Context): WakeKeyword? =
    context.getSharedPreferences(WAKE_PREFERENCES_NAME, Context.MODE_PRIVATE)
        .getString(KEY_WAKE_KEYWORD, null)?.let(WakeKeyword::valueOf)

internal fun readWakeKeyword(context: Context): WakeKeyword =
    readWakeKeywordOverride(context) ?: if (Resources.getSystem().configuration.locales[0].language == "zh") {
        WakeKeyword.CHINESE
    } else {
        WakeKeyword.ENGLISH
    }
