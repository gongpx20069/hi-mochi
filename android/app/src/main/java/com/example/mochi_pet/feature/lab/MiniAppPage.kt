package com.example.mochi_pet.feature.lab

import android.annotation.SuppressLint
import android.content.Context
import android.view.View
import android.view.ViewGroup
import android.webkit.CookieManager
import android.webkit.RenderProcessGoneDetail
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.currentStateAsState
import com.example.mochi_pet.core.lab.MiniAppStore
import com.example.mochi_pet.core.lab.validPath
import java.util.UUID
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

@Composable
internal fun MiniAppPage(
    appId: String,
    revision: String,
    dataVersion: Long,
    store: MiniAppStore,
    onReady: () -> Unit,
    onError: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    val lifecycle by LocalLifecycleOwner.current.lifecycle.currentStateAsState()
    if (!lifecycle.isAtLeast(Lifecycle.State.STARTED)) return
    key(appId, revision, store) {
        val ready by rememberUpdatedState(onReady)
        val error by rememberUpdatedState(onError)
        AndroidView<View>(
            modifier = modifier,
            factory = { context ->
                var page: MiniAppWebView? = null
                try {
                    page = MiniAppWebView(context, dataVersion)
                    page.open(appId, revision, store, { ready() }, { error(it) })
                    page
                } catch (_: RuntimeException) {
                    page?.release()
                    error("Mini App unavailable. Check Android System WebView.")
                    View(context)
                }
            },
            update = { (it as? MiniAppWebView)?.refresh(dataVersion) },
            onRelease = { (it as? MiniAppWebView)?.release() },
        )
    }
}

private class MiniAppWebView @JvmOverloads constructor(context: Context, private var version: Long = 0L) : WebView(context) {
    private val scope = MainScope()
    private var ready = false
    private var refreshPending = false
    @Volatile private var released = false

    @SuppressLint("SetJavaScriptEnabled")
    fun open(appId: String, revision: String, store: MiniAppStore, onReady: () -> Unit, onError: (String) -> Unit) {
        val origin = "https://${UUID.randomUUID()}.invalid"
        val entry = "$origin/index.html"
        val requested = AtomicBoolean()
        importantForAutofill = IMPORTANT_FOR_AUTOFILL_NO_EXCLUDE_DESCENDANTS
        isSaveEnabled = false
        settings.apply {
            javaScriptEnabled = true
            allowFileAccess = false
            allowContentAccess = false
            blockNetworkLoads = true
            mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
            cacheMode = WebSettings.LOAD_NO_CACHE
            domStorageEnabled = false
            setGeolocationEnabled(false)
            javaScriptCanOpenWindowsAutomatically = false
            setSupportMultipleWindows(true) // No Chrome client accepts new windows.
        }
        CookieManager.getInstance().setAcceptThirdPartyCookies(this, false)
        setDownloadListener { _, _, _, _, _ -> }
        installMiniAppSdk(origin, appId, revision, store, scope)
        fun fail() {
            if (released) return
            release()
            onError("Mini App failed to load.")
        }
        fun verify() {
            if (released || ready) return
            evaluateJavascript("typeof window.mochiLoaded === 'function' && window.mochiLoaded()") { result ->
                if (!released && !ready) {
                    when (result) {
                        "null" -> scope.launch { delay(100); verify() }
                        "true" -> {
                            ready = true
                            if (refreshPending) evaluateJavascript("window.mochiRefresh()", null)
                            onReady()
                        }
                        else -> fail()
                    }
                }
            }
        }
        webViewClient = object : WebViewClient() {
            override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest) = true

            @Deprecated("Legacy WebView callback")
            override fun shouldOverrideUrlLoading(view: WebView, url: String) = true

            override fun shouldInterceptRequest(view: WebView, request: WebResourceRequest): WebResourceResponse =
                miniAppResponse(origin, request) { path ->
                    if (released || (path == "index.html" && !requested.compareAndSet(false, true))) null
                    else store.resource(appId, revision, path)
                }

            override fun onReceivedError(view: WebView, request: WebResourceRequest, error: WebResourceError) {
                if (request.isForMainFrame) fail()
            }

            override fun onReceivedHttpError(view: WebView, request: WebResourceRequest, errorResponse: WebResourceResponse) {
                if (request.isForMainFrame) fail()
            }

            override fun onRenderProcessGone(view: WebView, detail: RenderProcessGoneDetail): Boolean {
                fail()
                return true
            }

            override fun onPageFinished(view: WebView, url: String) {
                if (released || ready || url != entry || !requested.get()) return
                postVisualStateCallback(0, object : VisualStateCallback() {
                    override fun onComplete(requestId: Long) = verify()
                })
            }
        }
        scope.launch {
            delay(10_000)
            if (!ready) fail()
        }
        loadUrl(entry)
    }

    fun refresh(dataVersion: Long) {
        if (!released && version != dataVersion) {
            version = dataVersion
            if (ready) evaluateJavascript("window.mochiRefresh()", null) else refreshPending = true
        }
    }

    fun release() {
        if (released) return
        released = true
        scope.cancel()
        (parent as? ViewGroup)?.removeView(this)
        destroy()
    }
}

private val types = mapOf(
    "html" to "text/html", "css" to "text/css", "js" to "application/javascript",
    "json" to "application/json", "txt" to "text/plain", "svg" to "image/svg+xml",
    "png" to "image/png", "jpg" to "image/jpeg", "jpeg" to "image/jpeg", "webp" to "image/webp",
    "gif" to "image/gif", "woff" to "font/woff", "woff2" to "font/woff2",
)
private val headers = mapOf(
    "Cache-Control" to "no-store",
    "X-Content-Type-Options" to "nosniff",
    "X-DNS-Prefetch-Control" to "off",
    "Content-Security-Policy" to "default-src 'none'; script-src 'self' 'unsafe-inline'; " +
        "style-src 'self' 'unsafe-inline'; img-src 'self' data:; font-src 'self'; " +
        "worker-src 'none'; base-uri 'none'; form-action 'none'; frame-ancestors 'none'; " +
        "sandbox allow-scripts allow-same-origin",
)

internal fun miniAppResponse(origin: String, request: WebResourceRequest, read: (String) -> ByteArray?): WebResourceResponse {
    fun blocked() = WebResourceResponse("text/plain", "UTF-8", 403, "Blocked", headers, byteArrayOf().inputStream())
    val url = request.url.toString()
    if (request.method != "GET" || !url.startsWith("$origin/")) return blocked()
    val path = url.removePrefix("$origin/")
    if (request.isForMainFrame) {
        if (path != "index.html") return blocked()
    } else if (path != "main.js" && path != "style.css" &&
        (path.length > 512 || !path.startsWith("assets/") || !validPath(path))) return blocked()
    val mime = types[path.substringAfterLast('.', "")] ?: return blocked()
    val bytes = runCatching { read(path) }.getOrNull() ?: return blocked()
    if (request.isForMainFrame && bytes.decodeToString().isBlank()) return blocked()
    return WebResourceResponse(mime, "UTF-8", 200, "OK", headers, bytes.inputStream())
}
