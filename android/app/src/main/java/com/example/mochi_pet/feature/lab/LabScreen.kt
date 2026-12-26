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
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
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
import androidx.compose.ui.platform.LocalContext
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
import com.example.mochi_pet.core.lab.APP_COUNT_LIMIT
import com.example.mochi_pet.core.lab.COUNT_MESSAGE
import com.example.mochi_pet.core.lab.LabLimit
import com.example.mochi_pet.core.lab.IconChange
import com.example.mochi_pet.core.lab.MiniAppStore
import com.example.mochi_pet.feature.home.ConversationUiState
import com.example.mochi_pet.feature.home.DictationPhase
import com.example.mochi_pet.feature.home.MochiNavigationMark
import com.example.mochi_pet.feature.home.Text
import com.example.mochi_pet.feature.home.ToolGlyph
import com.example.mochi_pet.feature.home.ToolGlyphIcon
import com.example.mochi_pet.feature.home.ComposerInput
import com.example.mochi_pet.feature.home.ComposerSurface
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
    var failure by remember { mutableStateOf<String?>(null) }
    fun change(action: suspend () -> Unit) {
        scope.launch {
            try {
                action()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (limit: LabLimit) {
                failure = limit.reason
            } catch (_: Exception) {
                failure = "Could not save this change. Try again."
            }
        }
    }
    LaunchedEffect(app?.id) { if (app == null && fullscreen) onFullscreen(false) }
    Column(Modifier.fillMaxSize().testTag("lab")) {
        if (!fullscreen) LabHeader(
            app, railVisible, store,
            onToggle = { change { store.setRailVisible(!railVisible) } },
            onAsk = { onOpen(app?.id, "") },
            onExpand = { onFullscreen(true) },
            onRename = { title, icon, image -> if (app != null) change { store.rename(app.id, title, icon, image) } },
            onRollback = { if (app != null) change { store.rollback(app.id) } },
            onDelete = { if (app != null) change { store.delete(app.id) } },
        )
        Row(Modifier.fillMaxSize()) {
            if (!fullscreen && railVisible) LabRail(
                apps, app?.id,
                onSelect = { id -> change { store.select(id) } },
                onMove = { id, index -> change { store.move(id, index) } },
                onAdd = {
                    if (apps.size >= APP_COUNT_LIMIT) failure = COUNT_MESSAGE else onOpen(null, "")
                },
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
    failure?.let { message ->
        AlertDialog(
            onDismissRequest = { failure = null },
            text = { Text(message) },
            confirmButton = { TextButton({ failure = null }) { Text("Close") } },
        )
    }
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
    store: MiniAppStore,
    onToggle: () -> Unit,
    onAsk: () -> Unit,
    onExpand: () -> Unit,
    onRename: (String, String, IconChange) -> Unit,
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
        if (app != null) key(app.id) {
            IconButton(onExpand, Modifier.semantics { contentDescription = localizeUiText("Full screen") },
                enabled = app.revision.isNotEmpty()) {
                Canvas(Modifier.size(19.dp)) {
                    val length = size.width * .34f
                    for (x in listOf(0f, size.width)) for (y in listOf(0f, size.height)) {
                        val corner = Offset(x, y)
                        drawLine(ink, corner, Offset(if (x == 0f) length else x - length, y), 2.dp.toPx())
                        drawLine(ink, corner, Offset(x, if (y == 0f) length else y - length), 2.dp.toPx())
                    }
                }
            }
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
                    DropdownMenuItem({ Text("Edit with Mochi") }, { expanded = false; onAsk() })
                    DropdownMenuItem({ Text("Name and icon") }, { expanded = false; rename = true })
                    DropdownMenuItem({ Text("Restore previous version") }, { expanded = false; onRollback() },
                        enabled = app.canRollback && !app.preview)
                    HorizontalDivider()
                    DropdownMenuItem({ Text("Delete", color = MaterialTheme.colorScheme.error) },
                        { expanded = false; delete = true })
                }
            }
            if (rename) RenameDialog(app, { rename = false }) { title, icon, image ->
                rename = false
                onRename(title, icon, image)
            }
            if (delete) AlertDialog(
                onDismissRequest = { delete = false },
                title = { Text("Delete mini app?") },
                text = {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        RawText(app.title, style = MaterialTheme.typography.titleMedium)
                        Text("This stops linked updates and permanently deletes this mini app and all its entries.")
                        var bytes by remember { mutableStateOf<Long?>(null) }
                        LaunchedEffect(app) {
                            bytes = try {
                                store.deletionBytes(app.id)
                            } catch (_: java.io.IOException) {
                                -1L
                            }
                        }
                        bytes?.let {
                            if (it < 0) Text("Could not estimate space.")
                            else RawText(localizeUiText("Estimated space freed: %s").format(
                                android.text.format.Formatter.formatShortFileSize(LocalContext.current, it)),
                                Modifier.testTag("lab-delete-size"))
                        }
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
                        LabIcon(item)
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
    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        Column(Modifier.fillMaxWidth().imePadding().verticalScroll(rememberScrollState())
            .padding(start = 20.dp, end = 20.dp, bottom = 20.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            if (draft.appId == null) Text("What shall we make?", style = MaterialTheme.typography.titleLarge)
            else RawText("${localizeUiText("Edit with Mochi")} · ${title ?: draft.appId}",
                style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
            ComposerSurface(state.dictation) {
                Row(Modifier.padding(start = 16.dp, end = 4.dp, top = 4.dp, bottom = 4.dp),
                    verticalAlignment = Alignment.CenterVertically) {
                    ComposerInput(
                        draft.text, onChange, state.dictation, available, available && idle && draft.text.isNotBlank(),
                        onSend, onStart, onFinish, onCancel,
                        placeholder = if (draft.appId == null) "Describe your idea…" else "What should change?",
                        tag = "lab-request", maxLines = 5,
                    )
                }
            }
            state.errorMessage?.let { Text(it, color = MaterialTheme.colorScheme.error) }
        }
    }
}
