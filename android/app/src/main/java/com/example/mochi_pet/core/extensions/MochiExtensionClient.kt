package com.example.mochi_pet.core.extensions

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import android.graphics.BitmapFactory
import android.os.Build
import android.os.IBinder
import android.os.ParcelFileDescriptor
import androidx.core.content.pm.PackageInfoCompat
import com.example.mochi_extension.ExtensionApiValidator
import com.example.mochi_extension.ExtensionAttachmentDescriptor
import com.example.mochi_extension.ExtensionConnectionState
import com.example.mochi_extension.ExtensionConnectionStatus
import com.example.mochi_extension.ExtensionExecutionContext
import com.example.mochi_extension.ExtensionMetadata
import com.example.mochi_extension.ExtensionToolDefinition
import com.example.mochi_extension.ExtensionToolRequest
import com.example.mochi_extension.ExtensionToolResult
import com.example.mochi_extension.IMochiExtensionService
import com.example.mochi_extension.IMochiAttachmentCallback
import com.example.mochi_extension.IMochiOperationCallback
import com.example.mochi_extension.IMochiToolCallback
import com.example.mochi_extension.MochiExtensionProtocol
import com.example.mochi_pet.BuildConfig
import com.example.mochi_pet.core.agent.tool.AgentTool
import com.example.mochi_pet.core.agent.tool.AgentToolJson
import com.example.mochi_pet.core.agent.tool.ModelImageAttachment
import com.example.mochi_pet.core.agent.tool.ToolErrorCode
import com.example.mochi_pet.core.agent.tool.ToolExecutionContext
import com.example.mochi_pet.core.agent.tool.ToolResultEnvelope
import java.io.ByteArrayOutputStream
import java.security.MessageDigest
import java.util.UUID
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

internal fun validateExtensionFileStream(descriptor: ParcelFileDescriptor) {
    val fd = descriptor.fileDescriptor
    val stat = android.system.Os.fstat(fd)
    check(android.system.OsConstants.S_ISREG(stat.st_mode) &&
        stat.st_size in 0..com.example.mochi_extension.ExtensionFileTransfer.MAX_BYTES)
    // A zero-byte write probes access without modifying the regular file, including before API 30.
    val readOnly = try {
        android.system.Os.write(fd, ByteArray(0), 0, 0)
        false
    } catch (error: android.system.ErrnoException) {
        error.errno == android.system.OsConstants.EBADF
    }
    check(readOnly)
}

data class ExtensionActivityTarget(
    val packageName: String,
    val className: String,
)

enum class ExtensionToolScope(val protocolValue: String) {
    FOREGROUND_MAIN(ExtensionExecutionContext.FOREGROUND_MAIN),
    SCHEDULED(ExtensionExecutionContext.SCHEDULED),
    SUBAGENT(ExtensionExecutionContext.SUBAGENT),
}

enum class TrustedExtension(
    val id: String,
    val packageName: String,
    val service: String,
    val activity: String,
) {
    MIJIA(
        MochiExtensionProtocol.MIJIA_EXTENSION_ID, MochiExtensionProtocol.MIJIA_PACKAGE,
        MochiExtensionProtocol.MIJIA_SERVICE, MochiExtensionProtocol.MIJIA_CONFIGURATION_ACTIVITY,
    ),
    TERMUX(
        MochiExtensionProtocol.TERMUX_EXTENSION_ID, MochiExtensionProtocol.TERMUX_PACKAGE,
        MochiExtensionProtocol.TERMUX_SERVICE, MochiExtensionProtocol.TERMUX_CONFIGURATION_ACTIVITY,
    ),
    WEBDAV(
        MochiExtensionProtocol.WEBDAV_EXTENSION_ID, MochiExtensionProtocol.WEBDAV_PACKAGE,
        MochiExtensionProtocol.WEBDAV_SERVICE, MochiExtensionProtocol.WEBDAV_CONFIGURATION_ACTIVITY,
    ),
    WORKBUDDY(
        MochiExtensionProtocol.WORKBUDDY_EXTENSION_ID, MochiExtensionProtocol.WORKBUDDY_PACKAGE,
        MochiExtensionProtocol.WORKBUDDY_SERVICE, MochiExtensionProtocol.WORKBUDDY_CONFIGURATION_ACTIVITY,
    ),
    HOMEASSISTANT(
        MochiExtensionProtocol.HOMEASSISTANT_EXTENSION_ID, MochiExtensionProtocol.HOMEASSISTANT_PACKAGE,
        MochiExtensionProtocol.HOMEASSISTANT_SERVICE, MochiExtensionProtocol.HOMEASSISTANT_CONFIGURATION_ACTIVITY,
    ),
}

