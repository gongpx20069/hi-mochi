package com.example.mochi_workbuddy

import android.app.Activity
import android.content.Intent
import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.core.net.toUri
import androidx.lifecycle.lifecycleScope
import com.example.mochi_extension.MochiExtensionProtocol
import com.example.mochi_ui.ExtensionSetupScreen
import com.example.mochi_ui.MochiTheme
import com.example.mochi_ui.extensionUiContext
import kotlinx.coroutines.*

class WorkBuddyActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        val ui = extensionUiContext(intent.getStringExtra(MochiExtensionProtocol.EXTRA_UI_LANGUAGE_TAG))
        val store = (application as WorkBuddyApp).store
        val configured = BuildConfig.OAUTH_ORIGIN.isNotEmpty()
        setContent {
            val revision by store.revision.collectAsState()
            val connected = revision.isNotEmpty()
            var busy by remember { mutableStateOf(false) }
            MochiTheme {
                ExtensionSetupScreen(
                    title = ui.getString(R.string.app_name),
                    steps = listOf(ui.getString(R.string.connect), ui.getString(R.string.enable)),
                    step = if (connected) 1 else 0,
                    backLabel = ui.getString(R.string.back), onBack = { finish() },
                    primaryLabel = ui.getString(if (connected) R.string.done else R.string.connect),
                    primaryEnabled = configured || connected, busy = busy, footer = ui.getString(R.string.consent),
                    onPrimary = {
                        if (connected) {
                            setResult(Activity.RESULT_OK)
                            finish()
                        } else lifecycleScope.launch {
                            busy = true
                            try {
                                val state = withContext(Dispatchers.IO) { store.begin() }
                                val url = "${BuildConfig.OAUTH_ORIGIN}/start?state=$state".toUri()
                                startActivity(Intent(Intent.ACTION_VIEW, url))
                            } catch (e: CancellationException) { throw e
                            } catch (_: Exception) {
                                Toast.makeText(ui, ui.getString(R.string.failed), Toast.LENGTH_LONG).show()
                            } finally { busy = false }
                        }
                    },
                ) {
                    Text(ui.getString(when {
                        connected -> R.string.connected
                        !configured -> R.string.unconfigured
                        else -> R.string.help
                    }))
                }
            }
        }
    }
}

class OAuthCallbackActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val uri = intent.data
        if (intent.action != Intent.ACTION_VIEW || uri?.scheme != "mochi-workbuddy" ||
            uri.authority != "oauth" || uri.path != "/callback") {
            finish()
            return
        }
        val state = uri.getQueryParameter("state").orEmpty()
        val ticket = uri.getQueryParameter("ticket").orEmpty()
        intent.data = null
        lifecycleScope.launch {
            try {
                withContext(Dispatchers.IO) { (application as WorkBuddyApp).store.complete(state, ticket) }
                startActivity(Intent(this@OAuthCallbackActivity, WorkBuddyActivity::class.java)
                    .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP))
            } catch (e: CancellationException) { throw e
            } catch (_: Exception) {
                Toast.makeText(applicationContext, R.string.failed, Toast.LENGTH_LONG).show()
            } finally { finish() }
        }
    }
}
