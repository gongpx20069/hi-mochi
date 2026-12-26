package com.example.mochi_pet.feature.lab

import android.app.Application
import android.net.Uri
import android.webkit.WebResourceRequest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class)
class MiniAppPageTest {
    private val origin = "https://preview.invalid"

    @Test fun `only a nonempty local entry can be the main document`() {
        val entry = request("$origin/index.html", main = true)
        assertEquals(403, miniAppResponse(origin, entry) { null }.statusCode)
        assertEquals(403, miniAppResponse(origin, entry) { " ".toByteArray() }.statusCode)
        val response = miniAppResponse(origin, entry) { "<p>$it</p>".toByteArray() }
        assertEquals("<p>index.html</p>", response.data.bufferedReader().use { it.readText() })
        assertTrue(response.responseHeaders.getValue("Content-Security-Policy").contains("default-src 'none'"))
        val script = miniAppResponse(origin, request("$origin/assets/layout/main.js")) { it.toByteArray() }
        assertEquals("application/javascript", script.mimeType)
        assertEquals("assets/layout/main.js", script.data.bufferedReader().use { it.readText() })
    }

    @Test fun `blocked requests never reach the revision store`() {
        val requests = listOf(
            request("$origin/index.html"), request("$origin/main.js", main = true),
            request("$origin/main.js", method = "POST"), request("$origin/data/private.json"),
            request("$origin/assets/../main.js"), request("$origin/assets/%2e%2e/main.js"),
            request("$origin/assets/other.html"), request("$origin/main.js?x"),
            request("file:///private"), request("content://private"), request("$origin.other/main.js"),
            request("https://other.invalid/index.html", main = true),
        )
        var reads = 0
        for (request in requests) {
            assertEquals(403, miniAppResponse(origin, request) { reads++; null }.statusCode)
        }
        assertEquals(0, reads)
    }

    @Test fun `bridge has no app selector and rejects unsafe names and oversized values`() {
        assertEquals(listOf("read", "prices.json", ""), parseMiniAppCall("""["read","prices.json",""]"""))
        assertEquals(listOf("set", "water", "1250"), parseMiniAppCall("""["set","water","1250"]"""))
        for (message in listOf(
            """["read","../private.json",""]""", """["get","water","","other"]""",
            """["get","bad\nkey",""]""", """["delete","water",""]""",
            """["set","water","${"水".repeat(22000)}"]""",
        )) {
            assertTrue(runCatching { parseMiniAppCall(message) }.isFailure)
        }
    }

    private fun request(url: String, main: Boolean = false, method: String = "GET") = object : WebResourceRequest {
        override fun getUrl() = Uri.parse(url)
        override fun isForMainFrame() = main
        override fun isRedirect() = false
        override fun hasGesture() = false
        override fun getMethod() = method
        override fun getRequestHeaders() = emptyMap<String, String>()
    }
}
