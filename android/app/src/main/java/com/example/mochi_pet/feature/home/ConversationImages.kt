package com.example.mochi_pet.feature.home

import com.example.mochi_ui.mochiColor
import android.Manifest
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.camera.view.PreviewView
import androidx.compose.foundation.Image
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.IconButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.Alignment
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.compose.currentStateAsState
import com.example.mochi_pet.core.images.CameraFacing
import com.example.mochi_pet.core.channels.ConversationDeliveryStatus
import com.example.mochi_pet.core.channels.FileDeliverySummary
import com.example.mochi_pet.platform.images.CameraRuntime
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch

internal data class ConversationImageActions(
    val select: (Uri) -> Unit,
    val capture: (CameraFacing) -> Unit,
    val remove: () -> Unit,
    val reuse: (String) -> Unit,
    val preview: suspend (String, Int) -> Bitmap,
    val files: ConversationFileActions? = null,
)

internal data class ConversationFileActions(
    val select: (Uri) -> Unit,
    val remove: () -> Unit,
    val describe: suspend (String) -> com.example.mochi_pet.platform.files.ChatFile,
    val save: suspend (String, Uri) -> Unit,
    val share: suspend (String) -> android.content.Intent,
    val delivery: (String) -> kotlinx.coroutines.flow.Flow<FileDeliverySummary?> = { kotlinx.coroutines.flow.flowOf(null) },
)

@Composable
internal fun ComposerSurface(
    dictation: DictationPhase,
    content: @Composable () -> Unit,
) {
    Surface(
        modifier = Modifier.fillMaxWidth().testTag("conversation-composer"),
        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.72f),
        shape = RoundedCornerShape(28.dp),
        border = BorderStroke(1.dp, if (dictation != DictationPhase.IDLE) MaterialTheme.colorScheme.primary
            else MaterialTheme.colorScheme.outline.copy(alpha = 0.25f)),
        content = content,
    )
}

@Composable
internal fun ConversationComposerContainer(
    state: ConversationUiState,
    actions: ConversationImageActions?,
    onPreview: (String) -> Unit,
    content: @Composable () -> Unit,
) {
    ComposerSurface(state.dictation) {
        Column {
            if (state.preparingImage) {
                Row(Modifier.padding(start = 16.dp, end = 8.dp, top = 8.dp),
                    verticalAlignment = Alignment.CenterVertically) {
                    CircularProgressIndicator(Modifier.size(20.dp))
                    Text("Preparing image", Modifier.padding(8.dp))
                    actions?.let { TextButton(onClick = it.remove) { Text("Cancel") } }
                }
            }
            if (actions != null) state.draftImage?.let { image ->
                Row(Modifier.fillMaxWidth().padding(start = 12.dp, end = 8.dp, top = 12.dp, bottom = 8.dp)
                    .testTag("conversation-draft-image"), verticalAlignment = Alignment.CenterVertically) {
                    ChatImageView(image.id, actions, Modifier.size(64.dp).clip(RoundedCornerShape(12.dp))
                        .clickable { onPreview(image.id) })
                    Column(Modifier.weight(1f).padding(8.dp)) {
                        Text("Image attached")
                        androidx.compose.material3.Text(
                            "${image.width} × ${image.height} · ${(image.byteCount + 1023) / 1024} KiB",
                            style = MaterialTheme.typography.labelSmall,
                        )
                    }
                    TextButton(onClick = actions.remove, enabled = !state.submitting) { Text("Remove image") }
                }
                HorizontalDivider(Modifier.padding(horizontal = 16.dp), color = MaterialTheme.colorScheme.outline.copy(alpha = 0.15f))
            }
            actions?.files?.let { files ->
                if (state.preparingFile) {
                    Row(Modifier.padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
                        CircularProgressIndicator(Modifier.size(20.dp))
                        Text("Preparing file", Modifier.padding(8.dp))
                        TextButton(onClick = files.remove) { Text("Cancel") }
                    }
                }
                state.draftFile?.let { file ->
                    Row(Modifier.fillMaxWidth().padding(12.dp).testTag("conversation-draft-file"),
                        verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            androidx.compose.material3.Text(file.originalName, maxLines = 2,
                                overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis)
                            Text("${(file.file.size + 1023) / 1024} KiB", style = MaterialTheme.typography.labelSmall)
                        }
                        TextButton(onClick = files.remove, enabled = !state.submitting) { Text("Remove file") }
                    }
                    HorizontalDivider(Modifier.padding(horizontal = 16.dp))
                }
            }
            content()
        }
    }
}

