package com.example.mochi_headset

import android.os.Build
import android.content.Context
import android.content.Intent
import android.content.res.Configuration
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.os.Bundle
import android.view.WindowManager
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.lifecycleScope
import com.example.mochi_extension.HeadsetContract
import com.example.mochi_extension.VoiceSessionContract as Contract
import com.example.mochi_ui.MochiTheme
import com.example.mochi_ui.extensionUiContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import java.util.function.Consumer

class HeadsetTurnActivity : ComponentActivity() {
    private var status by mutableIntStateOf(R.string.turn_ready)
    private var turn: Job? = null
    private var waitingForBrowser = false
    private var blurListener: Consumer<Boolean>? = null

    override fun attachBaseContext(newBase: Context) {
        super.attachBaseContext(newBase.extensionUiContext(
            newBase.getSharedPreferences("headset", MODE_PRIVATE).getString("languageTag", null),
        ))
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (savedInstanceState != null || !HeadsetContract.trusted(this) || !HeadsetContract.selected(this)) {
            finish()
            return
        }
        window.addFlags(WindowManager.LayoutParams.FLAG_SECURE or WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        if (Build.VERSION.SDK_INT >= 27) {
            setShowWhenLocked(true)
            setTurnScreenOn(true)
        } else {
            @Suppress("DEPRECATION")
            window.addFlags(WindowManager.LayoutParams.FLAG_SHOW_WHEN_LOCKED or WindowManager.LayoutParams.FLAG_TURN_SCREEN_ON)
        }
        updatePanelBackground(false)
        if (Build.VERSION.SDK_INT >= 31) {
            val listener = Consumer<Boolean>(::updatePanelBackground)
            blurListener = listener
            windowManager.addCrossWindowBlurEnabledListener(mainExecutor, listener)
        }
        setContent { MochiTheme(darkTheme = false) { HeadsetVoicePanel(status) { end() } } }
        positionPanel()
    }

    private fun positionPanel() {
        val density = resources.displayMetrics.density
        window.setLayout(minOf(resources.displayMetrics.widthPixels - (32 * density).toInt(), (420 * density).toInt()),
            WindowManager.LayoutParams.WRAP_CONTENT)
        window.attributes = window.attributes.apply {
            gravity = Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL
            y = (20 * density).toInt()
        }
    }

    private fun updatePanelBackground(blurEnabled: Boolean) {
        val density = resources.displayMetrics.density
        window.setBackgroundDrawable(GradientDrawable().apply {
            cornerRadius = 28 * density
            setColor(if (blurEnabled) 0xE6FFF9F4.toInt() else 0xFFFFF9F4.toInt())
            setStroke(1, 0xCCFFFFFF.toInt())
        })
        if (Build.VERSION.SDK_INT >= 31) window.setBackgroundBlurRadius(if (blurEnabled) (24 * density).toInt() else 0)
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        positionPanel()
    }

    override fun onDestroy() {
        if (Build.VERSION.SDK_INT >= 31) blurListener?.let(windowManager::removeCrossWindowBlurEnabledListener)
        super.onDestroy()
    }

    override fun onResume() {
        super.onResume()
        if (isFinishing || turn != null) return
        startTurn()
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        if (!isFinishing && waitingForBrowser) startTurn()
    }

    private fun startTurn() {
        val previous = turn
        waitingForBrowser = false
        android.util.Log.i("MochiHeadset", "turn_started")
        val next = lifecycleScope.launch(start = CoroutineStart.LAZY) {
            previous?.cancelAndJoin()
            try {
                end(executeHeadsetTurn(this@HeadsetTurnActivity, { status = it }, { waitingForBrowser = it }) {
                    end(R.string.turn_route)
                })
            } finally {
                if (turn == coroutineContext[Job] && !isFinishing) finish()
            }
        }
        turn = next
        next.start()
    }

    private fun end(message: Int? = null) {
        if (isFinishing) return
        turn?.cancel()
        if (message != null) Toast.makeText(this, message, Toast.LENGTH_SHORT).show()
        finish()
    }

    override fun onPause() {
        if (turn != null && !waitingForBrowser) end()
        super.onPause()
    }
}

internal suspend fun executeHeadsetTurn(
    context: Context, status: (Int) -> Unit, waitingForBrowser: (Boolean) -> Unit = {}, routeLost: () -> Unit,
): Int? =
    try {
        HeadsetAudioRoute(context, routeLost).use { route ->
            if (!route.canPlay()) R.string.turn_route else VoiceSessionClient(context, route.options).use { voice ->
                runHeadsetTurn(voice, route, context.getString(R.string.turn_browser), waitingForBrowser, status)
            }
        }
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (failure: VoiceSessionFailure) {
        when (failure.status) {
            Contract.ENDED -> null
            Contract.MICROPHONE_PERMISSION -> R.string.turn_permission
            Contract.PROVIDER_REQUIRED -> R.string.turn_provider
            Contract.TIMED_OUT -> R.string.turn_timeout
            else -> R.string.turn_failed
        }
    } catch (_: Exception) {
        R.string.turn_failed
    }

@Composable
internal fun HeadsetVoicePanel(status: Int, onClose: () -> Unit) {
        Surface(Modifier.fillMaxWidth().testTag("headset-voice-panel"),
            shape = RoundedCornerShape(28.dp), color = Color.Transparent,
            contentColor = Color(0xFF302724)) {
            Row(Modifier.padding(12.dp), horizontalArrangement = Arrangement.spacedBy(12.dp),
                verticalAlignment = Alignment.CenterVertically) {
                Canvas(Modifier.size(52.dp)) {
                    drawRoundRect(Color(0xFFFFD6C3), cornerRadius = CornerRadius(size.width * 0.42f))
                    for (x in listOf(0.35f, 0.65f)) {
                        drawOval(Color(0xFF39303C), Offset(size.width * x - 2.dp.toPx(), size.height * 0.36f),
                            Size(4.dp.toPx(), 8.dp.toPx()))
                    }
                    drawArc(Color(0xFF39303C), 0f, 180f, false,
                        Offset(size.width * 0.40f, size.height * 0.52f), Size(size.width * 0.20f, size.height * 0.12f),
                        style = androidx.compose.ui.graphics.drawscope.Stroke(1.5.dp.toPx()))
                }
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(stringResource(R.string.app_name), style = MaterialTheme.typography.labelMedium,
                        color = Color(0xFF514841))
                    Text(stringResource(status), style = MaterialTheme.typography.titleMedium, color = Color(0xFF302724))
                }
                IconButton(onClick = onClose) {
                    Icon(painterResource(R.drawable.ic_close), contentDescription = stringResource(R.string.turn_end),
                        tint = Color(0xFF302724))
            }
        }
    }
}

internal suspend fun runHeadsetTurn(
    voice: VoiceSession, route: HeadsetRoute, browserCue: String = "",
    waitingForBrowser: (Boolean) -> Unit = {}, status: (Int) -> Unit,
): Int? {
    if (!route.canPlay()) return R.string.turn_route
    voice.request(Contract.PREPARE, "")
    var reply: String
    while (true) {
        val browser = voice.status() == Contract.BROWSER
        val question = voice.status() == Contract.QUESTION
        if (browser) {
            if (!route.canPlay()) return R.string.turn_route
            status(R.string.turn_speaking)
            voice.request(Contract.PROMPT, browserCue)
        }
        val query = if (browser) "" else try {
            if (!route.acquireInput()) return R.string.turn_microphone
            if (question) status(R.string.turn_speaking)
            voice.request(if (question) Contract.PROMPT else Contract.ACKNOWLEDGE, "")
            var transcript = ""
            if (voice.status() != Contract.ASSISTANCE_RESOLVED) {
                status(R.string.turn_listening)
                transcript = withTimeoutOrNull(90_000) { voice.request(Contract.LISTEN, "") } ?: return R.string.turn_failed
                if (voice.status() == Contract.RECOGNITION_RETRYABLE) {
                    status(R.string.turn_speaking)
                    voice.request(Contract.RETRY_INPUT, "")
                    if (voice.status() != Contract.ASSISTANCE_RESOLVED) {
                        status(R.string.turn_listening)
                        transcript = withTimeoutOrNull(90_000) { voice.request(Contract.LISTEN, "") }
                            ?: return R.string.turn_failed
                    }
                }
            }
            transcript
        } finally {
            route.releaseInput()
        }
        if (!browser && query.isBlank() && voice.status() !in setOf(Contract.REPORT_READY, Contract.ASSISTANCE_RESOLVED)) return null
        status(R.string.turn_thinking)
        waitingForBrowser(browser)
        reply = try {
            voice.request(if (question || browser) Contract.CONTINUE else Contract.REPLY, query)
        } finally {
            waitingForBrowser(false)
        }
        if (voice.status() == Contract.OK) break
    }
    if (reply.isBlank()) return R.string.turn_failed
    if (!route.canPlay()) return R.string.turn_route
    status(R.string.turn_speaking)
    voice.request(Contract.SPEAK, reply)
    return null
}
