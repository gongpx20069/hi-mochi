package com.example.mochi_pet

import androidx.room.withTransaction
import com.example.mochi_pet.core.agent.PendingUpdate
import com.example.mochi_pet.core.agent.UpdateVersion
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.stateIn

import android.Manifest
import android.app.Application
import android.content.pm.PackageManager
import androidx.core.content.ContextCompat
import androidx.datastore.preferences.preferencesDataStore
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import com.example.mochi_pet.core.agentlink.AgentLinkResultMonitor
import com.example.mochi_pet.platform.agentlink.DataStoreAgentLinkResults
import com.example.mochi_pet.platform.agentlink.scheduleAgentLinkResultCollection
import java.io.File
import kotlinx.coroutines.delay
import com.example.mochi_pet.core.agent.llm.OkHttpOpenAiChatClient
import com.example.mochi_pet.core.agent.llm.OpenAiChatClient
import com.example.mochi_pet.core.agent.AgentPipelineObserver
import com.example.mochi_pet.core.agent.AgentRunRequest
import com.example.mochi_pet.core.agent.tool.ToolExecutionContext
import com.example.mochi_pet.core.database.MochiDatabase
import com.example.mochi_pet.core.database.PlannerRepository
import com.example.mochi_pet.core.database.PlannerStore
import com.example.mochi_pet.core.extensions.AndroidMochiExtensionClient
import com.example.mochi_pet.core.extensions.MochiExtensionClient
import com.example.mochi_pet.core.extensions.ExtensionToolScope
import com.example.mochi_pet.core.memory.AgentMemoryRepository
import com.example.mochi_pet.core.memory.RoomAgentMemoryRepository
import com.example.mochi_pet.core.persona.FilePersonaRepository
import com.example.mochi_pet.core.persona.PersonaRepository
import com.example.mochi_pet.core.settings.AgentSettingsRepository
import com.example.mochi_pet.core.settings.AndroidKeystoreApiKeyCipher
import com.example.mochi_pet.core.settings.DataStoreAgentSettingsRepository
import com.example.mochi_pet.core.settings.DataStoreProviderSettingsRepository
import com.example.mochi_pet.core.settings.ProviderSettingsRepository
import com.example.mochi_pet.core.settings.ProviderShareManager
import com.example.mochi_pet.core.settings.DataStoreSpeechSettingsRepository
import com.example.mochi_pet.core.settings.SpeechSettingsRepository
import com.example.mochi_pet.core.skills.RoomSkillRepository
import com.example.mochi_pet.core.skills.SkillMarketClient
import com.example.mochi_pet.core.skills.SkillRepository
import com.example.mochi_pet.core.skills.SkillsShClient
import com.example.mochi_pet.core.mcp.McpStreamableHttpClient
import com.example.mochi_pet.core.maps.AmapMapsClient
import com.example.mochi_pet.core.model.MochiSurface
import com.example.mochi_pet.core.navigation.UiDirectiveSink
import com.example.mochi_pet.core.schedule.AgentScheduleResult
import com.example.mochi_pet.core.schedule.AgentScheduleStore
import com.example.mochi_pet.core.schedule.RoomAgentScheduleRepository
import com.example.mochi_pet.core.tools.DataStoreToolCatalogRepository
import com.example.mochi_pet.core.tools.ToolCatalogRepository
import com.example.mochi_pet.core.weather.OpenMeteoWeatherRepository
import com.example.mochi_pet.core.weather.WeatherRepository
import com.example.mochi_pet.core.update.AppUpdateClient
import com.example.mochi_pet.platform.browser.AgentBrowserRuntime
import com.example.mochi_pet.platform.browser.withBrowserTurn
import com.example.mochi_pet.platform.browser.scheduleReplyChecks
import com.example.mochi_pet.platform.browser.reconcileReplyChecks
import com.example.mochi_pet.platform.browser.runReplyCheck
import com.example.mochi_pet.platform.followup.FollowUps
import com.example.mochi_pet.platform.followup.AssistanceTimeoutReports
import com.example.mochi_pet.platform.browser.BrowserFollowUpObserver
import com.example.mochi_pet.platform.followup.FollowUpSources
import com.example.mochi_pet.platform.browser.forgetSite
import com.example.mochi_pet.platform.agentlink.AndroidAgentLinkClient
import com.example.mochi_pet.platform.location.AndroidDeviceLocationProvider
import com.example.mochi_pet.platform.location.LocationPermissionGate
import com.example.mochi_pet.platform.voice.AndroidVoiceRuntime
import com.example.mochi_pet.platform.wake.AndroidWakeRuntime
import com.example.mochi_pet.platform.javascript.AndroidJavaScriptExecutor
import com.example.mochi_pet.platform.schedule.AndroidAgentScheduleController
import com.example.mochi_pet.platform.schedule.showAgentScheduleNotification
import java.time.Instant
import java.time.LocalDate
import java.util.logging.Level
import java.util.logging.Logger
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.job
import kotlinx.coroutines.ensureActive

