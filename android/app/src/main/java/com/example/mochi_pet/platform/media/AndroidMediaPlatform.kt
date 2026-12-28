package com.example.mochi_pet.platform.media

import android.app.Activity
import android.app.KeyguardManager
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.SearchManager
import android.content.ActivityNotFoundException
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.media.AudioManager
import android.media.MediaMetadata
import android.media.session.MediaController
import android.media.session.MediaSession
import android.media.session.MediaSessionManager
import android.media.session.PlaybackState
import android.os.Build
import android.os.SystemClock
import android.provider.Settings
import android.provider.MediaStore
import android.service.notification.NotificationListenerService
import com.example.mochi_pet.MainActivity
import com.example.mochi_pet.R
import com.example.mochi_pet.core.agent.tool.ToolErrorCode
import com.example.mochi_pet.core.media.MediaAction
import com.example.mochi_pet.core.apps.AppUiAction
import com.example.mochi_pet.core.apps.AppUiSnapshot
import com.example.mochi_pet.core.apps.AppPlatform
import com.example.mochi_pet.core.apps.AppInfo
import com.example.mochi_pet.core.apps.AppCatalog
import com.example.mochi_pet.core.media.MediaFailure
import com.example.mochi_pet.core.media.MediaPlatform
import com.example.mochi_pet.core.media.MediaPlayerInfo
import com.example.mochi_pet.core.media.MediaSearchRoute
import com.example.mochi_pet.core.media.MediaSessionInfo
import com.example.mochi_pet.core.media.MediaSnapshot
import com.example.mochi_pet.core.media.MediaVolume
import java.util.UUID
import java.lang.ref.WeakReference
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext

// Authorization bridge only: never inspect, persist, or forward notification contents.
class MediaSessionAccessService : NotificationListenerService()

private const val RETURN_NOTIFICATION = 4217

internal suspend fun readUntilPopulated(
    refresh: () -> Unit,
    read: suspend () -> AppUiSnapshot,
): AppUiSnapshot {
    var page = read()
    for (wait in listOf(200L, 400L, 800L)) {
        if (page.elements.isNotEmpty()) break
        delay(wait)
        refresh()
        page = read()
    }
    return page
}

private fun AppAccessibilityService.refreshTree() {
    if (Build.VERSION.SDK_INT >= 33) clearCache()
}

fun mediaNotificationAccessGranted(context: Context): Boolean {
    val component = ComponentName(context, MediaSessionAccessService::class.java)
    return if (Build.VERSION.SDK_INT >= 27) {
        context.getSystemService(NotificationManager::class.java).isNotificationListenerAccessGranted(component)
    } else {
        Settings.Secure.getString(context.contentResolver, "enabled_notification_listeners")
            .orEmpty().split(':').any { ComponentName.unflattenFromString(it) == component }
    }
}

