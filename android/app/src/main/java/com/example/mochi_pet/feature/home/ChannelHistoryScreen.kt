package com.example.mochi_pet.feature.home

import android.app.DatePickerDialog
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Surface
import androidx.compose.material3.TextButton
import androidx.compose.material3.Text as MaterialText
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.example.mochi_pet.MochiApplication
import com.example.mochi_pet.core.channels.ChannelConnection
import com.example.mochi_pet.core.channels.ChannelHistorySource
import com.example.mochi_pet.core.channels.ChannelMessageFilter
import com.example.mochi_pet.core.channels.ChannelMessageSummary
import com.example.mochi_pet.core.channels.ConversationDeliveryStatus
import com.example.mochi_pet.ui.text.MarkdownContent
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter

@Composable
internal fun ChannelHistoryScreen(
    connectionId: String?,
    connections: List<ChannelConnection>,
    onBack: () -> Unit,
    onCancel: (String) -> Unit,
    onRetry: (String) -> Unit,
    actionFeedback: String? = null,
) {
    val app = LocalContext.current.applicationContext as MochiApplication
    val model: ChannelHistoryViewModel = viewModel(factory = remember(app) {
        viewModelFactory { initializer { ChannelHistoryViewModel(app.channelMessageHistory, app.chatFiles, app.chatImages) } }
    })
    val state by model.state.collectAsStateWithLifecycle()
    DisposableEffect(model, connectionId) {
        model.open(connectionId)
        onDispose { model.close() }
    }
    ChannelHistorySurface(state, connections, onBack, model::filter, model::select, model::dismissDetail,
        model::previous, model::next, model::refresh, onCancel, onRetry, actionFeedback,
        remember(model) { model.attachmentActions() })
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun ChannelHistorySurface(
    state: ChannelHistoryUiState,
    connections: List<ChannelConnection>,
    onBack: () -> Unit,
    onFilter: (ChannelMessageFilter) -> Unit,
    onSelect: (ChannelMessageSummary) -> Unit,
    onDismiss: () -> Unit,
    onPrevious: () -> Unit,
    onNext: () -> Unit,
    onRefresh: () -> Unit,
    onCancel: (String) -> Unit,
    onRetry: (String) -> Unit,
    actionFeedback: String? = null,
    attachmentActions: ConversationImageActions? = null,
) {
    BackHandler(onBack = if (state.selected != null) onDismiss else onBack)
    val sources = remember(state.sources, connections) {
        (state.sources + connections.map { ChannelHistorySource(it.id, it.name, it.kind.name) })
            .associateBy { it.id }.values.sortedBy { it.name }
    }
    val sourceNames = remember(sources, connections) {
        val current = connections.mapTo(hashSetOf()) { it.id }
        sources.associate { it.id to if (it.id in current) it.name else "${it.name} · ${localizeUiText("Removed channel")}" }
    }
    val list = rememberLazyListState()
    LaunchedEffect(state.filter, state.loading) { if (state.loading) list.scrollToItem(0) }
    var choosing by remember { mutableStateOf(false) }
    Column(Modifier.fillMaxSize().testTag("channel-history"), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            ChannelIconAction(ChannelIcons.Back, "Back", "channel-history-back", onClick = onBack)
            Text("Channel messages", Modifier.weight(1f), style = MaterialTheme.typography.titleLarge)
            TextButton(onRefresh, enabled = !state.loading) { Text("Refresh") }
        }
        FlowRow(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            Box {
                TextButton({ choosing = true }, Modifier.testTag("channel-history-filter")) {
                    MaterialText(sourceNames[state.filter.connectionId]
                        ?: localizeUiText(if (state.filter.connectionId == null) "All channels" else "Removed channel"),
                        maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                DropdownMenu(choosing, { choosing = false }) {
                    DropdownMenuItem(text = { Text("All channels") }, onClick = {
                        choosing = false; onFilter(state.filter.copy(connectionId = null))
                    })
                    sources.forEach { source ->
                        DropdownMenuItem(text = { MaterialText("${channelPlatformLabel(source.platform)} · ${sourceNames.getValue(source.id)}") },
                            modifier = Modifier.testTag("channel-history-source-${source.id}"),
                            onClick = { choosing = false; onFilter(state.filter.copy(connectionId = source.id)) })
                    }
                }
            }
            ChannelHistoryDate("Start date", state.filter.from, null, state.filter.through) {
                onFilter(state.filter.copy(from = it))
            }
            ChannelHistoryDate("End date", state.filter.through, state.filter.from, null) {
                onFilter(state.filter.copy(through = it))
            }
            if (state.filter.from != null || state.filter.through != null) {
                TextButton({ onFilter(state.filter.copy(from = null, through = null)) }) { Text("All dates") }
            }
        }
        state.sourcesError?.let { Text(it, color = MaterialTheme.colorScheme.error) }
        actionFeedback?.let { Text(it, color = MaterialTheme.colorScheme.error) }
        when {
            state.loading -> CircularProgressIndicator(Modifier.align(Alignment.CenterHorizontally))
            state.error != null -> Text(state.error, color = MaterialTheme.colorScheme.error)
            else -> LazyColumn(Modifier.weight(1f).testTag("channel-message-list"), state = list,
                verticalArrangement = Arrangement.spacedBy(10.dp)) {
                if (state.page.messages.isEmpty()) item { Text("No messages match these filters.") }
                items(state.page.messages, key = { it.id }) { message ->
                    Surface(onClick = { onSelect(message) }, shape = RoundedCornerShape(18.dp),
                        color = MaterialTheme.colorScheme.surfaceVariant,
                        modifier = Modifier.fillMaxWidth().testTag("channel-message-${message.id}")) {
                        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            MaterialText(message.preview, maxLines = 3, overflow = TextOverflow.Ellipsis)
                            MaterialText("${channelPlatformLabel(message.platform)} · " +
                                (sourceNames[message.connectionId] ?: message.sourceName),
                                maxLines = 1, overflow = TextOverflow.Ellipsis,
                                style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.secondary)
                            MaterialText(channelMessageTime(message.createdAt), style = MaterialTheme.typography.labelSmall)
                        }
                    }
                }
            }
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            TextButton(onPrevious, enabled = state.hasPrevious && !state.loading) { Text("Previous page") }
            TextButton(onNext, enabled = state.page.hasNext && !state.loading && state.error == null) { Text("Next page") }
        }
    }
    val selected = state.selected
    if (selected != null) {
        ModalBottomSheet(onDismissRequest = onDismiss,
            sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
            Column(Modifier.fillMaxWidth().padding(20.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("Conversation", Modifier.weight(1f), style = MaterialTheme.typography.titleLarge)
                    TextButton(onDismiss) { Text("Close") }
                }
                actionFeedback?.let { Text(it, color = MaterialTheme.colorScheme.error) }
                Column(Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    MaterialText(channelMessageTime(selected.createdAt), style = MaterialTheme.typography.labelSmall)
                    when {
                        state.detailError != null -> Text(state.detailError, color = MaterialTheme.colorScheme.error)
                        state.detail == null -> CircularProgressIndicator()
                        state.detail.messages.isEmpty() -> Text("These messages are no longer available.")
                        else -> {
                            state.detail.messages.forEach { message ->
                                attachmentActions?.let { actions ->
                                    message.imageId?.let { ChatImageView(it, actions, Modifier.fillMaxWidth()) }
                                    actions.files?.let { files ->
                                        message.fileId?.let { ChatFileView(it, files, sourceConnectionId = selected.connectionId) }
                                    }
                                }
                                Text(if (message.role == "user") "You" else "Mochi",
                                    style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.secondary)
                                SelectionContainer {
                                    if (message.role == "user") MaterialText(message.content)
                                    else MarkdownContent(message.content)
                                }
                            }
                            if (state.detail.messages.none { it.role == "assistant" }) Text("No reply was recorded.")
                        }
                    }
                    var showDelivery by rememberSaveable(selected.id) { mutableStateOf(false) }
                    TextButton({ showDelivery = !showDelivery }) { Text("Execution and delivery details") }
                    if (showDelivery) {
                        val receipt = state.detail?.receipt
                        if (receipt == null) {
                            if (state.detail != null) Text("The delivery receipt has expired. Saved messages are unchanged.")
                        } else ConversationTaskRow(receipt.toChannelTaskChip(), null)
                    }
                }
                state.detail?.receipt?.let { receipt ->
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        if (receipt.status.name in unfinishedConversationStatuses) {
                            TextButton({ onCancel(receipt.id) }) { Text("Stop") }
                        }
                        if (receipt.delivery == ConversationDeliveryStatus.FAILED && receipt.deliveryPartsSent == 0) {
                            TextButton({ onRetry(receipt.id) }) { Text("Retry reply") }
                        }
                    }
                }
            }
        }
    }
}

