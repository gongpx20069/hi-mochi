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

    private fun request(url: String) = object : WebResourceRequest {
        override fun getUrl() = Uri.parse(url)
        override fun isForMainFrame() = true
        override fun isRedirect() = false
        override fun hasGesture() = false
        override fun getMethod() = "GET"
        override fun getRequestHeaders() = emptyMap<String, String>()
    }
}