class AndroidMediaPlatform(
    context: Context,
    private val readingEnabled: suspend () -> Boolean = { true },
    private val allowedPackages: suspend () -> Set<String> = { DEFAULT_MUSIC_APPS },
) : MediaPlatform, AppPlatform {
    private val application = context.applicationContext
    private val manager = application.getSystemService(MediaSessionManager::class.java)
    private val audio = application.getSystemService(AudioManager::class.java)
    private val ids = mutableMapOf<MediaSession.Token, String>()
    private val playerIds = mutableMapOf<String, String>()
    private var resumedActivity: WeakReference<Activity>? = null
    private val resumed = MutableStateFlow(false)
    internal val isResumed = resumed.asStateFlow()

    fun onActivityResumed(activity: Activity) {
        resumedActivity = WeakReference(activity)
        resumed.value = true
        application.getSystemService(NotificationManager::class.java).cancel(RETURN_NOTIFICATION)
    }

    fun onActivityPaused(activity: Activity) {
        if (resumedActivity?.get() === activity) {
            resumedActivity = null
            resumed.value = false
        }
    }

    override suspend fun read(): MediaSnapshot = withContext(Dispatchers.Main.immediate) {
        var access = mediaNotificationAccessGranted(application)
        val controllers = if (access) {
            try {
                controllers()
            } catch (_: SecurityException) {
                // A revoked or not-yet-bound listener must not block local volume.
                access = false
                emptyList()
            }
        } else emptyList()
        ids.keys.retainAll(controllers.map { it.sessionToken }.toSet())
        val players = discoverPlayers(controllers)
        MediaSnapshot(
            notificationAccess = access,
            sessions = controllers.take(32).map { controller ->
                controller.info(ids.getOrPut(controller.sessionToken) { UUID.randomUUID().toString() })
            },
            volume = MediaVolume(
                current = audio.getStreamVolume(AudioManager.STREAM_MUSIC),
                minimum = if (Build.VERSION.SDK_INT >= 28) audio.getStreamMinVolume(AudioManager.STREAM_MUSIC) else 0,
                maximum = audio.getStreamMaxVolume(AudioManager.STREAM_MUSIC),
                muted = audio.isStreamMute(AudioManager.STREAM_MUSIC),
                fixed = audio.isVolumeFixed,
            ),
            sessionsTruncated = controllers.size > 32,
            players = players.take(32),
            playersTruncated = players.size > 32,
        )
    }

    override suspend fun apps(): AppCatalog = withContext(Dispatchers.Main.immediate) {
        AppCatalog(discoverApps(),
            appAssistanceGranted(application), AppAccessibilityService.current() != null)
    }

    private suspend fun requireAppPackage(id: String): String {
        val name = playerIds.entries.firstOrNull { it.value == id }?.key
            ?: throw MediaFailure(ToolErrorCode.NOT_FOUND, "App unavailable. Use app_read again.")
        if (name !in allowedPackages() || !appCanBeSelected(application, name)) {
            throw MediaFailure(ToolErrorCode.PERMISSION_DENIED, "App access was removed. No further action was taken.")
        }
        val enabled = try {
            application.packageManager.getApplicationInfo(name, 0).enabled
        } catch (_: PackageManager.NameNotFoundException) {
            false
        }
        if (!enabled) throw MediaFailure(ToolErrorCode.NOT_FOUND, "App unavailable. Use app_read again.")
        return name
    }

    override suspend fun open(appId: String, checkActive: suspend () -> Unit): Unit = withContext(Dispatchers.Main.immediate) {
        val packageName = requireAppPackage(appId)
        val intent = application.packageManager.getLaunchIntentForPackage(packageName)
            ?: throw MediaFailure(ToolErrorCode.NOT_FOUND, "The app's launch entry is no longer available.")
        val turn = requireAppTurn()
        val service = AppAccessibilityService.current()
            ?: throw MediaFailure(ToolErrorCode.PERMISSION_DENIED, "Enable App assistance before opening an app.")
        turn.awaitReady()
        checkActive()
        turn.prepareLaunch(this@AndroidMediaPlatform, service, packageName)
        checkActive()
        if (requireAppPackage(appId) != packageName || AppAccessibilityService.current() !== service)
            throw MediaFailure(ToolErrorCode.CONFLICT, "App or accessibility changed during switch.")
        turn.checkDispatch()
        turn.start(service, packageName, launching = true)
        try {
            launch(intent)
        } catch (error: MediaFailure) {
            turn.finish(this@AndroidMediaPlatform)
            throw error
        }
    }

    override suspend fun observeOpenedApp(
        appId: String, owner: String, checkActive: suspend () -> Unit,
    ): AppUiSnapshot? = withContext(Dispatchers.Main.immediate) {
        val packageName = requireAppPackage(appId)
        val service = AppAccessibilityService.current() ?: return@withContext null
        observeAfterAction(service, packageName, owner, checkActive, launching = true)
    }

    override suspend fun captureApp(
        appId: String, provider: String, checkActive: suspend () -> Unit,
    ) = withContext(Dispatchers.Main.immediate) {
        val turn = requireAppTurn()
        val packageName = requireAppPackage(appId)
        val service = AppAccessibilityService.current()
            ?: throw MediaFailure(ToolErrorCode.PERMISSION_DENIED, "App assistance disconnected.")
        turn.awaitReady()
        turn.withConfirmation {
            service.captureAppWindow(packageName, provider) {
                turn.awaitReady()
                checkActive()
            }
        }
    }

    override suspend fun playFromSearch(
        playerId: String,
        sessionId: String?,
        title: String,
        artist: String?,
        checkActive: suspend () -> Unit,
    ): MediaSearchRoute = withContext(Dispatchers.Main.immediate) {
        checkActive()
        val player = requirePlayer(playerId)
        if (!mediaNotificationAccessGranted(application)) {
            throw MediaFailure(ToolErrorCode.PERMISSION_DENIED, "Grant notification access in Tools > Media Control.")
        }
        val intent = searchIntent(player.packageName).apply {
            putExtra(MediaStore.EXTRA_MEDIA_FOCUS, "vnd.android.cursor.item/audio")
            putExtra(MediaStore.EXTRA_MEDIA_TITLE, title)
            if (artist != null) putExtra(MediaStore.EXTRA_MEDIA_ARTIST, artist)
            putExtra(SearchManager.QUERY, listOfNotNull(title, artist).joinToString(" "))
        }
        if (sessionId != null) {
            val controller = controllers().firstOrNull {
                ids[it.sessionToken] == sessionId && it.packageName == player.packageName
            } ?: throw MediaFailure(ToolErrorCode.NOT_FOUND, "The selected search session expired. No request was sent.")
            if ((controller.playbackState?.actions ?: 0L) and PlaybackState.ACTION_PLAY_FROM_SEARCH == 0L) {
                throw MediaFailure(ToolErrorCode.CONFLICT, "The selected session no longer supports song requests.")
            }
            checkActive()
            controller.transportControls.playFromSearch(intent.getStringExtra(SearchManager.QUERY), intent.extras)
            MediaSearchRoute.SESSION
        } else {
            if (!supportsSearchIntent(player.packageName)) {
                throw MediaFailure(ToolErrorCode.CONFLICT, "This player no longer exposes a standard search-and-play entry.")
            }
            checkActive()
            launch(intent)
            MediaSearchRoute.INTENT
        }
    }

    override suspend fun appUi(
        appId: String, action: AppUiAction, ref: String?, text: String?, owner: String,
        checkActive: suspend () -> Unit,
    ): AppUiSnapshot? = withContext(Dispatchers.Main.immediate) {
        val turn = requireAppTurn()
        turn.awaitReady()
        checkActive()
        val packageName = requireAppPackage(appId)
        val service = AppAccessibilityService.current()
            ?: throw MediaFailure(ToolErrorCode.PERMISSION_DENIED, "App assistance is not connected. Check App Control accessibility access and reopen Mochi.")
        checkActive()
        if (action != AppUiAction.RETURN) {
            if (action == AppUiAction.DIAGNOSE &&
                application.applicationInfo.flags and android.content.pm.ApplicationInfo.FLAG_DEBUGGABLE == 0)
                throw MediaFailure(ToolErrorCode.PERMISSION_DENIED, "Window diagnostics require a Dev build.")
            if (action == AppUiAction.HANDOFF) service.rootFor(packageName)
            turn.start(service, packageName, launching = false)
        }
        turn.awaitReady()
        if (action == AppUiAction.HANDOFF) turn.handoff()
        if (action == AppUiAction.READ || action == AppUiAction.DIAGNOSE || action == AppUiAction.HANDOFF) {
            return@withContext observeScreen(service, packageName, owner, checkActive, action == AppUiAction.DIAGNOSE)
        }
        if (action != AppUiAction.RETURN) turn.checkDispatch()
        val snapshot = service.execute(packageName, action, ref, text, owner)
        if (action == AppUiAction.RETURN || !readingEnabled()) return@withContext snapshot
        val observed = observeAfterAction(service, packageName, owner, checkActive)
        if (action == AppUiAction.INPUT && (observed == null || !service.verifyInput(owner))) {
            service.invalidateControls()
            throw MediaFailure(ToolErrorCode.CONFLICT, "Input dispatched but not confirmed in the same editor. Inspect before continuing; do not repeat.")
        }
        observed
    }

    private suspend fun observeScreen(
        service: AppAccessibilityService, packageName: String, owner: String, checkActive: suspend () -> Unit,
        diagnose: Boolean = false,
    ): AppUiSnapshot {
        val turn = requireAppTurn()
        val trace = if (diagnose) AppWindowTrace() else null
        val start = SystemClock.elapsedRealtime()
        val result = readUntilPopulated(service::refreshTree) {
            turn.awaitReady()
            checkActive()
            if (!readingEnabled() || packageName !in allowedPackages())
                throw MediaFailure(ToolErrorCode.PERMISSION_DENIED, "App reading access changed.")
            turn.awaitReady()
            val root = service.rootFor(packageName)
            val page = service.snapshot(root, packageName, owner)
            trace?.record(service, packageName, root, SystemClock.elapsedRealtime() - start, page.emptyReason)
            page
        }
        if (diagnose) service.invalidateControls() else turn.observed()
        return if (trace == null) result else result.copy(diagnostics = trace.result())
    }

    private suspend fun observeAfterAction(
        service: AppAccessibilityService, packageName: String, owner: String,
        checkActive: suspend () -> Unit, launching: Boolean = false,
    ): AppUiSnapshot? {
        val start = SystemClock.elapsedRealtime()
        val turn = requireAppTurn()
        // Leave time to report a missing window before the launch watchdog cancels the turn.
        var stableSince = 0L
        var lastWindow: Int? = null
        while (SystemClock.elapsedRealtime() - start < (if (launching) 8_000 else 3_000)) {
            delay(100)
            turn.awaitReady()
            val now = SystemClock.elapsedRealtime()
            val root = service.selectedRoot()
            if (root == null || root.packageName?.toString() != packageName) {
                lastWindow = null
                continue
            }
            if (root.windowId != lastWindow) {
                lastWindow = root.windowId
                stableSince = now
                continue
            }
            // Bound noisy content events (timers, progress bars) without ignoring a window change.
            if (now - stableSince < 900 && now - maxOf(stableSince, service.lastChangeAt) < 250) continue
            return try {
                observeScreen(service, packageName, owner, checkActive)
            } catch (failure: MediaFailure) {
                throw MediaFailure(failure.code, "Action dispatched; outcome unknown. Do not repeat. ${failure.message}")
            }
        }
        if (launching) {
            checkActive()
            val problem = service.foregroundProblem()
            val returned = turn.finish(this)
            throw MediaFailure(ToolErrorCode.CONFLICT,
                "Launch requested. $problem Returned to Mochi: $returned. Do not repeat the launch.")
        }
        return null
    }

    override suspend fun returnToMochi(checkActive: suspend () -> Unit): Boolean {
        checkActive()
        return requireAppTurn().finish(this)
    }

    internal fun requestReturn() {
        val service = AppAccessibilityService.current()
        if (service != null) {
            service.returnToMochi()
        } else if (!application.getSystemService(KeyguardManager::class.java).isKeyguardLocked) {
            application.startActivity(returnIntent())
        }
    }

    private fun returnIntent() = Intent(application, MainActivity::class.java).addFlags(
        Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP,
    )

    internal fun notifyReturn() {
        val manager = application.getSystemService(NotificationManager::class.java)
        if (!manager.areNotificationsEnabled()) {
            android.util.Log.w("MochiAppUi", "Return notification disabled; report pending until resume")
            return
        }
        val channel = "mochi_user_assistance"
        manager.createNotificationChannel(NotificationChannel(channel,
            application.getString(R.string.assistance_notification_channel), NotificationManager.IMPORTANCE_DEFAULT))
        val intent = PendingIntent.getActivity(application, RETURN_NOTIFICATION, returnIntent(),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        try {
            manager.notify(RETURN_NOTIFICATION, Notification.Builder(application, channel)
                .setSmallIcon(android.R.drawable.ic_dialog_info)
                .setContentTitle(application.getString(R.string.app_control_return_report))
                .setVisibility(Notification.VISIBILITY_PRIVATE)
                .setContentIntent(intent).setAutoCancel(true).build())
        } catch (_: SecurityException) {
            android.util.Log.w("MochiAppUi", "Return notification denied; report pending until resume")
        }
    }

    private suspend fun requirePlayer(id: String): MediaPlayerInfo =
        read().players.firstOrNull { it.id == id }
            ?: throw MediaFailure(ToolErrorCode.NOT_FOUND, "Player unavailable. Use media_read again.")

    private fun launch(intent: Intent) {
        val activity = resumedActivity?.get()
        if (activity == null || activity.isFinishing || activity.isDestroyed ||
            application.getSystemService(KeyguardManager::class.java).isKeyguardLocked) {
            throw MediaFailure(ToolErrorCode.CONFLICT, "Unlock the phone and bring Mochi to the foreground before opening a player.")
        }
        try {
            activity.startActivity(intent)
        } catch (_: ActivityNotFoundException) {
            throw MediaFailure(ToolErrorCode.NOT_FOUND, "The player is no longer available. No alternative app was opened.")
        }
    }

    private suspend fun discoverApps(): List<AppInfo> {
        val packages = application.packageManager
        val candidates = allowedPackages().filter { appCanBeSelected(application, it) }
        val players = candidates.mapNotNull { packageName ->
            val info = try {
                packages.getApplicationInfo(packageName, 0)
            } catch (_: PackageManager.NameNotFoundException) {
                return@mapNotNull null
            }
            if (!info.enabled) return@mapNotNull null
            AppInfo(
                id = playerIds.getOrPut(packageName) { UUID.randomUUID().toString() },
                packageName = packageName,
                appName = info.loadLabel(packages).toString().take(100),
                canOpen = packages.getLaunchIntentForPackage(packageName) != null,
            )
        }
        playerIds.keys.retainAll(players.map { it.packageName }.toSet())
        return players
    }

    private suspend fun discoverPlayers(controllers: List<MediaController>): List<MediaPlayerInfo> =
        discoverApps().map { app ->
            MediaPlayerInfo(app.id, app.packageName, app.appName, app.canOpen, buildList {
                if (controllers.any {
                    it.packageName == app.packageName &&
                        (it.playbackState?.actions ?: 0L) and PlaybackState.ACTION_PLAY_FROM_SEARCH != 0L
                }) add("session")
                if (supportsSearchIntent(app.packageName)) add("intent")
            })
        }

    private fun searchIntent(packageName: String) =
        Intent(MediaStore.INTENT_ACTION_MEDIA_PLAY_FROM_SEARCH).setPackage(packageName)

    private fun supportsSearchIntent(packageName: String): Boolean =
        application.packageManager.queryIntentActivities(searchIntent(packageName), PackageManager.MATCH_DEFAULT_ONLY)
            .any { it.activityInfo.exported && it.activityInfo.enabled }

    override suspend fun control(id: String, action: MediaAction, positionMs: Long?): Unit =
        withContext(Dispatchers.Main.immediate) {
            if (!mediaNotificationAccessGranted(application)) {
                throw MediaFailure(ToolErrorCode.PERMISSION_DENIED, "Grant notification access in Tools > Media Control.")
            }
            val controller = controllers().firstOrNull { ids[it.sessionToken] == id }
                ?: throw MediaFailure(ToolErrorCode.NOT_FOUND, "Media session expired; read available players again.")
            if (action.name.lowercase() !in controller.info(id).actions) {
                throw MediaFailure(ToolErrorCode.CONFLICT, "The player no longer supports this action.")
            }
            val controls = controller.transportControls
            when (action) {
                MediaAction.PLAY -> controls.play()
                MediaAction.PAUSE -> controls.pause()
                MediaAction.NEXT -> controls.skipToNext()
                MediaAction.PREVIOUS -> controls.skipToPrevious()
                MediaAction.SEEK -> controls.seekTo(requireNotNull(positionMs))
            }
        }

    override suspend fun setVolume(index: Int): Unit = withContext(Dispatchers.Main.immediate) {
        if (audio.isVolumeFixed) throw MediaFailure(ToolErrorCode.CONFLICT, "Local media volume is fixed.")
        require(index in 0..audio.getStreamMaxVolume(AudioManager.STREAM_MUSIC))
        audio.setStreamVolume(AudioManager.STREAM_MUSIC, index, 0)
    }

    private suspend fun controllers(): List<MediaController> =
        manager.getActiveSessions(ComponentName(application, MediaSessionAccessService::class.java))
            .filter { it.packageName in allowedPackages() && appCanBeSelected(application, it.packageName) }

    private fun MediaController.info(id: String): MediaSessionInfo {
        val playback = playbackState
        val metadata = metadata
        val duration = metadata?.getLong(MediaMetadata.METADATA_KEY_DURATION)?.takeIf { it > 0 }
        val reportedPosition = playback?.position?.takeIf { it >= 0 }
        val elapsed = if (playback?.state == PlaybackState.STATE_PLAYING && playback.lastPositionUpdateTime > 0) {
            ((SystemClock.elapsedRealtime() - playback.lastPositionUpdateTime).coerceAtLeast(0) * playback.playbackSpeed).toLong()
        } else 0
        val position = reportedPosition?.let { (it + elapsed).coerceAtLeast(0).coerceAtMost(duration ?: Long.MAX_VALUE) }
        val supported = playback?.actions ?: 0L
        val appName = try {
            application.packageManager.getApplicationInfo(packageName, 0)
                .loadLabel(application.packageManager).toString().take(100)
        } catch (_: PackageManager.NameNotFoundException) {
            null
        }
        return MediaSessionInfo(
            id = id, packageName = packageName, appName = appName,
            title = metadata?.getString(MediaMetadata.METADATA_KEY_TITLE)?.take(200),
            artist = metadata?.getString(MediaMetadata.METADATA_KEY_ARTIST)?.take(200),
            mediaId = metadata?.getString(MediaMetadata.METADATA_KEY_MEDIA_ID)?.take(200),
            queueItemId = playback?.activeQueueItemId?.takeIf { it != -1L },
            state = when (playback?.state) {
                PlaybackState.STATE_PLAYING -> "playing"
                PlaybackState.STATE_PAUSED -> "paused"
                PlaybackState.STATE_STOPPED -> "stopped"
                PlaybackState.STATE_BUFFERING -> "buffering"
                PlaybackState.STATE_CONNECTING -> "connecting"
                PlaybackState.STATE_ERROR -> "error"
                else -> "unknown"
            },
            positionMs = position, durationMs = duration,
            actions = buildList {
                if (supported and PlaybackState.ACTION_PLAY != 0L) add("play")
                if (supported and PlaybackState.ACTION_PAUSE != 0L) add("pause")
                if (supported and PlaybackState.ACTION_SKIP_TO_NEXT != 0L) add("next")
                if (supported and PlaybackState.ACTION_SKIP_TO_PREVIOUS != 0L) add("previous")
                if (supported and PlaybackState.ACTION_SEEK_TO != 0L) add("seek")
                if (supported and PlaybackState.ACTION_PLAY_FROM_SEARCH != 0L) add("play_from_search")
            },
            remotePlayback = playbackInfo?.playbackType == MediaController.PlaybackInfo.PLAYBACK_TYPE_REMOTE,
        )
    }
}
