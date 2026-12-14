package com.example.mochi_pet.platform.presentation

import android.content.Context
import android.graphics.Color
import android.util.Log
import android.view.ViewGroup
import android.webkit.CookieManager
import android.webkit.RenderProcessGoneDetail
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import com.example.mochi_pet.core.presentation.CardHtml

internal class CardWebView(context: Context) : WebView(context) {
    private var released = false
    private var loaded = false
    private var failed = false

    init {
        setBackgroundColor(Color.TRANSPARENT)
        importantForAutofill = IMPORTANT_FOR_AUTOFILL_NO_EXCLUDE_DESCENDANTS
        settings.apply {
            javaScriptEnabled = false
            domStorageEnabled = false
            allowFileAccess = false
            allowContentAccess = false
            blockNetworkLoads = true
            blockNetworkImage = true
            mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
            cacheMode = WebSettings.LOAD_NO_CACHE
            javaScriptCanOpenWindowsAutomatically = false
            setSupportMultipleWindows(false)
        }
        CookieManager.getInstance().setAcceptThirdPartyCookies(this, false)
    }

    fun show(html: CardHtml, accent: Int, onReady: () -> Unit, onFailure: () -> Unit) {
        check(!released && !loaded) { "A card WebView belongs to one presentation" }
        loaded = true
        val document = html.document(accent).toByteArray(Charsets.UTF_8)
        fun fail(message: String) {
            if (!released && !failed) {
                failed = true
                Log.w(TAG, message)
                onFailure()
            }
        }
        webViewClient = object : WebViewClient() {
            override fun shouldInterceptRequest(view: WebView, request: WebResourceRequest): WebResourceResponse =
                if (request.isForMainFrame && request.method == "GET" && request.url.toString() == ORIGIN) {
                    WebResourceResponse(
                        "text/html", "UTF-8", 200, "OK", mapOf("Cache-Control" to "no-store"),
                        document.inputStream(),
                    )
                } else {
                    blockedResource()
                }

            override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest) = true

            @Deprecated("Legacy WebView callback")
            override fun shouldOverrideUrlLoading(view: WebView, url: String) = true

            override fun onPageFinished(view: WebView, url: String) {
                if (!released && !failed && url == ORIGIN) {
                    postVisualStateCallback(0, object : VisualStateCallback() {
                        override fun onComplete(requestId: Long) {
                            if (!released && !failed) onReady()
                        }
                    })
                }
            }

            override fun onReceivedError(view: WebView, request: WebResourceRequest, error: WebResourceError) {
                if (request.isForMainFrame) fail("Card page failed: ${error.errorCode}")
            }

            override fun onReceivedHttpError(view: WebView, request: WebResourceRequest, errorResponse: WebResourceResponse) {
                if (request.isForMainFrame) fail("Card page failed: HTTP ${errorResponse.statusCode}")
            }

            override fun onRenderProcessGone(view: WebView, detail: RenderProcessGoneDetail): Boolean {
                fail("Card renderer terminated")
                release()
                return true
            }
        }
        loadUrl(ORIGIN)
    }

    fun release() {
        if (released) return
        released = true
        stopLoading()
        webViewClient = WebViewClient()
        webChromeClient = null
        (parent as? ViewGroup)?.removeView(this)
        destroy()
    }

    companion object {
        const val ORIGIN = "https://mochi-card.invalid/"
        private const val TAG = "MochiCard"

        private fun blockedResource() = WebResourceResponse(
            "text/plain", "UTF-8", 403, "Blocked", mapOf("Cache-Control" to "no-store"),
            ByteArray(0).inputStream(),
        )
    }
}
