package com.example.mochi_pet.feature.lab

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGesturesAfterLongPress
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text as RawText
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.zIndex
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.mochi_pet.core.lab.MiniApp
import com.example.mochi_pet.core.lab.MiniAppStore
import com.example.mochi_pet.feature.home.ConversationUiState
import com.example.mochi_pet.feature.home.DictationPhase
import com.example.mochi_pet.feature.home.MochiNavigationMark
import com.example.mochi_pet.feature.home.Text
import com.example.mochi_pet.feature.home.ToolGlyph
import com.example.mochi_pet.feature.home.ToolGlyphIcon
import com.example.mochi_pet.feature.home.holdToDictate
import com.example.mochi_pet.feature.home.localizeUiText
import java.text.DateFormat
import java.util.Date
import kotlin.math.roundToInt
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

@Composable
internal fun LabScreen(
    store: MiniAppStore,
    fullscreen: Boolean,
    onFullscreen: (Boolean) -> Unit,
    conversation: ConversationUiState,
    onOpen: (String?, String) -> Unit,
    onChange: (String) -> Unit,
    onDismiss: () -> Unit,
    onSend: () -> Unit,
    onStartDictation: () -> Unit,
    onFinishDictation: () -> Unit,
    onCancelDictation: () -> Unit,
) {
    val apps by store.apps.collectAsStateWithLifecycle()
    val selected by store.selectedId.collectAsStateWithLifecycle()
    val railVisible by store.railVisible.collectAsStateWithLifecycle()
    val app = apps.find { it.id == selected } ?: apps.firstOrNull()
    val scope = rememberCoroutineScope()
    var failure by remember { mutableStateOf(false) }
    fun change(action: suspend () -> Unit) {
        scope.launch {
            try {
                action()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                failure = true
            }
        }
    }
    LaunchedEffect(app?.id) { if (app == null && fullscreen) onFullscreen(false) }
    Column(Modifier.fillMaxSize().testTag("lab")) {
        if (!fullscreen) LabHeader(
            app, railVisible,
            onToggle = { change { store.setRailVisible(!railVisible) } },
            onAsk = { onOpen(app?.id, "") },
            onExpand = { onFullscreen(true) },
            onRename = { title, icon -> if (app != null) change { store.rename(app.id, title, icon) } },
            onRollback = { if (app != null) change { store.rollback(app.id) } },
            onDelete = { if (app != null) change { store.delete(app.id) } },
        )
        Row(Modifier.fillMaxSize()) {
            if (!fullscreen && railVisible) LabRail(
                apps, app?.id,
                onSelect = { id -> change { store.select(id) } },
                onMove = { id, index -> change { store.move(id, index) } },
                onAdd = { onOpen(null, "") },
            )
            Box(Modifier.weight(1f).fillMaxHeight().clip(RoundedCornerShape(0.dp))) {
                if (app == null) EmptyLab { onOpen(null, it) }
                else key(app.id, app.revision) {
                    LabPage(app, store,
                        onReady = { change { store.accept(app.id, app.revision) } },
                        onReject = { reason -> change { store.reject(app.id, app.revision, reason) } },
                    )
                }
                if (fullscreen) Surface(
                    onClick = { onFullscreen(false) },
                    modifier = Modifier.align(Alignment.TopEnd).padding(8.dp),
                    shape = CircleShape,
                    shadowElevation = 4.dp,
                ) {
                    Box(Modifier.size(48.dp).semantics { contentDescription = localizeUiText("Exit full screen") },
                        contentAlignment = Alignment.Center) { ToolGlyphIcon(ToolGlyph.CLOSE) }
                }
            }
        }
    }
    if (failure) AlertDialog(
        onDismissRequest = { failure = false },
        text = { Text("Could not save this change. Try again.") },
        confirmButton = { TextButton({ failure = false }) { Text("Close") } },
    )
    conversation.labDraft?.let { draft ->
        LabRequestSheet(conversation, apps.find { it.id == draft.appId }?.title,
            onChange, onDismiss, onSend, onStartDictation, onFinishDictation, onCancelDictation)
    }
}

