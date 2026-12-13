package com.example.mochi_pet.feature.home

import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.example.mochi_pet.MainActivity
import com.example.mochi_pet.core.presentation.CardHtml
import com.example.mochi_pet.platform.presentation.CardWebView
import java.util.concurrent.atomic.AtomicBoolean
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class HtmlCardSmokeTest {
    @get:Rule val compose = createAndroidComposeRule<MainActivity>()

    @Test fun offlineSvgPaintsWithoutJavaScriptAndDisposalReleasesTheView() {
        val ready = AtomicBoolean()
        val failed = AtomicBoolean()
        val released = AtomicBoolean()
        val visible = mutableStateOf(true)
        val html = CardHtml.parse("""
            <svg viewBox="0 0 200 100" width="200" role="img" aria-label="Two bars">
              <rect x="0" y="0" width="80" height="100" fill="#ff0000"/>
              <rect x="100" y="0" width="80" height="100" fill="#0000ff"/>
            </svg>
        """.trimIndent())
        compose.runOnUiThread {
            compose.activity.setContent {
                MaterialTheme {
                    Box(Modifier.size(300.dp, 200.dp).testTag("html-card-fixture")) {
                        if (visible.value) AndroidView(
                            factory = { context ->
                                CardWebView(context).apply {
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
            val bitmap = compose.onNodeWithTag("html-card-fixture").captureToImage().asAndroidBitmap()
            try {
                var red = 0
                var blue = 0
                for (y in 0 until bitmap.height step 4) for (x in 0 until bitmap.width step 4) {
                    when (bitmap.getPixel(x, y)) {
                        android.graphics.Color.RED -> red++
                        android.graphics.Color.BLUE -> blue++
                    }
                }
                assertTrue("SVG red bar was not painted", red > 20)
                assertTrue("SVG blue bar was not painted", blue > 20)
            } finally {
                bitmap.recycle()
            }
        } finally {
            compose.runOnUiThread { visible.value = false }
            compose.waitForIdle()
        }
        assertTrue("Closing must destroy the card WebView", released.get())
    }
}
