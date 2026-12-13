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
        webViewClient = object : WebViewClient() {
            override fun shouldInterceptRequest(view: WebView, request: WebResourceRequest) =
                blockedResource()

            override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest) = true

            @Deprecated("Legacy WebView callback")
            override fun shouldOverrideUrlLoading(view: WebView, url: String) = true

            override fun onPageFinished(view: WebView, url: String) {
                if (!released && url == ORIGIN) {
                    postVisualStateCallback(0, object : VisualStateCallback() {
                        override fun onComplete(requestId: Long) {
                            if (!released) onReady()
                        }
                    })
                }
            }

            override fun onReceivedError(view: WebView, request: WebResourceRequest, error: WebResourceError) {
                if (!released && request.isForMainFrame) {
                    Log.w(TAG, "Card page failed: ${error.errorCode}")
                    onFailure()
                }
            }

            override fun onRenderProcessGone(view: WebView, detail: RenderProcessGoneDetail): Boolean {
                if (!released) {
                    Log.w(TAG, "Card renderer terminated")
                    release()
                    onFailure()
                }
                return true
            }
        }
        loadDataWithBaseURL(ORIGIN, html.document(accent), "text/html", "UTF-8", null)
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
