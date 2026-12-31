package com.example.mochi_headset

import android.app.Application
import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.content.ServiceConnection
import android.media.AudioDeviceInfo
import android.os.IBinder
import androidx.test.core.app.ApplicationProvider
import com.example.mochi_extension.IMochiVoiceCallback
import com.example.mochi_extension.IMochiVoiceService
import com.example.mochi_extension.VoiceSessionOptions
import com.example.mochi_extension.VoiceSessionContract as Contract
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33], application = Application::class)
class VoiceSessionClientTest {
    private val options = VoiceSessionOptions(1, listOf(AudioDeviceInfo.TYPE_BLUETOOTH_SCO), true)

    @Test fun `shared continuable statuses preserve progress but reject unknown terminal or oversized results`() = runTest {
        val accepted = listOf(Contract.OK, Contract.QUESTION, Contract.BROWSER, Contract.REPORT_READY,
            Contract.ASSISTANCE_RESOLVED, Contract.RECOGNITION_RETRYABLE).map { Triple(it, "", true) }
        val rejected = listOf(Contract.FAILED, Contract.ENDED, Contract.TIMED_OUT, -1, Int.MAX_VALUE)
            .map { Triple(it, "", false) } + Triple(Contract.OK, "x".repeat(Contract.MAX_TEXT_CHARS + 1), false)
        for ((status, text, expected) in accepted + rejected) {
            val context = Binding()
            val remote = Remote()
            val result = async {
                VoiceSessionClient(context, options).use { client ->
                    try { client.request(Contract.CONTINUE, ""); true } catch (_: VoiceSessionFailure) { false }
                }
            }
            runCurrent()
            context.connection.onServiceConnected(Contract.service, remote)
            runCurrent()
            remote.pending!!.onResult(status, text)
            assertEquals(expected, result.await())
            assertEquals(1, context.unbound)
        }
    }

    @Test fun `entry registration tolerates a host that rejects the signature permission`() = runTest {
        val context = object : ContextWrapper(ApplicationProvider.getApplicationContext<Context>()) {
            override fun bindService(intent: Intent, connection: ServiceConnection, flags: Int): Boolean =
                throw SecurityException("Host signature mismatch")
        }
        refreshHostVoiceEntry(context)
        assertEquals(0L, testScheduler.currentTime)
    }

    @Test fun `entry registration uses the existing bridge without configuring a speech session`() = runTest {
        val context = Binding()
        val remote = Remote()
        val result = async { refreshHostVoiceEntry(context) }
        runCurrent()
        context.connection.onServiceConnected(Contract.service, remote)
        runCurrent()
        assertNull(remote.options)
        assertEquals(Contract.ENTRY_CHANGED, remote.operation)
        remote.pending!!.onResult(Contract.OK, "")
        result.await()
        assertEquals(1, remote.closed)
        assertEquals(1, context.unbound)
    }

    @Test fun `configuration sends independent cue and reply output devices`() = runTest {
        val context = Binding()
        val remote = Remote()
        val configured = options.copy(cueOutputDeviceId = 2)
        val result = async {
            VoiceSessionClient(context, configured).use { it.request(Contract.PREPARE, "") }
        }
        runCurrent()
        context.connection.onServiceConnected(Contract.service, remote)
        runCurrent()
        assertEquals(VoiceSessionOptions.VERSION, remote.version)
        assertEquals(configured, remote.options)
        remote.pending!!.onResult(Contract.OK, "")
        assertEquals("", result.await())
        assertEquals(1, context.unbound)
    }

    @Test
    @Config(sdk = [29])
    fun `legacy assistant registers through its existing connection before preparing speech`() = runTest {
        val context = Binding()
        val remote = Remote()
        val result = async {
            VoiceSessionClient(context, options).use { it.request(Contract.PREPARE, "") }
        }
        runCurrent()
        context.connection.onServiceConnected(Contract.service, remote)
        runCurrent()
        assertEquals(Contract.ENTRY_CHANGED, remote.operation)
        assertNull(remote.options)
        remote.pending!!.onResult(Contract.OK, "")
        runCurrent()
        assertEquals(options, remote.options)
        assertEquals(Contract.PREPARE, remote.operation)
        remote.pending!!.onResult(Contract.OK, "")
        assertEquals("", result.await())
        assertEquals(1, context.unbound)
    }

    @Test fun `a successful bind without a connection callback times out and ignores late connection`() = runTest {
        val context = Binding()
        val remote = Remote()
        val result = async {
            VoiceSessionClient(context, options).use { client ->
                try { client.request(Contract.PREPARE, ""); -1 } catch (failure: VoiceSessionFailure) { failure.status }
            }
        }
        advanceUntilIdle()
        assertEquals(Contract.TIMED_OUT, result.await())
        assertEquals(1, context.unbound)
        context.connection.onServiceConnected(Contract.service, remote)
        assertEquals(0, remote.requests)
    }

    @Test fun `stalled preparation reply and speech end locally and ignore late results`() = runTest {
        for (operation in listOf(Contract.PREPARE, Contract.REPLY, Contract.SPEAK, Contract.WAIT_FOR_BROWSER)) {
            val context = Binding()
            val remote = Remote()
            val result = async {
                VoiceSessionClient(context, options).use { client ->
                    try { client.request(operation, "fixture"); -1 } catch (failure: VoiceSessionFailure) { failure.status }
                }
            }
            runCurrent()
            context.connection.onServiceConnected(Contract.service, remote)
            advanceUntilIdle()
            assertEquals(Contract.TIMED_OUT, result.await())
            assertEquals(1, context.unbound)
            assertEquals(1, remote.closed)
            remote.pending!!.onResult(Contract.OK, "late")
            assertEquals(1, remote.requests)
        }
    }

    @Test fun `normal lifecycle cancellation is not reported as a timeout`() = runTest {
        val context = Binding()
        var failure: Int? = null
        val result = async {
            VoiceSessionClient(context, options).use { client ->
                try { client.request(Contract.PREPARE, "") } catch (error: VoiceSessionFailure) { failure = error.status }
            }
        }
        runCurrent()
        result.cancel()
        try { result.await() } catch (_: CancellationException) { }
        assertNull(failure)
        assertEquals(1, context.unbound)
    }

    private class Binding : ContextWrapper(ApplicationProvider.getApplicationContext<Context>()) {
        lateinit var connection: ServiceConnection
        var unbound = 0
        override fun bindService(intent: Intent, connection: ServiceConnection, flags: Int): Boolean {
            this.connection = connection
            return true
        }
        override fun unbindService(connection: ServiceConnection) { unbound++ }
    }

    private class Remote : IMochiVoiceService.Stub() {
        var requests = 0
        var operation: Int? = null
        var closed = 0
        var pending: IMochiVoiceCallback? = null
        var version: Int? = null
        var options: VoiceSessionOptions? = null
        override fun configure(client: IBinder, version: Int, outputDeviceId: Int, cueOutputDeviceId: Int, inputDeviceTypes: IntArray,
            pauseOtherAudio: Boolean, callback: IMochiVoiceCallback) {
            this.version = version
            options = VoiceSessionOptions(outputDeviceId, inputDeviceTypes.toList(), pauseOtherAudio,
                cueOutputDeviceId.takeUnless { it == 0 })
            callback.onResult(Contract.OK, "")
        }
        override fun request(client: IBinder, operation: Int, text: String, callback: IMochiVoiceCallback) {
            requests++
            this.operation = operation
            pending = callback
        }
        override fun close(client: IBinder) { closed++ }
    }
}
