package com.example.mochi_pet.feature.lab

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Paint
import android.graphics.Rect
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts.PickVisualMedia
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Text as RawText
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.graphics.createBitmap
import com.example.mochi_pet.core.images.ImageNormalizer
import com.example.mochi_pet.core.lab.IconChange
import com.example.mochi_pet.core.lab.MiniApp
import com.example.mochi_pet.feature.home.Text
import com.example.mochi_pet.feature.home.localizeUiText
import java.io.ByteArrayOutputStream
import java.io.IOException
import kotlin.math.roundToInt
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
internal fun LabIcon(app: MiniApp) = key(app.iconFile) {
    val image by produceState<Bitmap?>(null) {
        app.iconFile?.let { value = withContext(Dispatchers.IO) { BitmapFactory.decodeFile(it.path) } }
    }
    val bitmap = image
    if (bitmap == null) {
        RawText(app.icon, Modifier.clearAndSetSemantics {}, fontSize = 22.sp, maxLines = 1)
    } else {
        Image(bitmap.asImageBitmap(), null, Modifier.size(38.dp).clip(RoundedCornerShape(11.dp)))
    }
}

internal data class IconCrop(val zoom: Float = 1f, val center: Offset = Offset(.5f, .5f)) {
    fun bounds(image: Bitmap): Rect {
        val side = (minOf(image.width, image.height) / zoom).roundToInt().coerceAtLeast(1)
        fun start(fraction: Float, length: Int) =
            (fraction * length - side / 2f).roundToInt().coerceIn(0, length - side)
        val x = start(center.x, image.width)
        val y = start(center.y, image.height)
        return Rect(x, y, x + side, y + side)
    }

    fun adjust(image: Bitmap, scale: Float, pan: Offset = Offset.Zero): IconCrop {
        val next = scale.coerceIn(1f, 5f)
        val side = minOf(image.width, image.height) / next
        fun move(position: Float, delta: Float, length: Int): Float {
            val span = side / length
            return (position - delta * span).coerceIn(span / 2, 1 - span / 2)
        }
        return IconCrop(next, Offset(move(center.x, pan.x, image.width), move(center.y, pan.y, image.height)))
    }

    fun encode(image: Bitmap): IconChange.Replace {
        val icon = createBitmap(192, 192)
        try {
            android.graphics.Canvas(icon).drawBitmap(image, bounds(image), Rect(0, 0, 192, 192), Paint(Paint.FILTER_BITMAP_FLAG))
            val output = ByteArrayOutputStream()
            if (!icon.compress(Bitmap.CompressFormat.PNG, 100, output)) throw IOException("Cannot encode icon")
            return IconChange.Replace(output.toByteArray())
        } finally {
            icon.recycle()
        }
    }
}

@Composable
internal fun RenameDialog(app: MiniApp, onDismiss: () -> Unit, onSave: (String, String, IconChange) -> Unit) {
    var title by rememberSaveable { mutableStateOf(app.title) }
    var icon by rememberSaveable { mutableStateOf(app.icon) }
    var uri by rememberSaveable { mutableStateOf<Uri?>(null) }
    var removed by rememberSaveable { mutableStateOf(false) }
    var image by remember(uri) { mutableStateOf<Bitmap?>(null) }
    var crop by remember(uri) { mutableStateOf(IconCrop()) }
    var failed by remember { mutableStateOf(false) }
    var saving by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    val resolver = LocalContext.current.contentResolver
    val picker = rememberLauncherForActivityResult(PickVisualMedia()) { picked ->
        if (picked != null) {
            failed = false
            uri = picked
        }
    }
    fun choose() = picker.launch(PickVisualMediaRequest(PickVisualMedia.ImageOnly))
    LaunchedEffect(uri) {
        val source = uri ?: return@LaunchedEffect
        image = try {
            withContext(Dispatchers.IO) {
                val bytes = resolver.openInputStream(source)?.use(ImageNormalizer::read) ?: throw IOException()
                ImageNormalizer.decode(bytes, 1024).bitmap
            }
        } catch (_: IOException) {
            null
        } catch (_: SecurityException) {
            null
        } catch (_: IllegalArgumentException) {
            null
        }
        if (image == null) {
            failed = true
            uri = null
        }
    }
    val photo = image
    val hasImage = uri != null || (!removed && app.iconFile != null)
    val busy = saving || (uri != null && photo == null)
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Name and icon") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(title, { if (it.length <= 64) title = it }, singleLine = true, label = { Text("Name") })
                if (photo != null) {
                    val bitmap = remember(photo) { photo.asImageBitmap() }
                    Canvas(Modifier.size(180.dp).clip(RoundedCornerShape(20.dp)).pointerInput(photo) {
                        detectTransformGestures { _, pan, zoom, _ ->
                            crop = crop.adjust(photo, crop.zoom * zoom, pan / size.width.toFloat())
                        }
                    }) {
                        val rect = crop.bounds(photo)
                        drawImage(bitmap, IntOffset(rect.left, rect.top), IntSize(rect.width(), rect.height()),
                            dstSize = IntSize(size.width.roundToInt(), size.height.roundToInt()))
                    }
                    Text("Drag to reposition, pinch or slide to zoom")
                    Slider(crop.zoom, { crop = crop.adjust(photo, it) }, valueRange = 1f..5f)
                } else if (busy) {
                    CircularProgressIndicator()
                } else {
                    Box(Modifier.size(64.dp).clickable(onClickLabel = localizeUiText("Choose image")) { choose() },
                        contentAlignment = Alignment.Center) {
                        LabIcon(app.copy(icon = icon, iconFile = if (removed) null else app.iconFile))
                    }
                }
                if (failed) Text("Cannot read this image. Choose another JPEG, PNG or WebP up to 20 MB.",
                    color = MaterialTheme.colorScheme.error)
                TextButton({ choose() }, enabled = !busy) { Text("Choose image") }
                if (hasImage) {
                    TextButton({ removed = true; uri = null; failed = false }, enabled = !busy) { Text("Use emoji") }
                } else {
                    OutlinedTextField(icon, { if (it.length <= 16) icon = it }, singleLine = true, label = { Text("Icon or emoji") })
                }
            }
        },
        confirmButton = {
            TextButton({
                saving = true
                val selection = crop
                scope.launch {
                    val change = when {
                        photo != null -> try {
                            withContext(Dispatchers.Default) { selection.encode(photo) }
                        } catch (_: IOException) {
                            failed = true
                            saving = false
                            return@launch
                        }
                        removed -> IconChange.Remove
                        else -> IconChange.Keep
                    }
                    onSave(title.trim(), icon.trim().ifBlank { app.icon }, change)
                }
            }, enabled = !busy && title.isNotBlank() && (hasImage || icon.isNotBlank())) { Text("Save") }
        },
        dismissButton = { TextButton(onDismiss) { Text("Cancel") } },
    )
}
