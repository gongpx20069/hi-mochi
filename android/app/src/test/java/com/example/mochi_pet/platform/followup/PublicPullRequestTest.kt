package com.example.mochi_pet.platform.followup

import java.io.IOException
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import okhttp3.Call
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class PublicPullRequestTest {
    private val server = MockWebServer().apply { start() }
    private lateinit var call: Call
    private val reader = PublicPullRequest(OkHttpClient.Builder().addInterceptor {
        call = it.call()
        it.proceed(it.request().newBuilder().url(server.url(it.request().url.encodedPath)).build())
    })
    private val input = """{"owner":"Acme","repo":"a.b","pull_number":7}"""
    private val sha = "a".repeat(40)
    private val fixture = """
        {"base":{"repo":{"full_name":"acme/a.b","private":false}},"number":7,
         "head":{"sha":"$sha"},"state":"closed","merged":false,"merge_commit_sha":"$sha",
         "comments":3,"review_comments":2,"body":"untrusted detail"}
    """.trimIndent()

    @After fun close() = server.shutdown()

    @Test fun returnsOnlyConfirmedFieldsAndDoesNotInferMergeFromClosure() {
        for (merged in listOf(false, true)) {
            server.enqueue(MockResponse().setBody(fixture.replace("\"merged\":false", "\"merged\":$merged")))
            val result = runBlocking { reader.read(Json.parseToJsonElement(input).jsonObject) }
            assertEquals(Json.parseToJsonElement(
                """{"headSha":"$sha","merged":$merged,"state":"closed","comments":3,"reviewComments":2}""",
            ), result)
            assertEquals("https://api.github.com/repos/Acme/a.b/pulls/7", call.request().url.toString())
            val request = server.takeRequest()
            assertEquals("GET", request.method)
            assertNull(request.getHeader("Authorization"))
            assertNull(request.getHeader("Cookie"))
        }
        assertEquals(2, server.requestCount)
    }

    @Test fun rejectsInvalidTargetsBeforeNetwork() {
        for (bad in listOf(input.replace("Acme", "a/b"), input.replace("a.b", ".."),
            input.replace("a.b", "x?q"), input.replace("7", "\"7\""), input.replace("7", "0"),
            input.replace("7", "7.0"), input.replace("}", ",\"extra\":true}"))) {
            assertThrows(IllegalArgumentException::class.java) {
                runBlocking { reader.read(Json.parseToJsonElement(bad).jsonObject) }
            }
        }
        assertEquals(0, server.requestCount)
    }

    @Test fun onlyRateLimitResponsesDeferReads() {
        val reset = System.currentTimeMillis() / 1000 + 3600
        fun failure(response: MockResponse): IOException {
            server.enqueue(response)
            return assertThrows(IOException::class.java) {
                runBlocking { reader.read(Json.parseToJsonElement(input).jsonObject) }
            }
        }
        val quota = failure(MockResponse().setResponseCode(403)
            .setHeader("X-RateLimit-Remaining", "0").setHeader("X-RateLimit-Reset", reset))
        assertEquals(reset * 1000, (quota as PullRateLimit).retryAt)
        val start = System.currentTimeMillis()
        val limited = failure(MockResponse().setResponseCode(429).setHeader("Retry-After", "180"))
        assertTrue((limited as PullRateLimit).retryAt in (start + 180_000)..(System.currentTimeMillis() + 180_000))
        val denied = failure(MockResponse().setResponseCode(403).setHeader("X-RateLimit-Reset", reset))
        assertTrue(denied !is PullRateLimit)
    }

    @Test fun rejectsRedirectsOversizedMalformedAndUnconfirmedResponsesWithoutDetails() {
        val replies = listOf(
            MockResponse().setResponseCode(302).setHeader("Location", server.url("/other")),
            MockResponse().setResponseCode(404).setBody("untrusted detail"),
            MockResponse().setChunkedBody(fixture + " ".repeat(1_048_576), 8192),
        ) + listOf("untrusted detail", fixture.replace("private\":false", "private\":true"),
            fixture.replace("acme", "other"), fixture.replace(":7", ":8"),
            fixture.replace(sha, "bad"), fixture.replace("merged\":false", "merged\":null"),
            fixture.replace(":3", ":-1")).map { MockResponse().setBody(it) }
        for (reply in replies) {
            server.enqueue(reply)
            val error = assertThrows(IOException::class.java) {
                runBlocking { reader.read(Json.parseToJsonElement(input).jsonObject) }
            }
            // Coroutine stack recovery can wrap an IOException in a copy of itself.
            generateSequence<Throwable>(error) { it.cause }.forEach {
                assertEquals("Public pull request unavailable.", it.message)
            }
        }
        assertEquals(replies.size, server.requestCount)
    }

    @Test fun cancellationStopsPendingBody() = runBlocking {
        server.enqueue(MockResponse().setBody(fixture).setBodyDelay(2, TimeUnit.SECONDS))
        val pending = async(Dispatchers.IO) { reader.read(Json.parseToJsonElement(input).jsonObject) }
        assertNotNull(server.takeRequest(2, TimeUnit.SECONDS))
        pending.cancelAndJoin()
        assertTrue(call.isCanceled())
    }
}
