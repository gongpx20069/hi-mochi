package com.example.mochi_pet.platform.voice

import android.Manifest
import android.app.Service
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Binder
import android.os.IBinder
import android.os.RemoteException
import com.example.mochi_extension.HeadsetContract
import com.example.mochi_extension.IMochiVoiceCallback
import com.example.mochi_extension.IMochiVoiceService
import com.example.mochi_extension.VoiceSessionOptions
import com.example.mochi_extension.VoiceSessionContract as Contract
import com.example.mochi_pet.MochiApplication
import com.example.mochi_pet.core.channels.ConversationTaskStatus
import com.example.mochi_pet.core.model.MochiSurface
import com.example.mochi_pet.platform.channels.ConversationRuntime
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.coroutines.resume

class VoiceSessionService : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var session: ExtensionVoiceSession? = null
    private var operation: Job? = null
    private var bound = false
    private var options: VoiceSessionOptions? = null
    private val endpoint = object : IMochiVoiceService.Stub() {
        override fun configure(version: Int, outputDeviceId: Int, cueOutputDeviceId: Int, inputDeviceTypes: IntArray,
            pauseOtherAudio: Boolean, callback: IMochiVoiceCallback) {
            authorize()
            scope.launch {
                if (!bound || session != null || operation?.isActive == true) {
                    deliver(callback, VoiceSessionResult(Contract.BUSY))
                    return@launch
                }
                options = if (version == VoiceSessionOptions.VERSION) runCatching {
                    VoiceSessionOptions(outputDeviceId, inputDeviceTypes.toList(), pauseOtherAudio,
                        cueOutputDeviceId.takeUnless { it == 0 })
                }.getOrNull() else null
                deliver(callback, VoiceSessionResult(if (options == null) Contract.FAILED else Contract.OK))
            }
        }
        override fun request(operation: Int, text: String, callback: IMochiVoiceCallback) {
            authorize()
            scope.launch {
                if (!bound) return@launch
                if (this@VoiceSessionService.operation?.isActive == true) {
                    deliver(callback, VoiceSessionResult(Contract.BUSY))
                    return@launch
                }
                val job = scope.launch(start = CoroutineStart.LAZY) {
                    val death = IBinder.DeathRecipient { scope.launch { release() } }
                    try {
                        callback.asBinder().linkToDeath(death, 0)
                        if (session == null && operation == Contract.PREPARE && options != null) session = createSession(checkNotNull(options))
                        val result = session?.request(operation, text) ?: VoiceSessionResult(Contract.FAILED)
                        deliver(callback, result)
                        if (result.status != Contract.OK) release()
                    } catch (cancelled: CancellationException) {
                        throw cancelled
                    } catch (_: Exception) {
                        deliver(callback, VoiceSessionResult(Contract.FAILED))
                        release()
                    } finally {
                        try { callback.asBinder().unlinkToDeath(death, 0) } catch (_: NoSuchElementException) { }
                    }
                }
                this@VoiceSessionService.operation = job
                job.start()
            }
        }

        override fun close() {
            authorize()
            scope.launch { release() }
        }
    }

    private fun authorize() {
        val packages = packageManager.getPackagesForUid(Binder.getCallingUid()).orEmpty()
        if (HeadsetContract.PACKAGE !in packages || !HeadsetContract.trusted(this)) {
            throw SecurityException("Untrusted voice client")
        }
    }

    override fun onBind(intent: Intent): IBinder {
        bound = true
        return endpoint
    }

    override fun onUnbind(intent: Intent): Boolean {
        bound = false
        release()
        return false
    }

    override fun onDestroy() {
        release()
        scope.cancel()
        super.onDestroy()
    }

    private fun release() {
        operation?.cancel()
        operation = null
        session?.close()
        session = null
        options = null
    }

    private fun deliver(callback: IMochiVoiceCallback, result: VoiceSessionResult) {
        try {
            callback.onResult(result.status, result.text)
        } catch (_: RemoteException) {
            release()
        }
    }

    private fun createSession(options: VoiceSessionOptions): ExtensionVoiceSession {
        val app = application as MochiApplication
        val voice = AndroidVoiceRuntime(app, app.speechSettingsRepository, audioPolicy = VoiceAudioPolicy(
            outputDeviceId = options.outputDeviceId, inputDeviceTypes = options.inputDeviceTypes.toSet(),
            pauseOtherAudio = options.pauseOtherAudio, enableBriefing = false,
            cueOutputDeviceId = options.cueOutputDeviceId,
        ))
        val presentation = app.chatTaskOverlay.voiceSession()
        val presentationJob = scope.launch { voice.state.collect(presentation::update) }
        val runtime = app.conversationRuntime
        return ExtensionVoiceSession(voice,
            prepare = {
                when {
                    checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED ->
                        Contract.MICROPHONE_PERMISSION
                    !withContext(Dispatchers.IO) { app.providerSettingsRepository.loadSummary().isReady } ->
                        Contract.PROVIDER_REQUIRED
                    else -> {
                        val paused = withTimeoutOrNull(10_000) {
                            suspendCancellableCoroutine { continuation ->
                                app.wakeRuntime.pause { if (continuation.isActive) continuation.resume(true) }
                            }
                        }
                        if (paused == true) Contract.OK else Contract.FAILED
                    }
                }
            },
            reserve = runtime::reserveLocalInput,
            submit = { query ->
                val id = withContext(Dispatchers.IO) {
                    runtime.submitLocal(query, MochiSurface.Face, followUp = false,
                        policy = com.example.mochi_pet.core.channels.ConversationPolicy.EXTERNAL_SINGLE_TURN)
                }
                presentation.submitted(id)
                id
            },
            reply = { id ->
                val receipt = app.conversationTasks.observeSummary(id).first {
                    it == null || it.status !in ConversationRuntime.unfinished
                }
                if (receipt?.status == ConversationTaskStatus.COMPLETED) {
                    withContext(Dispatchers.IO) { app.conversationTasks.get(id)?.reply }
                } else null
            },
            dispose = {
                presentationJob.cancel()
                presentation.close()
                voice.close()
            },
        )
    }
}
