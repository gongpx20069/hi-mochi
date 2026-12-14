package com.example.mochi_pet.feature.home

import android.graphics.Bitmap
import android.graphics.Rect
import android.os.Handler
import android.os.Looper
import android.view.PixelCopy
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.filters.SdkSuppress
import com.example.mochi_pet.MainActivity
import com.example.mochi_pet.core.presentation.CardHtml
import com.example.mochi_pet.platform.presentation.CardWebView
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
@SdkSuppress(minSdkVersion = 29)
class HtmlCardSmokeTest {
    @get:Rule val compose = createAndroidComposeRule<MainActivity>()

    @Test fun offlineSvgPaintsWithoutJavaScriptAndDisposalReleasesTheView() {
        val ready = AtomicBoolean()
        val failed = AtomicBoolean()
        val released = AtomicBoolean()
        val visible = mutableStateOf(true)
        lateinit var cardView: CardWebView
        val html = CardHtml.parse("""
            <svg viewBox="0 0 200 100" width="200" role="img" aria-label="Two bars">
              <rect x="0" y="0" width="80" height="100" fill="#ff0000"/>
              <rect x="100" y="0" width="80" height="100" fill="#0000ff"/>
            </svg>
        """.trimIndent())
        compose.runOnUiThread {
            compose.activity.setContent {
                MaterialTheme {
                    Box(Modifier.size(300.dp, 200.dp)) {
                        if (visible.value) AndroidView(
                            modifier = Modifier.fillMaxSize(),
                            factory = { context ->
                                CardWebView(context).apply {
                                    cardView = this
                                    show(html, 0, { ready.set(true) }, { failed.set(true) })
                                }
                            },
                            onRelease = { it.release(); released.set(true) },
                        )
                    }
                }
            }
        }
        try {
            compose.waitUntil(30_000) { ready.get() || failed.get() }
            assertFalse("Offline card renderer failed", failed.get())
            val painted = AtomicBoolean()
            compose.runOnUiThread {
                assertFalse(cardView.settings.javaScriptEnabled)
                assertTrue("WebView must have a viewport", cardView.width > 0 && cardView.height > 0)
                cardView.viewTreeObserver.registerFrameCommitCallback { painted.set(true) }
                cardView.invalidate()
            }
            compose.waitUntil(5_000) { painted.get() }
            val bitmap = captureWebView(cardView)
            try {
                var red = 0
                var blue = 0
                for (y in 0 until bitmap.height step 4) for (x in 0 until bitmap.width step 4) {
                    when (bitmap.getPixel(x, y)) {
                        android.graphics.Color.RED -> red++
                        android.graphics.Color.BLUE -> blue++
                    }
                }
                assertTrue("SVG red bar was not painted (${bitmap.width}x${bitmap.height}, red=$red, blue=$blue)", red > 20)
                assertTrue("SVG blue bar was not painted (${bitmap.width}x${bitmap.height}, red=$red, blue=$blue)", blue > 20)
            } finally {
                bitmap.recycle()
            }
        } finally {
            compose.runOnUiThread { visible.value = false }
            compose.waitForIdle()
        }
        assertTrue("Closing must destroy the card WebView", released.get())
    }

    private fun captureWebView(view: CardWebView): Bitmap {
        val completed = CountDownLatch(1)
        var result = PixelCopy.ERROR_UNKNOWN
        val bitmap = compose.runOnUiThread {
            val location = IntArray(2)
            view.getLocationInWindow(location)
            Bitmap.createBitmap(view.width, view.height, Bitmap.Config.ARGB_8888).also {
                // Capture the committed window buffer, including Chromium's platform rendering.
                PixelCopy.request(
                    compose.activity.window,
                    Rect(location[0], location[1], location[0] + view.width, location[1] + view.height),
                    it, { status -> result = status; completed.countDown() }, Handler(Looper.getMainLooper()),
                )
            }
        }
        if (!completed.await(5, TimeUnit.SECONDS) || result != PixelCopy.SUCCESS) {
            bitmap.recycle()
            fail("Could not capture the committed WebView frame: $result")
        }
        return bitmap
    }
}
