package com.example.mochi_ha

import java.net.InetAddress
import java.net.ServerSocket
import java.net.SocketException
import java.net.SocketTimeoutException
import java.io.IOException
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Base64
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.longOrNull
import okhttp3.FormBody
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Request

internal object HaOAuth {
    private fun random(): String = Base64.getUrlEncoder().withoutPadding()
        .encodeToString(ByteArray(32).also { SecureRandom().nextBytes(it) })

    fun challenge(verifier: String): String = Base64.getUrlEncoder().withoutPadding()
        .encodeToString(MessageDigest.getInstance("SHA-256").digest(verifier.toByteArray(Charsets.US_ASCII)))

    suspend fun authorize(config: HaConnection, openBrowser: suspend (String) -> Unit): HaConnection = coroutineScope {
        val endpoint = HaNetwork.url(config)
        val verifier = random()
        val state = random()
        // HA accepts a same-origin loopback client ID, so local OAuth does not need a public redirect service.
        var server: ServerSocket? = null
        var receiver: kotlinx.coroutines.Job? = null
        try {
            val listener = withContext(Dispatchers.IO) {
                ServerSocket(0, 1, InetAddress.getByName("127.0.0.1")).also {
                    server = it
                    it.soTimeout = 500
                }
            }
            val clientId = "http://127.0.0.1:${listener.localPort}/"
            val redirect = "${clientId}callback"
            val callback = async(Dispatchers.IO) {
                withTimeout(180_000) {
                    var received: String? = null
                    while (received == null) {
                        currentCoroutineContext().ensureActive()
                        val socket = try { listener.accept() } catch (_: SocketTimeoutException) { continue
                        } catch (failure: SocketException) {
                            currentCoroutineContext().ensureActive()
                            throw failure
                        }
                        try {
                            socket.use {
                                it.soTimeout = 1_000
                                val input = it.getInputStream()
                                val firstLine = StringBuilder()
                                while (firstLine.length < 8_192) {
                                    currentCoroutineContext().ensureActive()
                                    val char = input.read()
                                    if (char < 0 || char == 10) break
                                    firstLine.append(char.toChar())
                                }
                                val parts = firstLine.toString().trim().split(' ')
                                val target = parts.getOrNull(1)
                                val url = target?.takeIf { value -> value.startsWith("/callback?") }
                                    ?.let { value -> (clientId.dropLast(1) + value).toHttpUrlOrNull() }
                                val valid = parts.firstOrNull() == "GET" && url?.queryParameterValues("state") == listOf(state)
                                val code = url?.queryParameter("code")
                                val ok = valid && code != null && code.length in 1..4_096 &&
                                    url.queryParameterValues("code").size == 1 && url.queryParameter("error") == null
                                val response = if (ok) "Authorization received. Return to Mochi." else "Invalid authorization callback."
                                it.getOutputStream().write(
                                    ("HTTP/1.1 ${if (ok) "200 OK" else "400 Bad Request"}\r\n" +
                                        "Content-Type: text/plain; charset=utf-8\r\nCache-Control: no-store\r\n" +
                                        "Content-Length: ${response.toByteArray().size}\r\nConnection: close\r\n\r\n$response")
                                        .toByteArray(),
                                )
                                if (valid && !ok) throw HaException(HaError.AUTHORIZATION)
                                if (ok) received = requireNotNull(code)
                            }
                        } catch (failure: IOException) {
                            currentCoroutineContext().ensureActive()
                            throw failure
                        }
                    }
                    requireNotNull(received)
                }
            }
            receiver = callback
            val authorization = endpoint.newBuilder().encodedPath("/auth/authorize")
                .addQueryParameter("client_id", clientId).addQueryParameter("redirect_uri", redirect)
                .addQueryParameter("response_type", "code").addQueryParameter("state", state)
                .addQueryParameter("code_challenge", challenge(verifier))
                .addQueryParameter("code_challenge_method", "S256").build()
            openBrowser(authorization.toString())
            val code = callback.await()
            val tokens = token(config, FormBody.Builder()
                .add("grant_type", "authorization_code").add("code", code)
                .add("client_id", clientId).add("redirect_uri", redirect).add("code_verifier", verifier).build())
            config.copy(clientId = clientId).withTokens(tokens, requireRefresh = true)
        } finally {
            receiver?.cancel()
            withContext(kotlinx.coroutines.NonCancellable + Dispatchers.IO) { server?.close() }
        }
    }

    suspend fun refresh(config: HaConnection, http: OkHttpClient = HaNetwork.client(config)): HaConnection {
        val refresh = config.refreshToken ?: throw HaException(HaError.AUTHORIZATION)
        val clientId = config.clientId ?: throw HaException(HaError.AUTHORIZATION)
        return config.withTokens(token(config, FormBody.Builder().add("grant_type", "refresh_token")
            .add("refresh_token", refresh).add("client_id", clientId).build(), http))
    }

    private suspend fun token(
        config: HaConnection,
        body: FormBody,
        http: OkHttpClient = HaNetwork.client(config),
    ): JsonObject = http.read(
        Request.Builder().url(HaNetwork.url(config).newBuilder().encodedPath("/auth/token").build())
            .post(body).build(),
    ) { response ->
        requireHa(response.code !in setOf(400, 401, 403), HaError.AUTHORIZATION)
        checkHaStatus(response)
        parseHaObject(readBounded(response))
    }

    private fun HaConnection.withTokens(tokens: JsonObject, requireRefresh: Boolean = false): HaConnection {
        requireHa(tokens.text("token_type").equals("Bearer", ignoreCase = true), HaError.PROTOCOL)
        val lifetime = (tokens["expires_in"] as? JsonPrimitive)?.longOrNull ?: throw HaException(HaError.PROTOCOL)
        requireHa(lifetime in 60..86_400, HaError.PROTOCOL)
        val refresh = tokens.optionalText("refresh_token") ?: refreshToken
        requireHa(!requireRefresh || !refresh.isNullOrBlank(), HaError.PROTOCOL)
        return copy(accessToken = tokens.text("access_token"), refreshToken = refresh,
            expiresAt = System.currentTimeMillis() + lifetime * 1_000).also { validateConnections(listOf(it)) }
    }
}