@Composable
internal fun ImageAttachmentButton(actions: ConversationImageActions, enabled: Boolean) {
    val label = localizeUiText("Attach image")
    var menu by remember { mutableStateOf(false) }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        uri?.let(actions.select)
    }
    val filePicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        uri?.let { actions.files?.select?.invoke(it) }
    }
    Box {
        IconButton(onClick = { menu = true }, enabled = enabled,
            modifier = Modifier.testTag("attach-image").semantics { contentDescription = label }) {
            Text("+", style = MaterialTheme.typography.headlineSmall)
        }
        DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
            DropdownMenuItem(text = { Text("Choose image") }, onClick = {
                menu = false
                picker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
            })
            DropdownMenuItem(text = { Text("Rear camera") }, onClick = { menu = false; actions.capture(CameraFacing.BACK) })
            DropdownMenuItem(text = { Text("Front camera") }, onClick = { menu = false; actions.capture(CameraFacing.FRONT) })
            if (actions.files != null) DropdownMenuItem(text = { Text("Upload file") }, onClick = {
                menu = false
                filePicker.launch(arrayOf("text/plain", "text/markdown", "text/csv", "application/json",
                    "text/html", "application/pdf", "application/vnd.openxmlformats-officedocument.wordprocessingml.document",
                    "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet"))
            })
        }
    }
}

@Composable
internal fun FileDeliveryTag(
    id: String,
    actions: ConversationFileActions,
    modifier: Modifier = Modifier,
    sourceConnectionId: String? = null,
) {
    val result by remember(id, actions) {
        actions.delivery(id).map { Result.success(it) }.catch { error ->
            if (error is CancellationException) throw error
            emit(Result.failure(error))
        }
    }.collectAsStateWithLifecycle(initialValue = null)
    val delivery = result?.getOrNull()
    val failed = result?.isFailure == true
    if (delivery == null && !failed) return
    if (delivery != null && delivery.connectionId == sourceConnectionId) return
    val accent = when {
        failed || delivery?.state == ConversationDeliveryStatus.FAILED -> MaterialTheme.colorScheme.error
        delivery?.state == ConversationDeliveryStatus.SENT -> mochiColor(Color(0xFF72D8C0), Color(0xFF236C57))
        delivery?.state == ConversationDeliveryStatus.UNKNOWN -> mochiColor(Color(0xFFFFBD70), Color(0xFF8E551B))
        else -> MaterialTheme.colorScheme.secondary
    }
    val label = if (delivery == null) localizeUiText("Could not load file delivery status.") else {
        val platform = if (delivery.platform.isBlank()) localizeUiText("Channel") else channelPlatformLabel(delivery.platform)
        val destination = listOf(platform, delivery.connectionName)
            .filter { it.isNotBlank() }.joinToString(" · ")
        val status = when (delivery.state) {
            ConversationDeliveryStatus.SENT -> "File sent"
            ConversationDeliveryStatus.FAILED -> "File send failed"
            ConversationDeliveryStatus.UNKNOWN -> "File send result unknown"
            ConversationDeliveryStatus.PENDING -> "Preparing file delivery"
            ConversationDeliveryStatus.SENDING -> "Sending file"
            ConversationDeliveryStatus.NONE, ConversationDeliveryStatus.REPORT_PENDING -> "File send result unknown"
        }
        localizeUiText("Send to %s: %s").format(destination, localizeUiText(status))
    }
    Surface(modifier = modifier.testTag("file-delivery-$id"), shape = RoundedCornerShape(8.dp),
        color = accent.copy(alpha = 0.12f)) {
        androidx.compose.material3.Text(label, Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
            style = MaterialTheme.typography.labelSmall, color = accent)
    }
}