private val Application.providerDataStore by preferencesDataStore(
    name = "provider_settings",
)

private val Application.toolDataStore by preferencesDataStore(
    name = "tool_settings",
)

private val Application.agentDataStore by preferencesDataStore(
    name = "agent_settings",
)

private val Application.speechDataStore by preferencesDataStore(
    name = "speech_settings",
)

private val Application.contextDataStore by preferencesDataStore(name = "agent_context")
private val Application.channelDataStore by preferencesDataStore(name = "message_channels")
private val Application.workspaceDataStore by preferencesDataStore(name = "workspace_maintenance")

class MochiApplication : Application() {
    private val applicationScope =
        CoroutineScope(SupervisorJob() + Dispatchers.IO)

    val contextManagement by lazy {
        com.example.mochi_pet.core.agent.context.ContextManagement(
            com.example.mochi_pet.core.settings.ContextKnowledgeRepository(
                contextDataStore,
                bundledCatalog = { assets.open("model-context-catalog.json").bufferedReader().use { it.readText() } },
                scope = applicationScope,
                report = { android.util.Log.w("MochiAgent", it) },
            ),
            telemetry = modelTelemetry,
        )
    }

    override fun onCreate() {
        super.onCreate()
        if (com.example.mochi_pet.platform.wake.hasExternalVoiceEntry(this)) wakeRuntimeDelegate.value
        conversationRuntime.start()
        applicationScope.launch {
            runReplyCheck { reconcileReplyChecks(followUps) }
        }
        requestUploadCleanup()
        applicationScope.launch {
            try {
                com.example.mochi_pet.platform.diagnostics.scheduleTelemetryMaintenance(this@MochiApplication)
                modelTelemetry.maintain()
            } catch (error: kotlinx.coroutines.CancellationException) {
                throw error
            } catch (_: Exception) {
                android.util.Log.w("MochiTelemetry", "Local telemetry maintenance could not complete")
            }
        }
        applicationScope.launch {
            try {
                journalController.reconcile()
            } catch (error: Exception) {
                if (error is kotlinx.coroutines.CancellationException) throw error
                android.util.Log.e("DailyJournal", "Could not schedule daily journals", error)
            }
        }
        applicationScope.launch {
            agentScheduleController.syncAll()
        }
        applicationScope.launch {
            userReminderController.registerReconciliation()
            plannerStore.changes.collect {
                try {
                    userReminderController.sync()
                } catch (error: Exception) {
                    if (error is kotlinx.coroutines.CancellationException) throw error
                    android.util.Log.e("MochiReminder", "Could not reconcile user reminders", error)
                }
            }
        }
        applicationScope.launch {
            var collectionScheduled = false
            while (true) {
                agentLinkResultMonitor.refresh()
                if (!collectionScheduled && agentLinkResults.state.value.tasks.any { it.receipt?.terminal != true }) {
                    try {
                        scheduleAgentLinkResultCollection(this@MochiApplication)
                        collectionScheduled = true
                    } catch (error: kotlinx.coroutines.CancellationException) {
                        throw error
                    } catch (_: Exception) {
                        agentLinkResults.availability(false, "Remote results could not be read or saved. Check AgentLink and retry.")
                    }
                }
                delay(60_000)
            }
        }
    }

    private val database: MochiDatabase by lazy {
        MochiDatabase.create(this)
    }