data class OpenedExtensionAttachment(
    val descriptor: ExtensionAttachmentDescriptor,
    val fileDescriptor: ParcelFileDescriptor,
) : AutoCloseable {
    override fun close() {
        fileDescriptor.close()
    }
}

data class ExtensionImageAttachment(
    val descriptor: ExtensionAttachmentDescriptor,
    val bytes: ByteArray,
    val readyForModel: Boolean,
)

data class MochiExtensionSnapshot(
    val installed: Boolean = false,
    val trusted: Boolean = false,
    val detail: String? = null,
    val metadata: ExtensionMetadata? = null,
    val connectionState: ExtensionConnectionState = ExtensionConnectionState(
        status = ExtensionConnectionStatus.DISCONNECTED,
        detail = null,
        accountLabel = null,
        selectedHomeCount = 0,
        selectedDeviceCount = 0,
    ),
    val tools: List<ExtensionToolDefinition> = emptyList(),
    val identity: TrustedExtension = TrustedExtension.MIJIA,
) {
    val connected: Boolean
        get() = trusted &&
            connectionState.status == ExtensionConnectionStatus.CONNECTED

    val configurationTarget: ExtensionActivityTarget?
        get() = takeIf { trusted }?.let {
            ExtensionActivityTarget(
                packageName = identity.packageName,
                className = identity.activity,
            )
        }
}

interface MochiExtensionClient {
    val attachmentEvents: Flow<ExtensionImageAttachment>

    suspend fun snapshot(): MochiExtensionSnapshot

    fun agentTool(
        definition: ExtensionToolDefinition,
        scope: ExtensionToolScope = ExtensionToolScope.FOREGROUND_MAIN,
    ): AgentTool

    suspend fun disconnect()

    suspend fun openAttachment(
        descriptor: ExtensionAttachmentDescriptor,
    ): OpenedExtensionAttachment

    suspend fun openFile(fileId: String, connectionRevision: String): java.io.InputStream =
        throw UnsupportedOperationException("Extension file streams are unavailable")
}

object UnavailableExtensionClient : MochiExtensionClient {
    override val attachmentEvents: Flow<ExtensionImageAttachment> =
        emptyFlow()

    override suspend fun snapshot() = MochiExtensionSnapshot()

    override fun agentTool(
        definition: ExtensionToolDefinition,
        scope: ExtensionToolScope,
    ): AgentTool =
        error("The extension is unavailable")

    override suspend fun disconnect() = Unit

    override suspend fun openAttachment(
        descriptor: ExtensionAttachmentDescriptor,
    ): OpenedExtensionAttachment =
        error("The extension is unavailable")
}

