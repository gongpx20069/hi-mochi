package com.example.mochi_pet.platform.voice

import java.util.Locale
import java.util.concurrent.CountDownLatch
import java.util.concurrent.ExecutorService
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import okhttp3.Request
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import okio.ByteString
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.util.ReflectionHelpers

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33], application = android.app.Application::class)
class IFlytekLiveSpeechSessionTest {
    @Test fun `empty successful final result is a no match not a transport retry`() {
        val socket = Socket()
        lateinit var callbacks: WebSocketListener
        val session = IFlytekLiveSpeechSession("fixture", "fixture", "fixture", Locale.ENGLISH, {},
            client = object : WebSocket.Factory {
                override fun newWebSocket(request: Request, listener: WebSocketListener): WebSocket {
                    callbacks = listener
                    socket.original = request
                    return socket
                }
            })
        try {
            callbacks.onMessage(socket, """{"code":0,"data":{"status":2,"result":{"ws":[]}}}""")
            val error = assertThrows(SpeechTranscriptionException::class.java) { runBlocking { session.awaitResult() } }
            assertTrue(error.noMatch)
            assertFalse(error.retryable)
        } finally {
            session.close()
        }
    }

    @Test
    fun `closing while waiting for connection cannot crash or send queued audio`() {
        val socket = Socket()
        val session = IFlytekLiveSpeechSession(
            appId = "fixture",
            apiKey = "fixture",
            apiSecret = "fixture",
            locale = Locale.ENGLISH,
            onProviderEndpoint = {},
            client = object : WebSocket.Factory {
                override fun newWebSocket(
                    request: Request,
                    listener: WebSocketListener,
                ): WebSocket {
                    socket.original = request
                    return socket
                }
            },
        )
        val waiting = CountDownLatch(1)
        val uncaught = AtomicReference<Throwable?>()
        val worker = AtomicReference<Thread>()
        ReflectionHelpers.setField(session, "opened", object : CountDownLatch(1) {
            override fun await(timeout: Long, unit: TimeUnit): Boolean {
                worker.set(Thread.currentThread())
                Thread.currentThread().uncaughtExceptionHandler =
                    Thread.UncaughtExceptionHandler { _, error -> uncaught.set(error) }
                waiting.countDown()
                // Force the real shutdown interrupt instead of racing a successful connection.
                CountDownLatch(1).await()
                return false
            }
        })
        val sender = ReflectionHelpers.getField<ExecutorService>(session, "sender")
        try {
            session.acceptPcm(ShortArray(8_192), 8_192)
            assertTrue(waiting.await(2, TimeUnit.SECONDS))
            session.close()
            assertTrue(sender.awaitTermination(2, TimeUnit.SECONDS))
            worker.get().join(2_000)
            assertFalse(worker.get().isAlive)
            assertNull(uncaught.get())
            assertEquals(0, socket.sent)
            assertTrue(socket.cancelled)
            assertThrows(CancellationException::class.java) { runBlocking { session.awaitResult() } }
        } finally {
            session.close()
        }
    }

    private class Socket : WebSocket {
        lateinit var original: Request
        var sent = 0
        var cancelled = false
        override fun request() = original
        override fun queueSize() = 0L
        override fun send(text: String): Boolean {
            sent++
            return true
        }
        override fun send(bytes: ByteString): Boolean {
            sent++
            return true
        }
        override fun close(code: Int, reason: String?) = true
        override fun cancel() {
            cancelled = true
        }
    }
}
