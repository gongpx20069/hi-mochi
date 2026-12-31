package com.example.mochi_pet.platform.channels

import com.example.mochi_pet.core.resources.AgentPromptMessage
import com.example.mochi_pet.MochiApplication
import com.example.mochi_pet.R
import com.example.mochi_pet.platform.media.AppControlTurn
import com.example.mochi_pet.createAgentRunner
import com.example.mochi_pet.platform.browser.BrowserTurn
import com.example.mochi_pet.platform.followup.FollowUpEvent
import com.example.mochi_pet.platform.followup.AssistanceTimeoutReports
import com.example.mochi_pet.platform.browser.scheduleReplyContinuation
import com.example.mochi_pet.core.followup.FollowUpTool
import com.example.mochi_pet.core.extensions.ExtensionToolScope
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import com.example.mochi_pet.core.agent.AgentExecutionCheckpoint
import com.example.mochi_pet.core.agent.AgentPipelineObserver
import com.example.mochi_pet.core.agent.AgentPipelineStage
import com.example.mochi_pet.core.agent.AgentReply
import com.example.mochi_pet.core.agent.AgentRunRequest
import com.example.mochi_pet.core.agent.UpdateVersion
import com.example.mochi_pet.core.agent.PendingReport
import com.example.mochi_pet.core.agentlink.pendingReport
import com.example.mochi_pet.core.browser.AssistanceExpired
import com.example.mochi_pet.core.browser.AssistanceMode
import com.example.mochi_pet.core.channels.ConversationPolicy
import com.example.mochi_pet.core.channels.ReplyOwner
import com.example.mochi_pet.core.agent.llm.OpenAiChatMessage
import com.example.mochi_pet.core.agent.tool.ToolExecutionContext
import com.example.mochi_pet.core.channels.ChannelConnection
import com.example.mochi_pet.core.channels.ChannelConnections
import com.example.mochi_pet.core.channels.ChannelInbound
import com.example.mochi_pet.core.channels.ChannelOutbox
import com.example.mochi_pet.core.channels.ConversationSource
import com.example.mochi_pet.core.channels.ConversationTask
import com.example.mochi_pet.core.channels.ConversationTaskStatus
import com.example.mochi_pet.core.channels.ConversationTaskStore
import com.example.mochi_pet.core.channels.LocalFirstQueue
import com.example.mochi_pet.core.channels.OfficialChannelTransports
import com.example.mochi_pet.core.model.MochiSurface
import com.example.mochi_pet.core.model.isHomePresentation
import com.example.mochi_pet.core.navigation.NavigationDecision
import com.example.mochi_pet.core.navigation.UiDirectiveSink
import com.example.mochi_pet.core.tasks.ExecutionLease
import com.example.mochi_pet.core.text.notificationPreview
import com.example.mochi_pet.core.weather.CurrentWeather
import java.time.LocalDate
import java.util.UUID
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

data class ChannelLinkState(val phase: String, val error: String? = null)

data class ConversationProgress(
    val taskId: String,
    val stage: AgentPipelineStage,
    val detail: String?,
    val localWaitReason: String? = null,
)

internal data class AppControlReport(
    val surface: MochiSurface,
    val focusMode: Boolean,
    val text: String,
    val followUp: Boolean,
    val pendingReport: PendingReport?,
)

sealed interface ConversationRuntimeEvent {
    data class Navigation(val decision: NavigationDecision) : ConversationRuntimeEvent
    data class Weather(val weather: CurrentWeather) : ConversationRuntimeEvent
    data class Completed(
        val taskId: String, val reply: AgentReply, val followUp: Boolean,
        val pendingReport: PendingReport? = null,
    ) : ConversationRuntimeEvent
}