    val miniAppStore: com.example.mochi_pet.core.lab.MiniAppStore by lazy {
        com.example.mochi_pet.core.lab.MiniAppStore(
            File(noBackupFilesDir.canonicalFile, "workspace/miniapp"), File(noBackupFilesDir, "lab"),
        ) { id ->
            followUps.forgetInstallation(miniAppStore.installation(id))
            for (schedule in miniAppStore.linkedSchedules(id)) {
                if (agentScheduleStore.get(schedule) != null) agentScheduleStore.remove(schedule)
                agentScheduleController.cancel(schedule)
            }
        }
    }

    val workspaceFiles by lazy {
        com.example.mochi_pet.core.files.WorkspaceFiles(
            File(noBackupFilesDir, "workspace"),
            (listOf(android.os.Environment.getExternalStorageDirectory()) +
                getExternalFilesDirs(null).mapNotNull { it?.parentFile?.parentFile?.parentFile?.parentFile }).distinct(),
            miniApps = miniAppStore, onImported = ::requestUploadCleanup,
        )
    }
    val uploadMaintenance by lazy {
        com.example.mochi_pet.platform.files.UploadMaintenance(
            workspaceDataStore, workspaceFiles,
            busy = { database.conversationTaskDao().pendingCount() != 0 },
            enqueue = { com.example.mochi_pet.platform.files.scheduleUploadCleanup(this) },
        )
    }
    private fun requestUploadCleanup() {
        applicationScope.launch {
            try { uploadMaintenance.request() }
            catch (error: kotlinx.coroutines.CancellationException) { throw error }
            catch (_: Exception) { android.util.Log.w("MochiFiles", "Upload cleanup could not be scheduled") }
        }
    }
    val chatFiles by lazy {
        com.example.mochi_pet.platform.files.ChatFileStore(this, database.agentMemoryDao(), workspaceFiles,
            database.attachmentDeliveryDao(), channelConnections.connections)
    }
    val chatImages by lazy {
        com.example.mochi_pet.platform.images.ChatImageStore(this, database.agentMemoryDao(), workspaceFiles)
    }
    val cameraRuntime by lazy { com.example.mochi_pet.platform.images.CameraRuntime(this, chatImages) }

    val plannerStore: PlannerStore by lazy {
        PlannerRepository(
            calendarEventDao = database.calendarEventDao(),
            todoDao = database.todoDao(),
        )
    }

    val providerRuns = com.example.mochi_pet.core.settings.ProviderRunCoordinator()

    val journalRepository by lazy {
        com.example.mochi_pet.core.journal.JournalRepository(database, plannerStore)
    }

    val journalController by lazy {
        com.example.mochi_pet.platform.journal.AndroidJournalController(this, journalRepository)
    }

    val providerSettingsRepository: ProviderSettingsRepository by lazy {
        DataStoreProviderSettingsRepository(
            dataStore = providerDataStore,
            apiKeyCipher = AndroidKeystoreApiKeyCipher(),
            runs = providerRuns,
        )
    }

    val agentSettingsRepository: AgentSettingsRepository by lazy {
        DataStoreAgentSettingsRepository(agentDataStore)
    }

    val speechSettingsRepository: SpeechSettingsRepository by lazy {
        DataStoreSpeechSettingsRepository(
            dataStore = speechDataStore,
            secretCipher = AndroidKeystoreApiKeyCipher(
                keyAlias = "mochi_speech_secret_v1",
            ),
        )
    }

    val providerShareManager: ProviderShareManager by lazy {
        ProviderShareManager(
            providerRepository = providerSettingsRepository,
            speechRepository = speechSettingsRepository,
            toolCatalogRepository = toolCatalogRepository,
        )
    }

    val appUpdateClient: AppUpdateClient by lazy {
        AppUpdateClient()
    }

    val personaRepository: PersonaRepository by lazy {
        FilePersonaRepository(this)
    }

    val agentMemoryRepository: AgentMemoryRepository by lazy {
        RoomAgentMemoryRepository(database.agentMemoryDao())
    }

    val channelMessageHistory: com.example.mochi_pet.core.channels.ChannelMessageHistory by lazy {
        com.example.mochi_pet.core.channels.RoomChannelMessageHistory(database.agentMemoryDao(), database.conversationTaskDao())
    }