class AndroidMochiExtensionClient(
    context: Context,
    private val identity: TrustedExtension = TrustedExtension.MIJIA,
) : MochiExtensionClient {
    private val context = context.applicationContext
    private val packageManager = context.packageManager
    private val component = ComponentName(
        identity.packageName,
        identity.service,
    )
    private val mutableAttachmentEvents =
        MutableSharedFlow<ExtensionImageAttachment>(
            extraBufferCapacity = 1,
        )

    override val attachmentEvents: Flow<ExtensionImageAttachment> =
        mutableAttachmentEvents

    override suspend fun openFile(fileId: String, connectionRevision: String): java.io.InputStream {
        var opened: java.io.InputStream? = null
        try {
            return withContext(Dispatchers.IO) {
                require(identity == TrustedExtension.WORKBUDDY &&
                    com.example.mochi_extension.ExtensionFileTransfer.validId(fileId) &&
                    connectionRevision.length in 1..256)
                val installed = extensionPackageInfo() ?: throw ExtensionBindingException("Extension unavailable.")
                trustError(installed)?.let { throw ExtensionBindingException(it) }
                withService { service ->
                    val metadata = service.metadata
                    validateMetadata(metadata, installed)?.let { throw ExtensionBindingException(it) }
                    check(com.example.mochi_extension.ExtensionFileTransfer.CAPABILITY in metadata.capabilities)
                    val connection = service.connectionState
                    check(connection.status == ExtensionConnectionStatus.CONNECTED && connection.accountLabel == connectionRevision)
                    withTimeout(EXTENSION_OPERATION_TIMEOUT_MILLIS) {
                        val descriptor = suspendCancellableCoroutine<ParcelFileDescriptor> { continuation ->
                            val completed = AtomicBoolean(false)
                            service.openFile(fileId, connectionRevision, object : com.example.mochi_extension.IMochiFileCallback.Stub() {
                                override fun onSuccess(fileDescriptor: ParcelFileDescriptor) {
                                    if (!completed.compareAndSet(false, true) || !continuation.isActive) {
                                        fileDescriptor.close()
                                        return
                                    }
                                    try {
                                        validateExtensionFileStream(fileDescriptor)
                                        continuation.resume(fileDescriptor) { _, value, _ -> value.close() }
                                    } catch (_: Exception) {
                                        fileDescriptor.close()
                                        continuation.resumeWithException(ExtensionBindingException("Invalid file stream."))
                                    }
                                }
                                override fun onError(errorCode: String, errorMessage: String) {
                                    if (completed.compareAndSet(false, true) && continuation.isActive) {
                                        continuation.resumeWithException(ExtensionBindingException("File stream is unavailable."))
                                    }
                                }
                            })
                        }
                        ParcelFileDescriptor.AutoCloseInputStream(descriptor).also { opened = it }
                    }
                }
            }
        } catch (error: Exception) {
            opened?.close()
            throw error
        }
    }

    override suspend fun snapshot(): MochiExtensionSnapshot =
        withContext(Dispatchers.IO) {
            val extensionPackage = extensionPackageInfo()
                ?: return@withContext MochiExtensionSnapshot()
            trustError(extensionPackage)?.let { error ->
                return@withContext MochiExtensionSnapshot(
                    installed = true,
                    detail = error,
                )
            }
            try {
                withService { service ->
                    val metadata = service.metadata
                    validateMetadata(metadata, extensionPackage)?.let { error ->
                        return@withService MochiExtensionSnapshot(
                            installed = true,
                            detail = error,
                        )
                    }
                    val connection = service.connectionState
                    ExtensionApiValidator.connectionStateError(connection)
                        ?.let { error ->
                            return@withService MochiExtensionSnapshot(
                                installed = true,
                                detail = error,
                            )
                        }
                    val tools = if (
                        connection.status == ExtensionConnectionStatus.CONNECTED
                    ) {
                        service.listTools()
                    } else {
                        emptyList()
                    }
                    ExtensionApiValidator.toolDefinitionsError(tools)
                        ?.let { error ->
                            return@withService MochiExtensionSnapshot(
                                installed = true,
                                detail = error,
                            )
                        }
                    MochiExtensionSnapshot(
                        installed = true,
                        trusted = true,
                        metadata = metadata,
                        connectionState = connection,
                        tools = tools,
                        identity = identity,
                    )
                }
            } catch (error: ExtensionBindingException) {
                MochiExtensionSnapshot(
                    installed = true,
                    trusted = true,
                    detail = error.message,
                    identity = identity,
                )
            } catch (_: kotlinx.coroutines.TimeoutCancellationException) {
                MochiExtensionSnapshot(
                    installed = true, trusted = true, identity = identity,
                    detail = "Extension connection timed out. Open its configuration and retry.",
                )
            } catch (_: android.os.RemoteException) {
                MochiExtensionSnapshot(
                    installed = true, trusted = true, identity = identity,
                    detail = "Extension process disconnected. Reconnect in Tools.",
                )
            } catch (error: SecurityException) {
                MochiExtensionSnapshot(
                    installed = true,
                    trusted = true,
                    detail = "Android rejected the extension connection.",
                    identity = identity,
                )
            }
        }

    override fun agentTool(
        definition: ExtensionToolDefinition,
        scope: ExtensionToolScope,
    ): AgentTool = ExtensionAgentTool(this, definition, scope)

    override suspend fun disconnect() {
        withService { service ->
            withTimeout(EXTENSION_OPERATION_TIMEOUT_MILLIS) {
                suspendCancellableCoroutine { continuation ->
                    service.disconnect(
                        object : IMochiOperationCallback.Stub() {
                            override fun onSuccess() {
                                if (continuation.isActive) {
                                    continuation.resume(Unit)
                                }
                            }

                            override fun onError(
                                errorCode: String,
                                errorMessage: String,
                            ) {
                                if (continuation.isActive) {
                                    continuation.resumeWithException(
                                        ExtensionBindingException(errorMessage),
                                    )
                                }
                            }
                        },
                    )
                }
            }
        }
    }

    override suspend fun openAttachment(
        descriptor: ExtensionAttachmentDescriptor,
    ): OpenedExtensionAttachment {
        ExtensionApiValidator.attachmentError(descriptor)?.let { error ->
            throw ExtensionBindingException(error)
        }
        return withService { service ->
            withTimeout(EXTENSION_OPERATION_TIMEOUT_MILLIS) {
                suspendCancellableCoroutine { continuation ->
                    service.openAttachment(
                        descriptor.attachmentId,
                        object : IMochiAttachmentCallback.Stub() {
                            override fun onSuccess(
                                returnedDescriptor:
                                ExtensionAttachmentDescriptor,
                                fileDescriptor: ParcelFileDescriptor,
                            ) {
                                if (!continuation.isActive) {
                                    fileDescriptor.close()
                                    return
                                }
                                val validationError =
                                    ExtensionApiValidator.attachmentError(
                                        returnedDescriptor,
                                    )
                                if (
                                    validationError != null ||
                                    returnedDescriptor != descriptor
                                ) {
                                    fileDescriptor.close()
                                    continuation.resumeWithException(
                                        ExtensionBindingException(
                                            validationError
                                                ?: "Attachment metadata changed.",
                                        ),
                                    )
                                    return
                                }
                                continuation.resume(
                                    OpenedExtensionAttachment(
                                        returnedDescriptor,
                                        fileDescriptor,
                                    ),
                                )
                            }

                            override fun onError(
                                attachmentId: String,
                                errorCode: String,
                                errorMessage: String,
                            ) {
                                if (continuation.isActive) {
                                    continuation.resumeWithException(
                                        ExtensionBindingException(errorMessage),
                                    )
                                }
                            }
                        },
                    )
                }
            }
        }
    }

    internal suspend fun execute(
        definition: ExtensionToolDefinition,
        arguments: JsonObject,
        modelImageInputAllowed: Boolean,
        scope: ExtensionToolScope,
    ): ToolResultEnvelope {
        val receiptCheck = identity == TrustedExtension.WORKBUDDY && scope == ExtensionToolScope.SCHEDULED &&
            definition.name == "workbuddy_chat" && arguments["action"] == kotlinx.serialization.json.JsonPrimitive("_check")
        if (identity != TrustedExtension.TERMUX && scope != ExtensionToolScope.FOREGROUND_MAIN && !receiptCheck) {
            return ToolResultEnvelope.error(
                ToolErrorCode.PERMISSION_DENIED, "This extension is only available to the foreground Main Agent.",
            )
        }
        val request = ExtensionToolRequest(
            requestId = "request-${UUID.randomUUID()}",
            toolName = definition.name,
            argumentsJson = arguments.toString(),
            timeoutMillis = extensionToolTimeoutMillis(definition.name),
            executionContext = scope.protocolValue,
        )
        ExtensionApiValidator.requestError(request)?.let {
            return ToolResultEnvelope.error(ToolErrorCode.INVALID_ARGS, it)
        }
        val current = snapshot()
        if (!current.connected || current.tools.none { it == definition }) {
            return ToolResultEnvelope.error(
                ToolErrorCode.PERMISSION_DENIED, "Extension authorization or tools changed. Reconnect in Tools.",
            )
        }
        return try {
            val result = withService { service ->
                withTimeout(extensionHostTimeoutMillis(request.timeoutMillis)) {
                    suspendCancellableCoroutine { continuation ->
                        continuation.invokeOnCancellation {
                            runCatching { service.cancelTool(request.requestId) }
                        }
                        service.callTool(
                            request,
                            object : IMochiToolCallback.Stub() {
                                override fun onResult(
                                    result: ExtensionToolResult,
                                ) {
                                    if (!continuation.isActive) return
                                    ExtensionApiValidator.resultError(
                                        result = result,
                                        expectedRequestId = request.requestId,
                                    )?.let { error ->
                                        continuation.resume(
                                            ExtensionToolResult(
                                                requestId = request.requestId,
                                                success = false,
                                                contentJson = null,
                                                errorCode = "PROVIDER_ERROR",
                                                errorMessage = error,
                                                attachments = emptyList(),
                                            ),
                                        )
                                        return
                                    }
                                    continuation.resume(result)
                                }
                            },
                        )
                    }
                }
            }
            val images = if (result.success) {
                result.attachments.map { descriptor ->
                    consumeAttachment(descriptor)
                }
            } else {
                emptyList()
            }
            images.forEach { image ->
                mutableAttachmentEvents.tryEmit(
                    ExtensionImageAttachment(
                        descriptor = image.descriptor,
                        bytes = image.modelImage.bytes,
                        readyForModel = modelImageInputAllowed,
                    ),
                )
            }
            result.toEnvelope(
                modelImages = if (modelImageInputAllowed) {
                    images.map(ConsumedExtensionImage::modelImage)
                } else {
                    emptyList()
                },
                imageReadyForModel =
                    modelImageInputAllowed && images.isNotEmpty(),
            )
        } catch (_: kotlinx.coroutines.TimeoutCancellationException) {
            ToolResultEnvelope.error(
                ToolErrorCode.TIMEOUT,
                "The extension timed out.",
            )
        } catch (error: ExtensionBindingException) {
            ToolResultEnvelope.error(
                ToolErrorCode.PROVIDER_ERROR,
                error.message ?: "The extension is unavailable.",
            )
        } catch (error: SecurityException) {
            ToolResultEnvelope.error(
                ToolErrorCode.PERMISSION_DENIED,
                "Android rejected the extension connection.",
            )
        } catch (_: android.os.RemoteException) {
            ToolResultEnvelope.error(ToolErrorCode.PROVIDER_ERROR,
                "Extension process disconnected. Execution outcome may be unknown; do not automatically retry.")
        }
    }

    private suspend fun consumeAttachment(
        descriptor: ExtensionAttachmentDescriptor,
    ): ConsumedExtensionImage =
        withContext(Dispatchers.IO) {
            val opened = openAttachment(descriptor)
            val bytes = ParcelFileDescriptor.AutoCloseInputStream(
                opened.fileDescriptor,
            ).use { input ->
                val output = ByteArrayOutputStream()
                val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
                while (true) {
                    val count = input.read(buffer)
                    if (count < 0) break
                    output.write(buffer, 0, count)
                    if (
                        output.size().toLong() >
                        com.example.mochi_extension.ExtensionApiLimits
                            .MAX_ATTACHMENT_BYTES
                    ) {
                        throw ExtensionBindingException(
                            "Extension image exceeded the attachment limit.",
                        )
                    }
                }
                output.toByteArray()
            }
            if (bytes.size.toLong() != descriptor.byteCount) {
                throw ExtensionBindingException(
                    "Extension image length did not match its descriptor.",
                )
            }
            normalizeImage(descriptor, bytes)
        }

    private fun normalizeImage(
        descriptor: ExtensionAttachmentDescriptor,
        bytes: ByteArray,
    ): ConsumedExtensionImage {
        val bounds = BitmapFactory.Options().apply {
            inJustDecodeBounds = true
        }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
        if (
            bounds.outWidth != descriptor.widthPixels ||
            bounds.outHeight != descriptor.heightPixels
        ) {
            throw ExtensionBindingException(
                "Extension image dimensions did not match its descriptor.",
            )
        }
        val normalized = try {
            com.example.mochi_pet.core.images.ImageNormalizer.normalize(bytes)
        } catch (_: IllegalArgumentException) {
            throw ExtensionBindingException("Extension image is invalid or unsupported.")
        } catch (_: java.io.IOException) {
            throw ExtensionBindingException("Extension image could not fit the model input limit.")
        }
        return ConsumedExtensionImage(
            descriptor = descriptor.copy(
                mimeType = normalized.image.mimeType,
                byteCount = normalized.image.bytes.size.toLong(),
                widthPixels = normalized.width,
                heightPixels = normalized.height,
            ),
            modelImage = normalized.image,
        )
    }

    private fun ExtensionToolResult.toEnvelope(
        modelImages: List<ModelImageAttachment>,
        imageReadyForModel: Boolean,
    ): ToolResultEnvelope {
        if (!success) {
            return ToolResultEnvelope.error(
                errorCode.toToolErrorCode(),
                errorMessage ?: "The extension failed.",
            )
        }
        val data = try {
            AgentToolJson.format.parseToJsonElement(
                checkNotNull(contentJson),
            )
        } catch (_: SerializationException) {
            return ToolResultEnvelope.error(
                ToolErrorCode.PROVIDER_ERROR,
                "The extension returned invalid JSON.",
            )
        }
        val enrichedData = if (attachments.isNotEmpty() && data is JsonObject) {
            buildJsonObject {
                data.forEach { (name, value) -> put(name, value) }
                put("image_ready_for_model", imageReadyForModel)
            }
        } else {
            data
        }
        return ToolResultEnvelope.success(
            data = enrichedData,
            modelImages = modelImages,
        )
    }

    private fun String?.toToolErrorCode(): ToolErrorCode =
        when (this) {
            "INVALID_ARGS", "VALIDATION" -> ToolErrorCode.INVALID_ARGS
            "NOT_FOUND" -> ToolErrorCode.NOT_FOUND
            "CONFLICT" -> ToolErrorCode.CONFLICT
            "PERMISSION", "PERMISSION_DENIED" ->
                ToolErrorCode.PERMISSION_DENIED
            "CANCELLED" -> ToolErrorCode.CANCELLED
            "TIMEOUT" -> ToolErrorCode.TIMEOUT
            "PROVIDER", "PROVIDER_ERROR", "NOT_CONNECTED",
            "AUTHORIZATION_EXPIRED",
            ->
                ToolErrorCode.PROVIDER_ERROR
            else -> ToolErrorCode.INTERNAL_ERROR
        }

    private fun extensionPackageInfo(): PackageInfo? =
        try {
            packageInfo(identity.packageName)
        } catch (_: PackageManager.NameNotFoundException) {
            null
        }

    private fun trustError(extensionPackage: PackageInfo): String? {
        val hostDigests = certificateDigests(packageInfo(context.packageName))
        val extensionDigests = certificateDigests(extensionPackage)
        if (
            hostDigests.isEmpty() ||
            extensionDigests.isEmpty() ||
            hostDigests.intersect(extensionDigests).isEmpty()
        ) {
            return "Extension signature does not match Mochi."
        }
        val service = try {
            @Suppress("DEPRECATION")
            packageManager.getServiceInfo(
                component,
                PackageManager.MATCH_DISABLED_COMPONENTS,
            )
        } catch (_: PackageManager.NameNotFoundException) {
            return "Expected extension service is missing."
        }
        if (!service.exported || service.permission != MochiExtensionProtocol.BIND_PERMISSION) {
            return "Extension service permission is invalid."
        }
        val activity = try {
            @Suppress("DEPRECATION")
            packageManager.getActivityInfo(
                ComponentName(
                    identity.packageName,
                    identity.activity,
                ),
                PackageManager.MATCH_DISABLED_COMPONENTS,
            )
        } catch (_: PackageManager.NameNotFoundException) {
            return "Expected extension configuration activity is missing."
        }
        if (
            !activity.exported ||
            activity.permission != MochiExtensionProtocol.BIND_PERMISSION
        ) {
            return "Extension configuration permission is invalid."
        }
        return null
    }

    private fun validateMetadata(
        metadata: ExtensionMetadata,
        packageInfo: PackageInfo,
    ): String? {
        ExtensionApiValidator.metadataError(metadata)?.let { return it }
        if (metadata.protocolVersion != MochiExtensionProtocol.VERSION) {
            return "Extension protocol version is unsupported."
        }
        if (metadata.minimumHostVersionCode > BuildConfig.VERSION_CODE) {
            return "Update Mochi before using this extension."
        }
        if (
            metadata.extensionId != identity.id ||
            metadata.packageName != identity.packageName ||
            metadata.serviceClassName != identity.service ||
            metadata.configurationActivityClassName !=
            identity.activity
        ) {
            return "Extension identity is invalid."
        }
        if (
            metadata.versionCode != PackageInfoCompat.getLongVersionCode(
                packageInfo,
            ) ||
            metadata.versionName != packageInfo.versionName.orEmpty()
        ) {
            return "Extension package version metadata is invalid."
        }
        return null
    }

    private suspend fun <T> withService(
        block: suspend (IMochiExtensionService) -> T,
    ): T {
        val bound = withTimeout(EXTENSION_OPERATION_TIMEOUT_MILLIS) { bind() }
        return try {
            block(bound.service)
        } finally {
            bound.close()
        }
    }

    private suspend fun bind(): BoundExtension =
        suspendCancellableCoroutine { continuation ->
            lateinit var connection: ServiceConnection
            connection = object : ServiceConnection {
                override fun onServiceConnected(
                    name: ComponentName,
                    binder: IBinder,
                ) {
                    val service = IMochiExtensionService.Stub.asInterface(binder)
                    if (continuation.isActive) {
                        continuation.resume(
                            BoundExtension(context, connection, service),
                        )
                    } else {
                        runCatching { context.unbindService(connection) }
                    }
                }

                override fun onServiceDisconnected(name: ComponentName) = Unit

                override fun onNullBinding(name: ComponentName) {
                    if (continuation.isActive) {
                        continuation.resumeWithException(
                            ExtensionBindingException(
                                "The extension returned no Binder service.",
                            ),
                        )
                    }
                    runCatching { context.unbindService(connection) }
                }

                override fun onBindingDied(name: ComponentName) {
                    if (continuation.isActive) {
                        continuation.resumeWithException(
                            ExtensionBindingException(
                                "The extension process stopped.",
                            ),
                        )
                    }
                    runCatching { context.unbindService(connection) }
                }
            }
            val bound = try {
                context.bindService(
                    Intent(MOCHI_EXTENSION_ACTION).setComponent(component),
                    connection,
                    Context.BIND_AUTO_CREATE,
                )
            } catch (error: SecurityException) {
                continuation.resumeWithException(error)
                return@suspendCancellableCoroutine
            }
            if (!bound) {
                continuation.resumeWithException(
                    ExtensionBindingException(
                        "The extension could not be bound.",
                    ),
                )
                return@suspendCancellableCoroutine
            }
            continuation.invokeOnCancellation {
                runCatching { context.unbindService(connection) }
            }
        }

    @Suppress("DEPRECATION")
    private fun packageInfo(packageName: String): PackageInfo =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            packageManager.getPackageInfo(
                packageName,
                PackageManager.GET_SIGNING_CERTIFICATES,
            )
        } else {
            packageManager.getPackageInfo(
                packageName,
                PackageManager.GET_SIGNATURES,
            )
        }

    @Suppress("DEPRECATION")
    private fun certificateDigests(info: PackageInfo): Set<String> {
        val signatures = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            val signingInfo = info.signingInfo ?: return emptySet()
            if (signingInfo.hasMultipleSigners()) {
                signingInfo.apkContentsSigners
            } else {
                signingInfo.signingCertificateHistory
            }
        } else {
            info.signatures
        }.orEmpty()
        return signatures.mapTo(mutableSetOf()) { signature ->
            MessageDigest.getInstance("SHA-256")
                .digest(signature.toByteArray())
                .joinToString("") { "%02x".format(it) }
        }
    }

    private companion object {
        const val MOCHI_EXTENSION_ACTION =
            "com.example.mochi_extension.BIND_EXTENSION"
        const val EXTENSION_OPERATION_TIMEOUT_MILLIS = 15_000L
    }
}

