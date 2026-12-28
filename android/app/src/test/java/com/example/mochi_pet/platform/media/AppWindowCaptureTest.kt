package com.example.mochi_pet.platform.media

import android.app.Application
import android.view.accessibility.AccessibilityNodeInfo
import com.example.mochi_pet.core.agent.tool.ModelImageAttachment
import com.example.mochi_pet.core.media.MediaFailure
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
class AppWindowCaptureTest {
    private val target = CaptureTarget(12, "example.com", listOf("Search"))
    private val image = ModelImageAttachment("image/jpeg", byteArrayOf(1))

    @Test fun `private foreign opaque and redacted descendants veto the entire capture`() {
        fun node() = AccessibilityNodeInfo().apply {
            packageName = "fixture.app"
            className = "android.widget.TextView"
            isVisibleToUser = true
            text = "Search"
        }
        assertEquals(1, inspectCaptureTree(node(), "fixture.app").size)
        for (child in listOf(
            node().apply { isPassword = true },
            node().apply { hintText = "验证码" },
            node().apply { text = "sample@example.com" },
            node().apply { packageName = "fixture.other" },
            node().apply { className = "android.webkit.WebView" },
        )) {
            val root = node()
            shadowOf(root).addChild(child)
            assertThrows(MediaFailure::class.java) { inspectCaptureTree(root, "fixture.app") }
        }
    }

    @Test fun `each attempt needs fresh consent even after successful capture`() {
        val captured = mutableListOf<Int>()
        val capture: suspend (Int) -> ModelImageAttachment = { captured += it; image }
        assertEquals(image, runBlocking { captureWithConsent({ target }, { true }, capture) })
        assertThrows(MediaFailure::class.java) {
            runBlocking { captureWithConsent({ target }, { false }, capture) }
        }
        assertEquals(listOf(target.windowId), captured)
    }

    @Test fun `window change during consent blocks dispatch and content change during capture discards image`() {
        for (changeAt in 2..3) {
            var inspections = 0
            var captures = 0
            assertThrows(MediaFailure::class.java) {
                runBlocking {
                    captureWithConsent(
                        inspect = {
                            if (++inspections < changeAt) target
                            else if (changeAt == 2) target.copy(windowId = 42)
                            else target.copy(controls = listOf("Other"))
                        },
                        consent = { true },
                        capture = { captures++; image },
                    )
                }
            }
            assertEquals(changeAt - 2, captures)
        }
    }
}