@Composable
internal fun ChatFileView(
    id: String,
    actions: ConversationFileActions,
    showDelivery: Boolean = true,
    sourceConnectionId: String? = null,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var file by remember(id) { mutableStateOf<com.example.mochi_pet.platform.files.ChatFile?>(null) }
    var feedback by remember(id) { mutableStateOf<String?>(null) }
    var busy by remember(id) { mutableStateOf(false) }
    LaunchedEffect(id) {
        try { file = actions.describe(id) }
        catch (error: CancellationException) { throw error }
        catch (_: Exception) { feedback = "File unavailable" }
    }
    val save = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument(file?.file?.mime ?: "application/octet-stream")) { uri ->
        if (uri != null) scope.launch {
            busy = true
            try { actions.save(id, uri); feedback = "File saved" }
            catch (error: CancellationException) { throw error }
            catch (_: Exception) { feedback = "File could not be saved; the destination may be incomplete." }
            finally { busy = false }
        }
    }
    if (showDelivery) FileDeliveryTag(id, actions, Modifier.padding(bottom = 4.dp), sourceConnectionId)
    Surface(shape = RoundedCornerShape(16.dp), color = MaterialTheme.colorScheme.surfaceVariant,
        modifier = Modifier.testTag("file-$id")) {
        Column(Modifier.padding(12.dp)) {
            androidx.compose.material3.Text(file?.originalName ?: localizeUiText("File attachment"),
                maxLines = 2, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis)
            file?.let { attachment ->
                Text("${(attachment.file.size + 1023) / 1024} KiB", style = MaterialTheme.typography.labelSmall)
                Row {
                    TextButton(onClick = { save.launch(attachment.originalName) }, enabled = !busy) { Text("Save") }
                    TextButton(onClick = {
                        scope.launch {
                            busy = true
                            try { context.startActivity(actions.share(id)) }
                            catch (error: CancellationException) { throw error }
                            catch (_: Exception) { feedback = "File could not be shared." }
                            finally { busy = false }
                        }
                    }, enabled = !busy) { Text("Share") }
                }
            }
            feedback?.let { Text(it, style = MaterialTheme.typography.labelSmall) }
        }
    }
}

@Composable
internal fun ChatImageView(
    id: String,
    actions: ConversationImageActions,
    modifier: Modifier = Modifier,
    expanded: Boolean = false,
) {
    val result by produceState<Result<Bitmap>?>(null, id, expanded) {
        value = try { Result.success(actions.preview(id, if (expanded) 2048 else 256)) }
        catch (error: CancellationException) { throw error }
        catch (error: Exception) { Result.failure(error) }
    }
    when {
        result == null -> Box(modifier.padding(12.dp)) { CircularProgressIndicator(Modifier.size(24.dp)) }
        result?.isFailure == true -> Text("Image unavailable", modifier = modifier.padding(12.dp), color = MaterialTheme.colorScheme.error)
        else -> Image(
            bitmap = requireNotNull(result).getOrThrow().asImageBitmap(),
            contentDescription = localizeUiText("Attached image"),
            modifier = modifier.testTag("image-$id"),
            contentScale = ContentScale.Fit,
        )
    }
}

@Composable
internal fun ImagePreviewDialog(id: String, actions: ConversationImageActions, dismiss: () -> Unit) {
    AlertDialog(
        onDismissRequest = dismiss,
        text = { ChatImageView(id, actions, Modifier.fillMaxWidth().height(360.dp), expanded = true) },
        confirmButton = { TextButton(onClick = { actions.reuse(id); dismiss() }) { Text("Attach again") } },
        dismissButton = { TextButton(onClick = dismiss) { Text("Close") } },
    )
}

@Composable
internal fun CameraCaptureHost(runtime: CameraRuntime) {
    val request by runtime.request.collectAsStateWithLifecycle()
    val pending = request ?: return
    val context = LocalContext.current
    val owner = LocalLifecycleOwner.current
    val lifecycle by owner.lifecycle.currentStateAsState()
    var permission by remember(pending.id) {
        mutableStateOf(ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED)
    }
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        permission = granted
        runtime.permissionResult(pending.id, granted)
    }
    LaunchedEffect(pending.id) { if (!permission) launcher.launch(Manifest.permission.CAMERA) }
    if (pending.automatic) return
    val preview = remember(pending.id) {
        PreviewView(context).apply { implementationMode = PreviewView.ImplementationMode.COMPATIBLE }
    }
    val scope = rememberCoroutineScope()
    DisposableEffect(pending.id) { onDispose { runtime.cancelRequest(pending.id) } }
    LaunchedEffect(pending.id, permission, lifecycle) {
        if (permission && lifecycle == Lifecycle.State.RESUMED) runtime.start(pending.id, preview, owner)
    }
    Dialog(onDismissRequest = { runtime.cancelRequest(pending.id) }) {
        Surface(shape = MaterialTheme.shapes.large) {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text("Take photo")
                Text(if (pending.facing == CameraFacing.FRONT) "Front camera" else "Rear camera")
                if (permission) AndroidView(factory = { preview }, modifier = Modifier.fillMaxWidth().height(320.dp))
                else Text("Camera permission is required.")
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    TextButton(
                        onClick = { scope.launch { runtime.take(pending.id) } }, enabled = permission,
                    ) { Text("Take photo") }
                    TextButton(onClick = { runtime.cancelRequest(pending.id) }) { Text("Cancel") }
                }
            }
        }
    }
}
