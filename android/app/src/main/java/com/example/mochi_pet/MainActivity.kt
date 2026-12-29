package com.example.mochi_pet

import android.app.NotificationManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.res.Configuration
import android.os.Build
import android.os.Bundle
import android.view.KeyEvent
import android.view.WindowManager
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.SystemBarStyle
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.example.mochi_extension.HeadsetContract
import com.example.mochi_pet.feature.home.MochiHomeViewModel
import androidx.activity.result.contract.ActivityResultContracts
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import com.example.mochi_pet.platform.browser.runForegroundChecks
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import com.example.mochi_pet.core.voice.VoiceInputTrigger
import com.example.mochi_pet.core.agentlink.AgentLinkAuthorizationResult
import com.example.mochi_pet.feature.home.MochiApp
import com.example.mochi_pet.feature.home.MochiLocalization
import com.example.mochi_pet.platform.execution.MochiForegroundService
import com.example.mochi_pet.ui.theme.MochiTheme
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.launch

class MainActivity : AppCompatActivity() {
    private val voiceTriggers = Channel<VoiceInputTrigger>(Channel.BUFFERED)
    private val appVisibility = Channel<Boolean>(Channel.BUFFERED)
    private val conversationRequests = Channel<Unit>(Channel.BUFFERED)
    private val oauthCallbacks = Channel<String>(Channel.BUFFERED)
    private val providerShareCallbacks = Channel<String>(Channel.BUFFERED)
    private val agentLinkResults = Channel<AgentLinkAuthorizationResult>(Channel.BUFFERED)
    private val plannerDates = Channel<com.example.mochi_pet.core.model.PlannerDestination>(Channel.BUFFERED)
    private val agentLinkLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult(),
    ) { result ->
        agentLinkResults.trySend(AgentLinkAuthorizationResult(
            result.data?.getStringExtra("requestId"),
            result.data?.getIntExtra("protocolVersion", 0) ?: 0,
            result.resultCode == RESULT_OK,
        ))
    }
    private val wakeTriggerReceiver = object : BroadcastReceiver() {
        override fun onReceive(
            context: Context?,
            intent: Intent?,
        ) {
            if (intent?.action == MochiForegroundService.ACTION_VOICE_TRIGGERED) {
                acceptVoiceTrigger(
                    intent.getStringExtra(
                        MochiForegroundService.EXTRA_TRIGGER_SOURCE,
                    ),
                )
            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val application = application as MochiApplication
        lifecycleScope.launch {
            repeatOnLifecycle(androidx.lifecycle.Lifecycle.State.RESUMED) {
                launch(kotlinx.coroutines.Dispatchers.IO) { application.workBuddyUpdates.runForegroundChecks() }
                kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                    application.followUps.runForegroundChecks()
                }
            }
        }
        handleVoiceTriggerIntent(intent)
        handleOAuthIntent(intent)
        handleProviderShareIntent(intent)
        handlePlannerIntent(intent)
        handleConversationIntent(intent)
        enableEdgeToEdge()
        setContent {
            val home: MochiHomeViewModel = viewModel(factory = remember(application) {
                MochiHomeViewModel.factory(application, application.voiceRuntime, application.wakeRuntime)
            })
            val settings by home.agentSettingsState.collectAsStateWithLifecycle()
            val darkTheme = settings.settings.appearance.isDark(isSystemInDarkTheme())
            LaunchedEffect(darkTheme) {
                enableEdgeToEdge(
                    statusBarStyle = SystemBarStyle.auto(android.graphics.Color.TRANSPARENT,
                        android.graphics.Color.TRANSPARENT) { darkTheme },
                    navigationBarStyle = SystemBarStyle.auto(0xE6FFFFFF.toInt(), 0x801B1B1B.toInt()) { darkTheme },
                )
            }
            MochiTheme(darkTheme = darkTheme) {
                MochiLocalization {
                    MochiApp(
                        viewModel = home,
                        wakeRuntime = application.wakeRuntime,
                        voiceTriggers = remember { voiceTriggers.receiveAsFlow() },
                        appVisibility = remember { appVisibility.receiveAsFlow() },
                        conversationRequests = remember { conversationRequests.receiveAsFlow() },
                        oauthCallbacks = remember { oauthCallbacks.receiveAsFlow() },
                        providerShareCallbacks =
                            remember { providerShareCallbacks.receiveAsFlow() },
                        agentLinkResults = remember { agentLinkResults.receiveAsFlow() },
                        plannerDates = remember { plannerDates.receiveAsFlow() },
                        launchAgentLink = { request ->
                            lifecycleScope.launch {
                                try {
                                    agentLinkLauncher.launch(application.agentLinkClient.activityIntent(request))
                                } catch (_: Exception) {
                                    agentLinkResults.trySend(AgentLinkAuthorizationResult(null, 0, false))
                                }
                            }
                        },
                    )
                }
            }
        }
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        if (Build.VERSION.SDK_INT < 33) {
            // AppCompat's locale callback does not notify the Compose view hierarchy.
            window.decorView.dispatchConfigurationChanged(resources.configuration)
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleVoiceTriggerIntent(intent)
        handleOAuthIntent(intent)
        handleProviderShareIntent(intent)
        handlePlannerIntent(intent)
        handleConversationIntent(intent)
    }

    private fun handleConversationIntent(intent: Intent) {
        if (intent.action == MochiForegroundService.ACTION_OPEN_CONVERSATION) {
            intent.action = null
            conversationRequests.trySend(Unit)
        }
    }

    private fun handlePlannerIntent(intent: Intent) {
        val runId = intent.getStringExtra("planner_run_id")
        val scheduleId = intent.getStringExtra("planner_schedule_id")
        if (runId != null && scheduleId != null) {
            intent.removeExtra("planner_run_id")
            intent.removeExtra("planner_schedule_id")
            if (runId.length in 1..200 && scheduleId.length in 1..200) {
                plannerDates.trySend(com.example.mochi_pet.core.model.PlannerDestination.Result(scheduleId, runId))
            }
            return
        }
        val key = com.example.mochi_pet.platform.schedule.AndroidUserReminderController.EXTRA_PLANNER_DATE
        val value = intent.getStringExtra(key) ?: return
        intent.removeExtra(key)
        try {
            plannerDates.trySend(com.example.mochi_pet.core.model.PlannerDestination.Day(
                java.time.LocalDate.parse(value), intent.getStringExtra("planner_occurrence_id")?.takeIf { it.length <= 200 },
            ))
            intent.removeExtra("planner_occurrence_id")
        } catch (error: java.time.format.DateTimeParseException) {
            android.util.Log.w("MochiPlanner", "Invalid planner notification date", error)
        }
    }

    override fun onStart() {
        super.onStart()
        (application as MochiApplication).chatTaskOverlay.setAppVisible(true)
        appVisibility.trySend(true)
        ContextCompat.registerReceiver(
            this,
            wakeTriggerReceiver,
            IntentFilter(MochiForegroundService.ACTION_VOICE_TRIGGERED),
            ContextCompat.RECEIVER_NOT_EXPORTED,
        )
    }

    override fun onStop() {
        (application as MochiApplication).cameraRuntime.stopped()
        if (!isChangingConfigurations) (application as MochiApplication).chatTaskOverlay.setAppVisible(false)
        if (!isChangingConfigurations) appVisibility.trySend(false)
        unregisterReceiver(wakeTriggerReceiver)
        super.onStop()
    }

    override fun onResume() {
        super.onResume()
        (application as MochiApplication).cameraRuntime.resumed()
        (application as MochiApplication).mediaPlatform.onActivityResumed(this)
    }

    override fun onPause() {
        (application as MochiApplication).cameraRuntime.paused()
        (application as MochiApplication).wakeRuntime.setCaptureAllowed(false)
        (application as MochiApplication).mediaPlatform.onActivityPaused(this)
        super.onPause()
    }

    override fun onKeyDown(
        keyCode: Int,
        event: KeyEvent,
    ): Boolean {
        if (
            event.repeatCount == 0 &&
            keyCode in WAKE_MEDIA_KEYS && !HeadsetContract.selected(this)
        ) {
            voiceTriggers.trySend(VoiceInputTrigger.DIRECT)
            return true
        }
        return super.onKeyDown(keyCode, event)
    }

    override fun onDestroy() {
        appVisibility.close()
        conversationRequests.close()
        voiceTriggers.close()
        oauthCallbacks.close()
        providerShareCallbacks.close()
        agentLinkResults.close()
        super.onDestroy()
    }

    private fun handleVoiceTriggerIntent(intent: Intent?) {
        if (intent?.action != MochiForegroundService.ACTION_OPEN_VOICE) {
            return
        }

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O_MR1) {
            setShowWhenLocked(true)
            setTurnScreenOn(true)
        } else {
            @Suppress("DEPRECATION")
            window.addFlags(
                WindowManager.LayoutParams.FLAG_SHOW_WHEN_LOCKED or
                    WindowManager.LayoutParams.FLAG_TURN_SCREEN_ON,
            )
        }
        acceptVoiceTrigger(
            intent.getStringExtra(MochiForegroundService.EXTRA_TRIGGER_SOURCE),
        )
    }

    private fun acceptVoiceTrigger(source: String?) {
        if (source?.startsWith("wake:") == true && !(application as MochiApplication).wakeRuntime.canCapture) return
        getSystemService(NotificationManager::class.java)
            .cancel(MochiForegroundService.DETECTED_NOTIFICATION_ID)
        voiceTriggers.trySend(
            if (source?.startsWith("wake:") == true) {
                VoiceInputTrigger.WAKE_WORD
            } else {
                VoiceInputTrigger.DIRECT
            },
        )
    }

    private fun handleOAuthIntent(intent: Intent?) {
        val data = intent?.data ?: return
        if (
            intent.action == Intent.ACTION_VIEW &&
            data.scheme == "mochi" &&
            data.host == "oauth" &&
            data.path == "/notion"
        ) {
            oauthCallbacks.trySend(data.toString())
        }
    }

    private fun handleProviderShareIntent(intent: Intent?) {
        val uri = intent?.data ?: return
        if (
            intent.action == Intent.ACTION_VIEW &&
            uri.scheme == "mochi" &&
            uri.host == "provider" &&
            uri.path == "/import"
        ) {
            providerShareCallbacks.trySend(uri.toString())
            intent.data = null
        }
    }

    private companion object {
        val WAKE_MEDIA_KEYS = setOf(
            KeyEvent.KEYCODE_HEADSETHOOK,
            KeyEvent.KEYCODE_MEDIA_PLAY,
            KeyEvent.KEYCODE_MEDIA_PAUSE,
            KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE,
        )
    }
}
