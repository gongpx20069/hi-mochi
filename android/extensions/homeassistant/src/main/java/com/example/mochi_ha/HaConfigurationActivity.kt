package com.example.mochi_ha

import android.Manifest
import android.app.Activity
import android.app.Application
import android.content.ActivityNotFoundException
import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.core.net.toUri
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import com.example.mochi_extension.MochiExtensionProtocol
import com.example.mochi_ui.ExtensionHeading
import com.example.mochi_ui.ExtensionSetupScreen
import com.example.mochi_ui.MochiTheme
import com.example.mochi_ui.extensionUiContext
import java.io.IOException
import java.util.UUID
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import okhttp3.Dns

internal class HaSetupViewModel(application: Application) : AndroidViewModel(application) {
    val repository = (application as HaApplication).repository
    var editing by mutableStateOf(false)
    var name by mutableStateOf("")
    var endpoint by mutableStateOf("https://homeassistant.local:8123/api/mcp/assist")
    var token by mutableStateOf("")
    var useToken by mutableStateOf(false)
    var allowLan by mutableStateOf(false)
    var allowHttp by mutableStateOf(false)
    var busy by mutableStateOf(false)
        private set
    var error by mutableStateOf<HaError?>(null)
    var candidate by mutableStateOf<HaConnection?>(null)
        private set
    var selected by mutableStateOf(emptySet<String>())
    var removing by mutableStateOf<HaConnection?>(null)
    private var original: HaConnection? = null
    private var operation: Job? = null

    fun edit(connection: HaConnection?) {
        original = connection
        name = connection?.name.orEmpty()
        endpoint = connection?.endpoint ?: "https://homeassistant.local:8123/api/mcp/assist"
        token = ""
        useToken = connection?.refreshToken == null && connection != null
        allowLan = connection?.allowLan ?: false
        allowHttp = connection?.allowHttp ?: false
        candidate = null
        selected = emptySet()
        error = null
        editing = true
    }

    fun back() {
        operation?.cancel()
        if (candidate != null) candidate = null else {
            token = ""
            original = null
            editing = false
        }
    }

    fun connect(openBrowser: suspend (String) -> Unit) = operate {
        val previous = original
        val retained = previous?.takeIf { it.endpoint == endpoint.trim() }
        val draft = HaConnection(
            id = previous?.id ?: UUID.randomUUID().toString(),
            name = name.trim(), endpoint = endpoint.trim(), allowLan = allowLan, allowHttp = allowHttp,
            accessToken = if (useToken) token.ifBlank { retained?.takeIf { it.refreshToken == null }?.accessToken.orEmpty() }
                else "pending",
        )
        validateConnections(listOf(draft))
        requireHa(!allowLan || repository.lanPermissionGranted(), HaError.NETWORK_POLICY)
        withContext(Dispatchers.IO) { HaNetwork.validateAddresses(Dns.SYSTEM.lookup(HaNetwork.url(draft).host), draft) }
        val authenticated = if (useToken) draft else HaOAuth.authorize(draft, openBrowser)
        val client = HaMcpClient(authenticated)
        val tools = client.withSession { tools() }
        currentCoroutineContext().ensureActive()
        candidate = authenticated.copy(tools = tools)
        // Retain selections only for unchanged credentials and schemas, never for a different server/account.
        selected = if (useToken && retained?.accessToken == authenticated.accessToken) {
            retained.allowed.intersect(tools.map { it.fingerprint }.toSet())
        } else emptySet()
        token = ""
    }

    fun save(done: () -> Unit) = operate {
        val config = candidate ?: throw HaException(HaError.INVALID_INPUT)
        repository.save(config.copy(allowed = selected), original?.revision)
        currentCoroutineContext().ensureActive()
        candidate = null
        token = ""
        done()
    }

    fun remove(connection: HaConnection) = operate { repository.remove(connection.id, connection.revision) }

    private fun operate(action: suspend () -> Unit) {
        if (busy) return
        busy = true
        error = null
        operation = viewModelScope.launch {
            try { withTimeout(240_000) { action() }
            } catch (_: TimeoutCancellationException) { error = HaError.TIMEOUT
            } catch (cancelled: CancellationException) { throw cancelled
            } catch (failure: HaException) { error = failure.code
            } catch (_: IOException) { error = HaError.CONNECTION
            } catch (_: ActivityNotFoundException) { error = HaError.AUTHORIZATION
            } finally { busy = false }
        }
    }
}

class HaConfigurationActivity : ComponentActivity() {
    private val model: HaSetupViewModel by viewModels()
    private val permission = registerForActivityResult(ActivityResultContracts.RequestPermission()) {
        if (it) connect() else model.error = HaError.NETWORK_POLICY
    }