    val channelConnections by lazy {
        com.example.mochi_pet.core.channels.DataStoreChannelConnections(
            channelDataStore,
            AndroidKeystoreApiKeyCipher(keyAlias = "mochi_channel_credentials_v1"),
        )
    }

    val conversationTasks by lazy {
        com.example.mochi_pet.core.channels.RoomConversationTaskStore(
            database,
            AndroidKeystoreApiKeyCipher(keyAlias = "mochi_channel_receipts_v1"),
        )
    }

    val conversationRuntime by lazy {
        com.example.mochi_pet.platform.channels.ConversationRuntime(
            this, applicationScope, channelConnections, conversationTasks,
        )
    }

    val fileOutbox by lazy {
        val transports = com.example.mochi_pet.core.channels.OfficialChannelTransports()
        com.example.mochi_pet.core.channels.FileOutbox(database, channelConnections, conversationTasks, transports::forKind)
    }

    val channelDestinations by lazy {
        com.example.mochi_pet.core.channels.ChannelDestinations(database, channelConnections, conversationTasks)
    }

    val messageOutbox by lazy {
        val transports = com.example.mochi_pet.core.channels.OfficialChannelTransports()
        com.example.mochi_pet.core.channels.MessageOutbox(database, channelConnections, conversationTasks, transports::forKind)
    }

    val agentScheduleStore: AgentScheduleStore by lazy {
        RoomAgentScheduleRepository(database.agentScheduleDao())
    }

    val agentScheduleController: AndroidAgentScheduleController by lazy {
        AndroidAgentScheduleController(this)
    }

    val userReminderController by lazy {
        com.example.mochi_pet.platform.schedule.AndroidUserReminderController(this, plannerStore)
    }

    val mcpClient: McpStreamableHttpClient by lazy {
        McpStreamableHttpClient()
    }

    val javaScriptExecutor: AndroidJavaScriptExecutor by lazy {
        AndroidJavaScriptExecutor(this)
    }

    val amapMapsClient: AmapMapsClient by lazy {
        AmapMapsClient()
    }

    val mediaPlatform by lazy {
        com.example.mochi_pet.platform.media.AndroidMediaPlatform(this,
            readingEnabled = { toolCatalogRepository.isBuiltInEnabled("app_read") }) {
            toolCatalogRepository.mediaAppPackages() ?:
                com.example.mochi_pet.platform.media.selectableApps(this).filter { it.music }.map { it.packageName }.toSet()
        }
    }

    private val deviceControlMutex = kotlinx.coroutines.sync.Mutex()

    val appToolRuntime by lazy {
        com.example.mochi_pet.core.apps.AppToolRuntime(mediaPlatform, deviceControlMutex)
    }

    val mediaToolRuntime by lazy {
        com.example.mochi_pet.core.media.MediaToolRuntime(
            mediaPlatform,
            deviceControlMutex,
        )
    }

    val extensionClient: MochiExtensionClient by lazy {
        AndroidMochiExtensionClient(this)
    }

    val termuxClient: MochiExtensionClient by lazy {
        AndroidMochiExtensionClient(this, com.example.mochi_pet.core.extensions.TrustedExtension.TERMUX)
    }

    val termuxRuntime = com.example.mochi_pet.core.extensions.TermuxRuntimeState()

    val webdavClient: MochiExtensionClient by lazy {
        AndroidMochiExtensionClient(this, com.example.mochi_pet.core.extensions.TrustedExtension.WEBDAV)
    }
    val homeAssistantClient: MochiExtensionClient by lazy {
        AndroidMochiExtensionClient(this, com.example.mochi_pet.core.extensions.TrustedExtension.HOMEASSISTANT)
    }

    val agentLinkClient: AndroidAgentLinkClient by lazy {
        AndroidAgentLinkClient(this, toolDataStore, agentLinkResults) { scheduleAgentLinkResultCollection(this) }
    }

    internal val workBuddyUpdates get() = toolCatalogRepository.workBuddyUpdates

    private val reportDataStore by lazy {
        PreferenceDataStoreFactory.create(scope = applicationScope) {
            File(noBackupFilesDir, "agentlink_results.preferences_pb")
        }
    }