@Composable
private fun LabPage(
    app: MiniApp,
    store: MiniAppStore,
    onReady: () -> Unit,
    onReject: (String) -> Unit,
) {
    var error by remember { mutableStateOf<String?>(null) }
    Column(Modifier.fillMaxSize()) {
        if (app.updatedAt > 0L) Row(Modifier.padding(horizontal = 12.dp, vertical = 4.dp),
            horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            Text("Last refresh", style = MaterialTheme.typography.labelSmall)
            RawText(DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT).format(Date(app.updatedAt)),
                style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        (error ?: app.error)?.let {
            Text(it, Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.errorContainer).padding(12.dp),
                color = MaterialTheme.colorScheme.onErrorContainer, style = MaterialTheme.typography.bodySmall)
        }
        Box(Modifier.fillMaxWidth().weight(1f), contentAlignment = Alignment.Center) {
            when {
                error != null -> TextButton({ error = null }) { Text("Try again") }
                app.revision.isBlank() -> Text("Ask Mochi to fix this mini app.", Modifier.padding(16.dp))
                else -> {
                    MiniAppPage(app.id, app.revision, app.dataVersion, store,
                        onReady = { if (app.preview) onReady() },
                        onError = { if (app.preview) onReject(it) else error = it },
                        modifier = Modifier.fillMaxSize())
                    if (app.preview) Surface(
                        Modifier.fillMaxSize().pointerInput(Unit) {
                            awaitPointerEventScope { while (true) awaitPointerEvent().changes.forEach { it.consume() } }
                        },
                    ) {
                        Column(horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(12.dp, Alignment.CenterVertically)) {
                            CircularProgressIndicator()
                            Text("Checking mini app…")
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun EmptyLab(onCreate: (String) -> Unit) {
    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp, Alignment.CenterVertically),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        MochiNavigationMark(Modifier.size(76.dp).background(Color(0xFFFFC7B3), CircleShape)
            .clickable(role = Role.Button, onClickLabel = localizeUiText("Create mini app")) { onCreate("") }.padding(8.dp))
        Text("What shall we make?", textAlign = TextAlign.Center, style = MaterialTheme.typography.titleLarge)
        listOf("Track my daily water intake", "Make a matching game", "Build a price dashboard").forEach { example ->
            Surface(onClick = { onCreate(localizeUiText(example)) }, modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(16.dp), color = MaterialTheme.colorScheme.primary.copy(alpha = .09f)) {
                Text(example, Modifier.padding(12.dp), textAlign = TextAlign.Center,
                    style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.primary)
            }
        }
    }
}

@Composable
private fun LabHeader(
    app: MiniApp?,
    railVisible: Boolean,
    onToggle: () -> Unit,
    onAsk: () -> Unit,
    onExpand: () -> Unit,
    onRename: (String, String) -> Unit,
    onRollback: () -> Unit,
    onDelete: () -> Unit,
) {
    val ink = MaterialTheme.colorScheme.onSurfaceVariant
    Row(Modifier.fillMaxWidth().padding(horizontal = 6.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        IconButton(onToggle, Modifier.semantics {
            contentDescription = localizeUiText(if (railVisible) "Hide mini apps" else "Show mini apps")
        }) {
            Canvas(Modifier.size(20.dp, 17.dp)) {
                drawRoundRect(ink, cornerRadius = CornerRadius(4.dp.toPx()), style = Stroke(1.6.dp.toPx()))
                val x = size.width * .34f
                drawLine(ink, Offset(x, 0f), Offset(x, size.height), 1.6.dp.toPx())
            }
        }
        RawText(app?.title ?: localizeUiText("Lab"), Modifier.weight(1f).padding(horizontal = 4.dp),
            style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
        IconButton(onAsk, Modifier.semantics {
            contentDescription = localizeUiText(if (app == null) "Create mini app" else "Edit with Mochi")
        }) {
            MochiNavigationMark(Modifier.size(36.dp).background(Color(0xFFFFC7B3), CircleShape).padding(2.dp))
        }
        if (app != null) key(app.id) {
            var expanded by remember { mutableStateOf(false) }
            var rename by rememberSaveable { mutableStateOf(false) }
            var delete by rememberSaveable { mutableStateOf(false) }
            Box {
                IconButton({ expanded = true }, Modifier.semantics { contentDescription = localizeUiText("More options") }) {
                    Canvas(Modifier.size(20.dp)) {
                        for (i in 1..3) drawCircle(ink, 1.8.dp.toPx(), Offset(center.x, size.height * i / 4))
                    }
                }
                DropdownMenu(expanded, { expanded = false }) {
                    DropdownMenuItem({ Text("Full screen") }, { expanded = false; onExpand() },
                        enabled = app.revision.isNotEmpty())
                    DropdownMenuItem({ Text("Name and icon") }, { expanded = false; rename = true })
                    DropdownMenuItem({ Text("Restore previous version") }, { expanded = false; onRollback() },
                        enabled = app.canRollback && !app.preview)
                    HorizontalDivider()
                    DropdownMenuItem({ Text("Delete", color = MaterialTheme.colorScheme.error) },
                        { expanded = false; delete = true })
                }
            }
            if (rename) RenameDialog(app, { rename = false }) { title, icon -> rename = false; onRename(title, icon) }
            if (delete) AlertDialog(
                onDismissRequest = { delete = false },
                title = { Text("Delete mini app?") },
                text = {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        RawText(app.title, style = MaterialTheme.typography.titleMedium)
                        Text("This stops linked updates and permanently deletes this mini app and all its entries.")
                    }
                },
                confirmButton = {
                    TextButton({ delete = false; onDelete() }) { Text("Delete", color = MaterialTheme.colorScheme.error) }
                },
                dismissButton = { TextButton({ delete = false }) { Text("Cancel") } },
            )
        }
    }
}

@Composable
private fun RenameDialog(app: MiniApp, onDismiss: () -> Unit, onSave: (String, String) -> Unit) {
    var title by rememberSaveable { mutableStateOf(app.title) }
    var icon by rememberSaveable { mutableStateOf(app.icon) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Name and icon") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                OutlinedTextField(title, { if (it.length <= 64) title = it }, singleLine = true, label = { Text("Name") })
                OutlinedTextField(icon, { if (it.length <= 16) icon = it }, singleLine = true, label = { Text("Icon or emoji") })
            }
        },
        confirmButton = {
            TextButton({ onSave(title.trim(), icon.trim()) }, enabled = title.isNotBlank() && icon.isNotBlank()) { Text("Save") }
        },
        dismissButton = { TextButton(onDismiss) { Text("Cancel") } },
    )
}

@Composable
private fun LabRail(
    apps: List<MiniApp>,
    selected: String?,
    onSelect: (String) -> Unit,
    onMove: (String, Int) -> Unit,
    onAdd: () -> Unit,
) {
    val itemHeight = 54.dp
    val step = with(LocalDensity.current) { itemHeight.roundToPx() }
    val scroll = rememberScrollState()
    val ids = apps.map { it.id }
    var dragging by remember(ids) { mutableStateOf<Int?>(null) }
    var center by remember { mutableFloatStateOf(0f) }
    val source = dragging
    val destination = if (source == null) null else
        ((scroll.value + center) / step - .5f).roundToInt().coerceIn(ids.indices)
    LaunchedEffect(source) {
        if (source != null) while (true) {
            val edge = minOf(step * .7f, scroll.viewportSize / 3f)
            val amount = when {
                center < edge -> center - edge
                center > scroll.viewportSize - edge -> center - (scroll.viewportSize - edge)
                else -> 0f
            }
            if (amount != 0f) scroll.scrollBy((amount / 4).coerceIn(-step / 5f, step / 5f))
            delay(16)
        }
    }
    LaunchedEffect(selected, step) {
        val index = ids.indexOf(selected)
        if (index >= 0) {
            val top = index * step
            if (top < scroll.value || top + step > scroll.value + scroll.viewportSize) scroll.scrollTo(top)
        }
    }
    Column(
        Modifier.width(60.dp).fillMaxHeight().background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = .4f)),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Column(Modifier.weight(1f).verticalScroll(scroll)) {
            apps.forEachIndexed { index, item ->
                key(item.id) {
                    val active = selected == item.id
                    val offset = when {
                        source == null || destination == null -> 0f
                        source == index -> center + scroll.value - (index + .5f) * step
                        index in (source + 1)..destination -> -step.toFloat()
                        index in destination until source -> step.toFloat()
                        else -> 0f
                    }
                    Box(
                        Modifier.size(itemHeight).zIndex(if (index == source) 1f else 0f)
                            .graphicsLayer { translationY = offset }
                            .padding(3.dp).clip(RoundedCornerShape(15.dp))
                            .background(when {
                                index == source -> MaterialTheme.colorScheme.secondaryContainer
                                active -> MaterialTheme.colorScheme.primary.copy(alpha = .18f)
                                else -> Color.Transparent
                            })
                            .pointerInput(ids, step) {
                                detectDragGesturesAfterLongPress(
                                    onDragStart = { dragging = index; center = (index + .5f) * step - scroll.value },
                                    onDrag = { change, amount -> change.consume(); center += amount.y },
                                    onDragCancel = { dragging = null },
                                    onDragEnd = {
                                        val target = ((scroll.value + center) / step - .5f).roundToInt().coerceIn(ids.indices)
                                        dragging = null
                                        if (target != index) onMove(item.id, target)
                                    },
                                )
                            }
                            .selectable(active, role = Role.Tab, onClick = { onSelect(item.id) })
                            .semantics {
                                contentDescription = item.title
                                customActions = buildList {
                                    if (index > 0) add(CustomAccessibilityAction(localizeUiText("Move up")) {
                                        onMove(item.id, index - 1); true
                                    })
                                    if (index < ids.lastIndex) add(CustomAccessibilityAction(localizeUiText("Move down")) {
                                        onMove(item.id, index + 1); true
                                    })
                                }
                            },
                        contentAlignment = Alignment.Center,
                    ) {
                        RawText(item.icon, Modifier.clearAndSetSemantics {}, fontSize = 22.sp, maxLines = 1)
                    }
                }
            }
        }
        IconButton(onAdd, Modifier.padding(vertical = 6.dp).testTag("lab-add")
            .semantics { contentDescription = localizeUiText("Create mini app") }) {
            Box(Modifier.size(40.dp).background(MaterialTheme.colorScheme.primary, CircleShape),
                contentAlignment = Alignment.Center) {
                RawText("+", Modifier.clearAndSetSemantics {}, color = MaterialTheme.colorScheme.onPrimary, fontSize = 24.sp)
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun LabRequestSheet(
    state: ConversationUiState,
    title: String?,
    onChange: (String) -> Unit,
    onDismiss: () -> Unit,
    onSend: () -> Unit,
    onStart: () -> Unit,
    onFinish: () -> Unit,
    onCancel: () -> Unit,
) {
    val draft = state.labDraft ?: return
    val available = !state.submitting && (!state.isSending || state.queueEnabled)
    val idle = state.dictation == DictationPhase.IDLE
    val keyboard = LocalSoftwareKeyboardController.current
    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        Column(Modifier.fillMaxWidth().imePadding().verticalScroll(rememberScrollState())
            .padding(start = 20.dp, end = 20.dp, bottom = 20.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                MochiNavigationMark(Modifier.size(40.dp).background(Color(0xFFFFC7B3), CircleShape))
                Column(Modifier.weight(1f)) {
                    Text(if (draft.appId == null) "Create mini app" else "Edit with Mochi",
                        style = MaterialTheme.typography.titleLarge)
                    if (title != null) RawText(title, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                IconButton(onDismiss, Modifier.semantics { contentDescription = localizeUiText("Close") }) {
                    ToolGlyphIcon(ToolGlyph.CLOSE)
                }
            }
            Box(Modifier.fillMaxWidth().holdToDictate(available, { keyboard?.hide(); onStart() }, onFinish, onCancel)) {
                OutlinedTextField(
                    draft.text, onChange, modifier = Modifier.fillMaxWidth().testTag("lab-request"),
                    readOnly = !idle || state.submitting, minLines = 3, maxLines = 6, shape = RoundedCornerShape(16.dp),
                    placeholder = { Text(if (draft.appId == null) "Describe your idea…" else "What should change?") },
                )
            }
            state.errorMessage?.let { Text(it, color = MaterialTheme.colorScheme.error) }
            Text(when (state.dictation) {
                DictationPhase.IDLE -> "Type or hold the text box to dictate."
                DictationPhase.RECORDING -> "Release to transcribe; move out to cancel"
                DictationPhase.TRANSCRIBING -> "Transcribing..."
            }, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically) {
                TextButton(onClick = when (state.dictation) {
                    DictationPhase.IDLE -> { -> keyboard?.hide(); onStart() }
                    DictationPhase.RECORDING -> onFinish
                    DictationPhase.TRANSCRIBING -> onCancel
                }, enabled = available || !idle, modifier = Modifier.weight(1f, fill = false)) {
                    Text(when (state.dictation) {
                        DictationPhase.IDLE -> "Start dictation"
                        DictationPhase.RECORDING -> "Finish dictation"
                        DictationPhase.TRANSCRIBING -> "Cancel dictation"
                    })
                }
                Button(onSend, enabled = available && idle && draft.text.isNotBlank()) {
                    if (state.submitting) CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
                    else Text("Send")
                }
            }
        }
    }
}