internal fun com.example.mochi_pet.core.channels.ConversationTaskSummary.toChannelTaskChip() =
    ConversationTaskChip(id, connectionName, status.name, delivery.name, error ?: step,
        connectionId = connectionId, deliveryPartsSent = deliveryPartsSent, deliveryPartsTotal = deliveryPartsTotal)

private val channelHistoryTimeFormat = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm")
private fun channelMessageTime(time: Long): String =
    channelHistoryTimeFormat.format(Instant.ofEpochMilli(time).atZone(ZoneId.systemDefault()))

@Composable
private fun ChannelHistoryDate(label: String, date: LocalDate?, min: LocalDate?, max: LocalDate?, onDate: (LocalDate) -> Unit) {
    val context = LocalContext.current
    TextButton(onClick = {
        val initial = date ?: max ?: min ?: LocalDate.now()
        DatePickerDialog(context, { _, year, month, day -> onDate(LocalDate.of(year, month + 1, day)) },
            initial.year, initial.monthValue - 1, initial.dayOfMonth).apply {
            min?.let { datePicker.minDate = it.atStartOfDay(ZoneId.systemDefault()).toInstant().toEpochMilli() }
            max?.let { datePicker.maxDate = it.atStartOfDay(ZoneId.systemDefault()).toInstant().toEpochMilli() }
        }.show()
    }) { MaterialText(date?.toString() ?: localizeUiText(label)) }
}
