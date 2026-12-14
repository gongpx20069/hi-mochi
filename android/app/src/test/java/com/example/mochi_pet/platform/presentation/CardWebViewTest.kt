package com.example.mochi_pet.platform.presentation

import android.app.Application
import android.net.Uri
import android.webkit.CookieManager
import android.webkit.RenderProcessGoneDetail
import android.webkit.WebResourceRequest
import android.webkit.WebView
import androidx.test.core.app.ApplicationProvider
import com.example.mochi_pet.core.presentation.CardHtml
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class)
class CardWebViewTest {
    @Test fun `only the host main document is served from validated memory`() {
        val html = CardHtml.parse("<p>Card</p>")
        val card = CardWebView(ApplicationProvider.getApplicationContext()).apply {
            show(html, 0, {}, { fail("Unexpected failure") })
        }
        try {
            assertEquals(CardWebView.ORIGIN, shadowOf(card).lastLoadedUrl)
            val response = card.webViewClient.shouldInterceptRequest(card, request(CardWebView.ORIGIN))!!
            assertEquals(200, response.statusCode)
            assertEquals("text/html", response.mimeType)
            assertEquals(html.document(0), response.data.bufferedReader().use { it.readText() })
            for (request in listOf(
                request(CardWebView.ORIGIN, mainFrame = false),
                request(CardWebView.ORIGIN, method = "POST"),
                request("${CardWebView.ORIGIN}?other"),
            )) {
                assertEquals(403, card.webViewClient.shouldInterceptRequest(card, request)!!.statusCode)
                assertTrue(card.webViewClient.shouldOverrideUrlLoading(card, request))
            }
        } finally {
            card.release()
        }
    }

    @Test fun `main frame HTTP errors fail once and cannot report visual readiness`() {
        var failures = 0
        var ready = 0
        val card = CardWebView(ApplicationProvider.getApplicationContext()).apply {
            show(CardHtml.parse("<p>Card</p>"), 0, { ready++ }, { failures++ })
        }
        try {
            val client = card.webViewClient
            val response = client.shouldInterceptRequest(card, request("https://example.com"))!!
            client.onReceivedHttpError(card, request("https://example.com", mainFrame = false), response)
            assertEquals(0, failures)
            client.onReceivedHttpError(card, request(CardWebView.ORIGIN), response)
            client.onReceivedHttpError(card, request(CardWebView.ORIGIN), response)
            client.onPageFinished(card, CardWebView.ORIGIN)
            assertEquals(1, failures)
            assertEquals(0, ready)
        } finally {
            card.release()
        }
    }

    @Test fun `card blocks active capabilities requests and navigation without changing Browser cookies`() {
        val context = ApplicationProvider.getApplicationContext<Application>()
        val browser = WebView(context)
        browser.settings.javaScriptEnabled = true
        CookieManager.getInstance().setCookie("https://example.com", "fixture=retained")
        val card = CardWebView(context).apply {
            show(CardHtml.parse("<p>Card</p>"), 0, {}, { fail("Unexpected failure") })
        }
        try {
            assertFalse(card.settings.javaScriptEnabled)
            assertFalse(card.settings.domStorageEnabled)
            assertFalse(card.settings.allowFileAccess)
            assertFalse(card.settings.allowContentAccess)
            assertTrue(card.settings.blockNetworkLoads)
            assertTrue(card.settings.blockNetworkImage)
            assertFalse(CookieManager.getInstance().acceptThirdPartyCookies(card))
            for (url in listOf("https://example.com", "file:///private", "content://private", "data:text/html,test", "https://mochi-card.invalid/extra")) {
                val request = request(url)
                assertTrue(card.webViewClient.shouldOverrideUrlLoading(card, request))
                assertEquals(403, card.webViewClient.shouldInterceptRequest(card, request)!!.statusCode)
            }
            card.release()
            card.release()
            assertTrue(shadowOf(card).wasDestroyCalled())
            assertTrue(browser.settings.javaScriptEnabled)
            assertEquals("fixture=retained", CookieManager.getInstance().getCookie("https://example.com"))
            assertFalse(shadowOf(browser).wasDestroyCalled())
        } finally {
            card.release()
            browser.destroy()
        }
    }

    @Test fun `renderer termination releases only its card and ignores late callbacks`() {
        var failures = 0
        var ready = 0
        val card = CardWebView(ApplicationProvider.getApplicationContext()).apply {
            show(CardHtml.parse("<p>Card</p>"), 0, { ready++ }, { failures++ })
        }
        val client = card.webViewClient
        assertTrue(client.onRenderProcessGone(card, object : RenderProcessGoneDetail() {
            override fun didCrash() = true
            override fun rendererPriorityAtExit() = 0
        }))
        client.onPageFinished(card, CardWebView.ORIGIN)
        assertEquals(1, failures)
        assertEquals(0, ready)
        assertTrue(shadowOf(card).wasDestroyCalled())
    }

    private fun request(url: String, mainFrame: Boolean = true, method: String = "GET") = object : WebResourceRequest {
        override fun getUrl() = Uri.parse(url)
        override fun isForMainFrame() = mainFrame
        override fun isRedirect() = false
        override fun hasGesture() = false
        override fun getMethod() = method
        override fun getRequestHeaders() = emptyMap<String, String>()
    }
}