    private fun connect() {
        model.connect { url -> startActivity(Intent(Intent.ACTION_VIEW, url.toUri())) }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        enableEdgeToEdge(
            statusBarStyle = androidx.activity.SystemBarStyle.dark(android.graphics.Color.TRANSPARENT),
            navigationBarStyle = androidx.activity.SystemBarStyle.dark(android.graphics.Color.TRANSPARENT),
        )
        val localized = extensionUiContext(intent.getStringExtra(MochiExtensionProtocol.EXTRA_UI_LANGUAGE_TAG))
        fun text(id: Int) = localized.getString(id)
        setContent {
            val stored by model.repository.state.collectAsStateWithLifecycle()
            val candidate = model.candidate
            val back = { if (model.editing) model.back() else finish() }
            BackHandler(model.editing, onBack = back)
            MochiTheme {
                ExtensionSetupScreen(
                    title = text(R.string.app_name),
                    steps = listOf(text(R.string.connection), text(R.string.tools), text(R.string.enable)),
                    step = if (candidate != null) 1 else 0,
                    backLabel = text(R.string.back), onBack = back,
                    primaryLabel = text(when {
                        !model.editing -> R.string.add_connection
                        candidate == null -> R.string.connect
                        else -> R.string.save
                    }),
                    onPrimary = {
                        when {
                            !model.editing -> model.edit(null)
                            candidate != null -> model.save { setResult(Activity.RESULT_OK); finish() }
                            model.allowLan && Build.VERSION.SDK_INT >= 37 && !model.repository.lanPermissionGranted() ->
                                permission.launch(Manifest.permission.ACCESS_LOCAL_NETWORK)
                            else -> connect()
                        }
                    },
                    primaryEnabled = !stored.loading && stored.error == null &&
                        (model.editing || stored.connections.size < 4),
                    busy = model.busy,
                    footer = text(R.string.consent),
                ) {
                    Text(text(R.string.help))
                    if (!model.editing) {
                        if (stored.connections.isEmpty()) Text(text(R.string.no_connections))
                        stored.connections.forEach { connection ->
                            ExtensionHeading(connection.name,
                                localized.resources.getQuantityString(R.plurals.selected_count, connection.allowed.size, connection.allowed.size))
                            Text(connection.endpoint, style = MaterialTheme.typography.bodySmall)
                            Row {
                                TextButton({ model.edit(connection) }, enabled = !model.busy) { Text(text(R.string.manage)) }
                                TextButton({ model.removing = connection }, enabled = !model.busy) { Text(text(R.string.remove)) }
                            }
                        }
                    } else if (candidate == null) {
                        OutlinedTextField(model.name, { model.name = it }, label = { Text(text(R.string.name)) },
                            modifier = Modifier.fillMaxWidth(), enabled = !model.busy, singleLine = true)
                        OutlinedTextField(model.endpoint, { model.endpoint = it }, label = { Text(text(R.string.endpoint)) },
                            modifier = Modifier.fillMaxWidth(), enabled = !model.busy, singleLine = true,
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri, autoCorrectEnabled = false))
                        Text(text(R.string.endpoint_help))
                        HaCheckbox(text(R.string.lan), model.allowLan, !model.busy) {
                            model.allowLan = it
                            if (!it) model.allowHttp = false
                        }
                        if (model.allowLan) HaCheckbox(text(R.string.http), model.allowHttp, !model.busy) { model.allowHttp = it }
                        HaCheckbox(text(R.string.use_token), model.useToken, !model.busy) { model.useToken = it }
                        if (model.useToken) OutlinedTextField(
                            model.token, { model.token = it }, label = { Text(text(R.string.token)) },
                            supportingText = { Text(text(R.string.token_help)) },
                            visualTransformation = PasswordVisualTransformation(),
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password, autoCorrectEnabled = false),
                            modifier = Modifier.fillMaxWidth(), enabled = !model.busy, singleLine = true,
                        ) else Text(text(R.string.oauth_help))
                    } else {
                        Text(candidate.name, style = MaterialTheme.typography.titleMedium)
                        Text(text(R.string.tools_help))
                        if (candidate.tools.isEmpty()) Text(text(R.string.no_tools))
                        candidate.tools.forEach { tool ->
                            HaCheckbox(tool.name, tool.fingerprint in model.selected, !model.busy) { enabled ->
                                model.selected = if (enabled) model.selected + tool.fingerprint else model.selected - tool.fingerprint
                            }
                            Text(tool.description.take(1_024), style = MaterialTheme.typography.bodySmall)
                            Text(text(if (tool.readOnlyHint) R.string.read_hint else R.string.action_hint),
                                style = MaterialTheme.typography.bodySmall)
                        }
                    }
                    (model.error ?: stored.error)?.let {
                        Text(text(errorText(it)), color = MaterialTheme.colorScheme.error)
                    }
                }
                model.removing?.let { connection ->
                    AlertDialog(
                        onDismissRequest = { model.removing = null },
                        title = { Text(text(R.string.remove)) }, text = { Text(text(R.string.remove_help)) },
                        confirmButton = { TextButton({
                            model.removing = null
                            model.remove(connection)
                        }) { Text(text(R.string.remove)) } },
                        dismissButton = { TextButton({ model.removing = null }) { Text(text(R.string.cancel)) } },
                    )
                }
            }
        }
    }
}

@Composable
private fun HaCheckbox(label: String, selected: Boolean, enabled: Boolean, changed: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth().heightIn(min = 48.dp)
        .toggleable(selected, enabled = enabled, role = Role.Checkbox, onValueChange = changed),
        verticalAlignment = Alignment.CenterVertically) {
        Checkbox(selected, onCheckedChange = null, enabled = enabled)
        Text(label, Modifier.weight(1f))
    }
}

private fun errorText(error: HaError): Int = when (error) {
    HaError.INVALID_INPUT -> R.string.error_input
    HaError.NETWORK_POLICY -> R.string.error_network
    HaError.AUTHORIZATION -> R.string.error_auth
    HaError.CONNECTION -> R.string.error_connection
    HaError.PROTOCOL, HaError.REMOTE_TOOL -> R.string.error_protocol
    HaError.LIMIT -> R.string.error_limit
    HaError.CHANGED -> R.string.error_changed
    HaError.STORAGE -> R.string.error_storage
    HaError.TIMEOUT -> R.string.error_timeout
}
