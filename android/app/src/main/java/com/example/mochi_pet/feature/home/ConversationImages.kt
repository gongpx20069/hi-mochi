package com.example.mochi_pet.feature.home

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
import com.example.mochi_pet.platform.images.CameraRuntime
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

internal data class ConversationImageActions(
    val select: (Uri) -> Unit,
    val capture: (CameraFacing) -> Unit,
    val remove: () -> Unit,
    val reuse: (String) -> Unit,
    val preview: suspend (String, Int) -> Bitmap,
)

@Composable
internal fun ConversationComposerContainer(
    state: ConversationUiState,
    actions: ConversationImageActions?,
    onPreview: (String) -> Unit,
    content: @Composable () -> Unit,
) {
    Surface(
        modifier = Modifier.fillMaxWidth().testTag("conversation-composer"),
        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.72f),
        shape = RoundedCornerShape(28.dp),
        border = BorderStroke(1.dp, if (state.dictation != DictationPhase.IDLE) MaterialTheme.colorScheme.primary
            else MaterialTheme.colorScheme.outline.copy(alpha = 0.25f)),
    ) {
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
