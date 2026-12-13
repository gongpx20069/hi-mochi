package com.example.mochi_pet.feature.home

import android.util.AndroidRuntimeException
import android.util.Log
import android.view.View
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.viewinterop.AndroidView
import com.example.mochi_pet.core.presentation.CardHtml
import com.example.mochi_pet.platform.presentation.CardWebView
import kotlinx.coroutines.delay

@Composable
internal fun HtmlCardContent(html: CardHtml, accent: Color, modifier: Modifier = Modifier) {
    key(html) {
        var ready by remember { mutableStateOf(false) }
        var failed by remember { mutableStateOf(false) }
        val fontScale = LocalDensity.current.fontScale
        LaunchedEffect(html) {
            delay(10_000)
            if (!ready && !failed) {
                Log.w("MochiCard", "Card render timed out")
                failed = true
            }
        }
        Box(modifier) {
            if (failed) {
                Text("Could not display the visual card. The text summary is shown above.", color = Color(0xFF6F5964))
            } else {
                AndroidView(
                    modifier = Modifier.fillMaxSize(),
                    factory = { context ->
                        try {
                            CardWebView(context).apply {
                                show(html, accent.toArgb(), { ready = true }, { failed = true })
                            }
                        } catch (_: AndroidRuntimeException) {
                            Log.w("MochiCard", "Card WebView unavailable")
                            failed = true
                            View(context)
                        }
                    },
                    update = { view ->
                        if (view is CardWebView) view.settings.textZoom = (fontScale * 100).toInt()
                    },
                    onRelease = { view -> if (view is CardWebView) view.release() },
                )
                if (!ready) Text("Loading card...", color = Color(0xFF6F5964))
            }
        }
    }
}
