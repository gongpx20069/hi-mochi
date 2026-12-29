package com.example.mochi_pet.feature.home

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp

internal enum class TaskOverlayTone { RUNNING, PAUSED, COMPLETE, FAILED }

@Composable
internal fun TaskOverlayCapsule(
    stage: ChatPipelineStage,
    tone: TaskOverlayTone,
    title: String?,
    subtitle: String?,
    onClick: () -> Unit,
    onDrag: (Float, Float) -> Unit,
    onDragEnd: () -> Unit,
    clickLabel: String,
    onHide: (() -> Unit)? = null,
    expanded: Boolean? = null,
    controls: (@Composable () -> Unit)? = null,
) {
    val accent = when (tone) {
        TaskOverlayTone.PAUSED, TaskOverlayTone.FAILED -> MaterialTheme.colorScheme.tertiary
        else -> MaterialTheme.colorScheme.primary
    }
    Surface(
        modifier = Modifier.width(if (title == null) 56.dp else 236.dp),
        shape = RoundedCornerShape(28.dp),
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
        shadowElevation = 4.dp,
    ) {
        Column {
            Row(
                Modifier.pointerInput(Unit) {
                    detectDragGestures(onDragEnd = onDragEnd, onDragCancel = onDragEnd) { change, delta ->
                        change.consume()
                        onDrag(delta.x, delta.y)
                    }
                }.semantics { contentDescription = clickLabel }.combinedClickable(
                    role = Role.Button, onClickLabel = clickLabel, onClick = onClick,
                    onLongClick = onHide, onLongClickLabel = onHide?.let { localizeUiText("Hide task overlay") },
                ).padding(4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(Modifier.size(48.dp), contentAlignment = Alignment.Center) {
                    CompanionCharacter(stage, Modifier.size(44.dp),
                        breathing = tone == TaskOverlayTone.RUNNING || tone == TaskOverlayTone.PAUSED)
                    if (tone == TaskOverlayTone.RUNNING) {
                        CircularProgressIndicator(Modifier.size(46.dp), color = accent, strokeWidth = 1.5.dp)
                    } else {
                        CircularProgressIndicator(progress = { 1f }, modifier = Modifier.size(46.dp),
                            color = accent, strokeWidth = 1.5.dp)
                        Surface(Modifier.align(Alignment.BottomEnd).size(18.dp), shape = CircleShape, color = accent) {
                            Box(contentAlignment = Alignment.Center) {
                                Text(when (tone) {
                                    TaskOverlayTone.COMPLETE -> "✓"
                                    TaskOverlayTone.PAUSED -> "Ⅱ"
                                    else -> "!"
                                }, style = MaterialTheme.typography.labelSmall)
                            }
                        }
                    }
                }
                if (title != null) {
                    Column(Modifier.weight(1f).padding(horizontal = 8.dp)) {
                        Text(title, style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.Bold)
                        subtitle?.let { Text(it, style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant) }
                    }
                    expanded?.let { Text(if (it) "▴" else "▾", Modifier.padding(end = 8.dp)) }
                }
            }
            controls?.invoke()
        }
    }
}