    private val assistanceTimeoutReports by lazy {
        AssistanceTimeoutReports(reportDataStore, AndroidKeystoreApiKeyCipher("mochi_assistance_reports_v1"))
    }

    suspend fun recordAssistanceTimeout(taskId: String, query: String, question: String, browser: Boolean, options: List<String>) {
        assistanceTimeoutReports.record(taskId, query, question, browser, options)
    }

    val followUpReports: StateFlow<List<PendingUpdate>> by lazy {
        kotlinx.coroutines.flow.combine(
            database.conversationTaskDao().pendingFollowUps(), workBuddyUpdates.current, assistanceTimeoutReports.pending,
        ) { local, buddy, timeouts ->
            local + listOfNotNull(buddy?.takeIf { it.result.isNotBlank() }) + timeouts
        }.stateIn(applicationScope, SharingStarted.Eagerly, emptyList())
    }

    suspend fun acknowledgeReports(versions: List<UpdateVersion>, viewed: Boolean) {
        val (timeouts, remaining) = versions.partition { it.key.startsWith(AssistanceTimeoutReports.PREFIX) }
        if (timeouts.isNotEmpty()) assistanceTimeoutReports.acknowledge(timeouts)
        val (buddy, others) = remaining.partition { it.key.startsWith("workbuddy:") }
        if (buddy.isNotEmpty()) workBuddyUpdates.acknowledge(buddy)
        val (local, remote) = others.partition { it.key.startsWith("follow_up:") }
        if (local.isNotEmpty()) database.withTransaction {
            for (version in local) database.conversationTaskDao().acknowledgeFollowUp(
                version.key.removePrefix("follow_up:"), version.revision,
            )
        }
        if (remote.isNotEmpty()) agentLinkResults.acknowledge(remote, viewed, announced = true)
    }

    val agentLinkResults by lazy {
        DataStoreAgentLinkResults(
            reportDataStore,
            AndroidKeystoreApiKeyCipher("mochi_agentlink_results_v1"),
        )
    }

    val agentLinkResultMonitor by lazy {
        AgentLinkResultMonitor(agentLinkClient, agentLinkResults)
    }

    val toolCatalogRepository: DataStoreToolCatalogRepository by lazy {
        DataStoreToolCatalogRepository(
            dataStore = toolDataStore,
            secretCipher = AndroidKeystoreApiKeyCipher(
                keyAlias = "mochi_tool_secret_v1",
            ),
            mcpClient = mcpClient,
            extensionClient = extensionClient,
            agentLinkClient = agentLinkClient,
            termuxClient = termuxClient,
            termuxRuntime = termuxRuntime,
            webdavClient = webdavClient,
            homeAssistantClient = homeAssistantClient,
            workBuddyClient = AndroidMochiExtensionClient(this, com.example.mochi_pet.core.extensions.TrustedExtension.WORKBUDDY),
            workBuddyWorkspace = workspaceFiles,
            scheduleWorkBuddyCheck = { com.example.mochi_pet.platform.workbuddy.WorkBuddyReceiptWorker.schedule(this, it) },
            journalEnabled = { memoryRecallStore.access().enabled },
            prepareModelSchemas = { englishToolSchemas.warm(it) },
        )
    }

    val skillRepository: SkillRepository by lazy {
        RoomSkillRepository(database.skillDao(), journalEnabled = { memoryRecallStore.access().enabled })
    }

    val memoryRecallStore: com.example.mochi_pet.core.memory.MemoryRecallStore by lazy {
        com.example.mochi_pet.core.memory.RoomMemoryRecallStore(database)
    }

    val skillMarketClient: SkillMarketClient by lazy {
        SkillsShClient()
    }

    val modelTelemetry by lazy {
        com.example.mochi_pet.core.diagnostics.ModelTelemetryRepository(
            com.example.mochi_pet.core.database.TelemetryDatabase.create(this), applicationScope,
            report = { android.util.Log.w("MochiTelemetry", it) },
        )
    }

    val openAiChatClient: OpenAiChatClient by lazy {
        com.example.mochi_pet.core.diagnostics.TelemetryChatClient(OkHttpOpenAiChatClient(), modelTelemetry)
    }

