package com.example.mochi_pet.feature.home

import com.example.mochi_ui.mochiColor
import androidx.compose.ui.platform.testTag
import androidx.compose.foundation.BorderStroke
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.foundation.border
import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text as MaterialText
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.LocalViewConfiguration
import androidx.compose.ui.platform.ViewConfiguration
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import com.example.mochi_pet.ui.text.MarkdownContent
import com.example.mochi_pet.core.presentation.CardAction
import com.example.mochi_pet.core.presentation.CardPresentation
import com.example.mochi_pet.core.voice.VoiceRuntimeState
import java.time.ZoneId
import java.time.format.DateTimeFormatter

@Composable
internal fun ConversationSurface(
    state: ConversationUiState,
    onShowHistory: () -> Unit = {},
    providerReady: Boolean,
    voiceState: VoiceRuntimeState,
    onSend: (String) -> Unit,
    onCancel: () -> Unit,
    onDraftChange: (String) -> Unit,
    onStartDictation: () -> Unit,
    onFinishDictation: () -> Unit,
    onCancelDictation: () -> Unit,
    onOpenSpeechSettings: () -> Unit,
    onCardAction: (CardPresentation, CardAction) -> Unit,
    onRemoteTask: (com.example.mochi_pet.core.agentlink.FollowedAgentLinkTask) -> Unit,
    onCancelTask: (String) -> Unit = {},
    onSource: (String) -> Unit = {},
    imageActions: ConversationImageActions? = null,
) {
    var previewImage by rememberSaveable { mutableStateOf<String?>(null) }
    if (imageActions != null) previewImage?.let { id ->
        ImagePreviewDialog(id, imageActions) { previewImage = null }
    }
    val input = state.draft
    val dictating = state.dictation != DictationPhase.IDLE
    val keyboard = LocalSoftwareKeyboardController.current
    val viewConfiguration = LocalViewConfiguration.current
    val typingConfiguration = remember(viewConfiguration) {
        object : ViewConfiguration by viewConfiguration {
            // The parent owns long-press; ordinary text taps and cursor movement remain native.
            override val longPressTimeoutMillis = Long.MAX_VALUE
        }
    }
    val canCompose = state.queueEnabled || !state.isSending
    val canSend = providerReady && (input.isNotBlank() || state.draftImage != null || state.draftFile != null) &&
        canCompose && !dictating && !state.preparingImage && !state.preparingFile && !state.submitting
    val send = {
        if (canSend) {
            onShowHistory()
            if (!state.queueEnabled) onDraftChange("")
            onSend(input)
        }
    }
    val listState = rememberLazyListState()
    val tasksById = remember(state.tasks) { state.tasks.associateBy { it.id } }
    LaunchedEffect(state.messages.size) {
        if (state.messages.isNotEmpty()) {
            listState.animateScrollToItem(state.messages.lastIndex)
        }
    }
    Column(
        modifier = Modifier.fillMaxSize(),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        if (!providerReady) {
            Surface(
                color = MaterialTheme.colorScheme.error.copy(alpha = 0.1f),
                shape = RoundedCornerShape(16.dp),
            ) {
                Text(
                    text = "Connect an AI provider in Settings to start chatting.",
                    color = MaterialTheme.colorScheme.error,
                    style = MaterialTheme.typography.bodySmall,
                    modifier = Modifier.padding(12.dp),
                )
            }
        }
        ConversationEntryLayout(
            quickEntry = state.quickEntry,
            dictating = dictating,
            onShowHistory = onShowHistory,
            modifier = Modifier.weight(1f),
            history = {
                LazyColumn(
                    state = listState,
                    modifier = Modifier.fillMaxSize(),
                    verticalArrangement = Arrangement.spacedBy(14.dp),
                ) {
                    if (state.messages.isEmpty()) {
                        item {
                            ConversationEmptyState()
                        }
                    }
                    items(state.messages, key = ConversationMessage::id) { message ->
                        ConversationBubble(
                            message = message,
                            onCardAction = onCardAction,
                            onSource = onSource,
                            imageActions = imageActions,
                            onImage = { previewImage = it },
                            task = tasksById[message.taskId]?.takeIf {
                                message.role == ConversationRole.USER &&
                                    (it.needsAttention || it.status in unfinishedConversationStatuses)
                            }?.let { task ->
                                val waiting = state.taskProgress?.localWaitReason
                                if (task.sourceLocal && task.status == "QUEUED" && waiting != null) task.copy(step = waiting)
                                else task
                            },
                            onCancelTask = onCancelTask,
                            progress = state.taskProgress?.takeIf { it.taskId == message.taskId },
                        )
                    }
                    items(state.remoteTasks, key = { "remote:${it.key}" }) { task ->
                        Surface(
                            shape = RoundedCornerShape(22.dp),
                            color = MaterialTheme.colorScheme.surface,
                            border = BorderStroke(1.dp, MaterialTheme.colorScheme.secondary.copy(alpha = .3f)),
                        ) {
                            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                Text("AgentLink", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.secondary)
                                Text(task.title, fontWeight = FontWeight.SemiBold, maxLines = 2, overflow = TextOverflow.Ellipsis)
                                if (task.unread) Text("New result", color = MaterialTheme.colorScheme.secondary)
                                Text(when (task.receipt?.state) {
                                    "completed" -> "Remote run ended"
                                    "waitingApproval" -> "Waiting for your approval"
                                    "failed" -> "Failed"
                                    "cancelled" -> "Cancelled"
                                    "interrupted" -> "Outcome unconfirmed"
                                    "running" -> "Running"
                                    "starting", "queued" -> "Queued"
                                    else -> "Remote status not checked"
                                })
                                task.receipt?.resultText?.takeIf(String::isNotBlank)?.let {
                                    Text(it, maxLines = 5, overflow = TextOverflow.Ellipsis)
                                }
                                Text("Remote run state is not verification that your request was fulfilled.",
                                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                TextButton({ onRemoteTask(task) }) { Text("Open or continue in AgentLink") }
                            }
                        }
                    }
                }
            },
            composer = {
                val errorMessage = state.errorMessage ?: voiceState.errorMessage
                errorMessage?.let {
                    ConversationError(
                        message = it,
                        onOpenSpeechSettings = onOpenSpeechSettings
                            .takeIf { voiceState.offerSpeechSettings },
                    )
                }
                if (voiceState.partialTranscript.isNotEmpty() && !dictating) {
                    Surface(
                        color = Color(0xFF72D8C0).copy(alpha = 0.12f),
                        shape = RoundedCornerShape(18.dp),
                    ) {
                        Row(
                            modifier = Modifier.padding(12.dp),
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(16.dp),
                                color = mochiColor(Color(0xFF72D8C0), Color(0xFF236C57)),
                                strokeWidth = 2.dp,
                            )
                            Column {
                                Text(
                                    text = "Listening",
                                    color = mochiColor(Color(0xFF72D8C0), Color(0xFF236C57)),
                                    style = MaterialTheme.typography.labelSmall,
                                    fontWeight = FontWeight.Bold,
                                )
                                MaterialText(
                                    text = voiceState.partialTranscript,
                                    color = MaterialTheme.colorScheme.onSurface,
                                    style = MaterialTheme.typography.bodyMedium,
                                )
                            }
                        }
                    }
                }
                ConversationComposerContainer(
                    state = state,
                    actions = imageActions,
                    onPreview = { previewImage = it },
                ) {
                    Row(
                        modifier = Modifier.padding(start = 16.dp, end = 4.dp, top = 4.dp, bottom = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        if (imageActions != null) ImageAttachmentButton(imageActions,
                            enabled = providerReady && canCompose && !dictating && !state.preparingImage && !state.preparingFile && !state.submitting)
                        Box(
                            Modifier.weight(1f).testTag("dictation-input")
                                .holdToDictate(
                                    enabled = canCompose,
                                    onStart = { keyboard?.hide(); onStartDictation() },
                                    onFinish = onFinishDictation,
                                    onCancel = onCancelDictation,
                                )
                                .semantics {
                                    customActions = when (state.dictation) {
                                        DictationPhase.IDLE -> if (canCompose) {
                                            listOf(CustomAccessibilityAction(localizeUiText("Start dictation")) { onStartDictation(); true })
                                        } else emptyList()
                                        DictationPhase.RECORDING -> listOf(
                                            CustomAccessibilityAction(localizeUiText("Finish dictation")) { onFinishDictation(); true },
                                            CustomAccessibilityAction(localizeUiText("Cancel dictation")) { onCancelDictation(); true },
                                        )
                                        DictationPhase.TRANSCRIBING -> listOf(
                                            CustomAccessibilityAction(localizeUiText("Cancel dictation")) { onCancelDictation(); true },
                                        )
                                    } + if (state.quickEntry && !dictating) {
                                        listOf(CustomAccessibilityAction(localizeUiText("Show conversation history")) { onShowHistory(); true })
                                    } else emptyList()
                                },
                        ) {
                            CompositionLocalProvider(LocalViewConfiguration provides typingConfiguration) {
                                BasicTextField(
                                    value = input,
                                    onValueChange = onDraftChange,
                                    modifier = Modifier.fillMaxWidth().testTag("conversation-input"),
                                    enabled = canCompose && !voiceState.isListening && !dictating,
                                    singleLine = true,
                                    textStyle = MaterialTheme.typography.bodyMedium.copy(color = MaterialTheme.colorScheme.onSurface),
                                    cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
                                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send),
                                    keyboardActions = KeyboardActions(onSend = { send() }),
                                    decorationBox = { field ->
                                        Box(Modifier.fillMaxWidth().heightIn(min = 48.dp), contentAlignment = Alignment.CenterStart) {
                                            if (input.isEmpty() || dictating) Text(
                                                when (state.dictation) {
                                                    DictationPhase.IDLE -> if (state.quickEntry) {
                                                        "Type, hold to talk, swipe down for history"
                                                    } else "Type or hold to dictate"
                                                    DictationPhase.RECORDING -> "Release to transcribe; move out to cancel"
                                                    DictationPhase.TRANSCRIBING -> "Transcribing..."
                                                },
                                                style = MaterialTheme.typography.bodyMedium,
                                                color = if (dictating) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis,
                                            )
                                            Box(Modifier.alpha(if (dictating) 0f else 1f)) { field() }
                                        }
                                    },
                                )
                            }
                        }
                        val sendLabel = localizeUiText(when {
                            state.isSending && !state.queueEnabled -> "Cancel"
                            dictating -> "Cancel dictation"
                            else -> "Send"
                        })
                        FilledIconButton(
                            onClick = when {
                                state.isSending && !state.queueEnabled -> onCancel
                                dictating -> onCancelDictation
                                else -> send
                            },
                            enabled = (state.isSending && !state.queueEnabled) || dictating || canSend,
                            modifier = Modifier.size(48.dp).semantics { contentDescription = sendLabel },
                        ) {
                            ToolGlyphIcon(when {
                                state.isSending && !state.queueEnabled -> ToolGlyph.STOP
                                dictating -> ToolGlyph.CLOSE
                                else -> ToolGlyph.SEND
                            }, Modifier.size(20.dp))
                        }
                    }
                }
            },
        )
    }
}
@Composable
private fun ConversationEmptyState() {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 24.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Surface(
            color = MaterialTheme.colorScheme.primary.copy(alpha = 0.16f),
            shape = CircleShape,
        ) {
            Box(
                modifier = Modifier.size(48.dp),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = "M",
                    color = MaterialTheme.colorScheme.primary,
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.Black,
                )
            }
        }
        Text(
            text = "What are we doing today?",
            color = MaterialTheme.colorScheme.onSurface,
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.Bold,
        )
        Text(
            text = "Type a message or hold the input to dictate.",
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            style = MaterialTheme.typography.bodySmall,
        )
    }
}

