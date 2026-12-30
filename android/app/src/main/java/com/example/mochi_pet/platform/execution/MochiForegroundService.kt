package com.example.mochi_pet.platform.execution

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ServiceInfo
import android.content.pm.PackageManager
import android.database.ContentObserver
import android.media.session.MediaSession
import android.media.session.PlaybackState
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.SystemClock
import android.os.PowerManager
import android.provider.Settings
import android.view.KeyEvent
import androidx.core.content.ContextCompat
import androidx.core.content.IntentCompat
import androidx.core.net.toUri
import com.example.mochi_extension.HeadsetContract
import com.example.mochi_pet.MainActivity
import com.example.mochi_pet.MochiApplication
import com.example.mochi_pet.R
import com.example.mochi_pet.core.settings.AppLanguage
import com.example.mochi_pet.core.wake.WakeCaptureStatus
import com.example.mochi_pet.core.tasks.ExecutionNotice
import com.example.mochi_pet.core.tasks.ExecutionStatus
import com.example.mochi_pet.platform.wake.SherpaWakeEngine
import com.example.mochi_pet.platform.wake.readWakeKeyword
import com.example.mochi_pet.platform.wake.matches
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch
import java.io.IOException
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicLong

class MochiForegroundService : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val execution by lazy { (application as MochiApplication).executionHost }
    private var foregroundStarted = false
    private var lastNotification: Pair<Boolean, ExecutionNotice?>? = null
    private var wakeLock: PowerManager.WakeLock? = null
    private var noticeUpdate: kotlinx.coroutines.Job? = null
    private var wakeDeadline: kotlinx.coroutines.Job? = null
    private var waitingForUser = false
    private var hasCommand = false
    private var hostedRunId: String? = null
    private var observedRevision: Pair<String, Long>? = null
    private val executionActive: Boolean get() = execution.sessions.notice.value?.active == true
    private val worker = Executors.newSingleThreadExecutor()
    private val commandVersion = AtomicLong()
    private val mainHandler = Handler(Looper.getMainLooper())
    private var engine: SherpaWakeEngine? = null
    private var mediaSession: MediaSession? = null
    private var observingAssistant = false
    private val extensionPackages = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            updateAssistantObservation()
            if (enabled) ensureMediaSession()
        }
    }
    private val assistantObserver = object : ContentObserver(mainHandler) {
        override fun onChange(selfChange: Boolean) {
            if (enabled) ensureMediaSession()
        }
    }
    private var enabled = false
    private var capturePaused = false
    private var lastTriggerAtMillis = 0L
    private var currentStatus = WakeCaptureStatus.DISABLED
    private var currentTriggerSource: String? = null
    private var currentError: String? = null
    private val languageChangedReceiver = object : BroadcastReceiver() {
        override fun onReceive(
            context: Context?,
            intent: Intent?,
        ) {
            if (intent?.action == Intent.ACTION_SCREEN_OFF) {
                (application as MochiApplication).wakeRuntime.setCaptureAllowed(false)
                pauseCapture()
                return
            }
            if (
                intent?.action !=
                AppLanguage.ACTION_APP_LANGUAGE_CHANGED &&
                intent?.action != Intent.ACTION_LOCALE_CHANGED
            ) {
                return
            }
            createNotificationChannel()
            createDetectedNotificationChannel()
            if (enabled || executionActive) {
                ensureForeground()
            }
            val manager = getSystemService(NotificationManager::class.java)
            if (
                manager.activeNotifications.any {
                    it.id == DETECTED_NOTIFICATION_ID
                }
            ) {
                manager.notify(
                    DETECTED_NOTIFICATION_ID,
                    buildDetectedNotification(
                        currentTriggerSource ?: "wake",
                    ),
                )
            }
        }
    }
    private val resumeAfterDetection = Runnable {
        if (enabled && currentStatus == WakeCaptureStatus.PAUSED) {
            resumeCapture()
        }
    }

    override fun onCreate() {
        super.onCreate()
        updateAssistantObservation()
        ContextCompat.registerReceiver(this, extensionPackages, IntentFilter().apply {
            addAction(Intent.ACTION_PACKAGE_ADDED)
            addAction(Intent.ACTION_PACKAGE_REMOVED)
            addAction(Intent.ACTION_PACKAGE_REPLACED)
            addDataScheme("package")
            addDataSchemeSpecificPart(HeadsetContract.PACKAGE, android.os.PatternMatcher.PATTERN_LITERAL)
        }, ContextCompat.RECEIVER_NOT_EXPORTED)
        ContextCompat.registerReceiver(
            this,
            languageChangedReceiver,
            IntentFilter(AppLanguage.ACTION_APP_LANGUAGE_CHANGED).apply {
                addAction(Intent.ACTION_LOCALE_CHANGED)
                addAction(Intent.ACTION_SCREEN_OFF)
            },
            ContextCompat.RECEIVER_NOT_EXPORTED,
        )
        engine = SherpaWakeEngine(
            context = applicationContext,
            onWakeDetected = { keyword ->
                mainHandler.post {
                    if (readWakeKeyword(applicationContext).matches(keyword)) {
                        handleVoiceTrigger("wake:$keyword")
                    }
                }
            },
            onFailure = { message ->
                mainHandler.post {
                    publishState(WakeCaptureStatus.ERROR, error = message)
                }
            },
        )
        scope.launch {
            combine(execution.sessions.notice, execution.companion,
                (application as MochiApplication).agentBrowserRuntime.assistance.request) { notice, companion, request ->
                Triple(notice, companion, request != null)
            }.collect { (notice, companion, waiting) ->
                waitingForUser = waiting
                updateExecutionProtection(notice, waiting)
                if (!hasCommand) return@collect
                val key = companion to notice?.copy(revision = 0, step = if (waiting) "waiting" else notice.step)
                if (key != lastNotification) {
                    lastNotification = key
                    noticeUpdate?.cancel()
                    noticeUpdate = scope.launch {
                        if (notice?.active == true && notice.step.isNotEmpty()) delay(250)
                        refreshForeground()
                    }
                }
            }
        }
    }

    override fun onStartCommand(
        intent: Intent?,
        flags: Int,
        startId: Int,
    ): Int {
        hasCommand = true
        when (intent?.action ?: ACTION_START) {
            ACTION_EXECUTION_START -> {
                hostedRunId = execution.sessions.notice.value?.takeIf { it.active }?.id
                try {
                    if (!getSystemService(NotificationManager::class.java).areNotificationsEnabled()) {
                        android.util.Log.w("MochiExecution", "Execution notification disabled; use conversation controls")
                    }
                    ensureForeground(forceDataSync = true)
                    execution.sessions.notice.value?.takeIf { it.active }?.let {
                        execution.sessions.acknowledge(it.id)
                    }
                    refreshForeground()
                } catch (error: SecurityException) {
                    interruptExecution(getString(R.string.agent_execution_blocked))
                } catch (error: IllegalStateException) {
                    interruptExecution(getString(R.string.agent_execution_blocked))
                }
            }
            ACTION_EXECUTION_STOP -> {
                intent?.getStringExtra(EXTRA_RUN_ID)?.let { execution.sessions.stop(it) }
                refreshForeground()
            }
            ACTION_STOP -> stopWakeService()
            ACTION_PAUSE -> pauseCapture()
            ACTION_RESUME -> resumeCapture()
            ACTION_QUERY_STATE -> {
                publishState(
                    currentStatus,
                    triggerSource = currentTriggerSource,
                    error = currentError,
                )
                if (!enabled && !executionActive) {
                    stopSelf()
                }
            }
            ACTION_SET_KEYWORD -> {
                val restart = enabled && !capturePaused
                val version = commandVersion.incrementAndGet()
                worker.execute {
                    engine?.stop()
                    mainHandler.post {
                        if (version == commandVersion.get()) {
                            if (restart) startCapture() else {
                                publishState(if (enabled) WakeCaptureStatus.PAUSED else WakeCaptureStatus.DISABLED)
                                refreshForeground()
                            }
                        }
                    }
                }
            }
            ACTION_MEDIA_TRIGGER -> {
                val keepRunning = enabled
                if (!ensureForegroundSafely()) {
                    return START_NOT_STICKY
                }
                handleVoiceTrigger("media_button")
                if (!keepRunning && !executionActive) {
                    removeForeground()
                    stopSelf()
                }
            }
            else -> startCapture()
        }
        return START_NOT_STICKY
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onDestroy() {
        hostedRunId?.let { execution.sessions.stop(it, getString(R.string.agent_execution_interrupted)) }
        scope.cancel()
        releaseExecutionProtection()
        commandVersion.incrementAndGet()
        mainHandler.removeCallbacks(resumeAfterDetection)
        unregisterReceiver(languageChangedReceiver)
        unregisterReceiver(extensionPackages)
        if (observingAssistant) contentResolver.unregisterContentObserver(assistantObserver)
        engine?.close()
        engine = null
        mediaSession?.release()
        mediaSession = null
        worker.shutdownNow()
        removeForeground()
        super.onDestroy()
    }

    private fun startCapture() {
        mainHandler.removeCallbacks(resumeAfterDetection)
        enabled = true
        capturePaused = false
        if (!ensureForegroundSafely()) {
            return
        }
        if (!(application as MochiApplication).wakeRuntime.canCapture) {
            pauseCapture()
            return
        }
        val version = commandVersion.incrementAndGet()
        publishState(WakeCaptureStatus.STARTING)
        worker.execute {
            try {
                val currentEngine = checkNotNull(engine)
                currentEngine.initialize()
                if (version != commandVersion.get() || !enabled ||
                    !(application as MochiApplication).wakeRuntime.canCapture
                ) {
                    return@execute
                }
                currentEngine.start()
                publishState(WakeCaptureStatus.LISTENING)
            } catch (error: IOException) {
                publishState(
                    WakeCaptureStatus.ERROR,
                    error = "Wake model installation failed",
                )
            } catch (error: IllegalStateException) {
                publishState(
                    WakeCaptureStatus.ERROR,
                    error = error.message ?: "Wake capture failed",
                )
            } catch (error: RuntimeException) {
                publishState(
                    WakeCaptureStatus.ERROR,
                    error = "Wake engine failed to start",
                )
            } catch (error: LinkageError) {
                publishState(
                    WakeCaptureStatus.ERROR,
                    error = "Wake native library is unavailable",
                )
            }
        }
    }

    private fun pauseCapture(triggerSource: String? = null) {
        mainHandler.removeCallbacks(resumeAfterDetection)
        if (!enabled) {
            publishState(WakeCaptureStatus.DISABLED)
            triggerSource?.let(::notifyVoiceTrigger)
            return
        }
        capturePaused = true
        val version = commandVersion.incrementAndGet()
        worker.execute {
            engine?.stop()
            if (version != commandVersion.get()) return@execute
            publishState(
                WakeCaptureStatus.PAUSED,
                triggerSource = triggerSource,
            )
            triggerSource?.let { source ->
                mainHandler.post {
                    if (version == commandVersion.get()) notifyVoiceTrigger(source)
                }
            }
        }
    }

    private fun resumeCapture() {
        if (enabled) {
            startCapture()
        }
    }

    private fun stopWakeService() {
        mainHandler.removeCallbacks(resumeAfterDetection)
        enabled = false
        capturePaused = false
        commandVersion.incrementAndGet()
        worker.execute { engine?.stop() }
        publishState(WakeCaptureStatus.DISABLED)
        mediaSession?.isActive = false
        refreshForeground()
    }

    private fun handleVoiceTrigger(source: String) {
        if (source.startsWith("wake:") && !(application as MochiApplication).wakeRuntime.canCapture) return
        val now = SystemClock.elapsedRealtime()
        if (
            lastTriggerAtMillis > 0 &&
            now - lastTriggerAtMillis < TRIGGER_DEBOUNCE_MILLIS
        ) {
            return
        }
        lastTriggerAtMillis = now
        pauseCapture(source)
    }

    private fun notifyVoiceTrigger(source: String) {
        if (source.startsWith("wake:") && !(application as MochiApplication).wakeRuntime.canCapture) return
        getSystemService(NotificationManager::class.java).notify(
            DETECTED_NOTIFICATION_ID,
            buildDetectedNotification(source),
        )
        sendBroadcast(
            Intent(ACTION_VOICE_TRIGGERED)
                .setPackage(packageName)
                .putExtra(EXTRA_TRIGGER_SOURCE, source),
        )
        mainHandler.postDelayed(
            resumeAfterDetection,
            DETECTION_PAUSE_TIMEOUT_MILLIS,
        )
        if (source.startsWith("media_")) {
            try {
                openVoicePendingIntent(source).send()
            } catch (error: PendingIntent.CanceledException) {
                publishState(
                    WakeCaptureStatus.ERROR,
                    error = "Voice trigger could not open Mochi",
                )
            }
        }
    }

    private fun ensureForeground(forceMicrophone: Boolean = false, forceDataSync: Boolean = false) {
        createNotificationChannel()
        if (enabled) ensureMediaSession()
        val microphone = forceMicrophone || (enabled && execution.companion.value)
        val dataSync = executionActive || forceDataSync
        val notification = if (execution.companion.value) buildNotification()
            else buildExecutionNotification(execution.sessions.notice.value)
        if (!microphone && !dataSync) return
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val types = (if (microphone && Build.VERSION.SDK_INT >= Build.VERSION_CODES.R)
                ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE else 0) or
                (if (dataSync) ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC else 0)
            startForeground(NOTIFICATION_ID, notification, types)
        } else {
            startForeground(NOTIFICATION_ID, notification)
        }
        foregroundStarted = true
    }

    private fun ensureForegroundSafely(): Boolean {
        if (
            ContextCompat.checkSelfPermission(
                this,
                Manifest.permission.RECORD_AUDIO,
            ) != PackageManager.PERMISSION_GRANTED
        ) {
            enabled = false
            publishState(
                WakeCaptureStatus.ERROR,
                error = "Microphone permission is required for wake word",
            )
            refreshForeground()
            return false
        }
        return try {
            ensureForeground(forceMicrophone = true)
            true
        } catch (error: SecurityException) {
            enabled = false
            publishState(
                WakeCaptureStatus.ERROR,
                error = "Android blocked background microphone access",
            )
            refreshForeground()
            false
        }
    }

    private fun createNotificationChannel() {
        val localizedContext = AppLanguage.localizedContext(this)
        val channel = NotificationChannel(
            CHANNEL_ID,
            localizedContext.getString(
                R.string.wake_notification_channel,
            ),
            NotificationManager.IMPORTANCE_LOW,
        )
        getSystemService(NotificationManager::class.java)
            .createNotificationChannel(channel)
    }

    private fun buildNotification(): Notification {
        val localizedContext = AppLanguage.localizedContext(this)
        val openApp = PendingIntent.getActivity(
            this,
            0,
            Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val talk = PendingIntent.getService(
            this,
            1,
            Intent(this, MochiForegroundService::class.java)
                .setAction(ACTION_MEDIA_TRIGGER),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val stop = PendingIntent.getService(
            this,
            2,
            Intent(this, MochiForegroundService::class.java)
                .setAction(ACTION_STOP),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        return Notification.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.mipmap.ic_launcher)
            .setContentTitle(
                localizedContext.getString(
                    R.string.wake_notification_title,
                ),
            )
            .setContentText(
                localizedContext.getString(
                    R.string.wake_notification_text,
                    readWakeKeyword(applicationContext).phrase,
                ),
            )
            .setContentIntent(openApp)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setCategory(Notification.CATEGORY_SERVICE)
            .setVisibility(Notification.VISIBILITY_PUBLIC)
            .addAction(
                Notification.Action.Builder(
                    null,
                    localizedContext.getString(
                        R.string.wake_notification_talk,
                    ),
                    talk,
                ).build(),
            )
            .addAction(
                Notification.Action.Builder(
                    null,
                    localizedContext.getString(
                        R.string.wake_notification_stop,
                    ),
                    stop,
                ).build(),
            )
            .build()
    }

    private fun buildDetectedNotification(source: String): Notification {
        val localizedContext = AppLanguage.localizedContext(this)
        createDetectedNotificationChannel()
        return Notification.Builder(this, DETECTED_CHANNEL_ID)
            .setSmallIcon(R.mipmap.ic_launcher)
            .setContentTitle(
                localizedContext.getString(
                    R.string.wake_detected_title,
                ),
            )
            .setContentText(
                localizedContext.getString(
                    R.string.wake_detected_text,
                ),
            )
            .setContentIntent(openVoicePendingIntent(source))
            .setAutoCancel(true)
            .setCategory(Notification.CATEGORY_REMINDER)
            .setVisibility(Notification.VISIBILITY_PUBLIC)
            .build()
    }

    private fun createDetectedNotificationChannel() {
        val localizedContext = AppLanguage.localizedContext(this)
        val channel = NotificationChannel(
            DETECTED_CHANNEL_ID,
            localizedContext.getString(
                R.string.wake_detected_channel,
            ),
            NotificationManager.IMPORTANCE_HIGH,
        )
        getSystemService(NotificationManager::class.java)
            .createNotificationChannel(channel)
    }

    private fun openVoicePendingIntent(source: String): PendingIntent =
        PendingIntent.getActivity(
            this,
            4,
            Intent(this, MainActivity::class.java)
                .setAction(ACTION_OPEN_VOICE)
                .putExtra(EXTRA_TRIGGER_SOURCE, source)
                .addFlags(
                    Intent.FLAG_ACTIVITY_CLEAR_TOP or
                        Intent.FLAG_ACTIVITY_SINGLE_TOP,
                ),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )

    private fun updateAssistantObservation() {
        val installed = HeadsetContract.trusted(this)
        if (installed == observingAssistant) return
        if (installed) {
            val setting = if (Build.VERSION.SDK_INT >= 31) "voice_interaction_service" else "assistant"
            contentResolver.registerContentObserver(Settings.Secure.getUriFor(setting), false, assistantObserver)
        } else contentResolver.unregisterContentObserver(assistantObserver)
        observingAssistant = installed
    }

    private fun ensureMediaSession() {
        if (observingAssistant && HeadsetContract.selected(this)) {
            mediaSession?.release()
            mediaSession = null
            return
        }
        if (mediaSession != null) {
            mediaSession?.isActive = true
            return
        }
        mediaSession = MediaSession(this, "MochiVoiceSession").apply {
            setCallback(
                object : MediaSession.Callback() {
                    override fun onMediaButtonEvent(
                        mediaButtonIntent: Intent,
                    ): Boolean {
                        val event = IntentCompat.getParcelableExtra(
                            mediaButtonIntent,
                            Intent.EXTRA_KEY_EVENT,
                            KeyEvent::class.java,
                        ) ?: return false
                        return handleMediaKey(event)
                    }

                    override fun onPlay() {
                        handleVoiceTrigger("media_session_play")
                    }

                    override fun onPause() {
                        handleVoiceTrigger("media_session_pause")
                    }
                },
                mainHandler,
            )
            setPlaybackState(
                PlaybackState.Builder()
                    .setActions(
                        PlaybackState.ACTION_PLAY or
                            PlaybackState.ACTION_PAUSE or
                            PlaybackState.ACTION_PLAY_PAUSE,
                    )
                    .setState(PlaybackState.STATE_PAUSED, 0L, 0f)
                    .build(),
            )
            isActive = true
        }
    }

    private fun handleMediaKey(event: KeyEvent): Boolean {
        if (
            event.action != KeyEvent.ACTION_DOWN ||
            event.repeatCount != 0 ||
            event.keyCode !in WAKE_MEDIA_KEYS
        ) {
            return false
        }
        handleVoiceTrigger("media_session:${event.keyCode}")
        return true
    }

    private fun publishState(
        status: WakeCaptureStatus,
        triggerSource: String? = null,
        error: String? = null,
    ) {
        sendBroadcast(
            Intent(ACTION_STATE_CHANGED)
                .setPackage(packageName)
                .putExtra(EXTRA_STATUS, status.name)
                .putExtra(EXTRA_TRIGGER_SOURCE, triggerSource)
                .putExtra(EXTRA_ERROR, error)
                .putExtra(EXTRA_KEYWORD, readWakeKeyword(applicationContext).name),
        )
        currentStatus = status
        currentTriggerSource = triggerSource ?: currentTriggerSource
        currentError = error
    }

    private fun removeForeground() {
        if (foregroundStarted) stopForeground(STOP_FOREGROUND_REMOVE)
        foregroundStarted = false
    }

    private fun refreshForeground() {
        if (executionActive || (enabled && execution.companion.value)) {
            try {
                ensureForeground()
            } catch (error: SecurityException) {
                interruptExecution(getString(R.string.agent_execution_blocked))
            } catch (error: IllegalStateException) {
                interruptExecution(getString(R.string.agent_execution_blocked))
            }
        } else {
            val notice = execution.sessions.notice.value
            removeForeground()
            if (!execution.companion.value && notice != null) {
                getSystemService(NotificationManager::class.java).notify(NOTIFICATION_ID, buildExecutionNotification(notice))
            }
            if (!enabled || !execution.companion.value) stopSelf()
        }
    }

    private fun updateExecutionProtection(notice: ExecutionNotice?, waiting: Boolean) {
        if (notice?.active != true || waiting) {
            releaseExecutionProtection()
            return
        }
        val revision = notice.id to notice.revision
        if (observedRevision == revision) return
        observedRevision = revision
        val lock = wakeLock ?: getSystemService(PowerManager::class.java)
            .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "Mochi:AgentExecution")
            .apply { setReferenceCounted(false) }.also { wakeLock = it }
        lock.acquire(EXECUTION_IDLE_LIMIT_MILLIS)
        wakeDeadline?.cancel()
        wakeDeadline = scope.launch {
            delay(EXECUTION_IDLE_LIMIT_MILLIS)
            execution.sessions.stop(notice.id, getString(R.string.agent_execution_stalled))
            releaseExecutionProtection()
        }
    }

    private fun releaseExecutionProtection() {
        wakeDeadline?.cancel()
        wakeDeadline = null
        wakeLock?.let { if (it.isHeld) it.release() }
        observedRevision = null
    }

    private fun interruptExecution(reason: String) {
        hostedRunId?.let { execution.sessions.stop(it, reason) }
        releaseExecutionProtection()
        android.util.Log.w("MochiExecution", reason)
        removeForeground()
        stopSelf()
    }

    override fun onTimeout(startId: Int, fgsType: Int) {
        interruptExecution(getString(R.string.agent_execution_interrupted))
    }

    private fun buildExecutionNotification(notice: ExecutionNotice?): Notification {
        val context = AppLanguage.localizedContext(this)
        val title = context.getString(when (notice?.status) {
            ExecutionStatus.COMPLETED -> R.string.agent_notification_complete
            ExecutionStatus.FAILED -> R.string.agent_notification_failed
            ExecutionStatus.CANCELLED -> R.string.agent_notification_cancelled
            else -> R.string.agent_notification_running
        })
        val text = if (notice?.status == ExecutionStatus.COMPLETED) notice.preview
            else if (notice?.active == true) {
                if (waitingForUser) context.getString(R.string.agent_notification_waiting)
                else notice.step.ifBlank { context.getString(R.string.agent_notification_starting) }
            } else ""
        val open = PendingIntent.getActivity(this, 5,
            Intent(this, MainActivity::class.java).setAction(ACTION_OPEN_CONVERSATION),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        val public = Notification.Builder(this, CHANNEL_ID).setSmallIcon(R.mipmap.ic_launcher)
            .setContentTitle(title).setContentIntent(open).build()
        val builder = Notification.Builder(this, CHANNEL_ID).setSmallIcon(R.mipmap.ic_launcher)
            .setContentTitle(title).setContentText(text).setContentIntent(open)
            .setStyle(Notification.BigTextStyle().bigText(text))
            .setOnlyAlertOnce(true).setOngoing(notice?.active == true).setAutoCancel(notice?.active != true)
            .setVisibility(Notification.VISIBILITY_PRIVATE).setPublicVersion(public)
        if (notice?.active == true) {
            val stop = PendingIntent.getService(this, 6,
                Intent(this, MochiForegroundService::class.java).setAction(ACTION_EXECUTION_STOP)
                    .setData("mochi-execution:${notice.id}".toUri()).putExtra(EXTRA_RUN_ID, notice.id),
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
            builder.addAction(Notification.Action.Builder(null, context.getString(R.string.agent_notification_stop), stop).build())
        }
        return builder.build()
    }

    companion object {
        const val ACTION_EXECUTION_START = "com.example.mochi_pet.action.START_EXECUTION"
        const val ACTION_EXECUTION_STOP = "com.example.mochi_pet.action.STOP_EXECUTION"
        const val ACTION_OPEN_CONVERSATION = "com.example.mochi_pet.action.OPEN_CONVERSATION"
        private const val EXTRA_RUN_ID = "execution_run_id"
        private const val EXECUTION_IDLE_LIMIT_MILLIS = 120_000L
        const val ACTION_START =
            "com.example.mochi_pet.action.START_WAKE_CAPTURE"
        const val ACTION_STOP =
            "com.example.mochi_pet.action.STOP_WAKE_CAPTURE"
        const val ACTION_PAUSE =
            "com.example.mochi_pet.action.PAUSE_WAKE_CAPTURE"
        const val ACTION_RESUME =
            "com.example.mochi_pet.action.RESUME_WAKE_CAPTURE"
        const val ACTION_MEDIA_TRIGGER =
            "com.example.mochi_pet.action.MEDIA_VOICE_TRIGGER"
        const val ACTION_QUERY_STATE =
            "com.example.mochi_pet.action.QUERY_WAKE_STATE"
        const val ACTION_SET_KEYWORD =
            "com.example.mochi_pet.action.SET_WAKE_KEYWORD"
        const val ACTION_STATE_CHANGED =
            "com.example.mochi_pet.action.WAKE_STATE_CHANGED"
        const val ACTION_VOICE_TRIGGERED =
            "com.example.mochi_pet.action.VOICE_TRIGGERED"
        const val ACTION_OPEN_VOICE =
            "com.example.mochi_pet.action.OPEN_VOICE"
        const val EXTRA_STATUS = "wake_status"
        const val EXTRA_KEYWORD = "wake_keyword"
        const val EXTRA_TRIGGER_SOURCE = "wake_trigger_source"
        const val EXTRA_ERROR = "wake_error"

        private const val CHANNEL_ID = "mochi_wake_capture"
        private const val DETECTED_CHANNEL_ID = "mochi_wake_detected"
        private const val NOTIFICATION_ID = 1002
        const val DETECTED_NOTIFICATION_ID = 1003
        private const val TRIGGER_DEBOUNCE_MILLIS = 2_500L
        private const val DETECTION_PAUSE_TIMEOUT_MILLIS = 30_000L
        private val WAKE_MEDIA_KEYS = setOf(
            KeyEvent.KEYCODE_HEADSETHOOK,
            KeyEvent.KEYCODE_MEDIA_PLAY,
            KeyEvent.KEYCODE_MEDIA_PAUSE,
            KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE,
        )
    }
}
