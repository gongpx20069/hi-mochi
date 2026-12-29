package com.example.mochi_pet.platform.voice

import android.Manifest
import android.app.KeyguardManager
import android.content.pm.PackageManager
import android.os.Bundle
import android.view.WindowManager
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.lifecycleScope
import com.example.mochi_extension.HeadsetContract
import com.example.mochi_pet.MochiApplication
import com.example.mochi_pet.R
import com.example.mochi_pet.core.channels.ConversationTaskStatus
import com.example.mochi_pet.core.model.MochiSurface
import com.example.mochi_pet.core.voice.SpeechPlaybackResult
import com.example.mochi_pet.core.voice.SpeechPurpose
import com.example.mochi_pet.core.voice.VoiceRuntime
import com.example.mochi_pet.feature.home.ChatPipelineStage
import com.example.mochi_pet.feature.home.CompanionCharacter
import com.example.mochi_pet.platform.channels.ConversationRuntime
import com.example.mochi_pet.ui.theme.MochiTheme
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.coroutines.resume

class HeadsetTurnActivity : ComponentActivity() {
    private val app get() = application as MochiApplication
    private var status by mutableIntStateOf(R.string.headset_title)
    private var turn: Job? = null
    private val permission = registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (!granted) end(R.string.headset_permission)
    }
    private var requested = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (savedInstanceState != null || !HeadsetContract.trusted(this) || !HeadsetContract.selected(this)) {
            finish()
            return
        }
        window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        enableEdgeToEdge()
        setContent {
            MochiTheme(isSystemInDarkTheme()) {
                Surface {
                    Column(Modifier.fillMaxSize(), horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(24.dp, Alignment.CenterVertically)) {
                        CompanionCharacter(when (status) {
                            R.string.headset_listening -> ChatPipelineStage.LISTENING
                            R.string.headset_thinking -> ChatPipelineStage.THINKING
                            R.string.headset_speaking -> ChatPipelineStage.SPEAKING
                            else -> ChatPipelineStage.IDLE
                        }, Modifier.size(116.dp))
                        Text(stringResource(status))
                        OutlinedButton(onClick = { end() }) { Text(stringResource(R.string.headset_end)) }
                    }
                }
            }
        }
    }

    override fun onResume() {
        super.onResume()
        if (isFinishing || turn != null) return
        if (getSystemService(KeyguardManager::class.java).isDeviceLocked) {
            end(R.string.headset_unlock)
            return
        }
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            if (!requested) {
                requested = true
                permission.launch(Manifest.permission.RECORD_AUDIO)
            }
            return
        }
        turn = lifecycleScope.launch {
            try {
                val ready = withContext(Dispatchers.IO) { app.providerSettingsRepository.loadSummary().isReady }
                if (!ready) return@launch end(R.string.headset_provider)
                HeadsetAudioRoute(this@HeadsetTurnActivity) { end(R.string.headset_route) }.use { route ->
                    if (!route.canPlay()) return@launch end(R.string.headset_route)
                    AndroidVoiceRuntime(app, app.speechSettingsRepository, headset = true).use { voice ->
                        val result = withTimeoutOrNull(10_000) {
                            suspendCancellableCoroutine { continuation ->
                                app.wakeRuntime.pause { if (continuation.isActive) continuation.resume(true) }
                            }
                        }
                        if (result != true) return@launch end(R.string.headset_failed)
                        val runtime = app.conversationRuntime
                        val failure = runHeadsetTurn(voice, route, runtime::reserveLocalInput,
                            submit = { query ->
                                withContext(Dispatchers.IO) {
                                    runtime.submitLocal(query, MochiSurface.Face, followUp = false, headset = true)
                                }
                            },
                            awaitReply = { id ->
                                val receipt = app.conversationTasks.observeSummary(id).first {
                                    it == null || it.status !in ConversationRuntime.unfinished
                                }
                                if (receipt?.status == ConversationTaskStatus.COMPLETED) {
                                    withContext(Dispatchers.IO) { app.conversationTasks.get(id)?.reply }
                                } else null
                            },
                            status = { status = it },
                        )
                        if (failure != null) return@launch end(failure)
                    }
                }
                finish()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                android.util.Log.w("MochiHeadset", "Voice turn failed: ${error.javaClass.simpleName}")
                end(R.string.headset_failed)
            }
        }
    }

    private fun end(message: Int? = null) {
        if (isFinishing) return
        turn?.cancel()
        if (message != null) Toast.makeText(this, message, Toast.LENGTH_SHORT).show()
        finish()
    }

    override fun onPause() {
        if (turn != null) end()
        super.onPause()
    }
}

internal suspend fun runHeadsetTurn(
    voice: VoiceRuntime,
    route: HeadsetRoute,
    reserve: () -> AutoCloseable,
    submit: suspend (String) -> String,
    awaitReply: suspend (String) -> String?,
    status: (Int) -> Unit,
): Int? {
    val id = reserve().use {
        if (!route.canPlay()) return R.string.headset_route
        if (!voice.play("嗯？", SpeechPurpose.WAKE_ACKNOWLEDGEMENT)) return R.string.headset_failed
        val query = try {
            if (!route.acquireInput()) return R.string.headset_route
            status(R.string.headset_listening)
            withTimeoutOrNull(90_000) {
                suspendCancellableCoroutine<String> { result ->
                    voice.startListening(
                        { if (result.isActive) result.resume(it) },
                        { if (result.isActive) result.resume("") },
                    )
                }
            } ?: return R.string.headset_failed
        } finally {
            route.releaseInput()
        }
        if (query.isBlank()) return if (voice.state.value.errorMessage == null) null else R.string.headset_failed
        status(R.string.headset_thinking)
        submit(query)
    }
    val reply = awaitReply(id)
    if (reply.isNullOrBlank()) return R.string.headset_failed
    if (!route.canPlay()) return R.string.headset_route
    status(R.string.headset_speaking)
    return if (voice.play(reply, SpeechPurpose.REPLY)) null else R.string.headset_failed
}

private suspend fun VoiceRuntime.play(text: String, purpose: SpeechPurpose): Boolean =
    suspendCancellableCoroutine { result ->
        speak(text, purpose) { if (result.isActive) result.resume(it == SpeechPlaybackResult.COMPLETED) }
    }
