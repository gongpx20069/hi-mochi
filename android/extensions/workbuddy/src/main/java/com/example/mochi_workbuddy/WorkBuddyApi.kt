package com.example.mochi_workbuddy

import java.io.IOException
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.serialization.json.*
import okhttp3.Call
import okhttp3.Callback
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Response

internal const val WORKBUDDY_ORIGIN = "https://www.workbuddy.cn"
internal fun JsonObject.text(key: String) =
    (get(key) as? JsonPrimitive)?.takeIf { it.isString }?.content?.takeIf(String::isNotBlank)

internal class AuthorizationExpired : IOException("Sign in to WorkBuddy again.")
internal class RemoteFailure(message: String) : IOException(message)
internal class RequestNotAccepted : IOException("WorkBuddy did not accept the request.")

internal interface WorkBuddyRemote {
    suspend fun account(cookie: String): String
    suspend fun devices(cookie: String, user: String): List<JsonObject>
    suspend fun invoke(session: Session, method: String, args: JsonArray, onPublish: () -> Unit = {}): JsonElement
    fun close()
}

internal class WorkBuddyApi(
    private val origin: String = WORKBUDDY_ORIGIN,
    private val client: OkHttpClient = OkHttpClient.Builder().followRedirects(false).followSslRedirects(false)
        .retryOnConnectionFailure(false).callTimeout(15, TimeUnit.SECONDS).build(),
) : WorkBuddyRemote {
    private var channel: WorkBuddyChannel? = null
    private var connection = ""
    private var expires = 0L

    override suspend fun account(cookie: String): String {
        require(cookie.isNotBlank() && cookie.length <= 32768 && '\n' !in cookie && '\r' !in cookie)
        val data = http("/console/accounts", cookie)
        val accounts = data["accounts"] as? JsonArray ?: throw AuthorizationExpired()
        return accounts.map { it.jsonObject }.singleOrNull { it.text("type") == "personal" }
            ?.text("uid") ?: throw AuthorizationExpired()
    }

    override suspend fun devices(cookie: String, user: String): List<JsonObject> {
        val data = http("/console/as/conversation-sync/devices/online", cookie, user)
        val devices = data["devices"] as? JsonArray ?: throw RemoteFailure("Unrecognized device list.")
        return devices.map { it.jsonObject }.filter { it.text("deviceType") == "local" }
    }

    override suspend fun invoke(session: Session, method: String, args: JsonArray, onPublish: () -> Unit): JsonElement {
        if (connection != session.revision || channel?.connected != true || System.currentTimeMillis() >= expires) {
            close()
            val device = devices(session.cookie, session.user).singleOrNull { it.text("deviceId") == session.device }
            if (device?.get("remoteViewFlag")?.jsonPrimitive?.intOrNull != 1) throw RequestNotAccepted()
            val credentials = http("/edge-cloud/credentials", session.cookie, session.user, buildJsonObject {
                put("userId", session.user)
                put("deviceId", session.client)
                put("clientType", "web")
                put("deviceName", "Mochi Android")
                put("useDefaultScopes", true)
                putJsonArray("scopes") { add("executor:${session.device}") }
                put("chSdkVersion", "2.3.1")
            })
            val opened = WorkBuddyChannel(client, credentials, session.user, session.client, session.device)
            try { opened.connect() } catch (e: Exception) { opened.close(); throw e }
            channel = opened
            connection = session.revision
            expires = System.currentTimeMillis() +
                ((credentials["expiresIn"]?.jsonPrimitive?.longOrNull ?: 1800).coerceIn(61, 1800) - 60) * 1000
        }
        return channel!!.request(method, args, onPublish)
    }

    override fun close() {
        channel?.close()
        channel = null
        connection = ""
        expires = 0
    }

    private suspend fun http(route: String, cookie: String, user: String? = null, body: JsonObject? = null): JsonObject {
        val request = Request.Builder().url(origin + route).header("Accept", "application/json")
            .header("Cookie", cookie).header("User-Agent", "Mochi-WorkBuddy/1 Android")
        user?.let { request.header("X-User-Id", it) }
        body?.let { request.post(it.toString().toRequestBody("application/json".toMediaType())) }
        val result = client.requestJson(request.build())
        if (result["code"] != null && result["code"]?.jsonPrimitive?.intOrNull != 0) {
            throw RemoteFailure("WorkBuddy rejected the request. Check account access.")
        }
        return (result["data"] ?: result).jsonObject
    }
}

internal suspend fun OkHttpClient.requestJson(request: Request): JsonObject = suspendCancellableCoroutine { continuation ->
    val call = newCall(request)
    continuation.invokeOnCancellation { call.cancel() }
    call.enqueue(object : Callback {
        override fun onFailure(call: Call, e: IOException) {
            if (continuation.isActive) continuation.resumeWith(Result.failure(RemoteFailure("WorkBuddy network request failed.")))
        }
        override fun onResponse(call: Call, response: Response) {
            val result = runCatching {
                response.use {
                    if (it.code == 401) throw AuthorizationExpired()
                    if (it.code == 403) throw RequestNotAccepted()
                    if (!it.isSuccessful) throw RemoteFailure("WorkBuddy HTTP ${it.code}.")
                    if (it.body.source().request(1024 * 1024L + 1)) throw RemoteFailure("WorkBuddy response too large.")
                    Json.parseToJsonElement(it.body.string()).jsonObject
                }
            }
            if (continuation.isActive) continuation.resumeWith(result)
        }
    })
}