@Composable
private fun ConversationBubble(
    message: ConversationMessage,
    onCardAction: (CardPresentation, CardAction) -> Unit,
    onSource: (String) -> Unit = {},
    task: ConversationTaskChip? = null,
    onCancelTask: (String) -> Unit = {},
    progress: com.example.mochi_pet.platform.channels.ConversationProgress? = null,
    imageActions: ConversationImageActions? = null,
    onImage: (String) -> Unit = {},
) {
    var showTask by rememberSaveable(task?.id) { mutableStateOf(false) }
    val isUser = message.role == ConversationRole.USER
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = if (isUser) {
            Arrangement.End
        } else {
            Arrangement.Start
        },
        verticalAlignment = Alignment.Bottom,
    ) {
        if (!isUser) {
            Surface(
                color = MaterialTheme.colorScheme.primary.copy(alpha = 0.18f),
                shape = CircleShape,
            ) {
                Box(
                    modifier = Modifier.size(30.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        text = "M",
                        color = MaterialTheme.colorScheme.primary,
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.Black,
                    )
                }
            }
            Spacer(modifier = Modifier.width(8.dp))
        }
        Column(
            modifier = Modifier.fillMaxWidth(0.82f),
            horizontalAlignment = if (isUser) {
                Alignment.End
            } else {
                Alignment.Start
            },
        ) {
            Row(
                modifier = Modifier.padding(horizontal = 6.dp, vertical = 3.dp),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = if (isUser) "You" else "Mochi",
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    style = MaterialTheme.typography.labelSmall,
                )
                MaterialText(
                    text = CONVERSATION_TIMESTAMP_FORMATTER.format(
                        message.sentAt.atZone(ZoneId.systemDefault()),
                    ),
                    color = MaterialTheme.colorScheme.onSurfaceVariant.copy(
                        alpha = 0.68f,
                    ),
                    style = MaterialTheme.typography.labelSmall,
                )
            }
            if (message.taskId != null || message.sourceConnectionId != null || message.sourceRunId != null) {
                FlowRow(Modifier.fillMaxWidth().padding(bottom = 4.dp),
                    horizontalArrangement = Arrangement.spacedBy(6.dp, if (isUser) Alignment.End else Alignment.Start),
                    verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Row(Modifier.alignByBaseline(), verticalAlignment = Alignment.CenterVertically) {
                        Surface(
                            modifier = Modifier.weight(1f, fill = false).alignByBaseline().testTag("message-source-${message.id}").then(
                                message.sourceConnectionId?.let { id -> Modifier.clickable { onSource(id) } } ?: Modifier,
                            ),
                            shape = RoundedCornerShape(8.dp),
                            color = MaterialTheme.colorScheme.surfaceVariant,
                        ) {
                            Row(Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                                horizontalArrangement = Arrangement.spacedBy(4.dp),
                                verticalAlignment = Alignment.CenterVertically) {
                                ToolGlyphIcon(
                                    if (message.sourceConnectionId == null && message.sourceRunId != null) ToolGlyph.CALENDAR
                                    else ToolGlyph.CHANNELS,
                                    Modifier.size(12.dp),
                                )
                                MaterialText(
                                    text = when {
                                        message.sourceConnectionId != null ->
                                            "${channelPlatformLabel(message.sourcePlatform.orEmpty())} · ${message.sourceName.orEmpty()}"
                                        message.sourceRunId != null -> localizeUiText("Local · Scheduled task")
                                        else -> localizeUiText("Local")
                                    },
                                    style = MaterialTheme.typography.labelSmall, maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                        }
                        if (task != null) {
                            val accent = when {
                                task.needsAttention -> MaterialTheme.colorScheme.error
                                task.status == "RUNNING" -> MaterialTheme.colorScheme.secondary
                                else -> MaterialTheme.colorScheme.onSurfaceVariant
                            }
                            Spacer(Modifier.width(6.dp))
                            Surface(
                                modifier = Modifier.alignByBaseline().testTag("message-task-${task.id}")
                                    .clickable(role = Role.Button) { showTask = !showTask },
                                shape = RoundedCornerShape(8.dp),
                                color = accent.copy(alpha = 0.12f),
                            ) {
                                Text(if (task.delivery in setOf("UNKNOWN", "FAILED")) "Reply unconfirmed" else task.status,
                                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                                    style = MaterialTheme.typography.labelSmall,
                                    maxLines = 1, overflow = TextOverflow.Ellipsis,
                                    color = accent)
                            }
                        }
                    }
                    imageActions?.files?.let { actions ->
                        message.fileId?.let {
                            FileDeliveryTag(it, actions, Modifier.alignByBaseline(), message.sourceConnectionId)
                        }
                    }
                }
            }
            val card = message.card
            if (imageActions != null) message.imageId?.let { id ->
                ChatImageView(id, imageActions, Modifier.size(180.dp).clickable { onImage(id) })
            }
            imageActions?.files?.let { actions -> message.fileId?.let { ChatFileView(it, actions, showDelivery = false) } }
            if ((isUser || card == null) && !(message.imageId != null && message.text == "[Image]")) {
                Surface(
                    modifier = Modifier.testTag("message-body-${message.id}"),
                    color = if (isUser) {
                        MaterialTheme.colorScheme.primary
                    } else {
                        MaterialTheme.colorScheme.surfaceVariant
                    },
                    shape = if (isUser) {
                        RoundedCornerShape(22.dp, 22.dp, 6.dp, 22.dp)
                    } else {
                        RoundedCornerShape(22.dp, 22.dp, 22.dp, 6.dp)
                    },
                ) {
                    if (isUser) {
                        MaterialText(
                            text = message.text,
                            color = MaterialTheme.colorScheme.onPrimary,
                            style = MaterialTheme.typography.bodyMedium,
                            modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp),
                        )
                    } else {
                        MarkdownContent(
                            text = message.text,
                            modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp),
                        )
                    }
                }

            } else if (card != null) {
                InlineMochiCard(
                    card = card,
                    onAction = { action ->
                        onCardAction(card, action)
                    },
                )
            }
            if (task != null && showTask) ConversationTaskRow(task, onCancelTask, progress = progress)
        }
    }
}

private val CONVERSATION_TIMESTAMP_FORMATTER: DateTimeFormatter =
    DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm")

@Composable
private fun ConversationError(
    message: String,
    onOpenSpeechSettings: (() -> Unit)? = null,
) {
    Surface(
        color = MaterialTheme.colorScheme.error.copy(alpha = 0.1f),
        shape = RoundedCornerShape(14.dp),
    ) {
        Column(
            modifier = Modifier.padding(10.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Text(
                text = message,
                color = MaterialTheme.colorScheme.error,
                style = MaterialTheme.typography.bodySmall,
            )
            onOpenSpeechSettings?.let { openSettings ->
                TextButton(onClick = openSettings) {
                    Text("Set up speech settings")
                }
            }
        }
    }
}
