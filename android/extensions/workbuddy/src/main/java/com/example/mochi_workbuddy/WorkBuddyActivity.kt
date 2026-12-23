package com.example.mochi_workbuddy

import android.annotation.SuppressLint
import android.app.Activity
import android.net.Uri
import android.os.Bundle
import android.webkit.CookieManager
import android.webkit.WebResourceRequest
import android.webkit.WebSettings
import android.webkit.WebStorage
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.unit.dp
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
        setContent {
            val revision by store.revision.collectAsState()
            val connected = revision.isNotEmpty()
            val scope = rememberCoroutineScope()
            var busy by remember { mutableStateOf(false) }
            var login by remember { mutableStateOf(false) }
            var devices by remember { mutableStateOf<List<DesktopDevice>?>(null) }
            var error by remember { mutableStateOf<String?>(null) }
            fun perform(action: suspend () -> Unit) {
                scope.launch {
                    busy = true
                    error = null
                    try { action() }
                    catch (e: CancellationException) { throw e }
                    catch (_: AuthorizationExpired) { error = ui.getString(R.string.sign_in_again) }
                    catch (_: Exception) { error = ui.getString(R.string.failed) }
                    finally { busy = false }
                }
            }
            MochiTheme {
                ExtensionSetupScreen(
                    title = ui.getString(R.string.app_name),
                    steps = listOf(ui.getString(R.string.sign_in), ui.getString(R.string.select_computer), ui.getString(R.string.enable)),
                    step = if (connected) 2 else if (devices != null) 1 else 0,
                    backLabel = ui.getString(R.string.back), onBack = { finish() },
                    primaryLabel = ui.getString(if (connected) R.string.done else R.string.sign_in),
                    busy = busy, footer = ui.getString(R.string.consent),
                    onPrimary = {
                        if (connected) { setResult(Activity.RESULT_OK); finish() }
                        else { error = null; login = true }
                    },
                ) {
                    Text(ui.getString(if (connected) R.string.connected else R.string.help))
                    error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
                    if (!connected) devices?.let { list ->
                        if (list.isEmpty()) Text(ui.getString(R.string.no_devices))
                        for (device in list) {
                            OutlinedButton(
                                enabled = !busy && device.allowed,
                                onClick = { perform { withContext(Dispatchers.IO) { store.chooseDevice(device.id) } } },
                                modifier = Modifier.fillMaxWidth(),
                            ) { Text(device.name) }
                            if (!device.allowed) Text(ui.getString(R.string.allow_remote))
                        }
                    }
                }
                if (login) WorkBuddyLogin(
                    closeText = ui.getString(R.string.back), doneText = ui.getString(R.string.read_devices),
                    busy = busy, error = error,
                    close = { if (!busy) login = false },
                    complete = { cookie ->
                        perform {
                            devices = withContext(Dispatchers.IO) { store.signIn(cookie) }
                            login = false
                        }
                    },
                )
            }
        }
    }
}

@SuppressLint("SetJavaScriptEnabled")
@Composable
private fun WorkBuddyLogin(
    closeText: String, doneText: String, busy: Boolean, error: String?,
    close: () -> Unit, complete: (String) -> Unit,
) {
    var web by remember { mutableStateOf<WebView?>(null) }
    DisposableEffect(Unit) {
        onDispose {
            web?.stopLoading()
            web?.clearCache(true)
            web?.destroy()
            WebStorage.getInstance().deleteAllData()
            CookieManager.getInstance().removeAllCookies(null)
            CookieManager.getInstance().flush()
        }
    }
    Dialog(onDismissRequest = close, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(modifier = Modifier.fillMaxSize()) {
            Column(Modifier.fillMaxSize().systemBarsPadding()) {
                Row(Modifier.fillMaxWidth().padding(8.dp), horizontalArrangement = Arrangement.SpaceBetween) {
                    TextButton(onClick = close, enabled = !busy) { Text(closeText) }
                    TextButton(onClick = {
                        val uri = web?.url?.let(Uri::parse)
                        if (uri?.scheme == "https" && uri.host == "www.workbuddy.cn") {
                            complete(CookieManager.getInstance().getCookie(WORKBUDDY_ORIGIN).orEmpty())
                        }
                    }, enabled = !busy) { Text(doneText) }
                }
                Text(WORKBUDDY_ORIGIN, Modifier.padding(horizontal = 16.dp))
                error?.let { Text(it, Modifier.padding(16.dp), color = MaterialTheme.colorScheme.error) }
                if (busy) LinearProgressIndicator(Modifier.fillMaxWidth())
                AndroidView(modifier = Modifier.weight(1f).fillMaxWidth(), factory = { context ->
                    WebView(context).also { view ->
                        web = view
                        view.settings.apply {
                            javaScriptEnabled = true
                            domStorageEnabled = true
                            allowFileAccess = false
                            allowContentAccess = false
                            mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
                            cacheMode = WebSettings.LOAD_NO_CACHE
                        }
                        view.webViewClient = object : WebViewClient() {
                            override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest) =
                                request.url.scheme != "https"
                        }
                        val cookies = CookieManager.getInstance()
                        cookies.setAcceptThirdPartyCookies(view, false)
                        WebStorage.getInstance().deleteAllData()
                        cookies.removeAllCookies { view.loadUrl("$WORKBUDDY_ORIGIN/app") }
                    }
                })
            }
        }
    }
}
