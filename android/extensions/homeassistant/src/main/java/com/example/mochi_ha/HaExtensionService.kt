package com.example.mochi_ha

import android.app.Service
import android.content.Intent
import android.os.IBinder
import android.os.RemoteException
import android.util.Log
import androidx.core.content.pm.PackageInfoCompat
import com.example.mochi_extension.ExtensionApiValidator
import com.example.mochi_extension.ExtensionConnectionState
import com.example.mochi_extension.ExtensionConnectionStatus
import com.example.mochi_extension.ExtensionExecutionContext
import com.example.mochi_extension.ExtensionMetadata
import com.example.mochi_extension.ExtensionToolDefinition
import com.example.mochi_extension.ExtensionToolRequest
import com.example.mochi_extension.ExtensionToolResult
import com.example.mochi_extension.IMochiAttachmentCallback
import com.example.mochi_extension.IMochiExtensionService
import com.example.mochi_extension.IMochiOperationCallback
import com.example.mochi_extension.IMochiToolCallback
import com.example.mochi_extension.MochiExtensionProtocol
import java.io.IOException
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.JsonObject

class HaExtensionService : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val calls = ConcurrentHashMap<String, Job>()
    private val repository get() = (application as HaApplication).repository
    private val binder = object : IMochiExtensionService.Stub() {
        override fun openFile(fileId: String, connectionRevision: String, callback: com.example.mochi_extension.IMochiFileCallback) {
            callback.onError("UNSUPPORTED", "File transfers are unavailable.")
        }
        @Suppress("DEPRECATION")
        override fun getMetadata(): ExtensionMetadata {
            val info = packageManager.getPackageInfo(packageName, 0)
            return ExtensionMetadata(MochiExtensionProtocol.VERSION, 10_001,
                MochiExtensionProtocol.HOMEASSISTANT_EXTENSION_ID, getString(R.string.app_name), packageName,
                MochiExtensionProtocol.HOMEASSISTANT_SERVICE, MochiExtensionProtocol.HOMEASSISTANT_CONFIGURATION_ACTIVITY,
                info.versionName.orEmpty(), PackageInfoCompat.getLongVersionCode(info), listOf("typed_tools"))
        }

        override fun getConnectionState(): ExtensionConnectionState {
            val state = repository.state.value
            return ExtensionConnectionState(
                when {
                    state.loading -> ExtensionConnectionStatus.CONNECTING
                    state.error != null -> ExtensionConnectionStatus.ERROR
                    repository.accessible().isNotEmpty() -> ExtensionConnectionStatus.CONNECTED
                    else -> ExtensionConnectionStatus.DISCONNECTED
                },
                when {
                    state.error != null -> "Home Assistant configuration is unavailable. Open connection settings."
                    state.connections.any { it.allowLan } && !repository.lanPermissionGranted() ->
                        "Allow local network access in Home Assistant connection settings."
                    else -> null
                },
                null, state.connections.size, 0,
            )
        }

        override fun listTools(): List<ExtensionToolDefinition> =
            repository.accessible().flatMap(HaConnection::definitions)

        override fun callTool(request: ExtensionToolRequest, callback: IMochiToolCallback) {
            fun fail(code: String, message: String) =
                deliver(callback, ExtensionToolResult(request.requestId, false, null, code, message, emptyList()))
            if (ExtensionApiValidator.requestError(request) != null) {
                fail("INVALID_ARGS", "Invalid Home Assistant request.")
                return
            }
            if (request.executionContext != ExtensionExecutionContext.FOREGROUND_MAIN) {
                fail("PERMISSION_DENIED", "Home Assistant is available only to the foreground Main Agent.")
                return
            }
            val job = scope.launch(start = CoroutineStart.LAZY) {
                try {
                    val data = withTimeout(request.timeoutMillis) {
                        executeHa(repository, request.toolName, parseHaObject(request.argumentsJson))
                    }
                    val result = ExtensionToolResult(request.requestId, true, data.toString(), null, null, emptyList())
                    if (ExtensionApiValidator.resultError(result) == null) deliver(callback, result)
                    else fail("INVALID_RESPONSE", "Home Assistant returned too much data.")
                } catch (_: TimeoutCancellationException) {
                    fail("TIMEOUT", "Home Assistant timed out. The action may have completed; query its state before retrying.")
                } catch (_: CancellationException) {
                    fail("CANCELLED", "Home Assistant request cancelled. An already dispatched action may have completed.")
                } catch (failure: HaException) {
                    Log.w("MochiHA", "Tool failed: ${failure.code}")
                    fail(if (failure.code in setOf(HaError.AUTHORIZATION, HaError.CHANGED, HaError.NETWORK_POLICY))
                        "PERMISSION_DENIED" else "EXECUTION_FAILED",
                        "Home Assistant ${failure.code.name.lowercase()}. Check connection settings and device state. " +
                            "Do not automatically retry an uncertain action.")
                } catch (_: SerializationException) {
                    fail("INVALID_ARGS", "Invalid Home Assistant JSON.")
                } catch (_: IOException) {
                    fail("EXECUTION_FAILED", "Home Assistant storage or network is unavailable. Check state before retrying.")
                } finally {
                    calls.remove(request.requestId)
                }
            }
            if (calls.putIfAbsent(request.requestId, job) != null) {
                job.cancel()
                fail("CONFLICT", "Home Assistant request is already active.")
            } else job.start()
        }

        override fun cancelTool(requestId: String) { calls[requestId]?.cancel() }

        override fun disconnect(callback: IMochiOperationCallback) {
            calls.values.forEach(Job::cancel)
            scope.launch {
                try {
                    repository.disconnect()
                    callback.onSuccess()
                } catch (_: IOException) {
                    try { callback.onError("STORAGE", "Home Assistant connections could not be removed.") }
                    catch (_: RemoteException) { Log.w("MochiHA", "Disconnect callback unavailable.") }
                } catch (_: RemoteException) { Log.w("MochiHA", "Disconnect callback unavailable.") }
            }
        }

        override fun openAttachment(attachmentId: String, callback: IMochiAttachmentCallback) {
            callback.onError(attachmentId, "NOT_FOUND", "Home Assistant does not expose binary attachments.")
        }
    }

    override fun onCreate() {
        super.onCreate()
        scope.launch {
            var revisions = repository.state.value.connections.map { it.id to it.revision }
            repository.state.collect { state ->
                val updated = state.connections.map { it.id to it.revision }
                if (revisions != updated) {
                    revisions = updated
                    calls.values.forEach(Job::cancel)
                }
            }
        }
    }

    private fun deliver(callback: IMochiToolCallback, result: ExtensionToolResult) {
        try { callback.onResult(result) } catch (_: RemoteException) {
            Log.w("MochiHA", "Host callback unavailable; inspect device state before retrying.")
        }
    }

    override fun onBind(intent: Intent): IBinder = binder
    override fun onDestroy() { scope.cancel(); super.onDestroy() }
}

internal suspend fun executeHa(
    repository: HaRepository,
    name: String,
    arguments: JsonObject,
    clientFactory: (HaConnection) -> HaMcpClient = { HaMcpClient(it) },
): JsonObject {
    val snapshot = repository.accessible().firstOrNull { config ->
        config.tools.any { config.alias(it) == name && it.fingerprint in config.allowed }
    } ?: throw HaException(HaError.CHANGED)
    requireHa(arguments.optionalText("_ha_revision") == snapshot.revision, HaError.CHANGED)
    val config = repository.authorized(snapshot.id, snapshot.revision)
    val tool = config.tools.firstOrNull { config.alias(it) == name && it.fingerprint in config.allowed }
        ?: throw HaException(HaError.CHANGED)
    val client = clientFactory(config)
    return client.withSession {
        requireHa(tools().any { it.fingerprint == tool.fingerprint }, HaError.CHANGED)
        repository.current(config.id, config.revision)
        val result = call(tool.name, JsonObject(arguments - "_ha_revision"))
        repository.current(config.id, config.revision)
        result
    }
}
