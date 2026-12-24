package com.example.mochi_workbuddy

import java.net.InetAddress
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.*
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class WorkBuddyDownloadTest {
    @get:Rule val temporary = TemporaryFolder()

    @Test fun `downloads without account headers and rejects redirects and oversized bodies`() = runBlocking {
        val server = MockWebServer()
        val client = OkHttpClient.Builder().followRedirects(false).followSslRedirects(false)
            .retryOnConnectionFailure(false).addInterceptor { chain ->
                chain.proceed(chain.request().newBuilder().url(server.url("/file")).build())
            }.build()
        val downloader = WorkBuddyDownload(client)
        val target = temporary.newFile()
        try {
            server.enqueue(MockResponse().setBody("original"))
            downloader.fetch("https://files.example/output", target, 100)
            assertEquals("original", target.readText())
            val request = server.takeRequest()
            assertNull(request.getHeader("Cookie"))
            assertNull(request.getHeader("Authorization"))
            server.enqueue(MockResponse().setResponseCode(302).setHeader("Location", "http://127.0.0.1/private"))
            assertTrue(runCatching { downloader.fetch("https://files.example/output", target, 100) }.isFailure)
            assertFalse(target.exists())
            server.enqueue(MockResponse().setChunkedBody("x".repeat(101), 10))
            assertTrue(runCatching { downloader.fetch("https://files.example/output", target, 100) }.isFailure)
            assertFalse(target.exists())
            assertEquals(3, server.requestCount)
        } finally {
            server.shutdown(); client.connectionPool.evictAll(); client.dispatcher.executorService.shutdown()
        }
    }

    @Test fun `cancellation closes body and removes partial file`() = runBlocking {
        val server = MockWebServer()
        val client = OkHttpClient.Builder().addInterceptor { chain ->
            chain.proceed(chain.request().newBuilder().url(server.url("/file")).build())
        }.build()
        val target = temporary.root.resolve("partial")
        try {
            server.enqueue(MockResponse().setBody("slow body").throttleBody(1, 200, TimeUnit.MILLISECONDS))
            val job = launch { WorkBuddyDownload(client).fetch("https://files.example/output", target, 100) }
            withTimeout(5000) { while (!target.exists()) delay(10) }
            job.cancelAndJoin()
            withTimeout(5000) { while (target.exists()) delay(10) }
        } finally {
            server.shutdown(); client.connectionPool.evictAll(); client.dispatcher.executorService.shutdown()
        }
    }

    @Test fun `download rejects private destinations credentials and non HTTPS before requesting`() = runBlocking {
        val downloader = WorkBuddyDownload()
        for (url in listOf("http://files.example/x", "https://127.0.0.1/x", "https://[::1]/x",
            "https://100.64.0.1/x", "https://user:secret@files.example/x", "https://files.example:8443/x")) {
            assertTrue(runCatching { downloader.fetch(url, temporary.root.resolve("file"), 100) }.isFailure)
        }
        for (address in listOf("10.0.0.1", "172.16.0.1", "192.168.1.1", "169.254.169.254", "0.0.0.0",
            "fc00::1", "2001:db8::1", "2002::1")) {
            assertFalse(address, publicDownloadAddress(InetAddress.getByName(address)))
        }
        assertTrue(publicDownloadAddress(InetAddress.getByName("8.8.8.8")))
    }
}
