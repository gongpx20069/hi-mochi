package com.example.mochi_pet.core.channels

import com.example.mochi_pet.core.files.MAX_FILE_BYTES
import java.io.File
import java.io.IOException
import java.io.OutputStream
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlinx.coroutines.suspendCancellableCoroutine
import okhttp3.Call
import okhttp3.Callback
import okhttp3.Headers
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.Request
import okhttp3.RequestBody
import okhttp3.Response
import okio.BufferedSink

class ChannelAttachment(
    val name: String,
    val image: Boolean,
    val download: suspend (OutputStream) -> Unit,
) {
    override fun toString() = "ChannelAttachment(redacted)"
}

data class ChannelFile(val name: String, val mime: String, val file: File, val version: String) {
    override fun toString() = "ChannelFile(redacted)"
}

internal fun checkedMediaUrl(raw: String, domains: Set<String>, fixture: HttpUrl?): HttpUrl {
    val url = try { raw.toHttpUrl() } catch (_: IllegalArgumentException) {
        throw ChannelTransportException("Invalid attachment URL")
    }
    val localFixture = fixture != null && url.host == fixture.host && url.port == fixture.port
    require(localFixture || url.scheme == "https" && url.port == 443 &&
        domains.any { url.host == it || url.host.endsWith(".$it") }) { "Untrusted attachment origin" }
    require(url.username.isEmpty() && url.password.isEmpty() && url.fragment == null)
    return url
}

internal fun oneShotBody(contentType: okhttp3.MediaType, size: Long, write: (BufferedSink) -> Unit) =
    object : RequestBody() {
        override fun contentType() = contentType
        override fun contentLength() = size
        override fun isOneShot() = true
        override fun writeTo(sink: BufferedSink) = write(sink)
    }

/** Streams bounded media without redirects, retries, or buffering entire files in memory. */
internal suspend fun ChannelHttp.transfer(
    request: Request,
    output: OutputStream,
    maximum: Int = MAX_FILE_BYTES,
    beforeDispatch: suspend () -> Unit = {},
): Headers {
    val call = client.newCall(request)
    beforeDispatch()
    return suspendCancellableCoroutine { continuation ->
        continuation.invokeOnCancellation { call.cancel() }
        call.enqueue(object : Callback {
            override fun onFailure(call: Call, e: IOException) {
                if (continuation.isActive) continuation.resumeWithException(ChannelTransportException("Attachment transfer failed"))
            }
            override fun onResponse(call: Call, response: Response) {
                try {
                    val headers = response.use {
                        if (!it.isSuccessful) throw ChannelTransportException("Attachment HTTP request failed", it.code)
                        if (it.body.contentLength() > maximum) throw ChannelTransportException("Attachment exceeds platform limit")
                        val buffer = ByteArray(8192)
                        var total = 0
                        it.body.byteStream().use { input ->
                            while (true) {
                                if (!continuation.isActive) throw IOException("Cancelled")
                                val count = input.read(buffer)
                                if (count < 0) break
                                total += count
                                if (total > maximum) throw ChannelTransportException("Attachment exceeds platform limit")
                                output.write(buffer, 0, count)
                            }
                        }
                        it.headers
                    }
                    if (continuation.isActive) continuation.resume(headers)
                } catch (_: Exception) {
                    if (continuation.isActive) continuation.resumeWithException(ChannelTransportException("Attachment transfer failed"))
                }
            }
        })
    }
}

internal suspend fun ChannelHttp.upload(
    url: HttpUrl,
    body: RequestBody,
    headers: Map<String, String> = emptyMap(),
): kotlinx.serialization.json.JsonObject {
    val request = Request.Builder().url(url).post(body).apply {
        headers.forEach { (key, value) -> header(key, value) }
    }.build()
    val output = java.io.ByteArrayOutputStream()
    transfer(request, output, MAX_CHANNEL_BODY)
    return parseObject(output.toString(Charsets.UTF_8.name()))
}