internal fun extensionToolTimeoutMillis(toolName: String): Long =
    if (toolName == MIJIA_CAMERA_EVENT_IMAGE_TOOL) {
        CAMERA_EVENT_IMAGE_REQUEST_TIMEOUT_MILLIS
    } else {
        DEFAULT_EXTENSION_TOOL_TIMEOUT_MILLIS
    }

internal fun extensionHostTimeoutMillis(toolTimeoutMillis: Long): Long =
    toolTimeoutMillis + EXTENSION_CALLBACK_GRACE_MILLIS

private const val MIJIA_CAMERA_EVENT_IMAGE_TOOL =
    "mijia_get_latest_camera_event_image"
private const val CAMERA_EVENT_IMAGE_REQUEST_TIMEOUT_MILLIS = 14_000L
private const val DEFAULT_EXTENSION_TOOL_TIMEOUT_MILLIS = 60_000L
private const val EXTENSION_CALLBACK_GRACE_MILLIS = 1_000L

private data class ConsumedExtensionImage(
    val descriptor: ExtensionAttachmentDescriptor,
    val modelImage: ModelImageAttachment,
)

private class ExtensionAgentTool(
    private val client: AndroidMochiExtensionClient,
    private val definition: ExtensionToolDefinition,
    private val scope: ExtensionToolScope,
) : AgentTool {
    override val name: String = definition.name
    override val schema: JsonObject = buildJsonObject {
        put("type", "function")
        put(
            "function",
            buildJsonObject {
                put("name", definition.name)
                put("description", definition.description)
                put(
                    "parameters",
                    AgentToolJson.format.parseToJsonElement(
                        definition.inputSchemaJson,
                    ),
                )
            },
        )
    }

    override suspend fun execute(
        arguments: JsonObject,
        context: ToolExecutionContext,
    ): ToolResultEnvelope = client.execute(
        definition,
        arguments,
        context.modelImageInputAllowed,
        scope,
    )
}

private class BoundExtension(
    private val context: Context,
    private val connection: ServiceConnection,
    val service: IMochiExtensionService,
) {
    private val closed = AtomicBoolean()

    fun close() {
        if (closed.compareAndSet(false, true)) {
            runCatching { context.unbindService(connection) }
        }
    }
}

private class ExtensionBindingException(message: String) :
    IllegalStateException(message)
