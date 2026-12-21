package com.example.mochi_pet.platform.followup

import java.io.IOException
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put
import okhttp3.Call
import okhttp3.Callback
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response

internal class PullRateLimit(val retryAt: Long) : IOException("Public pull request rate limited.")

internal class PublicPullRequest(builder: OkHttpClient.Builder = OkHttpClient.Builder()) {
    private val client = builder.followRedirects(false).retryOnConnectionFailure(false)
        .callTimeout(15, TimeUnit.SECONDS).build()

    suspend fun read(arguments: JsonObject): JsonObject {
        require(arguments.keys == setOf("owner", "repo", "pull_number"))
        val owner = arguments.text("owner")
        val repo = arguments.text("repo")
        val number = arguments.count("pull_number")
        require(owner.length <= 39 && owner.matches(Regex("[A-Za-z0-9](?:-?[A-Za-z0-9])*")))
        require(repo.matches(Regex("[A-Za-z0-9_.-]{1,100}")) && repo != "." && repo != "..")
        require(number > 0)
        val request = Request.Builder().url("https://api.github.com/repos/$owner/$repo/pulls/$number")
            .header("Accept", "application/vnd.github+json").build()
        return suspendCancellableCoroutine { continuation ->
            val call = client.newCall(request)
            continuation.invokeOnCancellation { call.cancel() }
            call.enqueue(object : Callback {
                override fun onFailure(call: Call, e: IOException) {
                    continuation.resumeWithException(IOException("Public pull request unavailable."))
                }

                override fun onResponse(call: Call, response: Response) {
                    val result = try {
                        response.use {
                            it.rateLimit()?.let { limit ->
                                continuation.resumeWithException(limit)
                                return
                            }
                            require(it.code == 200)
                            val source = it.body.source()
                            require(!source.request(1_048_577L))
                            snapshot(Json.parseToJsonElement(source.readUtf8()).jsonObject, "$owner/$repo", number)
                        }
                    } catch (_: Exception) {
                        continuation.resumeWithException(IOException("Public pull request unavailable."))
                        return
                    }
                    continuation.resume(result)
                }
            })
        }
    }

    private fun Response.rateLimit(): PullRateLimit? {
        if (code != 403 && code != 429) return null
        val exhausted = header("X-RateLimit-Remaining") == "0"
        val now = System.currentTimeMillis()
        val retry = header("Retry-After")?.toIntOrNull()?.takeIf { it >= 0 }?.let { now + it * 1000L }
            ?: headers.getDate("Retry-After")?.time
        if (code == 403 && !exhausted && retry == null) return null
        val reset = header("X-RateLimit-Reset")?.toLongOrNull()
            ?.takeIf { exhausted && it > 0 }?.let { TimeUnit.SECONDS.toMillis(it) }
        val until = maxOf(retry ?: 0L, reset ?: 0L)
        return PullRateLimit(if (until > now) until else now + 60_000L)
    }

    private fun snapshot(pr: JsonObject, repository: String, number: Int): JsonObject {
        val base = pr.getValue("base").jsonObject.getValue("repo").jsonObject
        require(base["private"] == JsonPrimitive(false) && base.text("full_name").equals(repository, true))
        require(pr.count("number") == number)
        val sha = pr.getValue("head").jsonObject.text("sha")
        require(sha.matches(Regex("[0-9a-f]{40}")))
        val state = pr.text("state")
        require(state == "open" || state == "closed")
        val merged = pr["merged"] == JsonPrimitive(true)
        require(if (merged) state == "closed" else pr["merged"] == JsonPrimitive(false))
        // Anonymous check runs cannot establish the complete set of required checks.
        return buildJsonObject {
            put("headSha", sha)
            put("merged", merged)
            put("state", state)
            put("comments", pr.count("comments"))
            put("reviewComments", pr.count("review_comments"))
        }
    }

    private fun JsonObject.text(key: String) =
        requireNotNull((get(key) as? JsonPrimitive)?.takeIf { it.isString }).content

    private fun JsonObject.count(key: String): Int {
        val value = requireNotNull(get(key) as? JsonPrimitive)
        val count = requireNotNull(value.content.toIntOrNull())
        require(count >= 0 && value == JsonPrimitive(count))
        return count
    }
}
