package com.example.mochi_workbuddy

import java.io.IOException
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.serialization.json.*
import okhttp3.Call
import okhttp3.Callback
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response

internal fun JsonObject.text(key: String) =
    (get(key) as? JsonPrimitive)?.takeIf { it.isString }?.content?.takeIf(String::isNotBlank)

internal class AuthorizationExpired : IOException()

internal class WorkBuddyApi(
    private val origin: String = BuildConfig.OAUTH_ORIGIN,
    private val assistant: String = "https://www.workbuddy.cn/openapi/v2/localassistant",
) {
    private val client = OkHttpClient.Builder().followRedirects(false).retryOnConnectionFailure(false)
        .callTimeout(15, TimeUnit.SECONDS).build()

    suspend fun token(body: JsonObject) = request("$origin/token", null, body)

    suspend fun status(token: String): Boolean =
        request(assistant, token)["online"]!!.jsonPrimitive.boolean

    suspend fun send(token: String, content: String): String {
        require(content.isNotBlank() && content.length <= 4000)
        val body = buildJsonObject { put("content", content); put("msg_type", "text") }
        return checkNotNull(request("$assistant/message", token, body).text("message_id"))
    }

    suspend fun read(token: String, after: String?): JsonArray {
        val url = "$assistant/message".toHttpUrl().newBuilder().apply {
            if (after == null) addQueryParameter("limit", "8") else addQueryParameter("message_id", after)
        }.build()
        val messages = request(url.toString(), token)["messages"]!!.jsonArray
        if (after != null && messages.any { it.jsonObject.text("role") == "user" }) {
            return buildJsonArray { addJsonObject { put("role", "user") } }
        }
        return buildJsonArray {
            for (item in if (after == null) messages.take(8) else messages.takeLast(8)) {
                val message = item.jsonObject
                val role = message.text("role")
                if (role != "assistant" && role != "user") continue
                val text = if (message.text("msg_type") == "text") {
                    message["content"]!!.jsonArray.mapNotNull { (it as? JsonPrimitive)?.contentOrNull }
                        .joinToString("\n").take(1200)
                } else "Check WorkBuddy for a non-text message or approval."
                addJsonObject { put("role", role); put("text", text) }
            }
        }
    }

    private suspend fun request(url: String, bearer: String?, body: JsonObject? = null): JsonObject {
        val request = Request.Builder().url(url).apply {
            if (bearer != null) header("Authorization", "Bearer $bearer")
            if (body != null) post(body.toString().toRequestBody("application/json".toMediaType()))
        }.build()
        val raw = suspendCancellableCoroutine<String> { continuation ->
            val call = client.newCall(request)
            continuation.invokeOnCancellation { call.cancel() }
            call.enqueue(object : Callback {
                override fun onFailure(call: Call, e: IOException) = continuation.resumeWith(Result.failure(e))
                override fun onResponse(call: Call, response: Response) {
                    continuation.resumeWith(runCatching {
                        response.use {
                            if (it.code == 401) throw AuthorizationExpired()
                            if (!it.isSuccessful || it.body.source().request(256 * 1024L + 1)) throw IOException()
                            it.body.string()
                        }
                    })
                }
            })
        }
        val result = Json.parseToJsonElement(raw).jsonObject
        if (bearer == null) return result
        if (result["code"]?.jsonPrimitive?.intOrNull != 0) throw IOException()
        return result.getValue("data").jsonObject
    }
}
