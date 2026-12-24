package com.example.mochi_workbuddy

import android.app.Service
import android.content.Intent
import android.os.IBinder
import android.os.RemoteException
import com.example.mochi_extension.*
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.*
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject

class WorkBuddyService : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val calls = ConcurrentHashMap<String, Job>()
    private val store get() = (application as WorkBuddyApp).store
    private val binder = object : IMochiExtensionService.Stub() {
        override fun getMetadata() = ExtensionMetadata(
            MochiExtensionProtocol.VERSION, 10_001, MochiExtensionProtocol.WORKBUDDY_EXTENSION_ID,
            getString(R.string.app_name), packageName, MochiExtensionProtocol.WORKBUDDY_SERVICE,
            MochiExtensionProtocol.WORKBUDDY_CONFIGURATION_ACTIVITY, BuildConfig.VERSION_NAME,
            BuildConfig.VERSION_CODE.toLong(), listOf("typed_tools", ExtensionFileTransfer.CAPABILITY),
        )

        override fun getConnectionState(): ExtensionConnectionState {
            val revision = store.revision.value.ifEmpty { null }
            return ExtensionConnectionState(
                if (revision != null) ExtensionConnectionStatus.CONNECTED else ExtensionConnectionStatus.DISCONNECTED,
                null, revision, 0, 0,
            )
        }

        override fun listTools() = if (store.revision.value.isEmpty()) emptyList()
            else BundledExtensionTools.load(MochiExtensionProtocol.WORKBUDDY_EXTENSION_ID)

        override fun callTool(request: ExtensionToolRequest, callback: IMochiToolCallback) {
            val id = request.requestId
            fun deliver(result: ExtensionToolResult) {
                try { callback.onResult(result) } catch (_: RemoteException) { return }
            }
            fun fail(code: String, message: String =
                "Check WorkBuddy and its connection before retrying. A sent request may still run.") =
                deliver(ExtensionToolResult(id, false, null, code, message, emptyList()))
            if (request.toolName !in setOf("workbuddy_chat", "workbuddy_files") || ExtensionApiValidator.requestError(request) != null ||
                request.executionContext == ExtensionExecutionContext.SUBAGENT) return fail("PERMISSION_DENIED")
            val job = scope.launch(start = CoroutineStart.LAZY) {
                try {
                    val args = Json.parseToJsonElement(request.argumentsJson).jsonObject
                    if (request.executionContext != ExtensionExecutionContext.FOREGROUND_MAIN &&
                        (request.toolName != "workbuddy_chat" || args.text("action") != "_check")) return@launch fail("PERMISSION_DENIED")
                    val data = withTimeout(request.timeoutMillis) {
                        if (request.toolName == "workbuddy_files") store.executeFiles(args) else store.execute(args)
                    }
                    val result = ExtensionToolResult(id, true, data.toString(), null, null, emptyList())
                    if (ExtensionApiValidator.resultError(result) == null) deliver(result) else fail("INVALID_RESPONSE")
                } catch (_: TimeoutCancellationException) { fail("TIMEOUT")
                } catch (_: CancellationException) { fail("CANCELLED")
                } catch (_: AuthorizationExpired) { fail("PERMISSION_DENIED")
                } catch (_: RequestNotAccepted) {
                    fail("NOT_ACCEPTED", "WorkBuddy did not accept this request. Do not retry automatically.")
                } catch (_: IllegalArgumentException) { fail("INVALID_ARGS")
                } catch (_: Exception) { fail("EXECUTION_FAILED") }
            }
            if (calls.putIfAbsent(id, job) == null) {
                job.invokeOnCompletion { calls.remove(id, job) }
                job.start()
            } else {
                job.cancel()
                fail("CONFLICT")
            }
        }

        override fun cancelTool(requestId: String) { calls[requestId]?.cancel() }
        override fun disconnect(callback: IMochiOperationCallback) {
            calls.values.forEach(Job::cancel)
            scope.launch {
                try {
                    val result = runCatching { store.disconnect() }
                    if (result.isSuccess) callback.onSuccess()
                    else callback.onError("STORAGE", "Could not disconnect WorkBuddy.")
                } catch (_: RemoteException) { return@launch }
            }
        }
        override fun openAttachment(attachmentId: String, callback: IMochiAttachmentCallback) {
            callback.onError(attachmentId, "NOT_FOUND", "No attachments.")
        }
        override fun openFile(fileId: String, connectionRevision: String, callback: IMochiFileCallback) {
            if (!ExtensionFileTransfer.validId(fileId) || connectionRevision.length !in 1..256) {
                try { callback.onError("INVALID_ARGS", "Invalid file transfer.") } catch (_: RemoteException) { }
                return
            }
            scope.launch {
                try { store.openFile(fileId, connectionRevision).use { callback.onSuccess(it) }
                } catch (_: RemoteException) { return@launch
                } catch (e: CancellationException) { throw e
                } catch (_: Exception) {
                    try { callback.onError("NOT_FOUND", "File transfer expired or connection changed.") } catch (_: RemoteException) { }
                }
            }
        }
    }
    override fun onBind(intent: Intent): IBinder = binder
    override fun onDestroy() { scope.cancel(); super.onDestroy() }
}