    val englishToolSchemas by lazy {
        com.example.mochi_pet.core.agent.tool.EnglishToolSchemas(
            client = openAiChatClient,
            provider = {
                providerRuns.register(currentCoroutineContext().job)
                providerSettingsRepository.loadRuntimeConfig()
            },
            cacheDirectory = File(cacheDir, "english-tool-schemas"),
            bundledAnnotations = { schema ->
                kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                    com.example.mochi_pet.core.resources.AgentResources.catalog.englishAnnotations(schema)
                }
            },
        )
    }

    val agentTaskRuntime = com.example.mochi_pet.core.tasks.AgentTaskRuntime()
    val executionHost by lazy { com.example.mochi_pet.platform.execution.AndroidExecutionHost(this) }
    internal val chatTaskOverlay by lazy {
        com.example.mochi_pet.platform.execution.ChatTaskOverlayController(
            this, conversationTasks::observeSummary, agentSettingsRepository.settings, conversationRuntime.progress,
        )
    }

    val locationPermissionGate: LocationPermissionGate by lazy {
        LocationPermissionGate {
            ContextCompat.checkSelfPermission(
                this,
                Manifest.permission.ACCESS_COARSE_LOCATION,
            ) == PackageManager.PERMISSION_GRANTED ||
                ContextCompat.checkSelfPermission(
                    this,
                    Manifest.permission.ACCESS_FINE_LOCATION,
                ) == PackageManager.PERMISSION_GRANTED
        }
    }

    val deviceLocationProvider: AndroidDeviceLocationProvider by lazy {
        AndroidDeviceLocationProvider(
            context = this,
            permissionGate = locationPermissionGate,
        )
    }

    val weatherRepository: WeatherRepository by lazy {
        OpenMeteoWeatherRepository(
            deviceLocationProvider,
        )
    }

    val agentBrowserRuntime: AgentBrowserRuntime by lazy {
        AgentBrowserRuntime(this, com.example.mochi_pet.core.browser.BrowserSettings(toolDataStore),
            forgetWatches = { site -> followUps.forgetSite(site) },
        ).also { browser ->
            applicationScope.launch {
                com.example.mochi_pet.platform.browser.observeUserAssistanceNotification(this@MochiApplication, browser.assistance)
            }
        }
    }

    val followUps: FollowUps by lazy {
        FollowUps(
            PreferenceDataStoreFactory.create(scope = applicationScope) {
                File(noBackupFilesDir, "browser_follow_ups.preferences_pb")
            },
            AndroidKeystoreApiKeyCipher("mochi_browser_follow_ups_v1"),
            observer = FollowUpSources(
                browser = BrowserFollowUpObserver(agentBrowserRuntime::bindFollowUp, agentBrowserRuntime::observeReply),
                availableTools = toolCatalogRepository::availableToolNames,
                workBuddyStatus = workBuddyUpdates::status,
                subscriptions = {
                    check(agentLinkClient.taskFollowUpEnabled()) { "AgentLink follow-up is disabled." }
                    agentLinkClient.refresh()
                    agentLinkResults.state.value
                },
                submit = conversationRuntime::submitFollowUpEvent,
            ),
            schedule = { scheduleReplyChecks(it) },
        )
    }

    val browserCredentialVault by lazy {
        com.example.mochi_pet.core.browser.BrowserCredentialVault(
            PreferenceDataStoreFactory.create(scope = applicationScope) {
                File(noBackupFilesDir, "browser_credentials.preferences_pb")
            },
            AndroidKeystoreApiKeyCipher("mochi_browser_credentials_v1"),
        )
    }

    val voiceRuntime: AndroidVoiceRuntime by lazy {
        AndroidVoiceRuntime(
            context = this,
            speechSettingsRepository = speechSettingsRepository,
        )
    }

    private val wakeRuntimeDelegate = lazy {
        AndroidWakeRuntime(this)
    }
    val wakeRuntime: AndroidWakeRuntime by wakeRuntimeDelegate
    val acceptsMediaKeys: Boolean
        get() = !wakeRuntimeDelegate.isInitialized() || wakeRuntime.acceptsMediaKeys

    suspend fun executeAgentSchedule(
        id: String,
    ): Boolean {
        providerRuns.register(requireNotNull(currentCoroutineContext()[kotlinx.coroutines.Job]))
        // A persisted RUNNING receipt must never replay uncertain external side effects.
        val schedule = withContext(NonCancellable) {
            agentScheduleStore.startRun(id)
        }
        if (schedule == null) {
            if (agentScheduleStore.run(id)?.state == com.example.mochi_pet.core.schedule.ScheduleRunState.RUNNING) {
                agentScheduleStore.finishRun(
                    id, com.example.mochi_pet.core.schedule.ScheduleRunState.INTERRUPTED,
                    error = "Previous execution was interrupted; it was not replayed",
                )?.let { agentScheduleController.sync(it) }
            }
            return false
        }
        val userText = "[Scheduled Agent · ${schedule.name}]\n${schedule.prompt}"
        val installation = miniAppStore.scheduleOwner(schedule.scheduleId)
        return try {
            currentCoroutineContext().ensureActive()
            val provider = providerSettingsRepository.loadRuntimeConfig()
            val settings = agentSettingsRepository.load()
            val persona = personaRepository.load()
            val memory = agentMemoryRepository.loadContext(
                query = schedule.prompt,
                recentTurns = settings.recentConversationTurns,
            )
            val reply = agentBrowserRuntime.withBrowserTurn(background = true) {
                createAgentRunner(
                    sink = UiDirectiveSink { },
                    observer = AgentPipelineObserver { _, _ -> },
                    onWeatherLoaded = {},
                    includeBrowser = true,
                    extensionScope = ExtensionToolScope.SCHEDULED,
                    includeAgentLink = false,
                    taskScheduleId = schedule.scheduleId,
                    taskTitle = schedule.name,
                ).run(
                    AgentRunRequest(
                        provider = provider,
                        query = schedule.prompt,
                        source = "scheduled",
                        context = ToolExecutionContext(
                            currentDate = LocalDate.now(),
                            currentSurface = MochiSurface.Today,
                        ),
                        history = memory.recentMessages,
                        personaSections = persona.sections,
                        recalledMemories = memory.recalledLines,
                    ),
                )
            }
            agentMemoryRepository.saveScheduledTurn(schedule.id, userText, reply.reply)
            installation?.let { miniAppStore.refresh(it, reply.reply) }
            val updated = agentScheduleStore.finishRun(
                id = id,
                state = com.example.mochi_pet.core.schedule.ScheduleRunState.SUCCESS,
                output = reply.reply,
            )
            updated?.let { agentScheduleController.sync(it) }
            showAgentScheduleNotification(
                scheduleName = schedule.name,
                scheduleId = schedule.scheduleId,
                runId = schedule.id,
                text = reply.reply,
                success = true,
            )
            true
        } catch (error: kotlinx.coroutines.CancellationException) {
            withContext(NonCancellable) {
                agentScheduleStore.finishRun(id, com.example.mochi_pet.core.schedule.ScheduleRunState.CANCELLED)
                    ?.let { agentScheduleController.sync(it) }
            }
            throw error
        } catch (error: Exception) {
            SCHEDULE_LOGGER.log(
                Level.SEVERE,
                "scheduled_agent_failed id=$id type=" +
                    "${error::class.java.simpleName} message=" +
                    error.message.orEmpty().take(240),
                error,
            )
            val message = error.message ?: "Mochi could not complete this request"
            installation?.let { miniAppStore.refresh(it, null) }
            agentMemoryRepository.saveScheduledTurn(
                schedule.id,
                userText,
                "Scheduled task failed: $message",
            )
            val updated = agentScheduleStore.finishRun(
                id = id,
                state = com.example.mochi_pet.core.schedule.ScheduleRunState.FAILED,
                error = message,
            )
            updated?.let { agentScheduleController.sync(it) }
            showAgentScheduleNotification(
                scheduleName = schedule.name,
                scheduleId = schedule.scheduleId,
                runId = schedule.id,
                text = message,
                success = false,
            )
            false
        }
    }

    private companion object {
        val SCHEDULE_LOGGER = Logger.getLogger("MochiSchedule")
    }
}