class ConversationRuntime(
    private val app: MochiApplication,
    private val scope: CoroutineScope,
    val connections: ChannelConnections,
    val store: ConversationTaskStore,
    private val transports: OfficialChannelTransports = OfficialChannelTransports(),
) {
    private data class LocalInput(
        val surface: MochiSurface,
        val followUp: Boolean,
        val reportVersions: Set<UpdateVersion>? = null,
        val presentCard: (suspend (com.example.mochi_pet.core.presentation.CardPresentation) -> Boolean)? = null,
        val focusMode: Boolean = false,
    )
    private val ready = CompletableDeferred<Unit>()
    private val mutableLinks = MutableStateFlow<Map<String, ChannelLinkState>>(emptyMap())
    val links = mutableLinks.asStateFlow()
    private val mutableError = MutableStateFlow<String?>(null)
    val error = mutableError.asStateFlow()
    private val mutableActive = MutableStateFlow<String?>(null)
    val active = mutableActive.asStateFlow()
    private val mutableProgress = MutableStateFlow<ConversationProgress?>(null)
    val progress = mutableProgress.asStateFlow()
    private val mutableEvents = MutableSharedFlow<ConversationRuntimeEvent>(extraBufferCapacity = 32)
    val events = mutableEvents.asSharedFlow()
    private val reports = MutableStateFlow<List<AppControlReport>>(emptyList())
    internal val appReports = reports.asStateFlow()
    internal val appResumed get() = app.mediaPlatform.isResumed

    internal fun consumeReport(report: AppControlReport): Boolean {
        val pending = reports.value
        return appResumed.value && pending.firstOrNull() === report &&
            reports.compareAndSet(pending, pending.drop(1))
    }
    val tasks = store.tasks.catch { failure ->
        if (failure is CancellationException) throw failure
        reportFailure("Could not load conversation tasks. Check local storage and reopen Mochi.", failure)
    }.stateIn(scope, SharingStarted.Eagerly, emptyList())
    private val localInputs = java.util.concurrent.ConcurrentHashMap<String, LocalInput>()
    // The external voice bridge has one reply owner; unspoken updates stay in their repositories.
    private val externalReport = java.util.concurrent.atomic.AtomicReference<Pair<String, List<UpdateVersion>>?>(null)

    internal fun recordExternalReport(taskId: String, report: PendingReport?) {
        externalReport.set(report?.let { taskId to it.versions })
    }

    internal fun takeExternalReportVersions(taskId: String): List<UpdateVersion>? =
        externalReport.getAndUpdate { if (it?.first == taskId) null else it }
            ?.takeIf { it.first == taskId }?.second

    private val outbox = ChannelOutbox(store, connections, transports::forKind)
    private val queue = LocalFirstQueue(scope) { reportFailure("Conversation execution could not finish.", it) }
    private var started = false

    @Synchronized
    fun start() {
        if (started) return
        started = true
        scope.launch {
            try {
                store.recoverInterrupted()
                app.fileOutbox.recover()
                app.messageOutbox.recover()
                connections.load()
                store.queued().forEach { summary ->
                    if (summary.replyEvent) app.scheduleReplyContinuation(summary.id)
                    else queue.submit(summary.id, summary.local) { execute(summary.id) }
                }
                ready.complete(Unit)
                try {
                    app.chatImages.cleanOrphans()
                } catch (error: java.io.IOException) {
                    reportFailure("Unused images could not be cleaned. Check local storage.", error)
                }
                var afterId = ""
                while (true) {
                    val pending = store.pendingDeliveryIds(afterId)
                    if (pending.isEmpty()) break
                    pending.forEach { outbox.deliver(it) }
                    afterId = pending.last()
                }
                superviseConnections()
            } catch (error: CancellationException) {
                ready.cancel(error)
                throw error
            } catch (error: Exception) {
                ready.completeExceptionally(error)
                reportFailure("Channels could not start. Reopen Mochi after checking storage and credentials.", error)
            }
        }
    }

    fun reserveLocalInput(): AutoCloseable = queue.reserveLocalInput()

    internal suspend fun submitFollowUpEvent(id: String, event: FollowUpEvent) {
        ready.await()
        val source = ConversationSource(messageId = "follow-up:$id", replyContext = Json.encodeToString(event))
        val task = store.admit(event.title ?: "Follow-up", source)
        if (task.status == ConversationTaskStatus.QUEUED) app.scheduleReplyContinuation(task.id)
    }

    internal suspend fun resumeReplyEvent(id: String) {
        ready.await()
        val task = store.summary(id) ?: return
        check(task.replyEvent) { "Expected a follow-up event" }
        if (task.status == ConversationTaskStatus.QUEUED) queue.submit(id, false) { execute(id) }
    }

    suspend fun submitLocal(query: String, surface: MochiSurface, followUp: Boolean,
        imageId: String? = null, fileId: String? = null,
        reportVersions: Set<UpdateVersion>? = null,
        focusMode: Boolean = false,
        policy: ConversationPolicy = ConversationPolicy.HOST,
        presentCard: (suspend (com.example.mochi_pet.core.presentation.CardPresentation) -> Boolean)? = null): String {
        ready.await()
        if (imageId != null) check(app.providerSettingsRepository.loadRuntimeConfig().imageInputEnabled) {
            "Enable image input in the active AI connection first."
        }
        val task = app.chatImages.retain(imageId) {
            if (fileId != null) app.chatFiles.describe(fileId)
            store.admit(query, ConversationSource(messageId = UUID.randomUUID().toString(), policy = policy), imageId, fileId)
        }
        localInputs[task.id] = LocalInput(surface, followUp, reportVersions, presentCard, focusMode)
        if (surface == MochiSurface.Conversation) app.chatTaskOverlay.track(task.id)
        enqueue(task)
        return task.id
    }

    suspend fun cancel(id: String) {
        ready.await()
        val task = store.summary(id) ?: return
        if (task.status !in unfinished) return
        store.updateStatus(id, ConversationTaskStatus.CANCELLED)
        queue.cancel(id)
        localInputs.remove(id)
    }

    suspend fun retryDelivery(id: String) {
        ready.await()
        outbox.deliver(id, retry = true)
    }

    private suspend fun superviseConnections(): Unit = kotlinx.coroutines.coroutineScope {
        val receivers = mutableMapOf<String, Pair<ChannelConnection, Job>>()
        connections.connections.collect { current ->
            val desired = current.filter { it.enabled }.associateBy { it.id }
            receivers.keys.toList().forEach { id ->
                if (receivers[id]?.first != desired[id]) {
                    receivers.remove(id)?.second?.cancelAndJoin()
                }
            }
            current.filterNot { it.enabled }.forEach { connection ->
                mutableLinks.update { it + (connection.id to ChannelLinkState("Paused")) }
            }
            mutableLinks.update { it.filterKeys { id -> current.any { connection -> connection.id == id } } }
            desired.values.forEach { connection ->
                if (connection.id !in receivers) {
                    receivers[connection.id] = connection to launch {
                        var backoff = 2_000L
                        while (isActive) {
                            mutableLinks.update { it + (connection.id to ChannelLinkState("Connecting")) }
                            try {
                                val credentials = connections.credentials(connection.id)
                                transports.forKind(connection.kind).receive(
                                    connection,
                                    credentials,
                                    onMessage = { inbound -> accept(connection, inbound) },
                                    onConnected = {
                                        backoff = 2_000
                                        mutableLinks.update { it + (connection.id to ChannelLinkState("Connected")) }
                                    },
                                )
                                error("Channel transport disconnected")
                            } catch (error: CancellationException) {
                                throw error
                            } catch (error: Exception) {
                                mutableLinks.update { it + (connection.id to ChannelLinkState(
                                    "Disconnected", "Check credentials, owner binding and network; reconnecting.",
                                )) }
                                android.util.Log.w("MochiChannels", "Channel disconnected: ${error.javaClass.simpleName}")
                                delay(backoff)
                                backoff = (backoff * 2).coerceAtMost(60_000)
                            }
                        }
                    }
                }
            }
        }
    }

    private suspend fun accept(connection: ChannelConnection, inbound: ChannelInbound) {
        val live = connections.connections.value.singleOrNull { it.id == connection.id }
            ?: error("Channel was removed")
        check(live.enabled && live.revision == connection.revision && live.accountId == connection.accountId) {
            "Channel authorization changed"
        }
        require(inbound.connectionId == live.id && inbound.senderId == live.ownerId) { "Sender is not bound" }
        val source = ConversationSource(
            connectionId = live.id, connectionName = live.name, platform = live.kind.name,
            accountId = live.accountId, connectionRevision = live.revision,
            conversationId = inbound.conversationId, senderId = inbound.senderId,
            messageId = inbound.messageId, replyContext = inbound.replyContext,
        )
        val existing = store.find(source)
        if (existing != null) {
            if (existing.status == ConversationTaskStatus.QUEUED) enqueue(existing)
            return
        }
        var imageId: String? = null
        var fileId: String? = null
        var attachmentError = inbound.attachmentError
        if (attachmentError == null && inbound.attachments.isNotEmpty()) {
            try {
                check(inbound.attachments.count { it.image } <= 1 && inbound.attachments.count { !it.image } <= 1)
                if (inbound.attachments.any { it.image }) {
                    check(app.providerSettingsRepository.loadRuntimeConfig().imageInputEnabled) {
                        "IMAGE_INPUT_DISABLED"
                    }
                }
                for (attachment in inbound.attachments) {
                    validateSource(source)
                    currentCoroutineContext().ensureActive()
                    val provenance = "${source.platform}:${source.connectionId}:${source.messageId}"
                    if (attachment.image) {
                        val output = java.io.ByteArrayOutputStream()
                        attachment.download(output)
                        imageId = app.chatImages.saveImage(output.toByteArray(), attachment.name, provenance).id
                    } else {
                        fileId = app.chatFiles.import(attachment.name, provenance, attachment.download).id
                    }
                }
                validateSource(source)
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                attachmentError = if (error.message == "IMAGE_INPUT_DISABLED")
                    "IMAGE_INPUT_DISABLED: enable image input for the selected model; the image was not dropped."
                else "ATTACHMENT_UNAVAILABLE: unsupported format, platform limit, download or storage failure. No attachment was silently dropped."
            }
        }
        val task = store.admit(inbound.text, source, imageId, fileId)
        if (attachmentError != null) {
            store.updateStatus(task.id, ConversationTaskStatus.FAILED, error = attachmentError)
            return
        }
        if (task.status != ConversationTaskStatus.QUEUED) return
        when {
            inbound.attachments.isEmpty() && inbound.text.trim() == "/status" -> {
                val own = tasks.value.filter { it.connectionId == live.id && it.id != task.id && it.status in unfinished }
                store.complete(task.id, own.joinToString("\n") { "${it.id}: ${it.status.name}" }
                    .ifBlank { "No pending tasks." })
                scope.launch { outbox.deliver(task.id) }
            }
            inbound.attachments.isEmpty() && inbound.text.trim().startsWith("/cancel ") -> {
                val target = store.get(inbound.text.trim().removePrefix("/cancel ").trim())
                val allowed = target != null && target.source.connectionId == live.id &&
                    target.source.senderId == inbound.senderId && target.status in unfinished
                if (allowed) cancel(requireNotNull(target).id)
                store.complete(task.id, if (allowed) "Cancellation requested. Submitted operations may still finish."
                    else "No matching active task in this connection.")
                scope.launch { outbox.deliver(task.id) }
            }
            else -> enqueue(task)
        }
    }

    private suspend fun enqueue(task: ConversationTask) {
        queue.submit(task.id, task.source.local) { execute(task.id) }
    }

    private fun validateSource(source: ConversationSource) {
        if (source.local) return
        val live = connections.connections.value.singleOrNull { it.id == source.connectionId }
        check(live != null && live.revision == source.connectionRevision &&
            live.accountId == source.accountId && live.ownerId == source.senderId) {
            "Channel was removed or its authorization changed."
        }
    }

    private suspend fun execute(id: String) {
        val input = localInputs.remove(id) ?: LocalInput(MochiSurface.Conversation, false)
        val task = store.get(id) ?: return
        if (task.status != ConversationTaskStatus.QUEUED) return
        if (System.currentTimeMillis() - task.createdAt > 30 * 60_000) {
            store.updateStatus(id, ConversationTaskStatus.EXPIRED, error = "Request expired before execution.")
            return
        }
        val owner = currentCoroutineContext().job
        val foreground = task.source.local && !task.source.replyEvent
        val policy = task.source.policy
        val control = AppControlTurn(owner)
        var result: AppControlReport? = null
        var failure = R.string.app_control_cancelled
        var lease: ExecutionLease? = null
        val browser = BrowserTurn(app.agentBrowserRuntime, background = !foreground)
        var resumed = false
        var localWaitReason: String? = null
        var completedLocalIds = if (task.source.local) emptySet() else store.recentLocalReplies().map { it.id }.toSet()
        suspend fun acquire() {
            currentCoroutineContext().ensureActive()
            validateSource(task.source)
            if (!task.source.replyEvent) lease = app.executionHost.acquire(owner)
            mutableActive.value = id
            store.updateStatus(id, ConversationTaskStatus.RUNNING)
            check(store.summary(id)?.status == ConversationTaskStatus.RUNNING) { "Task is no longer runnable" }
            app.agentTaskRuntime.setPaused(owner, false)
        }
        suspend fun release() {
            browser.release()
            lease?.close()
            lease = null
            if (mutableActive.value == id) mutableActive.value = null
            if (mutableProgress.value?.taskId == id) mutableProgress.value = null
        }
        val checkpoint = AgentExecutionCheckpoint(authorize = { validateSource(task.source) }) {
            validateSource(task.source)
            if (control.used) control.awaitReady()
            localWaitReason = null
            if (!foreground && queue.hasLocalWaiting()) {
                if (browser.acquired) {
                    val reason = "Waiting for the browser operation before yielding."
                    localWaitReason = reason
                    store.updateStatus(id, ConversationTaskStatus.RUNNING, reason)
                } else {
                    resumed = queue.yieldToLocal(
                        before = {
                            store.updateStatus(id, ConversationTaskStatus.PAUSING, "Yielding to a local request.")
                            app.agentTaskRuntime.setPaused(owner, true)
                            release()
                            store.updateStatus(id, ConversationTaskStatus.PAUSED, "Local request has priority.")
                        },
                        after = {
                            check(System.currentTimeMillis() - task.createdAt <= 30 * 60_000) {
                                "Paused request expired; submit it again after checking prior operations."
                            }
                            acquire()
                        },
                    ) || resumed
                }
            }
        }
        try {
            app.providerRuns.register(currentCoroutineContext().job)
            acquire()
            val provider = app.providerSettingsRepository.loadRuntimeConfig().forForegroundRequest()
            val inputImage = app.chatImages.inputImage(id)
            check(inputImage == null || provider.imageInputEnabled) {
                "IMAGE_INPUT_DISABLED: enable image input for the selected model; the image was not dropped."
            }
            val settings = app.agentSettingsRepository.load()
            val persona = app.personaRepository.load()
            val event = if (task.source.replyEvent) Json.decodeFromString<FollowUpEvent>(task.source.replyContext) else null
            browser.continuation = event?.takeIf { it.source == "browser" }
            val original = event?.let { store.get(it.originalTask) }
            val history = when {
                event != null -> app.agentMemoryRepository.loadFollowUpContext(
                    original?.query ?: event.request?.content.orEmpty(), event.originalTask,
                )
                foreground -> app.agentMemoryRepository.loadLocalContext(task.query, settings.recentConversationTurns)
                else -> app.agentMemoryRepository.loadContext(task.query, settings.recentConversationTurns)
            }
            val canContinue = event == null || (event.source == "browser" && (event.outcome == "reply" || event.outcome == "changed") &&
                original?.status == ConversationTaskStatus.COMPLETED &&
                event.expiresAt > System.currentTimeMillis() && app.followUps.observer.enabled(event.source))
            val query = if (event == null) listOfNotNull(task.query, app.chatFiles.inputMetadata(id)).joinToString("\n")
            else event.prompt(original, task.createdAt, canContinue)
            val allReports = when {
                !foreground -> null
                policy.includePendingReports -> app.agentLinkResults.state.value.pendingReport(
                    app.followUpReports.value, input.reportVersions,
                )
                policy.replyOwner == ReplyOwner.CLIENT -> PendingReport.snapshot(app.followUpReports.value.filter {
                    it.source == AssistanceTimeoutReports.SOURCE && (input.reportVersions == null || it.version in input.reportVersions)
                })
                else -> null
            }
            if (input.reportVersions != null && allReports == null) {
                store.updateStatus(id, ConversationTaskStatus.CANCELLED)
                return
            }
            val contextSnapshot = if (allReports != null) app.contextManagement.snapshot(provider) else null
            val pendingReport = if (contextSnapshot != null) {
                app.contextManagement.admitReport(allReports, "(from local) $query", contextSnapshot)
            } else allReports
            val turnContext = if (foreground) checkpoint + browser + control else checkpoint + browser
            val reply = withContext(turnContext) {
                app.createAgentRunner(
                    sink = UiDirectiveSink {
                        if (task.source.local && !control.used && policy.allowHostUi) mutableEvents.emit(ConversationRuntimeEvent.Navigation(it))
                    },
                    observer = AgentPipelineObserver { stage, detail ->
                        control.progress(stage)
                        val step = detail?.take(120) ?: stage.name
                        lease?.progress(step)
                        mutableProgress.value = ConversationProgress(id, stage, detail, localWaitReason)
                    },
                    onWeatherLoaded = { if (task.source.local && policy.allowHostUi) mutableEvents.tryEmit(ConversationRuntimeEvent.Weather(it)) },
                    includeBrowser = canContinue,
                    includeBrowserInteractions = canContinue && event?.rule == null,
                    extensionScope = if (event == null) ExtensionToolScope.FOREGROUND_MAIN else ExtensionToolScope.SCHEDULED,
                    includeAgentLink = event == null,
                    followUpContinuation = event != null,
                    followUpTool = if (task.source.local && canContinue) FollowUpTool(
                        app.followUps, event?.originalTask ?: id,
                        miniApps = app.miniAppStore,
                        continuation = event?.let { FollowUpTool.Renewal(it.source, it.expiresAt, it.intervalMinutes, it::permits) },
                        request = event?.request ?: com.example.mochi_pet.core.followup.FollowUpRequest(
                            original?.query ?: task.query, original?.createdAt ?: task.createdAt,
                        ),
                    ) else null,
                    taskTitle = if (event != null) "Follow-up" else if (task.source.local) "Conversation" else task.source.connectionName,
                    taskOwner = owner,
                    cameraTaskId = task.id,
                    includeAppControl = foreground && policy.allowAppControl,
                    localInteraction = foreground,
                    assistanceTaskId = id.takeIf { foreground },
                    assistanceMode = when {
                        policy.replyOwner == ReplyOwner.CLIENT -> AssistanceMode.EXTERNAL
                        foreground && input.surface.isHomePresentation() -> AssistanceMode.COMPANION
                        else -> AssistanceMode.SCREEN
                    },
                ).run(AgentRunRequest(
                    provider = provider, query = query,
                    contextSnapshot = contextSnapshot,
                    source = if (event != null) "agent" else task.source.platform,
                    followUpEvent = event != null,
                    inputImage = inputImage,
                    context = ToolExecutionContext(LocalDate.now(), input.surface, provider.imageInputEnabled),
                    history = history.recentMessages, personaSections = persona.sections,
                    recalledMemories = history.recalledLines,
                    pendingReport = pendingReport,
                    presentCard = input.presentCard?.let { present -> { card -> !control.used && present(card) } },
                    resumedHistory = {
                        if (!resumed || event != null) emptyList() else {
                            resumed = false
                            val completedLocal = store.recentLocalReplies()
                            val intervening = completedLocal.filter { it.id !in completedLocalIds }
                            completedLocalIds = completedLocal.map { it.id }.toSet()
                            if (intervening.isEmpty()) emptyList() else listOf(OpenAiChatMessage(role = "user", content =
                                AgentPromptMessage.RESUME_NOTICE.text +
                                intervening.takeLast(10).joinToString("\n") { completed ->
                                    kotlinx.serialization.json.buildJsonObject {
                                        put("completed_task", kotlinx.serialization.json.JsonPrimitive(completed.id))
                                        put("request", kotlinx.serialization.json.JsonPrimitive(completed.query.take(2000)))
                                        put("result", kotlinx.serialization.json.JsonPrimitive(completed.reply.orEmpty().take(2000)))
                                    }.toString()
                                }))
                        }
                    },
                ))
            }
            if (control.used) {
                control.finish(app.mediaPlatform)
                check(reply.reply.isNotBlank()) { "App Control ended without a report" }
            }
            currentCoroutineContext().ensureActive()
            validateSource(task.source)
            event?.request?.installation?.let {
                app.miniAppStore.refresh(it, reply.reply.takeIf { event.outcome in setOf("matched", "reply", "changed") })
            }
            if (foreground && policy.replyOwner == ReplyOwner.CLIENT) {
                recordExternalReport(id, pendingReport)
            }
            store.complete(id, reply.reply)
            if (store.summary(id)?.status != ConversationTaskStatus.COMPLETED) return
            if (control.used) {
                result = AppControlReport(input.surface, input.focusMode, reply.reply, input.followUp, pendingReport)
                lease?.complete(app.getString(R.string.app_control_return_report))
            } else lease?.complete(notificationPreview(reply.reply))
            if (foreground && !control.used && policy.replyOwner == ReplyOwner.HOST) {
                mutableEvents.emit(ConversationRuntimeEvent.Completed(id, reply, input.followUp, pendingReport))
            } else if (!task.source.local) scope.launch { outbox.deliver(id) }
        } catch (expired: AssistanceExpired) {
            withContext(NonCancellable) {
                try {
                    app.recordAssistanceTimeout(id, task.query, expired.question, expired.browser, expired.options)
                    store.updateStatus(id, ConversationTaskStatus.EXPIRED, error = "User assistance timed out.")
                } catch (failure: Exception) {
                    store.updateStatus(id, ConversationTaskStatus.FAILED, error = "Could not save the pending question.")
                    reportFailure("Could not save the pending question.", failure)
                }
            }
        } catch (error: CancellationException) {
            failure = if (control.interrupted) R.string.app_control_interrupted else R.string.app_control_cancelled
            withContext(NonCancellable) { store.updateStatus(id, ConversationTaskStatus.CANCELLED) }
            throw error
        } catch (error: Exception) {
            failure = R.string.app_control_failed
            lease?.fail()
            store.updateStatus(id, ConversationTaskStatus.FAILED,
                error = "Task could not finish. Check model, permissions and connection; prior operations may have completed.")
            android.util.Log.w("MochiChannels", "Task failed: ${error.javaClass.simpleName}")
        } finally {
            withContext(NonCancellable) {
                try {
                    if (control.used) {
                        try {
                            control.finish(app.mediaPlatform)
                        } finally {
                            val report = result ?: AppControlReport(input.surface, input.focusMode,
                                store.saveAppControlReport(id, app.getString(failure)), false, null)
                            reports.update { it + report }
                        }
                    }
                } finally {
                    release()
                }
            }
        }
    }

    private fun reportFailure(message: String, error: Throwable) {
        mutableError.value = message
        android.util.Log.e("MochiChannels", "Runtime failure: ${error.javaClass.simpleName}")
    }

    companion object {
        val unfinished = setOf(ConversationTaskStatus.QUEUED, ConversationTaskStatus.RUNNING,
            ConversationTaskStatus.PAUSING, ConversationTaskStatus.PAUSED)
    }
}
