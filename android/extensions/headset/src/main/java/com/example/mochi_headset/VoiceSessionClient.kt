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
import com.example.mochi_extension.VoiceSessionContract as Contract
import kotlinx.coroutines.CancellableContinuation
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeout
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

internal fun interface VoiceSession {
    suspend fun request(operation: Int, text: String): String
}

internal class VoiceSessionFailure(val status: Int = Contract.FAILED) : Exception()

internal class VoiceSessionClient(private val context: Context) : VoiceSession, AutoCloseable {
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
        val remote = withTimeout(10_000) { connected.await() }
        return suspendCancellableCoroutine { continuation ->
            pending = continuation
            try {
                remote.request(operation, text, object : IMochiVoiceCallback.Stub() {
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
    }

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
        try { service?.close() } catch (_: RemoteException) { }
        service = null
        if (bound) context.unbindService(connection)
    }
}
