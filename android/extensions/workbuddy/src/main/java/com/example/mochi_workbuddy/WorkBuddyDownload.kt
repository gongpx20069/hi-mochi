package com.example.mochi_workbuddy

import java.io.File
import java.io.IOException
import java.net.InetAddress
import java.net.Proxy
import java.net.UnknownHostException
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.suspendCancellableCoroutine
import okhttp3.*
import okhttp3.HttpUrl.Companion.toHttpUrl

internal fun publicDownloadAddress(address: InetAddress): Boolean {
    if (address.isAnyLocalAddress || address.isLoopbackAddress || address.isLinkLocalAddress ||
        address.isSiteLocalAddress || address.isMulticastAddress) return false
    val b = address.address.map { it.toInt() and 255 }
    if (b.size == 4) return !(b[0] == 0 || b[0] >= 224 || b[0] == 100 && b[1] in 64..127 ||
        b[0] == 192 && b[1] == 0 || b[0] == 198 && b[1] in 18..19 ||
        b[0] == 198 && b[1] == 51 && b[2] == 100 || b[0] == 203 && b[1] == 0 && b[2] == 113)
    return b.size == 16 && b[0] in 32..63 && !(b[0] == 32 && b[1] == 2) &&
        !(b[0] == 32 && b[1] == 1 && (b[2] < 2 || b[2] == 13 && b[3] == 184))
}

internal class WorkBuddyDownload(
    private val client: OkHttpClient = OkHttpClient.Builder()
        .proxy(Proxy.NO_PROXY).cookieJar(CookieJar.NO_COOKIES)
        .dns(Dns { host ->
            Dns.SYSTEM.lookup(host).also { addresses ->
                if (addresses.isEmpty() || addresses.any { !publicDownloadAddress(it) }) {
                    throw UnknownHostException("Download address is not public.")
                }
            }
        })
        .followRedirects(false).followSslRedirects(false).retryOnConnectionFailure(false)
        .callTimeout(45, TimeUnit.SECONDS).build(),
) {
    suspend fun fetch(raw: String, target: File, maximum: Long) {
        require(maximum in 1..com.example.mochi_extension.ExtensionFileTransfer.MAX_BYTES)
        require(raw.length <= 8192)
        val url = raw.toHttpUrl()
        require(url.isHttps && url.port == 443 && url.username.isEmpty() && url.password.isEmpty() && url.fragment == null)
        if (':' in url.host || url.host.matches(Regex("[0-9.]+"))) {
            require(publicDownloadAddress(InetAddress.getByName(url.host)))
        }
        suspendCancellableCoroutine<Unit> { continuation ->
            val call = client.newCall(Request.Builder().url(url).header("Accept", "*/*").build())
            continuation.invokeOnCancellation { call.cancel() }
            call.enqueue(object : Callback {
                override fun onFailure(call: Call, e: IOException) {
                    target.delete()
                    if (continuation.isActive) continuation.resumeWith(Result.failure(RemoteFailure("File download failed.")))
                }
                override fun onResponse(call: Call, response: Response) {
                    try {
                        response.use {
                            if (!continuation.isActive) return
                            check(it.code == 200 && it.body.contentLength() <= maximum)
                            it.body.byteStream().use { input ->
                                target.outputStream().use { output ->
                                    val buffer = ByteArray(32 * 1024)
                                    var total = 0L
                                    while (true) {
                                        check(continuation.isActive)
                                        val count = input.read(buffer)
                                        if (count < 0) break
                                        total += count
                                        check(total <= maximum)
                                        output.write(buffer, 0, count)
                                    }
                                }
                            }
                        }
                        continuation.resume(Unit) { _, _, _ -> target.delete() }
                    } catch (_: Exception) {
                        target.delete()
                        if (continuation.isActive) continuation.resumeWith(Result.failure(
                            RemoteFailure("File download failed or exceeds the allowed size. No file saved.")))
                    }
                }
            })
        }
    }
}
