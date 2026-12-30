package com.example.mochi_headset

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.os.Build
import android.os.IBinder
import android.os.RemoteException
import com.example.mochi_extension.IMochiVoiceCallback
import com.example.mochi_extension.IMochiVoiceService
import com.example.mochi_extension.VoiceSessionOptions
import com.example.mochi_extension.VoiceSessionContract as Contract
import kotlinx.coroutines.CancellableContinuation
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

internal fun interface VoiceSession {
    suspend fun request(operation: Int, text: String): String
}

internal class VoiceSessionFailure(val status: Int = Contract.FAILED) : Exception()

internal class VoiceSessionClient(private val context: Context, private val options: VoiceSessionOptions) : VoiceSession, AutoCloseable {
    private val connected = CompletableDeferred<IMochiVoiceService>()
    private var service: IMochiVoiceService? = null
    @Volatile private var pending: CancellableContinuation<String>? = null
    private var closed = false
    private val connection = object : ServiceConnection {
        override fun onServiceConnected(name: ComponentName, binder: IBinder) {
            if (closed) return
            service = IMochiVoiceService.Stub.asInterface(binder)
            connected.complete(requireNotNull(service))
        }
        override fun onServiceDisconnected(name: ComponentName) = disconnected()
        override fun onNullBinding(name: ComponentName) = disconnected()
        override fun onBindingDied(name: ComponentName) = disconnected()
    }
    private val bound = context.bindService(
        Intent().setComponent(Contract.service),
        connection,
        Context.BIND_AUTO_CREATE or if (Build.VERSION.SDK_INT >= 30) Context.BIND_INCLUDE_CAPABILITIES else 0,
    )

    init {
        if (!bound) connected.completeExceptionally(VoiceSessionFailure())
    }

    override suspend fun request(operation: Int, text: String): String {
        check(!closed && pending?.isActive != true)
        val remote = withTimeoutOrNull(10_000) { connected.await() } ?: throw VoiceSessionFailure(Contract.TIMED_OUT)
        if (operation == Contract.PREPARE) exchange(10_000) {
            remote.configure(VoiceSessionOptions.VERSION, options.outputDeviceId, options.cueOutputDeviceId ?: 0, options.inputDeviceTypes.toIntArray(),
                options.pauseOtherAudio, it)
        }
        return exchange(when (operation) {
            Contract.LISTEN -> 90_000L
            Contract.REPLY -> 600_000L
            Contract.SPEAK -> 180_000L
            else -> 15_000L
        }) { remote.request(operation, text, it) }
    }

    private suspend fun exchange(timeoutMillis: Long, send: (IMochiVoiceCallback) -> Unit): String =
        withTimeoutOrNull(timeoutMillis) {
            suspendCancellableCoroutine<String> { continuation ->
                pending = continuation
                try {
                    send(object : IMochiVoiceCallback.Stub() {
                        override fun onResult(status: Int, text: String) {
                            if (!continuation.isActive) return
                            if (status == Contract.OK && text.length <= Contract.MAX_TEXT_CHARS) continuation.resume(text)
                            else continuation.resumeWithException(VoiceSessionFailure(status))
                        }
                    })
                } catch (_: RemoteException) {
                    if (continuation.isActive) continuation.resumeWithException(VoiceSessionFailure())
                }
            }
        } ?: throw VoiceSessionFailure(Contract.TIMED_OUT)

    private fun disconnected() {
        connected.completeExceptionally(VoiceSessionFailure())
        pending?.let { if (it.isActive) it.resumeWithException(VoiceSessionFailure()) }
        service = null
    }

    override fun close() {
        if (closed) return
        closed = true
        pending?.cancel()
        connected.cancel()
        try { service?.close() } catch (_: RemoteException) { } finally {
            service = null
            if (bound) context.unbindService(connection)
        }
    }
}
