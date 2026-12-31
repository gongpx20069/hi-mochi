package com.example.mochi_pet.feature.home

import android.database.sqlite.SQLiteException
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.widget.FrameLayout
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.ensureActive
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.createSavedStateHandle
import com.example.mochi_pet.core.model.isHomePresentation
import com.example.mochi_pet.MochiApplication
import com.example.mochi_pet.createAgentRunner
import com.example.mochi_pet.core.agent.AgentOrchestrator
import com.example.mochi_pet.core.agent.AgentPipelineObserver
import com.example.mochi_pet.core.agent.AgentPipelineStage
import com.example.mochi_pet.core.agent.AgentReply
import com.example.mochi_pet.core.agent.AgentRunRequest
import com.example.mochi_pet.core.agent.AgentRunner
import com.example.mochi_pet.core.agent.tool.ManageMochiCalendarTool
import com.example.mochi_pet.core.agent.tool.AgentToolJson
import com.example.mochi_pet.core.agent.tool.SandboxedJavaScriptTool
import com.example.mochi_pet.core.agent.tool.ToolExecutionContext
import com.example.mochi_pet.core.extensions.ExtensionActivityTarget
import com.example.mochi_pet.core.extensions.MochiExtensionClient
import com.example.mochi_pet.core.update.ApkDownload
import com.example.mochi_pet.core.update.ExtensionApk
import com.example.mochi_pet.core.agentlink.AgentLinkClient
import com.example.mochi_pet.core.agentlink.AgentLinkActivityRequest
import com.example.mochi_pet.core.agentlink.AgentLinkAuthorizationResult
import com.example.mochi_pet.core.agentlink.AgentLinkUiAction
import com.example.mochi_pet.core.agentlink.AgentLinkResultRepository
import com.example.mochi_pet.core.agentlink.AgentLinkResultVersion
import com.example.mochi_pet.core.agent.PendingReport
import com.example.mochi_pet.core.agent.PendingUpdate
import com.example.mochi_pet.core.agentlink.isReadable
import com.example.mochi_pet.core.agentlink.pendingReport
import com.example.mochi_pet.core.agent.tool.ToolRegistry
import com.example.mochi_pet.core.browser.agentBrowserTools
import com.example.mochi_pet.core.browser.BrowserSite
import com.example.mochi_pet.core.browser.BrowserWebsite
import com.example.mochi_pet.core.browser.groupBrowserWebsites
import com.example.mochi_pet.core.browser.AssistanceMode
import com.example.mochi_pet.core.browser.UserAssistanceCoordinator
import com.example.mochi_pet.core.browser.UserAssistanceRequest
import com.example.mochi_pet.core.browser.UserAssistanceAnswer
import com.example.mochi_pet.core.browser.BrowserCredentialVault
import com.example.mochi_pet.core.browser.BrowserCredentialSummary
import com.example.mochi_pet.core.browser.BrowserLogin
import com.example.mochi_pet.core.browser.BrowserLoginKind
import com.example.mochi_pet.core.browser.browserOrigin
import com.example.mochi_pet.core.browser.BrowserVaultException
import com.example.mochi_pet.core.browser.browserDestination
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.cancelAndJoin
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import com.example.mochi_pet.core.database.PlannerStore
import com.example.mochi_pet.core.memory.AgentMemoryRepository
import com.example.mochi_pet.core.persona.PersonaRepository
import com.example.mochi_pet.core.persona.PersonaContext
import com.example.mochi_pet.core.rest.RestApiChange
import com.example.mochi_pet.core.rest.RestConnectionInput
import com.example.mochi_pet.core.rest.RestTestResult
import com.example.mochi_pet.core.rest.RestToolDefinition
import com.example.mochi_pet.core.maps.AMAP_CONSOLE_URL
import com.example.mochi_pet.core.model.CalendarEvent
import com.example.mochi_pet.core.model.MochiSurface
import com.example.mochi_pet.core.model.MochiTodo
import com.example.mochi_pet.core.model.MochiTodoDraft
import com.example.mochi_pet.core.model.TodoStatus
import com.example.mochi_pet.core.mcp.McpException
import com.example.mochi_pet.core.navigation.MochiNavigationIntent
import com.example.mochi_pet.core.navigation.MochiNavigationReducer
import com.example.mochi_pet.core.navigation.NavigateMochiUiTool
import com.example.mochi_pet.core.navigation.NavigationDecision
import com.example.mochi_pet.core.navigation.NavigationPolicy
import com.example.mochi_pet.core.navigation.UiDirectiveSink
import com.example.mochi_pet.core.presentation.CardPlacement
import com.example.mochi_pet.core.presentation.CardAction
import com.example.mochi_pet.core.presentation.CardActionType
import com.example.mochi_pet.core.presentation.CardPresentation
import com.example.mochi_pet.core.settings.ProviderSettingsIncompleteException
import com.example.mochi_pet.core.settings.AgentSettings
import com.example.mochi_pet.core.settings.AgentSettingsRepository
import com.example.mochi_pet.core.settings.AppLanguage
import com.example.mochi_pet.core.settings.ProviderSettingsInput
import com.example.mochi_pet.core.settings.ProviderSettingsRepository
import com.example.mochi_pet.core.settings.ProviderShareManager
import com.example.mochi_pet.core.settings.ProviderShareSelection
import com.example.mochi_pet.core.settings.ProviderSettingsSummary
import com.example.mochi_pet.core.settings.SpeechSettingsInput
import com.example.mochi_pet.core.settings.SpeechSettingsRepository
import com.example.mochi_pet.core.settings.SpeechSettingsSummary
import com.example.mochi_pet.core.schedule.AgentSchedule
import com.example.mochi_pet.core.schedule.AgentScheduleController
import com.example.mochi_pet.core.schedule.AgentScheduleDraft
import com.example.mochi_pet.core.schedule.toDraft
import com.example.mochi_pet.core.schedule.AgentScheduleStore
import com.example.mochi_pet.core.skills.MarketSkillSummary
import com.example.mochi_pet.core.skills.MochiSkill
import com.example.mochi_pet.core.skills.DownloadedSkill
import com.example.mochi_pet.core.skills.SkillMarketClient
import com.example.mochi_pet.core.skills.SkillMarketException
import com.example.mochi_pet.core.skills.SkillOrigin
import com.example.mochi_pet.core.skills.SkillReadiness
import com.example.mochi_pet.core.skills.SkillRepository
import com.example.mochi_pet.core.skills.LoadSkillTool
import com.example.mochi_pet.core.skills.requiredToolNames
import com.example.mochi_pet.core.location.DeviceLocationException
import com.example.mochi_pet.core.tools.ManualMcpServerInput
import com.example.mochi_pet.core.tools.ToolCatalogRepository
import com.example.mochi_pet.core.tools.ToolCatalogSummary
import com.example.mochi_pet.core.tools.skillReadiness
import com.example.mochi_pet.core.weather.CurrentWeather
import com.example.mochi_pet.core.weather.CurrentWeatherTool
import com.example.mochi_pet.core.weather.WeatherException
import com.example.mochi_pet.core.weather.WeatherRepository
import com.example.mochi_pet.core.web.WebContentException
import com.example.mochi_pet.core.voice.VoiceRuntime
import com.example.mochi_pet.core.voice.VoiceRuntimeState
import com.example.mochi_pet.core.voice.SpeechPlaybackResult
import com.example.mochi_pet.core.voice.SpeechPurpose
import com.example.mochi_pet.core.voice.SpeechVoice
import com.example.mochi_pet.core.settings.SpeechProvider
import com.example.mochi_pet.core.wake.WakeCaptureStatus
import com.example.mochi_pet.core.wake.WakeKeyword
import java.security.GeneralSecurityException
import com.example.mochi_pet.core.wake.WakeRuntime
import com.example.mochi_pet.core.wake.WakeRuntimeState
import com.example.mochi_pet.platform.browser.AgentBrowserRuntime
import com.example.mochi_pet.platform.browser.withBrowserTurn
import com.example.mochi_pet.platform.browser.AgentBrowserUiState
import com.example.mochi_pet.platform.location.LocationPermissionGate
import java.io.IOException
import java.time.Clock
import java.util.logging.Level
import java.util.logging.Logger
import java.time.Instant
import java.time.LocalDate
import java.time.YearMonth
import java.time.ZoneId
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.util.Locale
import java.util.UUID
import kotlin.math.roundToInt
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.isActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

data class PlannerSurfaceState(
    val isLoading: Boolean = false,
    val date: LocalDate? = null,
    val events: List<CalendarEvent> = emptyList(),
    val todos: List<MochiTodo> = emptyList(),
    val schedules: List<AgentSchedule> = emptyList(),
    val errorMessage: String? = null,
    val occupiedDates: Set<LocalDate> = emptySet(),
    val highlightIds: List<String> = emptyList(),
    val taskDays: List<com.example.mochi_pet.core.schedule.ScheduleDay> = emptyList(),
    val allSchedules: List<AgentSchedule> = emptyList(),
    val userDates: Set<LocalDate> = emptySet(),
    val taskDates: Set<LocalDate> = emptySet(),
    val journalDates: Set<LocalDate> = emptySet(),
)

data class PersonaUiState(
    val context: PersonaContext = PersonaContext("", "", ""),
    val isLoading: Boolean = true,
    val feedback: String? = null,
)

data class AgentSettingsUiState(
    val settings: AgentSettings = AgentSettings(),
    val isLoading: Boolean = true,
    val isSavingChatMute: Boolean = false,
    val isSavingAppearance: Boolean = false,
    val isSavingTaskOverlay: Boolean = false,
    val feedback: String? = null,
)

data class DayRange(
    val start: Instant,
    val end: Instant,
)

enum class ConversationRole {
    USER,
    ASSISTANT,
}

data class ConversationMessage(
    val id: String,
    val role: ConversationRole,
    val text: String,
    val sentAt: Instant,
    val card: CardPresentation? = null,
    val sourceName: String? = null,
    val sourcePlatform: String? = null,
    val sourceConnectionId: String? = null,
    val taskId: String? = null,
    val sourceRunId: String? = null,
    val imageId: String? = null,
    val fileId: String? = null,
)

data class ConversationTaskChip(
    val id: String,
    val source: String,
    val status: String,
    val delivery: String,
    val step: String,
    val sourceLocal: Boolean = false,
    val connectionId: String? = null,
    val deliveryPartsSent: Int = 0,
    val deliveryPartsTotal: Int = 0,
    val requestPreview: String = "",
)

internal val unfinishedConversationStatuses = setOf("QUEUED", "RUNNING", "PAUSING", "PAUSED")

internal val ConversationTaskChip.needsAttention: Boolean
    get() = status == "FAILED" || status == "INTERRUPTED" || status == "EXPIRED" ||
        delivery == "UNKNOWN" || delivery == "FAILED"

data class LabDraft(val appId: String?, val text: String = "") {
    internal fun request() = if (appId == null) {
        "Use miniapp Skill to create and show a new Lab mini app: ${text.trim()}"
    } else {
        "Use miniapp Skill to edit and show Lab mini app $appId: ${text.trim()}"
    }
}

data class ConversationUiState(
    val messages: List<ConversationMessage> = emptyList(),
    val isSending: Boolean = false,
    val errorMessage: String? = null,
    val pendingRemoteReports: List<PendingUpdate> = emptyList(),
    val draft: String = "",
    val labDraft: LabDraft? = null,
    val draftImage: com.example.mochi_pet.platform.images.ChatImage? = null,
    val preparingImage: Boolean = false,
    val draftFile: com.example.mochi_pet.platform.files.ChatFile? = null,
    val preparingFile: Boolean = false,
    val submitting: Boolean = false,
    val dictation: DictationPhase = DictationPhase.IDLE,
    val quickEntry: Boolean = false,
    val queueEnabled: Boolean = false,
    val tasks: List<ConversationTaskChip> = emptyList(),
    val taskProgress: com.example.mochi_pet.platform.channels.ConversationProgress? = null,
)

enum class DictationPhase { IDLE, RECORDING, TRANSCRIBING }

enum class ChatPipelineStage {
    IDLE,
    LISTENING,
    QUEUED,
    SKILLING,
    THINKING,
    SUBAGENT,
    TOOL,
    SUMMARY,
    COMPACTING,
    SPEAKING,
}

data class ChatPipelineUiState(
    val stage: ChatPipelineStage = ChatPipelineStage.IDLE,
    val detail: String? = null,
) {
    val isActive: Boolean
        get() = stage != ChatPipelineStage.IDLE
}

data class ProviderSettingsUiState(
    val summary: ProviderSettingsSummary = ProviderSettingsSummary(),
    val isLoading: Boolean = true,
    val isSaving: Boolean = false,
    val feedback: String? = null,
    val loadFailed: Boolean = false,
    val profiles: com.example.mochi_pet.core.settings.ProviderProfilesSummary =
        com.example.mochi_pet.core.settings.ProviderProfilesSummary(),
)

data class SpeechSettingsUiState(
    val summary: SpeechSettingsSummary = SpeechSettingsSummary(),
    val isLoading: Boolean = true,
    val isSaving: Boolean = false,
    val feedback: String? = null,
    val loadFailed: Boolean = false,
    val profiles: com.example.mochi_pet.core.settings.SpeechProfilesSummary =
        com.example.mochi_pet.core.settings.SpeechProfilesSummary(),
)

data class SpeechVoiceUiState(
    val provider: SpeechProvider? = null,
    val profileId: String? = null,
    val voices: List<SpeechVoice> = emptyList(),
    val isLoading: Boolean = false,
    val catalogError: String? = null,
    val previewVoiceId: String? = null,
    val previewError: String? = null,
    val diagnosticCode: String? = null,
    val previewedIds: Set<String> = emptySet(),
)

data class ProviderShareUiState(
    val isWorking: Boolean = false,
    val shareLink: String? = null,
    val pendingImportLink: String? = null,
    val feedback: String? = null,
)

data class SkillsUiState(
    val skills: List<MochiSkill> = emptyList(),
    val readinessById: Map<String, SkillReadiness> = emptyMap(),
    val searchResults: List<MarketSkillSummary> = emptyList(),
    val isLoading: Boolean = true,
    val isSearching: Boolean = false,
    val marketHeading: String = "Trending today",
    val preview: DownloadedSkill? = null,
    val feedback: String? = null,
)

data class ToolsUiState(
    val catalog: ToolCatalogSummary = ToolCatalogSummary(),
    val isLoading: Boolean = true,
    val isDownloadingApk: Boolean = false,
    val feedback: String? = null,
    val authorizationUrl: String? = null,
    val awaitingFeishuAuthorization: Boolean = false,
    val connectingDingTalk: Boolean = false,
    val dingTalkConnectionError: String? = null,
    val showDingTalkConnectionError: Boolean = false,
    val extensionActivityTarget: ExtensionActivityTarget? = null,
    val agentLinkActivityRequest: AgentLinkActivityRequest? = null,
)

data class CameraSnapshotUiState(
    val bitmap: Bitmap,
    val readyForModel: Boolean,
    val cameraName: String,
    val home: String?,
    val room: String?,
    val eventType: String?,
    val capturedAt: String?,
)

data class WeatherUiState(
    val isLoading: Boolean = false,
    val weather: CurrentWeather? = null,
    val errorMessage: String? = null,
)

fun dayRange(
    date: LocalDate,
    zoneId: ZoneId,
): DayRange =
    DayRange(
        start = date.atStartOfDay(zoneId).toInstant(),
        end = date.plusDays(1).atStartOfDay(zoneId).toInstant(),
    )

internal enum class AssistanceAudio { IDLE, PROMPT, LISTENING }

class MochiHomeViewModel(
    private val plannerStore: PlannerStore,
    private val agentScheduleStore: AgentScheduleStore? = null,
    private val agentScheduleController: AgentScheduleController? = null,
    private val userReminderController: com.example.mochi_pet.core.model.UserReminderController? = null,
    private val providerSettingsRepository: ProviderSettingsRepository? = null,
    private val providerRuns: com.example.mochi_pet.core.settings.ProviderRunCoordinator =
        com.example.mochi_pet.core.settings.ProviderRunCoordinator(),
    private val speechSettingsRepository: SpeechSettingsRepository? = null,
    private val providerShareManager: ProviderShareManager? = null,
    private val agentSettingsRepository: AgentSettingsRepository? = null,
    private val personaRepository: PersonaRepository? = null,
    private val agentMemoryRepository: AgentMemoryRepository? = null,
    private val agentRunnerBuilder:
        (suspend (
            UiDirectiveSink,
            AgentPipelineObserver,
            (CurrentWeather) -> Unit,
        ) -> AgentRunner)? = null,
    private val voiceRuntime: VoiceRuntime? = null,
    private val wakeRuntime: WakeRuntime? = null,
    private val executionHost: com.example.mochi_pet.core.tasks.ExecutionLeaseHost? = null,
    private val conversationRuntime: com.example.mochi_pet.platform.channels.ConversationRuntime? = null,
    private val reserveLocalInput: () -> AutoCloseable? = { conversationRuntime?.reserveLocalInput() },
    private val chatImages: com.example.mochi_pet.platform.images.ChatImageStore? = null,
    private val chatFiles: com.example.mochi_pet.platform.files.ChatFileStore? = null,
    private val cameraRuntime: com.example.mochi_pet.platform.images.CameraRuntime? = null,
    private val providerConnectionCheck: (suspend (ProviderSettingsInput) -> Unit)? = null,
    private val skillRepository: SkillRepository? = null,
    private val skillMarketClient: SkillMarketClient? = null,
    private val toolCatalogRepository: ToolCatalogRepository? = null,
    private val extensionClient: MochiExtensionClient? = null,
    private val agentLinkClient: AgentLinkClient? = null,
    private val agentLinkResults: AgentLinkResultRepository? = null,
    private val followUpReports: StateFlow<List<PendingUpdate>> = MutableStateFlow(emptyList()),
    private val acknowledgeReports: suspend (List<AgentLinkResultVersion>, Boolean) -> Unit = { versions, viewed ->
        agentLinkResults?.acknowledge(versions, viewed, announced = true)
    },
    private val contextManagementProvider: (() -> com.example.mochi_pet.core.agent.context.ContextManagement)? = null,
    private val termuxRuntime: com.example.mochi_pet.core.extensions.TermuxRuntimeState =
        com.example.mochi_pet.core.extensions.TermuxRuntimeState(),
    private val agentBrowserRuntime: AgentBrowserRuntime? = null,
    private val assistanceCoordinator: UserAssistanceCoordinator? = agentBrowserRuntime?.assistance,
    private val browserCredentialVault: BrowserCredentialVault? = null,
    private val weatherRepository: WeatherRepository? = null,
    private val locationPermissionGate: LocationPermissionGate? = null,
    private val clock: Clock = Clock.systemDefaultZone(),
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
    private val savedStateHandle: SavedStateHandle = SavedStateHandle(),
    private val mainDispatcher: CoroutineDispatcher = Dispatchers.Main.immediate,
    private val extensionDownload: suspend (ExtensionApk) -> ApkDownload = {
        throw IOException("Extension downloads are unavailable.")
    },
) : ViewModel() {
    private val mutableSurface = MutableStateFlow<MochiSurface>(
        if (savedStateHandle["mochi_companion"] ?: true) MochiSurface.Face else MochiSurface.Conversation,
    )
    private var plannerHighlights: List<String> = emptyList()
    private val mutablePlannerState = MutableStateFlow(PlannerSurfaceState())
    private val mutableConversationState =
        MutableStateFlow(ConversationUiState())
    private val mutableProviderSettingsState =
        MutableStateFlow(ProviderSettingsUiState())
    private val mutableSpeechSettingsState =
        MutableStateFlow(SpeechSettingsUiState())
    private val mutableProviderShareState =
        MutableStateFlow(ProviderShareUiState())
    private val mutableAgentSettingsState =
        MutableStateFlow(AgentSettingsUiState())
    private val mutablePersonaState = MutableStateFlow(PersonaUiState())
    private val unavailableVoiceState = MutableStateFlow(VoiceRuntimeState())
    private val unavailableWakeState = MutableStateFlow(WakeRuntimeState())
    private val mutableWakeFeedback = MutableStateFlow<String?>(null)
    private val pipelinePresentation = ChatPipelinePresentation()
    private val mutableSkillsState = MutableStateFlow(SkillsUiState())
    private val mutableToolsState = MutableStateFlow(ToolsUiState())
    private val mutableWeatherState = MutableStateFlow(WeatherUiState())
    private val mutableHomeCard = MutableStateFlow<CardPresentation?>(null)
    private val mutableCameraSnapshot =
        MutableStateFlow<CameraSnapshotUiState?>(null)
    private val unavailableLocationPermissionRequest = MutableStateFlow(false)
    private val unavailableBrowserState =
        MutableStateFlow(AgentBrowserUiState())
    private var loadVersion = 0L
    @Volatile private var activeReport: PendingReport? = null
    private var interactionVersion = 0L
    private var endedVoiceInteractionVersion: Long? = null
    private var voiceInteraction = false
    private val spokenVersions = mutableSetOf<AgentLinkResultVersion>()
    private var localInputReservation: AutoCloseable? = null
    private var replyPlaybackVersion = 0L
    private var appWasAway = true
    private var navigationVersion = 0L
    private val companionModeChanges = kotlinx.coroutines.channels.Channel<Boolean>(kotlinx.coroutines.channels.Channel.CONFLATED)
    private var dictationVersion = 0L
    private var dingTalkConnectionJob: Job? = null
    private var dictationStarted = false
    private var pendingDictation: String? = null
    private var agentJob: Job? = null
    private val mutableSpeechVoiceState = MutableStateFlow(SpeechVoiceUiState())
    val speechVoiceState = mutableSpeechVoiceState.asStateFlow()
    private var voiceCatalogJob: Job? = null
    private var feishuAuthorizationJob: Job? = null
    private var extensionDownloadJob: Job? = null
    private var extensionDownloadVersion = 0L
    private var voiceCatalogVersion = 0L
    private var voicePreviewVersion = 0L
    private var resumeWakeAfterPreview = false
    val termuxTasks = termuxRuntime.tasks
    val pendingExtensionSetup = MutableStateFlow<ExtensionSetupKind?>(null)
    val showTermuxTasks = MutableStateFlow(false)

    val surface: StateFlow<MochiSurface> = mutableSurface.asStateFlow()
    val focusMode: StateFlow<Boolean> = savedStateHandle.getStateFlow("focus_mode", false)
    val plannerState: StateFlow<PlannerSurfaceState> =
        mutablePlannerState.asStateFlow()
    val conversationState: StateFlow<ConversationUiState> =
        mutableConversationState.asStateFlow()
    val providerSettingsState: StateFlow<ProviderSettingsUiState> =
        mutableProviderSettingsState.asStateFlow()
    val speechSettingsState: StateFlow<SpeechSettingsUiState> =
        mutableSpeechSettingsState.asStateFlow()
    val providerShareState: StateFlow<ProviderShareUiState> =
        mutableProviderShareState.asStateFlow()
    val agentSettingsState: StateFlow<AgentSettingsUiState> =
        mutableAgentSettingsState.asStateFlow()
    val personaState: StateFlow<PersonaUiState> =
        mutablePersonaState.asStateFlow()
    val voiceState: StateFlow<VoiceRuntimeState> =
        voiceRuntime?.state ?: unavailableVoiceState.asStateFlow()
    val wakeState: StateFlow<WakeRuntimeState> =
        wakeRuntime?.state ?: unavailableWakeState.asStateFlow()
    val wakeFeedback: StateFlow<String?> = mutableWakeFeedback.asStateFlow()
    val pipelineState: StateFlow<ChatPipelineUiState> =
        pipelinePresentation.state
    val skillsState: StateFlow<SkillsUiState> = mutableSkillsState.asStateFlow()
    val toolsState: StateFlow<ToolsUiState> = mutableToolsState.asStateFlow()
    val weatherState: StateFlow<WeatherUiState> =
        mutableWeatherState.asStateFlow()
    val homeCard: StateFlow<CardPresentation?> = mutableHomeCard.asStateFlow()
    val cameraSnapshot: StateFlow<CameraSnapshotUiState?> =
        mutableCameraSnapshot.asStateFlow()
    val browserState: StateFlow<AgentBrowserUiState> =
        agentBrowserRuntime?.state ?: unavailableBrowserState.asStateFlow()
    val assistanceRequest = assistanceCoordinator?.request
        ?: MutableStateFlow<UserAssistanceRequest?>(null).asStateFlow()
    private var companionVisible = false
    private var visibleAssistanceId: String? = null
    private var assistanceMicGranted = false
    private var spokenAssistanceId: String? = null
    private var answeredAssistanceId: String? = null
    private var enteredBrowserId: String? = null
    private var assistanceVersion = 0L
    private val mutableAssistanceAudio = MutableStateFlow(AssistanceAudio.IDLE)
    internal val assistanceAudio = mutableAssistanceAudio.asStateFlow()
    private val mutableAssistanceFeedback = MutableStateFlow<String?>(null)
    val assistanceFeedback = mutableAssistanceFeedback.asStateFlow()
    private val mutableBrowserManagementFeedback = MutableStateFlow<String?>(null)
    val browserManagementFeedback = mutableBrowserManagementFeedback.asStateFlow()
    val browserSites = agentBrowserRuntime?.settings?.sites?.catch { error ->
        when (error) {
            is java.io.IOException, is kotlinx.serialization.SerializationException -> {
                mutableBrowserManagementFeedback.value = "Website history could not be loaded. Existing data was not changed."
                emit(emptyList())
            }
            else -> throw error
        }
    } ?: kotlinx.coroutines.flow.flowOf(emptyList<BrowserSite>())
    private val mutableBrowserDataVersion = MutableStateFlow(0L)
    val browserDataVersion = mutableBrowserDataVersion.asStateFlow()
    private val mutableBrowserDataDeleting = MutableStateFlow(false)
    val browserDataDeleting = mutableBrowserDataDeleting.asStateFlow()
    private val mutableBrowserCredentialFeedback = MutableStateFlow<String?>(null)
    val browserCredentialFeedback = mutableBrowserCredentialFeedback.asStateFlow()
    val savedBrowserCredentials = browserCredentialVault?.summaries?.onEach {
        mutableBrowserCredentialFeedback.value = null
    }?.catch { error ->
        when (error) {
            is BrowserVaultException, is java.io.IOException -> {
                mutableBrowserCredentialFeedback.value = "Saved website credentials could not be loaded. Existing data was not changed."
                emit(emptyList())
            }
            else -> throw error
        }
    } ?: kotlinx.coroutines.flow.flowOf(emptyList<BrowserCredentialSummary>())
    val credentialSaveRequest = agentBrowserRuntime?.credentialCapture?.pending
        ?: MutableStateFlow<com.example.mochi_pet.platform.browser.BrowserCredentialSaveRequest?>(null).asStateFlow()
    private var manualBrowserJob: Job? = null
    private var manualNavigationJob: Job? = null
    private val mutableManualBrowserVisible = MutableStateFlow(false)
    val manualBrowserVisible = mutableManualBrowserVisible.asStateFlow()
    private val mutableSelectedBrowserCredential = MutableStateFlow<BrowserCredentialSummary?>(null)
    val selectedBrowserCredential = mutableSelectedBrowserCredential.asStateFlow()
    val locationPermissionRequest: StateFlow<Boolean> =
        locationPermissionGate?.request
            ?: unavailableLocationPermissionRequest.asStateFlow()
    init {
        if (assistanceCoordinator != null) viewModelScope.launch(mainDispatcher) {
            assistanceRequest.collect { request ->
                visibleAssistanceId?.takeIf { it != request?.id }?.let(::hideAssistance)
                if (request == null) mutableAssistanceFeedback.value = null
                updateWakeCapture()
            }
        }
        observeSharedConversation()
        agentSettingsRepository?.let { repository ->
            viewModelScope.launch(ioDispatcher) {
                for (companion in companionModeChanges) {
                    try {
                        repository.setCompanionMode(companion)
                    } catch (_: IOException) {
                        val message = "Could not save Mochi mode. This choice applies only to this session."
                        mutableAgentSettingsState.update { it.copy(feedback = message) }
                        mutableConversationState.update { it.copy(errorMessage = message) }
                    }

                }
            }
        }
        viewModelScope.launch(ioDispatcher) {
            kotlinx.coroutines.flow.merge(plannerStore.changes, agentScheduleStore?.changes ?: kotlinx.coroutines.flow.emptyFlow())
                .collect {
                    if (mutableSurface.value is MochiSurface.CalendarDay || mutableSurface.value == MochiSurface.Today ||
                        mutableSurface.value is MochiSurface.CalendarMonth || mutableSurface.value is MochiSurface.Todo) {
                        load(mutableSurface.value)
                    }
                }
        }
        loadProviderSettings()
        loadSpeechSettings()
        loadAgentContext()
        loadSkills()
        loadTools()
        observeExtensionAttachments()
        agentLinkResults?.let { repository ->
            viewModelScope.launch(mainDispatcher) {
                kotlinx.coroutines.flow.combine(repository.state, followUpReports) { results, local ->
                    results to results.pendingReport(local)?.tasks.orEmpty()
                }.collect { (results, updates) ->
                    mutableConversationState.update {
                        it.copy(pendingRemoteReports = updates)
                    }
                    if (activeReport?.isReadable(results) == false) {
                        activeReport = null
                        replyPlaybackVersion++
                        voiceRuntime?.stopSpeaking()
                        pipelinePresentation.updateLocal(ChatPipelineUiState())
                        wakeRuntime?.resume()
                    }
                }
            }
        }
    }

    private suspend fun applyAgentNavigation(decision: NavigationDecision, current: () -> Boolean = { true }) {
        val selection = withContext(ioDispatcher) {
            decision.directive.scheduleId?.let { scheduleId ->
                val store = requireNotNull(agentScheduleStore) { "Scheduled tasks unavailable" }
                val run = decision.directive.runId?.let { requireNotNull(store.run(it)) { "Execution not found" } }
                require(run == null || run.scheduleId == scheduleId) { "Execution does not belong to this task" }
                val name = store.get(scheduleId)?.name ?: run?.name
                    ?: store.runs(scheduleId, 1).firstOrNull()?.name
                    ?: throw IllegalArgumentException("Scheduled task not found")
                PlannerResultSelection(scheduleId, name, run?.id)
            }
        }
        withContext(mainDispatcher) {
            if (current()) {
                plannerHighlights = decision.directive.highlightIds
                navigate(decision.intent)
                if (selection != null) mutablePlannerResults.value = selection
            }
        }
    }

    internal fun presentAppReport(report: com.example.mochi_pet.platform.channels.AppControlReport) {
        val chat = report.surface == MochiSurface.Conversation
        if (chat) {
            navigate(MochiNavigationIntent.ShowConversation)
        } else {
            if (!mutableSurface.value.isHomePresentation()) navigate(MochiNavigationIntent.ShowFace)
            setFocusMode(report.focusMode)
        }
        showConversationHistory()
        if (!voiceState.value.isListening && mutableConversationState.value.dictation == DictationPhase.IDLE &&
            !mutableAgentSettingsState.value.settings.chatMuted) {
            deliverAssistantReply(interactionVersion, chat, report.text, report.followUp,
                persisted = true, pendingReport = report.pendingReport)
        }
    }

    private fun observeSharedConversation() {
        val runtime = conversationRuntime ?: return
        viewModelScope.launch(mainDispatcher) {
            kotlinx.coroutines.flow.combine(runtime.appReports, runtime.appResumed) { reports, resumed ->
                reports.firstOrNull()?.takeIf { resumed }
            }.collect { report ->
                if (report == null || !runtime.consumeReport(report)) return@collect
                presentAppReport(report)
            }
        }
        mutableConversationState.update { it.copy(queueEnabled = true) }
        val memory = agentMemoryRepository ?: return
        viewModelScope.launch(ioDispatcher) {
            kotlinx.coroutines.flow.combine(memory.observeHistory(), runtime.connections.connections) { messages, connections ->
                messages.map { message ->
                    ConversationMessage(
                        id = message.id,
                        role = if (message.role == "assistant") ConversationRole.ASSISTANT else ConversationRole.USER,
                        text = message.content, sentAt = message.createdAt,
                        sourceName = connections.firstOrNull { it.id == message.sourceConnectionId }?.name ?: message.sourceName,
                        sourcePlatform = message.sourcePlatform, sourceConnectionId = message.sourceConnectionId,
                        taskId = message.taskId,
                        sourceRunId = message.sourceRunId,
                        imageId = message.imageId,
                        fileId = message.fileId,
                    )
                }
            }.catch { error ->
                if (error is CancellationException) throw error
                mutableConversationState.update { it.copy(errorMessage = "Could not load persisted conversation history") }
            }.collect { messages ->
                mutableConversationState.update { state ->
                    val existing = state.messages.associateBy { it.id }
                    state.copy(messages = messages.map { message ->
                        existing[message.id]?.let { message.copy(card = it.card) } ?: message
                    })
                }
            }
        }
        viewModelScope.launch(ioDispatcher) {
            conversationTaskUpdates(runtime.tasks, runtime.active, runtime.progress).collect { (tasks, active, progress) ->
                mutableConversationState.update { state ->
                    state.copy(isSending = tasks.isSending,
                        tasks = tasks.cards, taskProgress = progress?.takeIf { it.taskId == active })
                }
                pipelinePresentation.updateExecution(active, progress, tasks.isSending, tasks.taskIds)
            }
        }
        viewModelScope.launch(mainDispatcher) {
            runtime.events.collect { event ->
                when (event) {
                    is com.example.mochi_pet.platform.channels.ConversationRuntimeEvent.Navigation -> {
                        try { applyAgentNavigation(event.decision) } catch (failure: Exception) {
                            if (failure is CancellationException) throw failure
                            showError(failure)
                        }
                    }
                    is com.example.mochi_pet.platform.channels.ConversationRuntimeEvent.Weather -> showWeather(event.weather)
                    is com.example.mochi_pet.platform.channels.ConversationRuntimeEvent.Completed -> {
                        if (!voiceState.value.isListening && mutableConversationState.value.dictation == DictationPhase.IDLE) {
                            deliverAssistantReply(interactionVersion,
                                mutableSurface.value == MochiSurface.Conversation || mutableSurface.value == MochiSurface.Lab,
                                event.reply.reply, event.followUp, persisted = true,
                                pendingReport = event.pendingReport)
                        }
                    }
                }
            }
        }
        viewModelScope.launch {
            runtime.error.collect { message ->
                if (message != null) mutableConversationState.update { it.copy(errorMessage = message) }
            }
        }
    }

    fun cancelQueuedTask(id: String) {
        val runtime = conversationRuntime ?: return
        viewModelScope.launch(ioDispatcher) {
            try { runtime.cancel(id) } catch (error: Exception) {
                if (error is CancellationException) throw error
                mutableConversationState.update { it.copy(errorMessage = "Could not cancel this task. Check its status.") }
            }
        }
    }

    fun browserViewHost(context: Context): FrameLayout? =
        agentBrowserRuntime?.createUiHost(context)

    fun releaseBrowserViewHost(host: FrameLayout) {
        agentBrowserRuntime?.releaseUiHost(host)
    }

    internal fun enterAssistanceBrowser(id: String) {
        if (enteredBrowserId != id && agentBrowserRuntime?.assistance?.enterBrowser(id) == true) {
            enteredBrowserId = id
        }
    }

    internal fun showAssistance(id: String, micGranted: Boolean) {
        val request = assistanceRequest.value?.takeIf { it.id == id && answeredAssistanceId != id } ?: return
        visibleAssistanceId?.takeIf { it != id }?.let(::hideAssistance)
        visibleAssistanceId = id
        assistanceMicGranted = micGranted
        updateWakeCapture()
        if (request.mode == AssistanceMode.EXTERNAL || spokenAssistanceId == id) return
        if (request.mode == AssistanceMode.SCREEN &&
            mutableAgentSettingsState.value.let { it.isLoading || it.settings.chatMuted }) return
        if (request.mode == AssistanceMode.COMPANION && !request.browser && !companionVisible) return
        promptAssistance(request)
    }

    private fun promptAssistance(request: UserAssistanceRequest) {
        val id = request.id
        if (assistanceAudio.value != AssistanceAudio.IDLE || voiceRuntime == null) return
        spokenAssistanceId = id
        startAssistanceAudio(id, AssistanceAudio.PROMPT) { voice, version ->
            val prompt = if (request.mode == AssistanceMode.COMPANION && !request.browser && request.options.isNotEmpty())
                "${request.message}\n\n${request.options.joinToString("; ")}."
                else request.message
            voice.speak(prompt) { result ->
                if (!ownsAssistanceAudio(id, version) || assistanceAudio.value != AssistanceAudio.PROMPT) return@speak
                if (result != SpeechPlaybackResult.COMPLETED) {
                    mutableAssistanceFeedback.value = "Could not speak the request. Please read it below."
                    finishAssistanceAudio()
                } else if (request.mode == AssistanceMode.COMPANION && !request.browser &&
                    companionVisible && assistanceMicGranted) {
                    listenForAssistance(id, voice, version, null)
                } else finishAssistanceAudio()
            }
        }
    }

    internal fun toggleAssistanceVoice(id: String, onDraft: (String) -> Unit) {
        val request = assistanceRequest.value ?: return
        if (request.id != id || request.browser || request.mode == AssistanceMode.EXTERNAL ||
            visibleAssistanceId != id || !assistanceMicGranted) return
        if (assistanceAudio.value == AssistanceAudio.LISTENING) {
            stopAssistanceAudio()
            return
        }
        if (request.mode == AssistanceMode.COMPANION) {
            if (companionVisible) promptAssistance(request)
            return
        }
        stopAssistanceAudio()
        startAssistanceAudio(id, AssistanceAudio.LISTENING) { voice, version ->
            listenForAssistance(id, voice, version, onDraft)
        }
    }

    private fun startAssistanceAudio(id: String, phase: AssistanceAudio, begin: (VoiceRuntime, Long) -> Unit) {
        val voice = voiceRuntime ?: return
        val version = ++assistanceVersion
        mutableAssistanceFeedback.value = null
        mutableAssistanceAudio.value = phase
        updateWakeCapture()
        val start = { if (ownsAssistanceAudio(id, version)) begin(voice, version) }
        wakeRuntime?.pause(start) ?: start()
    }

    private fun ownsAssistanceAudio(id: String, version: Long) =
        version == assistanceVersion && visibleAssistanceId == id && answeredAssistanceId != id &&
            assistanceRequest.value?.id == id

    private fun listenForAssistance(
        id: String, voice: VoiceRuntime, version: Long, onDraft: ((String) -> Unit)?, retried: Boolean = false,
    ) {
        mutableAssistanceAudio.value = AssistanceAudio.LISTENING
        fun finish(text: String?) {
            if (!ownsAssistanceAudio(id, version)) return
            when {
                text.isNullOrBlank() -> {
                    if (!retried && onDraft == null && voice.state.value.retryableRecognition &&
                        companionVisible && assistanceMicGranted) {
                        mutableAssistanceAudio.value = AssistanceAudio.PROMPT
                        voice.speak("", SpeechPurpose.RECOGNITION_RETRY) { result ->
                            if (!ownsAssistanceAudio(id, version)) return@speak
                            if (result == SpeechPlaybackResult.COMPLETED) {
                                listenForAssistance(id, voice, version, onDraft, retried = true)
                            } else finishAssistanceAudio()
                        }
                    } else finishAssistanceAudio()
                }
                onDraft != null -> {
                    finishAssistanceAudio()
                    onDraft(UserAssistanceCoordinator.truncateAnswer(text))
                }
                else -> answerAssistance(id, UserAssistanceAnswer("completed", text))
            }
        }
        voice.startListening(onFinalTranscript = ::finish, onNoResult = { finish(null) })
    }

    private fun finishAssistanceAudio() {
        assistanceVersion++
        mutableAssistanceAudio.value = AssistanceAudio.IDLE
        updateWakeCapture()
    }

    private fun stopAssistanceAudio() {
        val phase = assistanceAudio.value
        if (phase == AssistanceAudio.IDLE) return
        assistanceVersion++
        if (phase == AssistanceAudio.LISTENING) voiceRuntime?.stopListening() else voiceRuntime?.stopSpeaking()
        mutableAssistanceAudio.value = AssistanceAudio.IDLE
        updateWakeCapture()
    }

    fun answerAssistance(id: String, answer: UserAssistanceAnswer) {
        if (assistanceRequest.value?.id != id || answeredAssistanceId == id) return
        answeredAssistanceId = id
        hideAssistance(id)
        assistanceCoordinator?.respond(id, answer)
    }

    internal fun hideAssistance(id: String) {
        if (visibleAssistanceId != id) return
        visibleAssistanceId = null
        assistanceMicGranted = false
        stopAssistanceAudio()
        mutableAssistanceFeedback.value = null
        updateWakeCapture()
    }

    suspend fun canClearBrowserData() = agentBrowserRuntime?.canClearSiteData() == true

    suspend fun clearBrowserData(site: String?, cacheOnly: Boolean) {
        checkNotNull(agentBrowserRuntime) { "Browser unavailable." }.clearData(site, cacheOnly)
        mutableBrowserDataVersion.value++
    }

    suspend fun managedBrowserWebsites(sites: List<BrowserSite>, credentials: List<BrowserCredentialSummary>): List<BrowserWebsite> {
        val hosts = sites.map { it.host }.toSet() + credentials.mapNotNull { it.origin.toHttpUrlOrNull()?.host }
        val domains = checkNotNull(agentBrowserRuntime) { "Browser unavailable." }.websiteDataDomains(hosts)
        return groupBrowserWebsites(sites, credentials, domains)
    }

    fun deleteManagedBrowserSite(domain: String) {
        if (mutableBrowserDataDeleting.value) {
            mutableBrowserManagementFeedback.value = "Website data deletion is still running. Wait before trying again."
            return
        }
        mutableBrowserDataDeleting.value = true
        mutableBrowserManagementFeedback.value = null
        viewModelScope.launch {
            try {
                browserUiAction({ mutableBrowserManagementFeedback.value = it }) {
                    check(agentJob?.isActive != true) { "Stop the active browser task before clearing website data." }
                    manualBrowserJob?.cancelAndJoin()
                    clearBrowserData(domain, cacheOnly = false)
                    mutableBrowserManagementFeedback.value = "Website data cleared. Saved accounts were kept."
                }
            } finally {
                mutableBrowserDataDeleting.value = false
            }
        }
    }

    fun openManagedWebsite(input: String, credential: BrowserCredentialSummary? = null) {
        mutableBrowserManagementFeedback.value = null
        val currentManualJob = manualBrowserJob?.takeIf { it.isActive }
        val browser = agentBrowserRuntime
        if (currentManualJob != null && browser?.state?.value?.manual == true) {
            manualNavigationJob?.cancel()
            manualNavigationJob = viewModelScope.launch(ioDispatcher + currentManualJob) {
                browserUiAction({ mutableBrowserManagementFeedback.value = it }) {
                    mutableSelectedBrowserCredential.value = credential
                    val currentOrigin = browser.state.value.url.toHttpUrlOrNull()?.let {
                        com.example.mochi_pet.core.browser.browserOrigin(it.toString())
                    }
                    if (credential != null && currentOrigin == credential.origin) {
                        mutableManualBrowserVisible.value = true
                        fillSelectedBrowserCredential()
                        mutableBrowserManagementFeedback.value = if (credential.kind == BrowserLoginKind.SMS)
                            "Phone number filled. Request a new code and sign in yourself."
                        else "Account filled. Review the form and sign in yourself."
                    } else {
                        browser.openManual(browserDestination(input))
                        if (credential != null) mutableBrowserManagementFeedback.value =
                            "Open the login form, then choose this account from Sites."
                        mutableManualBrowserVisible.value = true
                    }
                }
            }
            return
        }
        if (agentJob?.isActive == true || currentManualJob != null) {
            mutableBrowserManagementFeedback.value = "Stop the active task before opening a website manually."
            return
        }
        if (browser == null) {
            mutableBrowserManagementFeedback.value = "Browser unavailable."
            return
        }
        voiceRuntime?.stopSpeaking()
        wakeRuntime?.pause()
        manualBrowserJob = viewModelScope.launch(ioDispatcher) {
            try {
                val destination = browserDestination(input)
                browser.beginTurn(wait = false)
                try {
                    mutableSelectedBrowserCredential.value = credential
                    browser.openManual(destination)
                    if (credential != null) mutableBrowserManagementFeedback.value =
                        "Open the login form, then choose this account from Sites."
                    mutableManualBrowserVisible.value = true
                    kotlinx.coroutines.awaitCancellation()
                } finally {
                    withContext(NonCancellable) { browser.closeTurn() }
                }
            } catch (error: CancellationException) {
                throw error
            } catch (error: com.example.mochi_pet.platform.browser.AgentBrowserException) {
                mutableBrowserManagementFeedback.value = error.message
            } catch (error: IllegalArgumentException) {
                mutableBrowserManagementFeedback.value = error.message
            } catch (error: IllegalStateException) {
                mutableBrowserManagementFeedback.value = error.message
            } catch (error: java.io.IOException) {
                mutableBrowserManagementFeedback.value = error.message ?: "Website data could not be updated."
            } finally {
                mutableSelectedBrowserCredential.value = null
                mutableManualBrowserVisible.value = false
                wakeRuntime?.resume()
            }
        }
    }

    fun closeManualBrowser() { manualNavigationJob?.cancel(); manualBrowserJob?.cancel() }

    fun showBrowserHome() { manualNavigationJob?.cancel(); mutableManualBrowserVisible.value = false }

    fun resumeManualBrowser() {
        if (browserState.value.manual) mutableManualBrowserVisible.value = true
    }

    suspend fun manualBrowserBack() {
        if (agentBrowserRuntime?.manualBack() != true) showBrowserHome()
    }

    suspend fun manualBrowserForward() { agentBrowserRuntime?.manualForward() }

    suspend fun assistanceBrowserBack(id: String): Boolean =
        checkNotNull(agentBrowserRuntime) { "Browser unavailable." }.assistanceBack(id)

    suspend fun fillAssistanceCredential(id: String, summary: BrowserCredentialSummary) {
        fun checkRequest() {
            check(assistanceRequest.value?.let { it.id == id && it.browser } == true) { "This assistance request expired." }
        }
        checkRequest()
        val login = checkNotNull(browserCredentialVault).load(summary)
        checkRequest()
        checkNotNull(agentBrowserRuntime).fillUserCredential(login)
    }

    suspend fun fillSelectedBrowserCredential() {
        val summary = checkNotNull(selectedBrowserCredential.value) { "Choose a saved account first." }
        val login = checkNotNull(browserCredentialVault).load(summary)
        checkNotNull(agentBrowserRuntime).fillUserCredential(login)
    }

    fun dismissCredentialSave(id: String) { agentBrowserRuntime?.credentialCapture?.dismiss(id) }

    suspend fun saveCapturedCredential(id: String, username: String) {
        val request = credentialSaveRequest.value?.takeIf { it.id == id }
            ?: throw IllegalStateException("This save request expired.")
        checkNotNull(browserCredentialVault).save(BrowserLogin(request.login.origin, username.trim(), request.login.password, request.login.kind))
        dismissCredentialSave(id)
    }

    suspend fun saveSmsBrowserAccount(origin: String, phone: String) {
        checkNotNull(browserCredentialVault).save(BrowserLogin(browserOrigin(origin), phone.trim(), kind = BrowserLoginKind.SMS))
    }

    suspend fun editBrowserCredential(summary: BrowserCredentialSummary, origin: String, username: String, password: String) {
        checkNotNull(browserCredentialVault).edit(summary, origin, username, password)
    }

    suspend fun deleteBrowserCredential(summary: BrowserCredentialSummary) {
        checkNotNull(browserCredentialVault).delete(summary)
    }

    fun navigate(intent: MochiNavigationIntent) {
        if (intent == MochiNavigationIntent.EndVoiceSession) {
            endedVoiceInteractionVersion = interactionVersion
            return
        }
        if (intent is MochiNavigationIntent.SetFocusMode) {
            setFocusMode(intent.enabled)
            return
        }
        val target = MochiNavigationReducer.reduce(intent, mutableSurface.value)
        if (target != mutableSurface.value) cancelProviderCheck()
        navigationVersion++
        showConversationHistory()
        if (target != mutableSurface.value) cancelDictation()
        if (target != MochiSurface.Lab && mutableConversationState.value.labDraft != null) dismissLabDraft()
        if (!target.isHomePresentation()) setCompanionVisible(false)
        if (target.isHomePresentation() || target == MochiSurface.Conversation) {
            val companion = target.isHomePresentation()
            savedStateHandle["mochi_companion"] = companion
            executionHost?.setCompanionMode(companion)
            mutableAgentSettingsState.update { it.copy(settings = it.settings.copy(companionMode = companion)) }
            if (agentSettingsRepository != null) companionModeChanges.trySend(companion)
        }
        if (target != mutableSurface.value) cancelExtensionDownload()
        if (!target.isHomePresentation()) savedStateHandle["focus_mode"] = false
        if (target != MochiSurface.Settings) stopVoicePreview()
        if (
            target == MochiSurface.Face ||
            target == MochiSurface.DateTime ||
            target == MochiSurface.Weather
        ) {
            mutableHomeCard.value = null
        }
        if (target != MochiSurface.Card) {
            mutableCameraSnapshot.value = null
        }
        mutableSurface.value = target
        load(target)
    }

    fun openMochi() = navigate(
        if (savedStateHandle["mochi_companion"] ?: true) MochiNavigationIntent.ShowFace
        else MochiNavigationIntent.ShowConversation,
    )

    private val mutableSettingsPart = MutableStateFlow<SettingsPart?>(null)
    internal val requestedSettingsPart = mutableSettingsPart.asStateFlow()

    internal fun openSettingsPart(part: SettingsPart) {
        mutableSettingsPart.value = part
        navigate(MochiNavigationIntent.ShowSettings)
    }

    internal fun consumeSettingsPart() { mutableSettingsPart.value = null }

    fun setCompanionVisible(visible: Boolean, endVoiceSession: Boolean = true) {
        val allowed = visible && providerAvailable
        companionVisible = allowed
        updateWakeCapture()
        assistanceRequest.value?.takeIf { !it.browser && it.mode == AssistanceMode.COMPANION &&
            it.id == visibleAssistanceId }?.let {
            if (allowed) showAssistance(it.id, assistanceMicGranted) else stopAssistanceAudio()
        }
        if (!allowed && endVoiceSession) {
            endedVoiceInteractionVersion = interactionVersion
            releaseLocalInput()
            if (voiceInteraction && pipelineState.value.stage == ChatPipelineStage.LISTENING) stopVoiceInput()
        }
    }

    private fun updateWakeCapture() {
        val request = assistanceRequest.value
        wakeRuntime?.setCaptureAllowed(companionVisible && assistanceAudio.value == AssistanceAudio.IDLE &&
            (request == null || (request.mode == AssistanceMode.COMPANION && !request.browserEntered &&
                visibleAssistanceId == request.id && spokenAssistanceId == request.id && assistanceMicGranted)))
    }

    fun updateConversationDraft(text: String) {
        mutableConversationState.update { it.copy(draft = text) }
    }

    internal fun openLabDraft(appId: String?, text: String = "") {
        if (mutableSurface.value != MochiSurface.Lab) return
        cancelDictation()
        mutableConversationState.update { it.copy(labDraft = LabDraft(appId, text), errorMessage = null) }
    }

    internal fun updateLabDraft(text: String) {
        mutableConversationState.update { it.copy(labDraft = it.labDraft?.copy(text = text)) }
    }

    internal fun dismissLabDraft() {
        cancelDictation()
        mutableConversationState.update { it.copy(labDraft = null) }
    }

    internal fun submitLabDraft() {
        val state = mutableConversationState.value
        val draft = state.labDraft ?: return
        if (mutableSurface.value != MochiSurface.Lab || state.dictation != DictationPhase.IDLE ||
            draft.text.isBlank() || (state.isSending && !state.queueEnabled)) return
        stopVoicePreview()
        sendConversation(draft.request(), voiceInput = false, labDraft = draft)
    }

    fun onAppVisibilityChanged(visible: Boolean, allowQuickEntry: Boolean = true) {
        if (!visible) {
            setCompanionVisible(false)
            visibleAssistanceId?.let(::hideAssistance)
            appWasAway = true
            return
        }
        if (appWasAway) {
            val idle = !pipelineState.value.isActive && !voiceState.value.isListening
            mutableConversationState.update {
                it.copy(quickEntry = allowQuickEntry && mutableSurface.value == MochiSurface.Conversation &&
                    idle && !it.isSending && it.dictation == DictationPhase.IDLE)
            }
        }
        appWasAway = false
    }

    fun showConversationHistory() {
        mutableConversationState.update { it.copy(quickEntry = false) }
    }

    fun startDictation() {
        if (assistanceRequest.value != null) return
        val lab = mutableSurface.value == MochiSurface.Lab && mutableConversationState.value.labDraft != null
        if ((!lab && mutableSurface.value != MochiSurface.Conversation) ||
            (mutableConversationState.value.isSending && !mutableConversationState.value.queueEnabled) ||
            mutableConversationState.value.dictation != DictationPhase.IDLE
        ) return
        val runtime = voiceRuntime ?: run {
            mutableConversationState.update { it.copy(errorMessage = "Speech recognition is unavailable on this device") }
            return
        }
        stopVoicePreview()
        cancelAgentInteraction()
        runtime.stopSpeaking()
        val version = ++dictationVersion
        dictationStarted = false
        pendingDictation = null
        mutableConversationState.update { it.copy(dictation = DictationPhase.RECORDING, errorMessage = null) }
        val begin = {
            if (version == dictationVersion && mutableConversationState.value.dictation == DictationPhase.RECORDING) {
                dictationStarted = true
                runtime.startListening(
                    onFinalTranscript = { transcript ->
                        if (version == dictationVersion) {
                            if (mutableConversationState.value.dictation == DictationPhase.RECORDING) {
                                pendingDictation = transcript
                            } else acceptDictation(transcript)
                        }
                    },
                    onNoResult = {
                        if (version == dictationVersion) {
                            dictationVersion++
                            pendingDictation = null
                            dictationStarted = false
                            mutableConversationState.update {
                                it.copy(
                                    dictation = DictationPhase.IDLE,
                                    errorMessage = runtime.state.value.errorMessage ?: "No speech was detected",
                                )
                            }
                            pipelinePresentation.updateLocal(ChatPipelineUiState())
                        }
                    },
                    manualEndpoint = true,
                )
            }
        }
        wakeRuntime?.pause(begin) ?: begin()
    }

    fun finishDictation() {
        if (mutableConversationState.value.dictation != DictationPhase.RECORDING) return
        val transcript = pendingDictation
        if (transcript != null) {
            acceptDictation(transcript)
        } else if (dictationStarted) {
            mutableConversationState.update { it.copy(dictation = DictationPhase.TRANSCRIBING) }
            voiceRuntime?.finishListening()
        } else {
            cancelDictation()
        }
    }

    private fun acceptDictation(transcript: String) {
        val text = transcript.trim()
        pendingDictation = null
        mutableConversationState.update {
            val draft = it.labDraft?.text ?: it.draft
            val result = if (text.isEmpty()) draft else draft +
                (if (draft.isNotEmpty() && !draft.last().isWhitespace()) " " else "") + text
            it.copy(
                draft = if (it.labDraft == null) result else it.draft,
                labDraft = it.labDraft?.copy(text = result),
                dictation = DictationPhase.IDLE,
                errorMessage = if (text.isEmpty()) "No speech was detected" else null,
            )
        }
        dictationVersion++
        pipelinePresentation.updateLocal(ChatPipelineUiState())
    }

    fun cancelDictation() {
        if (mutableConversationState.value.dictation == DictationPhase.IDLE) return
        dictationVersion++
        pendingDictation = null
        dictationStarted = false
        voiceRuntime?.stopListening()
        mutableConversationState.update { it.copy(dictation = DictationPhase.IDLE) }
        pipelinePresentation.updateLocal(ChatPipelineUiState())
    }

    fun setFocusMode(enabled: Boolean) {
        if (enabled && !mutableSurface.value.isHomePresentation()) navigate(MochiNavigationIntent.ShowFace)
        savedStateHandle["focus_mode"] = enabled
    }

    fun resolveLocationPermission(granted: Boolean) {
        locationPermissionGate?.resolve(granted)
    }

    fun createTodo(
        content: String,
        scheduledDate: LocalDate?,
    ) {
        viewModelScope.launch(ioDispatcher) {
            runCatching {
                plannerStore.createTodo(
                    MochiTodoDraft(
                        content = content,
                        scheduledDate = scheduledDate,
                    ),
                )
            }.onSuccess {
                load(mutableSurface.value)
            }.onFailure(::showError)
        }
    }

    fun completeTodo(id: String) {
        viewModelScope.launch(ioDispatcher) {
            runCatching {
                plannerStore.completeTodo(id)
            }.onSuccess {
                load(mutableSurface.value)
            }.onFailure(::showError)
        }

    }

    private val mutablePlannerResults = MutableStateFlow<PlannerResultSelection?>(null)
    val plannerResults: StateFlow<PlannerResultSelection?> = mutablePlannerResults.asStateFlow()

    fun dismissPlannerResults() {
        mutablePlannerResults.value = null
    }

    fun openPlannerDestination(destination: com.example.mochi_pet.core.model.PlannerDestination) {
        when (destination) {
            is com.example.mochi_pet.core.model.PlannerDestination.Day -> {
                plannerHighlights = listOfNotNull(destination.occurrenceId)
                navigate(MochiNavigationIntent.ShowCalendarDay(destination.date))
            }
            is com.example.mochi_pet.core.model.PlannerDestination.Result -> viewModelScope.launch(ioDispatcher) {
                runCatching {
                    val run = requireNotNull(requireNotNull(agentScheduleStore).run(destination.runId)) { "Execution not found" }
                    require(run.scheduleId == destination.scheduleId) { "Execution does not belong to this task" }
                    mutablePlannerResults.value = PlannerResultSelection(run.scheduleId, run.name, run.id)
                }.onFailure(::showError)
            }
        }
    }

        val plannerActions = PlannerUiActions(
            saveUser = { event, todo, draft, scope ->
                withContext(ioDispatcher) {
                    when {
                        event != null -> plannerStore.updateCalendarOccurrence(event.copy(
                            title = draft.title, description = draft.description, startAt = draft.startAt, endAt = draft.endAt,
                            allDay = draft.allDay, timezone = draft.timezone, recurrenceRule = draft.recurrenceRule,
                            location = draft.location, reminderAt = draft.reminderAt,
                        ), scope)
                        todo != null && draft.recurrenceRule == null -> plannerStore.updateTodo(todo.copy(
                            content = draft.title, scheduledDate = draft.startAt.atZone(draft.timezone).toLocalDate(),
                            dueAt = draft.startAt.takeUnless { draft.allDay }, reminderAt = draft.reminderAt,
                        ))
                        todo != null -> plannerStore.promoteTodo(todo, draft)
                        draft.allDay && draft.recurrenceRule == null -> plannerStore.createTodo(MochiTodoDraft(
                            content = draft.title, scheduledDate = draft.startAt.atZone(draft.timezone).toLocalDate(),
                            reminderAt = draft.reminderAt,
                        ))
                        else -> plannerStore.createCalendarEvent(draft)
                    }
                    val readiness = try {
                        userReminderController?.sync()
                    } catch (error: Exception) {
                        if (error is kotlinx.coroutines.CancellationException) throw error
                        AGENT_LOGGER.log(java.util.logging.Level.WARNING, "User schedule saved but reminders could not be registered", error)
                        return@withContext localizeUiText("Schedule saved, but reminder registration failed. Check notification settings.")
                    }
                    load(mutableSurface.value)
                    if (draft.reminderAt == null) null else when (readiness) {
                        com.example.mochi_pet.core.model.ReminderReadiness.READY -> null
                        com.example.mochi_pet.core.model.ReminderReadiness.APPROXIMATE ->
                            localizeUiText("Schedule saved. Exact alarms are disabled; the reminder may be delayed.")
                        else -> localizeUiText("Schedule saved, but notifications are disabled. Enable them in Android settings.")
                    }
                }
            },
            completeUser = { event ->
                viewModelScope.launch(ioDispatcher) {
                    runCatching { plannerStore.completeCalendarOccurrence(event.occurrenceId, event.revision) }
                        .onSuccess { load(mutableSurface.value) }.onFailure(::showError)
                }
            },
            deleteUser = { event, todo, scope ->
                withContext(ioDispatcher) {
                    if (event != null) plannerStore.deleteCalendarOccurrence(event.occurrenceId, event.revision, scope)
                    else plannerStore.deleteTodo(requireNotNull(todo).id, todo.revision)
                    load(mutableSurface.value)
                }
            },
            saveTask = { existing, draft ->
                withContext(ioDispatcher) {
                    val saved = requireNotNull(agentScheduleStore).set(existing?.id, draft)
                    requireNotNull(agentScheduleController).sync(saved)
                    load(mutableSurface.value)
                }
            },
            results = { id, offset -> withContext(ioDispatcher) { requireNotNull(agentScheduleStore).runs(id, 20, offset) } },
            result = { id -> withContext(ioDispatcher) { requireNotNull(requireNotNull(agentScheduleStore).run(id)) { "Execution not found" } } },
            showResults = { task -> mutablePlannerResults.value = PlannerResultSelection(task.id, task.name) },
            showRun = { run -> mutablePlannerResults.value = PlannerResultSelection(run.scheduleId, run.name, run.id) },
            changes = agentScheduleStore?.changes ?: kotlinx.coroutines.flow.emptyFlow(),
        )

    fun setScheduleEnabled(
        id: String,
        enabled: Boolean,
    ) {
        val store = agentScheduleStore ?: return
        val controller = agentScheduleController ?: return
        viewModelScope.launch(ioDispatcher) {
            runCatching {
                val existing = store.get(id)
                    ?: throw IllegalArgumentException(
                        "Agent schedule not found: $id",
                    )
                val updated = store.set(
                    id = id,
                    draft = existing.toDraft(enabled),
                )
                controller.sync(updated)
            }.onSuccess {
                load(mutableSurface.value)
            }.onFailure(::showError)
        }
    }

    fun runSchedule(id: String) {
        val controller = agentScheduleController ?: return
        viewModelScope.launch(ioDispatcher) {
            runCatching {
                controller.runNow(id)
            }.onSuccess { run ->
                mutablePlannerResults.value = PlannerResultSelection(run.scheduleId, run.name, run.id)
            }.onFailure(::showError)
        }
    }

    fun removeSchedule(id: String) {
        val store = agentScheduleStore ?: return
        val controller = agentScheduleController ?: return
        viewModelScope.launch(ioDispatcher) {
            runCatching {
                store.remove(id)
                controller.cancel(id)
            }.onSuccess {
                load(mutableSurface.value)
            }.onFailure(::showError)
        }
    }

    fun performCardAction(
        card: CardPresentation,
        action: CardAction,
    ) {
        when (action.type) {
            CardActionType.OPEN_TODAY ->
                navigate(MochiNavigationIntent.ShowToday)
            CardActionType.OPEN_CALENDAR -> {
                val date = action.date ?: return
                navigate(MochiNavigationIntent.ShowCalendarDay(date))
            }
            CardActionType.OPEN_TALK ->
                navigate(MochiNavigationIntent.ShowConversation)
            CardActionType.COMPLETE_TODO -> {
                val targetId = action.targetId ?: return
                completeCardTodo(card.id, targetId)
            }
            CardActionType.EXPAND -> {
                mutableHomeCard.value = card.copy(
                    placement = CardPlacement.HOME,
                )
                navigate(MochiNavigationIntent.ShowCard)
            }
            CardActionType.DISMISS -> dismissCard(card.id)
            CardActionType.OPEN_SOURCE -> Unit
        }
    }

    fun reload() {
        load(mutableSurface.value)
    }

    fun sendConversation(query: String) {
        stopVoicePreview()
        sendConversation(query, voiceInput = false)
    }

    private var imageJob: Job? = null
    private var fileJob: Job? = null

    fun attachFile(uri: android.net.Uri) {
        fileJob?.cancel()
        mutableConversationState.update { it.copy(preparingFile = true, errorMessage = null) }
        fileJob = viewModelScope.launch(ioDispatcher) {
            try {
                val file = requireNotNull(chatFiles).import(uri)
                kotlinx.coroutines.currentCoroutineContext().ensureActive()
                mutableConversationState.update { it.copy(draftFile = file, preparingFile = false) }
            } catch (error: CancellationException) {
                throw error
            } catch (_: Exception) {
                mutableConversationState.update { it.copy(preparingFile = false,
                    errorMessage = "File could not be attached. Choose a supported file no larger than 20 MiB.") }
            }
        }
    }

    fun removeFile() {
        fileJob?.cancel()
        mutableConversationState.update { it.copy(draftFile = null, preparingFile = false) }
    }

    suspend fun describeFile(id: String) = requireNotNull(chatFiles).describe(id)
    suspend fun saveFile(id: String, uri: android.net.Uri) = requireNotNull(chatFiles).save(id, uri)
    suspend fun shareFile(id: String) = requireNotNull(chatFiles).share(id)
    fun fileDeliveryState(id: String) = requireNotNull(chatFiles).delivery(id)

    fun attachImage(uri: android.net.Uri) = prepareImage { requireNotNull(chatImages).import(uri) }

    fun takePhoto(facing: com.example.mochi_pet.core.images.CameraFacing) = prepareImage {
        requireNotNull(cameraRuntime).capture(facing, automatic = false)
    }

    fun reuseImage(id: String) = prepareImage {
        requireNotNull(chatImages).retain(id) { requireNotNull(chatImages).describe(id) }
    }

    fun removeImage() {
        imageJob?.cancel()
        mutableConversationState.update { it.copy(draftImage = null, preparingImage = false) }
    }

    suspend fun previewImage(id: String, dimension: Int): android.graphics.Bitmap =
        requireNotNull(chatImages).preview(id, dimension)

    private fun prepareImage(load: suspend () -> com.example.mochi_pet.platform.images.ChatImage) {
        imageJob?.cancel()
        mutableConversationState.update { it.copy(preparingImage = true, errorMessage = null) }
        imageJob = viewModelScope.launch(ioDispatcher) {
            try {
                check(providerSettingsRepository?.loadRuntimeConfig()?.imageInputEnabled == true) {
                    "Enable image input in the active AI connection first."
                }
                val image = load()
                kotlinx.coroutines.currentCoroutineContext().ensureActive()
                mutableConversationState.update { it.copy(draftImage = image, preparingImage = false) }
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                mutableConversationState.update { it.copy(preparingImage = false,
                    errorMessage = error.message ?: "Image could not be attached.") }
            }
        }
    }

    private fun sendConversation(
        query: String,
        voiceInput: Boolean,
        reportVersions: Set<AgentLinkResultVersion>? = null,
        labDraft: LabDraft? = null,
    ) {
        if (mutableConversationState.value.submitting) return
        if (!providerAvailable) {
            mutableConversationState.update { it.copy(errorMessage = "Connect an AI service on the Mochi page first.") }
            return
        }
        closeManualBrowser()
        val continueListeningAfterReply = voiceInput && reportVersions == null
        val fromChat = !voiceInput && labDraft == null
        val image = if (fromChat) mutableConversationState.value.draftImage else null
        val file = if (fromChat) mutableConversationState.value.draftFile else null
        if (fromChat && (mutableConversationState.value.preparingImage ||
                mutableConversationState.value.preparingFile)) return
        val trimmed = query.trim().ifEmpty { if (image != null) "[Image]" else if (file != null) "[File]" else "" }
        if (trimmed.isEmpty()) {
            return
        }
        showConversationHistory()
        val submittedSurface = mutableSurface.value
        val submittedFocusMode = focusMode.value
        conversationRuntime?.let { runtime ->
            replyPlaybackVersion++
            voiceRuntime?.stopSpeaking()
            pipelinePresentation.submissionStarted()
            mutableConversationState.update { it.copy(errorMessage = null, submitting = true) }
            val reservation = if (voiceInput) takeLocalInputReservation() else null
            viewModelScope.launch(ioDispatcher) {
                try {
                    val taskId = runtime.submitLocal(trimmed, submittedSurface,
                        continueListeningAfterReply, imageId = image?.id, fileId = file?.id,
                        reportVersions = reportVersions,
                        focusMode = submittedFocusMode,
                        presentCard = if (submittedSurface.isHomePresentation()) { card -> presentAgentCard(card) } else null)
                    pipelinePresentation.submissionAccepted(taskId)
                    mutableConversationState.update {
                        it.copy(
                            draft = if (fromChat && it.draft == query) "" else it.draft,
                            labDraft = it.labDraft?.takeUnless { current -> current === labDraft },
                            draftImage = if (it.draftImage?.id == image?.id) null else it.draftImage,
                            draftFile = if (it.draftFile?.id == file?.id) null else it.draftFile,
                            submitting = false,
                        )
                    }
                } catch (error: Exception) {
                    pipelinePresentation.submissionFailed()
                    if (error is CancellationException) throw error
                    mutableConversationState.update { it.copy(submitting = false, errorMessage =
                        if (image != null) "Image message could not be queued. Check image input, storage and queue capacity."
                        else "Message could not be queued. Check storage and queue capacity.") }
                }
            }.invokeOnCompletion { reservation?.close() }
            return
        }
        val settingsRepository = providerSettingsRepository
        if (image != null || file != null) {
            mutableConversationState.update { it.copy(errorMessage = "Attachment conversation runtime is unavailable.") }
            return
        }
        val runnerBuilder = agentRunnerBuilder
        if (settingsRepository == null || runnerBuilder == null) {
            mutableConversationState.update {
                it.copy(errorMessage = "Agent runtime is unavailable")
            }
            wakeRuntime?.resume()
            return
        }

        voiceRuntime?.stopSpeaking()
        agentJob?.cancel()
        voiceInteraction = voiceInput
        val chatReply = mutableSurface.value == MochiSurface.Conversation || labDraft != null
        val version = ++interactionVersion
        mutableConversationState.update {
            it.copy(
                labDraft = it.labDraft?.takeUnless { current -> current === labDraft },
                messages = it.messages + ConversationMessage(
                    id = UUID.randomUUID().toString(),
                    role = ConversationRole.USER,
                    text = trimmed,
                    sentAt = clock.instant(),
                ),
                isSending = true,
                errorMessage = null,
            )
        }
        pipelinePresentation.updateLocal(ChatPipelineUiState(
            stage = ChatPipelineStage.SKILLING,
        ))
        agentJob = viewModelScope.launch(ioDispatcher) {
            var interactionWeather: CurrentWeather? = null
            var executionLease: com.example.mochi_pet.core.tasks.ExecutionLease? = null
            try {
                providerRuns.register(requireNotNull(kotlinx.coroutines.currentCoroutineContext()[Job]))
                executionLease = executionHost?.acquire(requireNotNull(kotlinx.coroutines.currentCoroutineContext()[Job]))
                val provider = settingsRepository.loadRuntimeConfig()
                    .forForegroundRequest()
                val agentSettings = agentSettingsRepository?.load()
                    ?: AgentSettings()
                val persona = personaRepository?.load()
                val memoryContext = agentMemoryRepository?.loadLocalContext(
                    query = trimmed,
                    recentTurns = agentSettings.recentConversationTurns,
                )
                val allReports = agentLinkResults?.state?.value?.pendingReport(followUpReports.value, reportVersions)
                val contextManagement = if (allReports != null) contextManagementProvider?.invoke() else null
                val contextSnapshot = contextManagement?.snapshot(provider)
                val pendingReport = if (contextSnapshot != null) {
                    requireNotNull(contextManagement).admitReport(allReports, "(from local) $trimmed", contextSnapshot)
                } else allReports
                val sink = UiDirectiveSink { decision ->
                    applyAgentNavigation(decision) { version == interactionVersion }
                }
                val observer = AgentPipelineObserver { stage, detail ->
                    executionLease?.progress(localizeUiText(
                        detail?.takeIf(String::isNotBlank)?.take(120) ?: stage.toUiStage().displayText(),
                    ))
                    if (version == interactionVersion) {
                        pipelinePresentation.updateLocal(ChatPipelineUiState(
                            stage = stage.toUiStage(),
                            detail = detail,
                        ))
                    }
                }
                val reply = agentBrowserRuntime.withBrowserTurn {
                    runnerBuilder(
                        sink,
                        observer,
                        { weather ->
                            interactionWeather = weather
                            showWeather(weather)
                        },
                    ).run(
                        AgentRunRequest(
                            provider = provider,
                            query = trimmed,
                            context = ToolExecutionContext(
                                currentDate = LocalDate.now(clock),
                                currentSurface = mutableSurface.value,
                                modelImageInputAllowed =
                                    provider.imageInputEnabled,
                            ),
                            history = memoryContext?.recentMessages.orEmpty(),
                            personaSections = persona?.sections.orEmpty(),
                            recalledMemories =
                                memoryContext?.recalledLines.orEmpty(),
                            pendingReport = pendingReport,
                            contextSnapshot = contextSnapshot,
                            presentCard = if (submittedSurface.isHomePresentation()) { card ->
                                presentAgentCard(card) { version == interactionVersion }
                            } else null,
                        ),
                    )
                }
                if (version != interactionVersion) {
                    return@launch
                }
                val deliveredText = if (pendingReport != null) reply.reply else reply.presentationReply(
                    interactionWeather
                        ?: mutableWeatherState.value.weather,
                )
                val memoryError = persistSuccessfulTurn(
                    userText = trimmed,
                    assistantText = deliveredText,
                )
                deliverAssistantReply(
                    version = version,
                    chatReply = chatReply,
                    text = deliveredText,
                    continueListeningAfterReply = continueListeningAfterReply,
                    pendingReport = pendingReport,
                )
                memoryError?.let { message ->
                    mutableConversationState.update {
                        it.copy(errorMessage = message)
                    }
                }
                executionLease?.complete(com.example.mochi_pet.core.text.notificationPreview(deliveredText))
            } catch (error: CancellationException) {
                if (version == interactionVersion) {
                    voiceRuntime?.stopListening()
                    voiceRuntime?.stopSpeaking()
                    mutableConversationState.update { it.copy(
                        isSending = false,
                        errorMessage = if (error is com.example.mochi_pet.core.tasks.ExecutionInterrupted) error.message else it.errorMessage,
                    ) }
                    pipelinePresentation.updateLocal(ChatPipelineUiState())
                    wakeRuntime?.resume()
                }
                throw error
            } catch (error: ProviderSettingsIncompleteException) {
                executionLease?.fail()
                if (version == interactionVersion) {
                    mutableConversationState.update {
                        it.copy(
                            isSending = false,
                            errorMessage = error.message,
                        )
                    }
                    pipelinePresentation.updateLocal(ChatPipelineUiState())
                    wakeRuntime?.resume()
                }
            } catch (error: Exception) {
                executionLease?.fail()
                if (version == interactionVersion) {
                    AGENT_LOGGER.log(
                        Level.SEVERE,
                        "agent_request_failed type=" +
                            error::class.java.simpleName +
                            " message=" +
                            error.message.orEmpty().take(240),
                        error,
                    )
                    val weather = interactionWeather
                    if (weather != null) {
                        val fallbackReply = weather.spokenSummary()
                        val memoryError = persistSuccessfulTurn(
                            userText = trimmed,
                            assistantText = fallbackReply,
                        )
                        deliverAssistantReply(
                            version = version,
                            chatReply = chatReply,
                            text = fallbackReply,
                            continueListeningAfterReply =
                                continueListeningAfterReply,
                        )
                        memoryError?.let { message ->
                            mutableConversationState.update {
                                it.copy(errorMessage = message)
                            }
                        }
                    } else {
                        mutableConversationState.update {
                            it.copy(
                                isSending = false,
                                errorMessage = conversationErrorMessage(error),
                            )
                        }
                        pipelinePresentation.updateLocal(ChatPipelineUiState())
                        wakeRuntime?.resume()
                    }
                }
            } finally {
                executionLease?.close()
            }
        }
    }

    private suspend fun presentAgentCard(
        card: CardPresentation,
        isCurrent: () -> Boolean = { true },
    ): Boolean = withContext(mainDispatcher) {
        currentCoroutineContext().ensureActive()
        if (!viewModelScope.isActive || !isCurrent() || !mutableSurface.value.isHomePresentation()) return@withContext false
        mutableHomeCard.value = card
        navigate(MochiNavigationIntent.ShowCard)
        true
    }

    private fun deliverAssistantReply(
        version: Long,
        chatReply: Boolean,
        text: String,
        continueListeningAfterReply: Boolean,
        persisted: Boolean = false,
        pendingReport: PendingReport? = null,
    ) {
        mutableConversationState.update {
            it.copy(
                messages = if (persisted) it.messages else it.messages + ConversationMessage(
                    id = UUID.randomUUID().toString(),
                    role = ConversationRole.ASSISTANT,
                    text = text,
                    sentAt = clock.instant(),
                ),
                isSending = if (persisted) it.isSending else false,
                errorMessage = null,
            )
        }
        val runtime = voiceRuntime
        val speechSettings = mutableAgentSettingsState.value
        if (runtime == null || ((chatReply || mutableSurface.value == MochiSurface.Conversation) &&
                (speechSettings.isLoading || speechSettings.settings.chatMuted))
            || (pendingReport != null && agentLinkResults?.state?.value?.let(pendingReport::isReadable) != true)
        ) {
            pipelinePresentation.updateLocal(ChatPipelineUiState())
            wakeRuntime?.resume()
            return
        }
        pipelinePresentation.updateLocal(ChatPipelineUiState(
            stage = ChatPipelineStage.SPEAKING,
        ))
        val playbackVersion = ++replyPlaybackVersion
        activeReport = pendingReport
        var playbackFinished = false
        runtime.speak(text) { result ->
            if (playbackFinished || version != interactionVersion || playbackVersion != replyPlaybackVersion) {
                return@speak
            }
            playbackFinished = true
            activeReport = null
            if (result == SpeechPlaybackResult.COMPLETED && pendingReport != null) {
                if (continueListeningAfterReply) spokenVersions.addAll(pendingReport.versions)
                acknowledgeRemoteReports(pendingReport.versions, viewed = false)
            }
            if (
                continueListeningAfterReply &&
                endedVoiceInteractionVersion != version &&
                result == SpeechPlaybackResult.COMPLETED
            ) {
                startFollowUpListening(version)
            } else {
                pipelinePresentation.updateLocal(ChatPipelineUiState())
                wakeRuntime?.resume()
            }
        }
    }

    fun cancelConversation() {
        visibleAssistanceId?.let(::hideAssistance)
        cancelDictation()
        stopVoicePreview()
        cancelAgentInteraction()
        conversationRuntime?.active?.value?.let(::cancelQueuedTask)
        voiceRuntime?.stopListening()
        voiceRuntime?.stopSpeaking()
        wakeRuntime?.resume()
    }

    fun startVoiceInput(acknowledgeWake: Boolean = false) {
        assistanceRequest.value?.let { request ->
            if (request.mode == AssistanceMode.COMPANION && !request.browserEntered && companionVisible &&
                visibleAssistanceId == request.id && assistanceMicGranted) promptAssistance(request)
            return
        }
        if (!providerAvailable) {
            mutableWakeFeedback.value = "Connect an AI service on the Mochi page first."
            return
        }
        cancelDictation()
        stopVoicePreview()
        val runtime = voiceRuntime ?: return
        val reservation = reserveLocalInput()
        cancelAgentInteraction()
        localInputReservation = reservation
        voiceInteraction = true
        val version = interactionVersion
        runtime.stopSpeaking()
        val beginVoiceInput = beginVoiceInput@ {
            if (!canContinueVoiceInteraction(version)) {
                return@beginVoiceInput
            }
            if (acknowledgeWake) {
                pipelinePresentation.updateLocal(ChatPipelineUiState(
                    stage = ChatPipelineStage.SPEAKING,
                ))
                runtime.speak(
                    "嗯？",
                    purpose = SpeechPurpose.WAKE_ACKNOWLEDGEMENT,
                ) {
                    listenForVoiceInput(runtime, version)
                }
            } else {
                listenForVoiceInput(runtime, version)
            }
        }

        val wake = wakeRuntime
        if (wake == null) {
            beginVoiceInput()
        } else {
            wake.pause(beginVoiceInput)
        }
    }

    fun acknowledgeAllRemoteUpdates() {
        val versions = mutableConversationState.value.pendingRemoteReports.map { it.version }
        if (versions.isNotEmpty()) acknowledgeRemoteReports(versions, viewed = true)
    }

    private fun acknowledgeRemoteReports(versions: List<AgentLinkResultVersion>, viewed: Boolean) {
        viewModelScope.launch(ioDispatcher) {
            try {
                acknowledgeReports(versions, viewed)
            } catch (error: CancellationException) {
                throw error
            } catch (_: Exception) {
                mutableConversationState.update {
                    it.copy(errorMessage = "Remote update acknowledgement could not be saved. Please try again.")
                }
            }
        }
    }

    private fun startFollowUpListening(version: Long) {
        if (!canContinueVoiceInteraction(version)) return
        val runtime = voiceRuntime
        if (runtime == null) {
            releaseLocalInput()
            pipelinePresentation.updateLocal(ChatPipelineUiState())
            wakeRuntime?.resume()
            return
        }
        val reservation = reserveLocalInput()
        releaseLocalInput()
        localInputReservation = reservation
        val startListening = { listenForVoiceInput(runtime, version) }
        val wake = wakeRuntime
        if (wake == null) {
            startListening()
        } else {
            wake.pause(startListening)
        }
    }

    private fun listenForVoiceInput(runtime: VoiceRuntime, version: Long) {
        if (!canContinueVoiceInteraction(version)) return
        pipelinePresentation.updateLocal(ChatPipelineUiState(stage = ChatPipelineStage.LISTENING))
        var finished = false
        fun finish(transcript: String?) {
            if (finished || !canContinueVoiceInteraction(version)) return
            finished = true
            val versions = if (transcript == null && runtime.state.value.errorMessage == null) {
                agentLinkResults?.state?.value?.pendingReport(followUpReports.value)?.versions?.toSet()?.minus(spokenVersions)
                    ?.takeIf { it.isNotEmpty() }
            } else null
            val query = if (versions == null) transcript.orEmpty() else {
                com.example.mochi_pet.core.resources.AgentPromptMessage.PENDING_UPDATES_REQUEST.text
                    .replace("{language}", AppLanguage.resolveContentLocale().toLanguageTag())
            }
            submitVoiceTranscript(query, versions)
        }
        runtime.startListening(onFinalTranscript = ::finish, onNoResult = { finish(null) })
    }

    private fun canContinueVoiceInteraction(version: Long): Boolean {
        if (version != interactionVersion) return false
        if (endedVoiceInteractionVersion == version) {
            releaseLocalInput()
            pipelinePresentation.updateLocal(ChatPipelineUiState())
            wakeRuntime?.resume()
            return false
        }
        return true
    }

    private fun cancelAgentInteraction() {
        releaseLocalInput()
        voiceInteraction = false
        spokenVersions.clear()
        activeReport = null
        interactionVersion += 1
        agentJob?.cancel()
        agentJob = null
        if (conversationRuntime == null) mutableConversationState.update { it.copy(isSending = false) }
        pipelinePresentation.updateLocal(ChatPipelineUiState())
    }

    private fun takeLocalInputReservation(): AutoCloseable? =
        localInputReservation.also { localInputReservation = null }

    private fun releaseLocalInput() {
        takeLocalInputReservation()?.close()
    }

    private fun submitVoiceTranscript(transcript: String, reportVersions: Set<AgentLinkResultVersion>?) {
        val reservation = localInputReservation
        try {
            wakeRuntime?.resume()
            if (transcript.isBlank()) pipelinePresentation.updateLocal(ChatPipelineUiState())
            else sendConversation(transcript, voiceInput = true, reportVersions = reportVersions)
        } finally {
            // Successful queue admission owns cleanup; early rejection must release the input slot.
            if (localInputReservation === reservation) releaseLocalInput()
        }
    }

    fun stopVoiceInput() {
        if (activeReport != null) voiceRuntime?.stopSpeaking()
        cancelAgentInteraction()
        voiceRuntime?.stopListening()
        wakeRuntime?.resume()
    }

    fun reportMicrophonePermissionDenied() {
        if (voiceInteraction && pipelineState.value.stage == ChatPipelineStage.LISTENING) stopVoiceInput()
        else releaseLocalInput()
        mutableConversationState.update {
            it.copy(errorMessage = "Microphone permission is required")
        }
    }

    fun enableWakeWord() {
        mutableWakeFeedback.value = null
        wakeRuntime?.enable()
    }

    fun disableWakeWord() {
        wakeRuntime?.disable()
        mutableWakeFeedback.value = null
    }

    fun selectWakeKeyword(keyword: WakeKeyword?) {
        if (wakeRuntime?.state?.value?.keywordOverride == keyword) return
        stopChangedSpeechConnection()
        wakeRuntime?.selectKeyword(keyword)
        mutableWakeFeedback.value = null
    }

    fun reportWakePermissionDenied() {
        wakeRuntime?.disable()
        mutableWakeFeedback.value =
            "Microphone and notification permissions are required"
    }

    private var providerCheckJob: Job? = null
    private val providerAvailable: Boolean
        get() = providerSettingsRepository == null || mutableProviderSettingsState.value.let {
            !it.isLoading && !it.loadFailed && it.summary.isReady
        }

    private fun cancelProviderCheck() {
        val job = providerCheckJob ?: return
        providerCheckJob = null
        if (!job.isActive) return
        job.cancel()
        mutableProviderSettingsState.update { it.copy(isSaving = false, feedback = null) }
    }

    private fun connectProvider(input: com.example.mochi_pet.core.settings.ProviderProfileInput) {
        val repository = providerSettingsRepository ?: return
        if (mutableProviderSettingsState.value.isSaving) return
        mutableProviderSettingsState.update { it.copy(isSaving = true, feedback = null) }
        providerCheckJob = viewModelScope.launch(ioDispatcher) {
            try {
                checkNotNull(providerConnectionCheck) { "Connection verification is unavailable" }.invoke(input.settings)
                kotlinx.coroutines.currentCoroutineContext().ensureActive()
                val profiles = repository.saveProfile(input.copy(useAfterSave = true))
                mutableProviderSettingsState.value = ProviderSettingsUiState(
                    summary = profiles.active?.settings ?: ProviderSettingsSummary(),
                    profiles = profiles, isLoading = false, feedback = "AI connection saved",
                )
            } catch (_: kotlinx.coroutines.TimeoutCancellationException) {
                kotlinx.coroutines.currentCoroutineContext().ensureActive()
                mutableProviderSettingsState.update { it.copy(isSaving = false,
                    feedback = "The AI service timed out. Check your network and provider status.") }
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                kotlinx.coroutines.currentCoroutineContext().ensureActive()
                mutableProviderSettingsState.update { it.copy(isSaving = false,
                    feedback = if (error is IllegalArgumentException) "Invalid provider settings" else conversationErrorMessage(error)) }
            }
        }
    }

    fun handleProviderProfileAction(action: ProviderProfileAction) {
        when (action) {
            is ProviderProfileAction.Connect -> { connectProvider(action.input); return }
            ProviderProfileAction.CancelCheck -> { cancelProviderCheck(); return }
            ProviderProfileAction.Reload -> { loadProviderSettings(); return }
            else -> Unit
        }
        val repository = providerSettingsRepository ?: return
        mutableProviderSettingsState.update {
            it.copy(isSaving = true, feedback = null)
        }

        viewModelScope.launch(ioDispatcher) {
            try {
                val profiles = when (action) {
                    is ProviderProfileAction.Save -> repository.saveProfile(action.input)
                    is ProviderProfileAction.Activate -> repository.activateProfile(action.id)
                    is ProviderProfileAction.Delete -> repository.deleteProfile(action.id)
                }
                mutableProviderSettingsState.value = ProviderSettingsUiState(
                    summary = profiles.active?.settings ?: ProviderSettingsSummary(),
                    profiles = profiles,
                    isLoading = false,
                    feedback = when (action) {
                        is ProviderProfileAction.Save -> "AI connection saved"
                        is ProviderProfileAction.Activate -> "AI connection selected"
                        is ProviderProfileAction.Delete -> "AI connection deleted"
                    },
                )
            } catch (error: IllegalArgumentException) {
                mutableProviderSettingsState.update {
                    it.copy(
                        isSaving = false,
                        feedback = error.message ?: "Invalid provider settings",
                    )
                }
            } catch (error: CancellationException) {
                throw error
            } catch (error: IllegalStateException) {
                mutableProviderSettingsState.update { it.copy(isSaving = false, feedback = error.message) }
            } catch (_: IOException) {
                mutableProviderSettingsState.update { it.copy(isSaving = false, feedback = "AI connections could not be saved.") }
            }
        }
    }

    fun handleSpeechProfileAction(action: SpeechProfileAction) {
        stopVoicePreview()
        voiceCatalogVersion += 1
        voiceCatalogJob?.cancel()
        mutableSpeechVoiceState.value = SpeechVoiceUiState()
        val repository = speechSettingsRepository ?: return
        mutableSpeechSettingsState.update {
            it.copy(isSaving = true, feedback = null)
        }

        viewModelScope.launch(ioDispatcher) {
            try {
                val before = repository.loadProfiles()
                val profiles = when (action) {
                    is SpeechProfileAction.Save -> repository.saveProfile(action.input)
                    is SpeechProfileAction.Activate -> repository.activateProfile(action.id)
                    is SpeechProfileAction.Delete -> repository.deleteProfile(action.id)
                }
                if (before.active.id != profiles.active.id || before.active.settings != profiles.active.settings ||
                    (action is SpeechProfileAction.Save && action.input.id == before.activeId &&
                        listOf(action.input.settings.iFlytekApiKeyReplacement, action.input.settings.iFlytekApiSecretReplacement,
                            action.input.settings.azureApiKeyReplacement, action.input.settings.doubaoApiKeyReplacement)
                            .any { !it.isNullOrBlank() })
                ) stopChangedSpeechConnection()
                mutableSpeechSettingsState.value = SpeechSettingsUiState(
                    summary = profiles.active.settings,
                    profiles = profiles,
                    isLoading = false,
                    feedback = when (action) {
                        is SpeechProfileAction.Save -> "Speech connection saved"
                        is SpeechProfileAction.Activate -> "Speech connection selected"
                        is SpeechProfileAction.Delete -> "Speech connection deleted"
                    },
                )
            } catch (error: CancellationException) {
                throw error
            } catch (_: IOException) {
                mutableSpeechSettingsState.update { it.copy(isSaving = false, feedback = "Speech settings could not be saved") }
            } catch (error: IllegalArgumentException) {
                mutableSpeechSettingsState.update {
                    it.copy(
                        isSaving = false,
                        feedback =
                            error.message ?: "Invalid speech settings",
                    )
                }
            } catch (error: IllegalStateException) {
                mutableSpeechSettingsState.update {
                    it.copy(
                        isSaving = false,
                        feedback =
                            error.message
                                ?: "Speech settings could not be saved",
                    )
                }
            }
        }
    }

    private fun stopChangedSpeechConnection() {
        cancelDictation()
        stopVoicePreview()
        if (voiceInteraction) cancelConversation()
        else {
            voiceRuntime?.stopListening()
            voiceRuntime?.stopSpeaking()
        }
    }

    fun loadSpeechVoices(provider: SpeechProvider, profileId: String? = null) {
        voiceCatalogJob?.cancel()
        val version = ++voiceCatalogVersion
        val previous = mutableSpeechVoiceState.value
        mutableSpeechVoiceState.value = if (previous.provider == provider && previous.profileId == profileId) {
            previous.copy(isLoading = true, catalogError = null)
        } else {
            stopVoicePreview()
            SpeechVoiceUiState(provider = provider, profileId = profileId, isLoading = true)
        }
        voiceCatalogJob = viewModelScope.launch(ioDispatcher) {
            try {
                val runtime = checkNotNull(voiceRuntime) { "Voice catalog is unavailable" }
                val voices = runtime.availableVoices(provider, profileId)
                if (version == voiceCatalogVersion) {
                    mutableSpeechVoiceState.update { it.copy(voices = voices, isLoading = false) }
                }
            } catch (error: CancellationException) {
                throw error
            } catch (_: IOException) {
                voiceCatalogFailed(version, "Unable to load voices. Check the saved connection and try again.")
            } catch (_: IllegalStateException) {
                voiceCatalogFailed(version, "Voice catalog unavailable. Check the saved connection or system speech settings.")
            } catch (_: IllegalArgumentException) {
                voiceCatalogFailed(version, "Voice catalog unavailable. Check the saved connection or system speech settings.")
            } catch (_: GeneralSecurityException) {
                voiceCatalogFailed(version, "Speech synthesis settings are incomplete or invalid.")
            }
        }
    }

    private fun voiceCatalogFailed(version: Long, message: String) {
        if (version == voiceCatalogVersion) {
            mutableSpeechVoiceState.update { it.copy(isLoading = false, catalogError = message) }
        }
    }

    fun previewSpeechVoice(provider: SpeechProvider, voiceId: String, profileId: String? = null) {
        val alreadyPausedForPreview = resumeWakeAfterPreview
        cancelVoicePreview(restoreWake = false)
        val runtime = voiceRuntime
        val summary = if (profileId == null) mutableSpeechSettingsState.value.summary else
            mutableSpeechSettingsState.value.profiles.profiles.firstOrNull { it.id == profileId }?.settings
        val error = when {
            runtime == null -> "Voice preview is unavailable"
            pipelineState.value.isActive || mutableConversationState.value.isSending ->
                "Finish the current voice interaction before previewing"
            summary?.provider != provider || !summary.isReady -> "Save the connection settings first"
            voiceId.length > 256 || voiceId.any(Char::isISOControl) ||
                (provider != SpeechProvider.SYSTEM && voiceId.isNotEmpty() &&
                    !voiceId.matches(Regex("[A-Za-z0-9_:-]{1,100}"))) -> "Speech voice must be a valid provider voice ID"
            else -> null
        }
        if (error != null || runtime == null) {
            restoreWakeAfterPreview()
            mutableSpeechVoiceState.update { it.copy(previewError = error) }
            return
        }
        val version = ++voicePreviewVersion
        mutableSpeechVoiceState.update {
            if (it.provider == provider && it.profileId == profileId) {
                it.copy(previewVoiceId = voiceId, previewError = null, diagnosticCode = null)
            } else SpeechVoiceUiState(provider = provider, profileId = profileId, previewVoiceId = voiceId)
        }
        val speak = {
            if (version == voicePreviewVersion) {
                runtime.speak(
                    if (AppLanguage.resolveContentLocale().language == "zh") {
                        "你好，我是 Mochi，很高兴见到你。"
                    } else {
                        "Hello, I am Mochi. Nice to meet you."
                    },
                    purpose = SpeechPurpose.PREVIEW,
                    previewVoiceId = voiceId,
                    previewProfileId = profileId,
                ) { result ->
                    if (version == voicePreviewVersion) {
                        mutableSpeechVoiceState.update {
                            it.copy(
                                previewVoiceId = null,
                                previewError = if (result == SpeechPlaybackResult.FAILED) {
                                    runtime.state.value.errorMessage ?: "Voice preview failed"
                                } else {
                                    null
                                },
                                diagnosticCode = runtime.state.value.diagnosticCode,
                                previewedIds = if (result == SpeechPlaybackResult.COMPLETED) {
                                    it.previewedIds + voiceId
                                } else {
                                    it.previewedIds
                                },
                            )
                        }
                        restoreWakeAfterPreview()
                    }
                }
            }
        }
        resumeWakeAfterPreview = alreadyPausedForPreview ||
            wakeRuntime?.state?.value?.status in setOf(WakeCaptureStatus.LISTENING, WakeCaptureStatus.STARTING)
        if (resumeWakeAfterPreview) wakeRuntime?.pause(speak) else speak()
    }

    fun stopVoicePreview() {
        cancelVoicePreview(restoreWake = true)
    }

    private fun cancelVoicePreview(restoreWake: Boolean) {
        voicePreviewVersion += 1
        if (mutableSpeechVoiceState.value.previewVoiceId != null) {
            voiceRuntime?.stopSpeaking()
            mutableSpeechVoiceState.update { it.copy(previewVoiceId = null) }
        }
        if (restoreWake) restoreWakeAfterPreview()
    }

    private fun restoreWakeAfterPreview() {
        if (resumeWakeAfterPreview && wakeRuntime?.state?.value?.enabled == true) wakeRuntime.resume()
        resumeWakeAfterPreview = false
    }

    fun createProviderShareLink(selection: ProviderShareSelection) {
        val manager = providerShareManager ?: return
        mutableProviderShareState.value =
            ProviderShareUiState(isWorking = true)
        viewModelScope.launch(ioDispatcher) {
            try {
                mutableProviderShareState.value = ProviderShareUiState(
                    shareLink = manager.createShareLink(selection),
                )
            } catch (error: IllegalStateException) {
                mutableProviderShareState.value = ProviderShareUiState(
                    feedback = error.message
                        ?: "Provider settings cannot be shared",
                )
            } catch (error: IllegalArgumentException) {
                mutableProviderShareState.value = ProviderShareUiState(
                    feedback = error.message
                        ?: "Provider settings cannot be shared",
                )
            }
        }
    }

    fun consumeProviderShareLink() {
        mutableProviderShareState.update { it.copy(shareLink = null) }
    }

    fun stageProviderImport(link: String) {
        mutableProviderShareState.value = ProviderShareUiState(
            pendingImportLink = link,
        )
    }

    fun cancelProviderImport() {
        mutableProviderShareState.value = ProviderShareUiState()
    }

    fun confirmProviderImport() {
        stopVoicePreview()
        voiceCatalogVersion += 1
        voiceCatalogJob?.cancel()
        mutableSpeechVoiceState.value = SpeechVoiceUiState()
        val manager = providerShareManager ?: return
        val link = mutableProviderShareState.value.pendingImportLink ?: return
        mutableProviderShareState.value =
            ProviderShareUiState(isWorking = true)
        viewModelScope.launch(ioDispatcher) {
            try {
                manager.importShareLink(link)
                val provider = providerSettingsRepository?.loadProfiles()
                val speech = speechSettingsRepository?.loadProfiles()
                if (provider != null) {
                    mutableProviderSettingsState.value =
                        ProviderSettingsUiState(
                            summary = provider.active?.settings ?: ProviderSettingsSummary(),
                            profiles = provider,
                            isLoading = false,
                        )
                }
                if (speech != null) {
                    if (speech.active != mutableSpeechSettingsState.value.profiles.active) stopChangedSpeechConnection()
                    mutableSpeechSettingsState.value =
                        SpeechSettingsUiState(
                            summary = speech.active.settings,
                            profiles = speech,
                            isLoading = false,
                        )
                }
                toolCatalogRepository?.loadSummary()?.let { catalog ->
                    mutableToolsState.value = ToolsUiState(
                        catalog = catalog,
                        isLoading = false,
                    )
                    refreshSkillReadiness(catalog)
                }
                mutableProviderShareState.value = ProviderShareUiState(
                    feedback = "Shared Providers imported",
                )
            } catch (error: CancellationException) {
                throw error
            } catch (_: IOException) {
                mutableProviderShareState.value = ProviderShareUiState(
                    feedback = "Provider share link could not be imported",
                )
            } catch (error: IllegalArgumentException) {
                mutableProviderShareState.value = ProviderShareUiState(
                    feedback = error.message
                        ?: "Provider share link could not be imported",
                )
            } catch (error: IllegalStateException) {
                mutableProviderShareState.value = ProviderShareUiState(
                    feedback = error.message
                        ?: "Provider share link could not be imported",
                )
            } catch (error: McpException) {
                mutableProviderShareState.value = ProviderShareUiState(
                    feedback = error.message
                        ?: "Shared MCP Tools could not be connected",
                )
            } catch (error: WebContentException) {
                mutableProviderShareState.value = ProviderShareUiState(
                    feedback = error.message
                        ?: "Shared MCP endpoint is not allowed",
                )
            }
        }
    }

    fun savePersona(
        soul: String,
        user: String,
        agents: String,
    ) {
        val repository = personaRepository ?: return
        mutablePersonaState.update {
            it.copy(isLoading = true, feedback = null)
        }
        viewModelScope.launch(ioDispatcher) {
            try {
                val context = repository.updateAll(
                    PersonaContext(
                        soul = soul,
                        user = user,
                        agents = agents,
                    ),
                )
                mutablePersonaState.value = PersonaUiState(
                    context = context,
                    isLoading = false,
                    feedback = "Persona files saved",
                )
            } catch (error: IllegalArgumentException) {
                mutablePersonaState.update {
                    it.copy(
                        isLoading = false,
                        feedback = error.message ?: "Persona update failed",
                    )
                }
            } catch (error: IOException) {
                mutablePersonaState.update {
                    it.copy(
                        isLoading = false,
                        feedback = error.message ?: "Persona update failed",
                    )
                }
            }
        }
    }

    fun setChatMuted(muted: Boolean) {
        if (mutableAgentSettingsState.value.let { it.isLoading || it.isSavingChatMute }) return
        val repository = agentSettingsRepository ?: run {
            mutableConversationState.update { it.copy(errorMessage = "Chat speech settings are unavailable") }
            return
        }
        mutableAgentSettingsState.update {
            it.copy(settings = it.settings.copy(chatMuted = muted), isSavingChatMute = true)
        }
        if (muted && mutableSurface.value == MochiSurface.Conversation) {
            if (assistanceAudio.value == AssistanceAudio.PROMPT) stopAssistanceAudio()
            replyPlaybackVersion++
            voiceRuntime?.stopSpeaking()
            if (pipelineState.value.stage == ChatPipelineStage.SPEAKING) {
                pipelinePresentation.updateLocal(ChatPipelineUiState())
            }
        }
        viewModelScope.launch(ioDispatcher) {
            try {
                repository.setChatMuted(muted)
            } catch (_: IOException) {
                mutableConversationState.update {
                    it.copy(errorMessage = "Could not save chat speech settings. This choice applies only to this session.")
                }
            } finally {
                mutableAgentSettingsState.update { it.copy(isSavingChatMute = false) }
            }
        }
    }

    fun setRecentConversationTurns(turns: Int) {
        val repository = agentSettingsRepository ?: return
        viewModelScope.launch(ioDispatcher) {
            try {
                val settings = repository.setRecentConversationTurns(turns)
                mutableAgentSettingsState.update {
                    it.copy(
                        settings = it.settings.copy(recentConversationTurns = settings.recentConversationTurns),
                        isLoading = false,
                        feedback = "Agent context settings saved",
                    )
                }
                loadPersistedConversation(settings.recentConversationTurns)
            } catch (error: IllegalArgumentException) {
                mutableAgentSettingsState.update {
                    it.copy(
                        isLoading = false,
                        feedback = error.message,
                    )
                }
            } catch (error: IOException) {
                mutableAgentSettingsState.update {
                    it.copy(
                        isLoading = false,
                        feedback = "Could not save Agent context settings",
                    )
                }
            }
        }
    }

    fun setFocusStandby(
        enabled: Boolean,
        delaySeconds: Int,
    ) {
        val repository = agentSettingsRepository ?: return
        viewModelScope.launch(ioDispatcher) {
            try {
                val settings = repository.setFocusStandby(
                    enabled = enabled,
                    delaySeconds = delaySeconds,
                )
                mutableAgentSettingsState.update {
                    it.copy(
                        settings = it.settings.copy(
                            focusStandbyEnabled = settings.focusStandbyEnabled,
                            focusStandbyDelaySeconds = settings.focusStandbyDelaySeconds,
                        ),
                        isLoading = false,
                        feedback = "Fullscreen standby settings saved",
                    )
                }
            } catch (error: IllegalArgumentException) {
                mutableAgentSettingsState.update {
                    it.copy(
                        isLoading = false,
                        feedback = error.message,
                    )
                }
            } catch (error: IOException) {
                mutableAgentSettingsState.update {
                    it.copy(
                        isLoading = false,
                        feedback = "Could not save fullscreen standby settings",
                    )
                }
            }
        }
    }

    fun setAppearance(appearance: com.example.mochi_pet.core.settings.AppAppearance) {
        val state = mutableAgentSettingsState.value
        if (state.isLoading || state.isSavingAppearance || state.settings.appearance == appearance) return
        val repository = agentSettingsRepository ?: run {
            mutableAgentSettingsState.update { it.copy(feedback = "Appearance settings are unavailable") }
            return
        }
        val previous = state.settings.appearance
        mutableAgentSettingsState.update {
            it.copy(settings = it.settings.copy(appearance = appearance), isSavingAppearance = true, feedback = null)
        }
        viewModelScope.launch(ioDispatcher) {
            try {
                repository.setAppearance(appearance)
            } catch (_: IOException) {
                mutableAgentSettingsState.update {
                    it.copy(settings = it.settings.copy(appearance = previous),
                        feedback = "Could not save appearance. The previous choice was restored.")
                }
            } finally {
                mutableAgentSettingsState.update { it.copy(isSavingAppearance = false) }
            }
        }
    }

    fun completePermissionSetup() {
        val repository = agentSettingsRepository ?: return
        viewModelScope.launch(ioDispatcher) {
            try {
                repository.completePermissionSetup()
                mutableAgentSettingsState.update { it.copy(settings = it.settings.copy(permissionSetupCompleted = true)) }
            } catch (_: IOException) {
                mutableAgentSettingsState.update { it.copy(feedback = "Could not save permission setup.") }
            }
        }
    }

    fun setTaskOverlayEnabled(enabled: Boolean) {
        val state = mutableAgentSettingsState.value
        if (state.isLoading || state.isSavingTaskOverlay || state.settings.taskOverlayEnabled == enabled) return
        val repository = agentSettingsRepository ?: return
        mutableAgentSettingsState.update { it.copy(isSavingTaskOverlay = true, feedback = null) }
        viewModelScope.launch(ioDispatcher) {
            try {
                repository.setTaskOverlayEnabled(enabled)
                mutableAgentSettingsState.update { it.copy(settings = it.settings.copy(taskOverlayEnabled = enabled)) }
            } catch (_: IOException) {
                mutableAgentSettingsState.update { it.copy(feedback = "Could not save background task overlay settings.") }
            } finally {
                mutableAgentSettingsState.update { it.copy(isSavingTaskOverlay = false) }
            }
        }
    }

    fun searchSkills(query: String) {
        val client = skillMarketClient ?: return
        val normalized = query.trim()
        if (normalized.isEmpty()) {
            return
        }
        mutableSkillsState.update {
            it.copy(isSearching = true, feedback = null)
        }
        viewModelScope.launch(ioDispatcher) {
            try {
                val results = client.search(normalized)
                mutableSkillsState.update {
                    it.copy(
                        searchResults = results,
                        isSearching = false,
                        marketHeading = "Search results",
                    )
                }
            } catch (error: SkillMarketException) {
                showSkillError(error, "Skill search failed")
            }
        }
    }

    fun loadPopularSkills() {
        val client = skillMarketClient ?: return
        if (
            mutableSkillsState.value.searchResults.isNotEmpty() ||
            mutableSkillsState.value.isSearching
        ) {
            return
        }
        mutableSkillsState.update {
            it.copy(isSearching = true, feedback = null)
        }
        viewModelScope.launch(ioDispatcher) {
            try {
                val results = client.popular()
                mutableSkillsState.update {
                    it.copy(
                        searchResults = results,
                        isSearching = false,
                        marketHeading = "Trending today",
                    )
                }
            } catch (error: SkillMarketException) {
                showSkillError(error, "Popular skills could not be loaded")
            }
        }
    }

    fun previewSkill(summary: MarketSkillSummary) {
        val client = skillMarketClient ?: return
        mutableSkillsState.update {
            it.copy(isLoading = true, feedback = "Loading ${summary.name}...")
        }
        viewModelScope.launch(ioDispatcher) {
            try {
                val preview = client.download(summary)
                mutableSkillsState.update {
                    it.copy(
                        preview = preview,
                        isLoading = false,
                        feedback = null,
                    )
                }
            } catch (error: SkillMarketException) {
                showSkillError(error, "Skill preview failed")
            }
        }
    }

    fun clearSkillPreview() {
        mutableSkillsState.update { it.copy(preview = null) }
    }

    fun installSkill(summary: MarketSkillSummary) {
        val repository = skillRepository ?: return
        val client = skillMarketClient ?: return
        mutableSkillsState.update {
            it.copy(isLoading = true, feedback = "Installing ${summary.name}...")
        }
        viewModelScope.launch(ioDispatcher) {
            try {
                repository.install(client.download(summary))
                refreshSkills("Installed ${summary.name}; enable it when ready")
            } catch (error: SkillMarketException) {
                showSkillError(error, "Skill installation failed")
            } catch (error: IllegalArgumentException) {
                showSkillError(error, "Skill installation failed")
            } catch (error: SQLiteException) {
                showSkillError(error, "Skill installation failed")
            }
        }
    }

    fun updateSkillContent(
        id: String,
        content: String,
    ) {
        val repository = skillRepository ?: return
        viewModelScope.launch(ioDispatcher) {
            try {
                repository.updateContent(id, content)
                refreshSkills("Local skill changes saved")
            } catch (error: IllegalArgumentException) {
                showSkillError(error, "Skill update failed")
            } catch (error: SQLiteException) {
                showSkillError(error, "Skill update failed")
            } catch (error: IOException) {
                showSkillError(error, "Skill update failed")
            }
        }
    }

    fun setSkillEnabled(
        id: String,
        enabled: Boolean,
    ) {
        val repository = skillRepository ?: return
        viewModelScope.launch(ioDispatcher) {
            try {
                if (enabled) {
                    val skill = repository.listSkills()
                        .firstOrNull { it.id == id }
                        ?: throw IllegalArgumentException(
                            "Skill was not found",
                        )
                    val catalog = toolCatalogRepository?.loadSummary()
                        ?: ToolCatalogSummary()
                    val readiness = catalog.skillReadiness(
                        skill,
                    )
                    require(readiness.isReady) {
                        readiness.declarationError ?: (
                            if (readiness.anyToolRequirements.isNotEmpty()) "Enable at least one Tool in: "
                            else "Enable required Tool groups first: "
                        ) + readiness.missingRequirements.sorted().joinToString()
                    }
                    mutableToolsState.value = ToolsUiState(
                        catalog = catalog,
                        isLoading = false,
                    )
                }
                repository.setEnabled(id, enabled)
                refreshSkills(if (enabled) "Skill enabled" else "Skill disabled")
            } catch (error: IllegalArgumentException) {
                showSkillError(error, "Skill update failed")
            } catch (error: SQLiteException) {
                showSkillError(error, "Skill update failed")
            }
        }
    }

    fun deleteSkill(id: String) {
        val repository = skillRepository ?: return
        viewModelScope.launch(ioDispatcher) {
            try {
                repository.delete(id)
                refreshSkills("Skill removed")
            } catch (error: IllegalArgumentException) {
                showSkillError(error, "Skill removal failed")
            } catch (error: SQLiteException) {
                showSkillError(error, "Skill removal failed")
            }
        }
    }

    fun checkSkillUpdates() {
        val repository = skillRepository ?: return
        val client = skillMarketClient ?: return
        mutableSkillsState.update {
            it.copy(isLoading = true, feedback = "Checking for updates...")
        }
        viewModelScope.launch(ioDispatcher) {
            try {
                repository.listSkills()
                    .filter { it.origin == SkillOrigin.MARKET }
                    .forEach { skill ->
                        val upstream = client.downloadInstalled(skill)
                        repository.markChecked(skill.id, upstream.digest)
                    }
                refreshSkills("Update check complete")
            } catch (error: SkillMarketException) {
                showSkillError(error, "Update check failed")
            } catch (error: SQLiteException) {
                showSkillError(error, "Update check failed")
            }
        }
    }

    fun applySkillUpdate(id: String) {
        val repository = skillRepository ?: return
        val client = skillMarketClient ?: return
        viewModelScope.launch(ioDispatcher) {
            try {
                val skill = repository.listSkills()
                    .firstOrNull { it.id == id }
                    ?: throw IllegalArgumentException("Market skill not found")
                repository.applyUpstream(client.downloadInstalled(skill))
                refreshSkills("Skill updated from skills.sh")
            } catch (error: SkillMarketException) {
                showSkillError(error, "Skill update failed")
            } catch (error: IllegalArgumentException) {
                showSkillError(error, "Skill update failed")
            } catch (error: SQLiteException) {
                showSkillError(error, "Skill update failed")
            }
        }
    }

    fun setBuiltInToolEnabled(
        name: String,
        enabled: Boolean,
    ) {
        updateTools {
            requireRepository().setBuiltInEnabled(name, enabled)
        }
    }

    fun beginNotionAuthorization() {
        val repository = toolCatalogRepository ?: return
        mutableToolsState.update {
            it.copy(isLoading = true, feedback = "Preparing Notion authorization...")
        }
        viewModelScope.launch(ioDispatcher) {
            runCatching {
                repository.beginNotionAuthorization()
            }.onSuccess { url ->
                mutableToolsState.update {
                    it.copy(
                        isLoading = false,
                        feedback = "Complete authorization in Notion",
                        authorizationUrl = url,
                    )
                }
            }.onFailure(::showToolError)
        }
    }

    fun handleFeishuAction(action: FeishuUiAction) {
        when (action) {
            FeishuUiAction.OpenConsole, FeishuUiAction.OpenGuide -> mutableToolsState.update {
                it.copy(authorizationUrl = if (action == FeishuUiAction.OpenConsole) {
                    com.example.mochi_pet.core.tools.FEISHU_CONSOLE_URL
                } else com.example.mochi_pet.core.tools.FEISHU_SETUP_URL)
            }
            FeishuUiAction.Cancel -> {
                feishuAuthorizationJob?.cancel()
                mutableToolsState.update {
                    it.copy(authorizationUrl = null, feedback = "Feishu authorization cancelled.")
                }
            }
            FeishuUiAction.Disconnect -> {
                feishuAuthorizationJob?.cancel()
                updateTools("Feishu disconnected") { requireRepository().disconnectFeishu() }
            }
            is FeishuUiAction.Connect -> {
                if (feishuAuthorizationJob?.isActive == true) return
                mutableToolsState.update {
                    it.copy(isLoading = true, awaitingFeishuAuthorization = true,
                        feedback = "Preparing Feishu authorization...")
                }
                feishuAuthorizationJob = viewModelScope.launch(ioDispatcher) {
                    try {
                        val credentials = com.example.mochi_pet.core.tools.FeishuAppCredentials(
                            action.appId, action.appSecret,
                        )
                        val catalog = requireRepository().authorizeFeishu(credentials) { url ->
                            mutableToolsState.update {
                                it.copy(authorizationUrl = url,
                                    feedback = "Authorize in the browser on this phone, then return to Mochi.")
                            }
                        }
                        mutableToolsState.update {
                            it.copy(catalog = catalog, feedback = "Feishu document tools connected")
                        }
                        refreshSkillReadiness(catalog)
                    } catch (_: kotlinx.coroutines.TimeoutCancellationException) {
                        showToolError(IllegalStateException(com.example.mochi_pet.core.tools.FEISHU_TIMEOUT))
                    } catch (error: CancellationException) {
                        throw error
                    } catch (error: com.example.mochi_pet.core.mcp.McpException) {
                        showToolError(error)
                    } catch (error: IOException) {
                        showToolError(IllegalStateException(com.example.mochi_pet.core.tools.FEISHU_NETWORK_ERROR))
                    } catch (error: IllegalArgumentException) {
                        showToolError(error)
                    } catch (error: IllegalStateException) {
                        showToolError(error)
                    } finally {
                        mutableToolsState.update {
                            it.copy(isLoading = false, awaitingFeishuAuthorization = false, authorizationUrl = null)
                        }
                    }
                }
            }
        }
    }

    fun consumeToolAuthorizationUrl() {
        mutableToolsState.update { it.copy(authorizationUrl = null) }
    }

    fun completeNotionAuthorization(callbackUri: String) {
        updateTools("Notion knowledge tools connected") {
            requireRepository().completeNotionAuthorization(callbackUri)
        }
    }

    fun disconnectNotion() {
        updateTools("Notion disconnected") {
            requireRepository().disconnectNotion()
        }
    }

    fun handleDingTalkAction(action: DingTalkUiAction) {
        when (action) {
            DingTalkUiAction.DismissConnectionError -> mutableToolsState.update {
                it.copy(showDingTalkConnectionError = false)
            }
            DingTalkUiAction.OpenGuide -> mutableToolsState.update {
                it.copy(authorizationUrl = com.example.mochi_pet.core.mcp.DINGTALK_SETUP_URL)
            }
            DingTalkUiAction.Cancel -> {
                dingTalkConnectionJob?.cancel()
                mutableToolsState.update {
                    it.copy(isLoading = false, connectingDingTalk = false, authorizationUrl = null, feedback = "DingTalk connection cancelled.")
                }
            }
            DingTalkUiAction.Disconnect -> {
                dingTalkConnectionJob?.cancel()
                mutableToolsState.update {
                    it.copy(connectingDingTalk = false, authorizationUrl = null,
                        dingTalkConnectionError = null, showDingTalkConnectionError = false)
                }
                updateTools("DingTalk disconnected") { requireRepository().disconnectDingTalk() }
            }
            DingTalkUiAction.Connect -> {
                dingTalkConnectionJob?.cancel()
                mutableToolsState.update {
                    it.copy(isLoading = true, connectingDingTalk = true, feedback = null,
                        dingTalkConnectionError = null, showDingTalkConnectionError = false)
                }
                dingTalkConnectionJob = viewModelScope.launch(ioDispatcher) {
                    try {
                        val catalog = requireRepository().connectDingTalk { url ->
                            mutableToolsState.update { it.copy(authorizationUrl = url) }
                        }
                        mutableToolsState.update {
                            it.copy(catalog = catalog, feedback = "DingTalk connected. Review Tools and enable its Skill separately.")
                        }
                        refreshSkillReadiness(catalog)
                    } catch (cancelled: CancellationException) {
                        throw cancelled
                    } catch (error: com.example.mochi_pet.core.mcp.McpException) {
                        showDingTalkConnectionError(error)
                    } catch (error: IllegalArgumentException) {
                        showDingTalkConnectionError(error)
                    } catch (error: IllegalStateException) {
                        showDingTalkConnectionError(error)
                    } catch (_: java.io.IOException) {
                        showDingTalkConnectionError(IllegalStateException("DingTalk configuration could not be saved."))
                    } finally {
                        if (currentCoroutineContext().isActive) {
                            mutableToolsState.update { it.copy(isLoading = false, connectingDingTalk = false, authorizationUrl = null) }
                        }
                    }
                }
            }
        }
    }

    private suspend fun showDingTalkConnectionError(error: Throwable) {
        currentCoroutineContext().ensureActive()
        val message = error.message ?: "Tool configuration failed"
        mutableToolsState.update {
            it.copy(isLoading = false, feedback = null,
                dingTalkConnectionError = message, showDingTalkConnectionError = true)
        }
    }

    fun openTencentDocsTokenPage() {
        mutableToolsState.update {
            it.copy(
                feedback = "Copy your personal Tencent Docs MCP token",
                authorizationUrl = TENCENT_DOCS_TOKEN_URL,
            )
        }
    }

    fun configureTencentDocs(token: String) {
        updateTools("Tencent Docs knowledge tools connected") {
            requireRepository().configureTencentDocs(token)
        }
    }

    fun disconnectTencentDocs() {
        updateTools("Tencent Docs disconnected") {
            requireRepository().disconnectTencentDocs()
        }
    }

    fun openAmapConsole() {
        mutableToolsState.update {
            it.copy(
                feedback = "Create an Amap Web Service Key",
                authorizationUrl = AMAP_CONSOLE_URL,
            )
        }
    }

    fun configureAmap(
        webServiceKey: String,
        securityKey: String,
    ) {
        updateTools(
            "Amap connected. Travel Planning and Merchant Discovery are ready.",
        ) {
            requireRepository().configureAmap(
                webServiceKey = webServiceKey,
                securityKey = securityKey,
            )
        }
    }

    fun disconnectAmap() {
        updateTools("Amap disconnected") {
            requireRepository().disconnectAmap()
        }
    }

    fun setAmapEnabled(enabled: Boolean) {
        updateTools {
            requireRepository().setAmapEnabled(enabled)
        }
    }

    fun setAgentBrowserEnabled(enabled: Boolean) {
        updateTools {
            requireRepository().setAgentBrowserEnabled(enabled)
        }
    }

    fun setMediaEnabled(enabled: Boolean) {
        updateTools {
            requireRepository().setMediaEnabled(enabled)
        }
    }

    fun setAppControlEnabled(enabled: Boolean) {
        updateTools { requireRepository().setAppControlEnabled(enabled) }
    }

    fun setMediaAppPackages(packages: Set<String>) {
        updateTools { requireRepository().setMediaAppPackages(packages) }
    }

    fun openExtension(target: ExtensionActivityTarget) {
        mutableToolsState.update { it.copy(extensionActivityTarget = target) }
    }

    fun downloadExtension(extension: ExtensionApk) {
        cancelExtensionDownload()
        val version = extensionDownloadVersion
        val source = mutableSurface.value
        mutableToolsState.update {
            it.copy(isDownloadingApk = true, authorizationUrl = null, feedback = "Finding the APK download...")
        }
        extensionDownloadJob = viewModelScope.launch(mainDispatcher) {
            try {
                val download = extensionDownload(extension)
                if (version == extensionDownloadVersion && mutableSurface.value == source) {
                    mutableToolsState.update {
                        it.copy(
                            authorizationUrl = download.url,
                            feedback = if (download.prerelease) "Opening pre-release APK download. Android will ask before installation."
                            else "Opening APK download. Android will ask before installation.",
                        )
                    }
                }
            } catch (_: IOException) {
                if (version == extensionDownloadVersion) mutableToolsState.update {
                    it.copy(feedback = "APK download is unavailable. Check your connection and try again.")
                }
            } finally {
                if (version == extensionDownloadVersion) mutableToolsState.update {
                    it.copy(isDownloadingApk = false)
                }
            }
        }
    }

    private fun cancelExtensionDownload() {
        extensionDownloadVersion++
        extensionDownloadJob?.cancel()
        extensionDownloadJob = null
        if (mutableToolsState.value.isDownloadingApk) {
            mutableToolsState.update { it.copy(isDownloadingApk = false, feedback = null) }
        }
    }

    fun onTermuxAction(action: TermuxUiAction) {
        if (action == TermuxUiAction.Tasks) {
            showTermuxTasks.value = true
            return
        }
        if (action == TermuxUiAction.EnableWithSkill) {
            pendingExtensionSetup.value = ExtensionSetupKind.TERMUX
            return
        }
        when (action) {
            TermuxUiAction.Install -> downloadExtension(ExtensionApk.TERMUX)
            TermuxUiAction.Configure -> {
                val summary = mutableToolsState.value.catalog.termux
                val pkg = summary.configurationPackage
                val activity = summary.configurationActivity
                if (pkg == null || activity == null) {
                    mutableToolsState.update { it.copy(feedback = "Termux extension is unavailable") }
                } else {
                    openExtension(ExtensionActivityTarget(pkg, activity))
                }
            }
            TermuxUiAction.CloseTasks -> showTermuxTasks.value = false
            else -> updateTools {
                val repository = requireRepository()
                when (action) {
                    TermuxUiAction.Disconnect -> repository.disconnectTermux()
                    is TermuxUiAction.Enable -> repository.setTermuxEnabled(action.enabled)
                    is TermuxUiAction.EnableTool -> repository.setTermuxToolEnabled(action.name, action.enabled)
                    else -> error("Unexpected Termux action.")
                }
            }
        }
    }

    fun onWorkBuddyAction(action: WorkBuddyAction) {
        when (action) {
            WorkBuddyAction.INSTALL -> downloadExtension(ExtensionApk.WORKBUDDY)
            WorkBuddyAction.CONNECT -> {
                val summary = mutableToolsState.value.catalog.workBuddy
                val pkg = summary.configurationPackage ?: return
                val activity = summary.configurationActivity ?: return
                openExtension(ExtensionActivityTarget(pkg, activity))
            }
            WorkBuddyAction.ENABLE -> pendingExtensionSetup.value = ExtensionSetupKind.WORKBUDDY
            WorkBuddyAction.DISABLE -> updateTools { requireRepository().setWorkBuddyEnabled(false) }
            WorkBuddyAction.ENABLE_FILES -> updateTools { requireRepository().setWorkBuddyFilesEnabled(true) }
            WorkBuddyAction.DISABLE_FILES -> updateTools { requireRepository().setWorkBuddyFilesEnabled(false) }
            WorkBuddyAction.DISCONNECT -> updateTools { requireRepository().disconnectWorkBuddy() }
        }
    }

    fun onHomeAssistantAction(action: HomeAssistantUiAction) {
        when (action) {
            HomeAssistantUiAction.Install -> downloadExtension(ExtensionApk.HOMEASSISTANT)
            HomeAssistantUiAction.Configure -> {
                val summary = mutableToolsState.value.catalog.homeAssistant
                val pkg = summary.configurationPackage
                val activity = summary.configurationActivity
                if (pkg == null || activity == null) {
                    mutableToolsState.update { it.copy(feedback = "Home Assistant extension is unavailable") }
                } else openExtension(ExtensionActivityTarget(pkg, activity))
            }
            else -> updateTools {
                val repository = requireRepository()
                when (action) {
                    HomeAssistantUiAction.Disconnect -> repository.disconnectHomeAssistant()
                    is HomeAssistantUiAction.Enable -> repository.setHomeAssistantEnabled(action.enabled)
                    is HomeAssistantUiAction.EnableTool -> repository.setHomeAssistantToolEnabled(action.name, action.enabled)
                }
            }
        }
    }

    fun onWebdavAction(action: WebdavUiAction) {
        when (action) {
            WebdavUiAction.Install -> downloadExtension(ExtensionApk.WEBDAV)
            WebdavUiAction.EnableWithSkill -> pendingExtensionSetup.value = ExtensionSetupKind.WEBDAV
            WebdavUiAction.Configure -> {
                val summary = mutableToolsState.value.catalog.webdav
                val pkg = summary.configurationPackage
                val activity = summary.configurationActivity
                if (pkg == null || activity == null) {
                    mutableToolsState.update { it.copy(feedback = "WebDAV extension is unavailable") }
                } else openExtension(ExtensionActivityTarget(pkg, activity))
            }
            else -> updateTools {
                val repository = requireRepository()
                when (action) {
                    WebdavUiAction.Disconnect -> repository.disconnectWebdav()
                    is WebdavUiAction.Enable -> repository.setWebdavEnabled(action.enabled)
                    is WebdavUiAction.EnableTool -> repository.setWebdavToolEnabled(action.name, action.enabled)
                }
            }
        }
    }

    fun configureMijiaExtension() {
        val mijia = mutableToolsState.value.catalog.mijia
        val packageName = mijia.configurationPackage
        val activity = mijia.configurationActivity
        if (packageName == null || activity == null) {
            mutableToolsState.update {
                it.copy(feedback = "The Mi Home extension is unavailable")
            }
            return
        }
        openExtension(ExtensionActivityTarget(packageName, activity))
    }

    fun consumeExtensionActivityTarget() {
        mutableToolsState.update {
            it.copy(extensionActivityTarget = null)
        }
    }

    fun refreshTools() {
        loadTools()
    }

    fun completeExtensionSetup(packageName: String?, accepted: Boolean) {
        if (packageName == com.example.mochi_extension.HeadsetContract.PACKAGE) return
        val kind = ExtensionSetupKind.fromPackage(packageName)
        updateTools {
            requireRepository().loadSummary().also { catalog ->
                if (accepted && kind != null && kind.connected(catalog) && !kind.enabled(catalog)) {
                    pendingExtensionSetup.value = kind
                }
            }
        }
    }

    fun dismissExtensionSetup() {
        pendingExtensionSetup.value = null
    }

    fun enableConfiguredExtension() {
        val kind = pendingExtensionSetup.value ?: return
        pendingExtensionSetup.value = null
        updateTools {
            val repository = requireRepository()
            val catalog = repository.loadSummary()
            check(kind.connected(catalog)) { "Connection is unavailable. Reconnect before enabling tools." }
            val skills = requireNotNull(skillRepository) { "Skill repository is unavailable" }
            val skill = skills.listSkills().first { it.id == kind.skillId }
            val available = when (kind) {
                ExtensionSetupKind.TERMUX -> catalog.termux.tools.map { it.name }.toSet()
                ExtensionSetupKind.MIJIA -> catalog.mijia.tools.map { it.name }.toSet()
                ExtensionSetupKind.WEBDAV -> catalog.webdav.tools.map { it.name }.toSet()
                ExtensionSetupKind.AGENTLINK -> com.example.mochi_pet.core.agentlink.AGENTLINK_TOOLS
                ExtensionSetupKind.WORKBUDDY -> catalog.workBuddy.tools.map { it.name }.toSet()
            }
            val required = when (kind) {
                ExtensionSetupKind.AGENTLINK -> com.example.mochi_pet.core.agentlink.AGENTLINK_TOOLS
                ExtensionSetupKind.WORKBUDDY -> setOf("workbuddy_chat")
                else -> skill.requiredToolNames
            }
            check(available.containsAll(required)) { "Required Skill tools are unavailable." }
            for (name in required) {
                when (kind) {
                    ExtensionSetupKind.TERMUX -> repository.setTermuxToolEnabled(name, true)
                    ExtensionSetupKind.MIJIA -> repository.setMijiaToolEnabled(name, true)
                    ExtensionSetupKind.WEBDAV -> repository.setWebdavToolEnabled(name, true)
                    ExtensionSetupKind.AGENTLINK -> requireNotNull(agentLinkClient).setToolEnabled(name, true)
                    ExtensionSetupKind.WORKBUDDY -> Unit
                }
            }
            when (kind) {
                ExtensionSetupKind.TERMUX -> repository.setTermuxEnabled(true)
                ExtensionSetupKind.MIJIA -> repository.setMijiaEnabled(true)
                ExtensionSetupKind.WEBDAV -> repository.setWebdavEnabled(true)
                ExtensionSetupKind.AGENTLINK -> requireNotNull(agentLinkClient).setEnabled(true)
                ExtensionSetupKind.WORKBUDDY -> repository.setWorkBuddyEnabled(true)
            }
            skills.setEnabled(kind.skillId, true)
            refreshSkills()
            repository.loadSummary()
        }
    }

    fun onAgentLinkAction(action: AgentLinkUiAction) {
        if (action == AgentLinkUiAction.Install) {
            downloadExtension(ExtensionApk.AGENTLINK)
            return
        }
        if (action == AgentLinkUiAction.SetupGuide) {
            mutableToolsState.update {
                it.copy(authorizationUrl = "https://github.com/gongpx20069/android-agent-link#readme")
            }
            return
        }
        val client = agentLinkClient ?: return
        updateTools {
            when (action) {
                AgentLinkUiAction.Install, AgentLinkUiAction.SetupGuide -> error("External guidance was already handled.")
                AgentLinkUiAction.Connect -> {
                    val request = client.beginAuthorization()
                    mutableToolsState.update { it.copy(agentLinkActivityRequest = request) }
                }
                AgentLinkUiAction.Manager -> mutableToolsState.update {
                    it.copy(agentLinkActivityRequest = AgentLinkActivityRequest(
                        requestId = java.util.UUID.randomUUID().toString(), authorize = false,
                    ))
                }
                AgentLinkUiAction.Refresh -> Unit
                AgentLinkUiAction.Revoke -> client.revoke()
                is AgentLinkUiAction.Enable -> client.setEnabled(action.enabled)
                is AgentLinkUiAction.EnableTool -> client.setToolEnabled(action.name, action.enabled)
                is AgentLinkUiAction.OpenChat -> {
                    val results = agentLinkResults?.state?.value?.tasks.orEmpty().filter {
                        it.machineId == action.link.machineId && it.chatId == action.link.chatId
                    }
                    require(mutableToolsState.value.catalog.agentLink.links.any {
                        it.machineId == action.link.machineId && it.chatId == action.link.chatId
                    } || results.isNotEmpty())
                    agentLinkResults?.acknowledge(results.mapNotNull { task ->
                        task.receipt?.let { AgentLinkResultVersion(task.key, it.revision) }
                    }, viewed = true, announced = false)
                    mutableToolsState.update {
                        it.copy(agentLinkActivityRequest = AgentLinkActivityRequest(
                            requestId = java.util.UUID.randomUUID().toString(),
                            chat = action.link, authorize = false,
                        ))
                    }
                }
            }
            requireRepository().loadSummary()
        }
    }

    fun consumeAgentLinkActivityRequest() {
        mutableToolsState.update { it.copy(agentLinkActivityRequest = null) }
    }

    fun completeAgentLinkAuthorization(result: AgentLinkAuthorizationResult) {
        updateTools {
            agentLinkClient?.completeAuthorization(result.requestId, result.version, result.accepted)
            requireRepository().loadSummary().also { catalog ->
                val kind = ExtensionSetupKind.AGENTLINK
                if (result.accepted && kind.connected(catalog) && !kind.enabled(catalog)) {
                    pendingExtensionSetup.value = kind
                }
            }
        }
    }

    fun setMijiaEnabled(enabled: Boolean) {
        updateTools {
            requireRepository().setMijiaEnabled(enabled)
        }
    }

    fun setMijiaToolEnabled(
        name: String,
        enabled: Boolean,
    ) {
        updateTools {
            requireRepository().setMijiaToolEnabled(name, enabled)
        }
    }

    fun disconnectMijia() {
        updateTools("Mi Home disconnected") {
            requireRepository().disconnectMijia()
        }
    }

    fun dismissCameraSnapshot() {
        mutableCameraSnapshot.value = null
        mutableSurface.value = MochiSurface.Face
    }

    fun addManualMcpServer(input: ManualMcpServerInput) {
        updateTools("MCP server added; choose tools to enable") {
            requireRepository().addManualServer(input)
        }
    }

    suspend fun changeRestApi(change: RestApiChange) =
        withContext(ioDispatcher) {
            val catalog = requireRepository().changeRestApi(change)
            mutableToolsState.update { it.copy(catalog = catalog, feedback = "REST API configuration saved") }
            refreshSkillReadiness(catalog)
        }

    suspend fun testRestApi(
        input: RestConnectionInput,
        tool: RestToolDefinition,
        arguments: kotlinx.serialization.json.JsonObject,
    ): RestTestResult = withContext(ioDispatcher) {
        requireRepository().testRestApi(input, tool, arguments)
    }

    fun removeManualMcpServer(id: String) {
        updateTools("MCP server removed") {
            requireRepository().removeManualServer(id)
        }
    }

    fun setMcpServerEnabled(
        id: String,
        enabled: Boolean,
    ) {
        updateTools {
            requireRepository().setServerEnabled(id, enabled)
        }
    }

    fun setMcpToolEnabled(
        serverId: String,
        remoteName: String,
        enabled: Boolean,
    ) {
        updateTools {
            requireRepository().setMcpToolEnabled(
                serverId = serverId,
                remoteName = remoteName,
                enabled = enabled,
            )
        }
    }

    private fun loadProviderSettings() {
        val repository = providerSettingsRepository
        if (repository == null) {
            mutableProviderSettingsState.update { it.copy(isLoading = false) }
            return
        }

        mutableProviderSettingsState.update { it.copy(isLoading = true, loadFailed = false, feedback = null) }
        viewModelScope.launch(ioDispatcher) {
            try {
                val profiles = repository.loadProfiles()
                mutableProviderSettingsState.value = ProviderSettingsUiState(
                    summary = profiles.active?.settings ?: ProviderSettingsSummary(),
                    profiles = profiles,
                    isLoading = false,
                )
            } catch (error: CancellationException) {
                throw error
            } catch (_: IllegalArgumentException) {
                mutableProviderSettingsState.update {
                    it.copy(isLoading = false, loadFailed = true, feedback = "AI connections could not be loaded. Stored settings have not been replaced.")
                }
            } catch (_: IllegalStateException) {
                mutableProviderSettingsState.update {
                    it.copy(isLoading = false, loadFailed = true, feedback = "AI connections could not be loaded. Stored settings have not been replaced.")
                }
            } catch (_: IOException) {
                mutableProviderSettingsState.update {
                    it.copy(isLoading = false, loadFailed = true, feedback = "AI connections could not be loaded. Stored settings have not been replaced.")
                }
            }
        }
    }

    private fun loadSpeechSettings() {
        val repository = speechSettingsRepository
        if (repository == null) {
            mutableSpeechSettingsState.update { it.copy(isLoading = false) }
            return
        }
        viewModelScope.launch(ioDispatcher) {
            try {
                val profiles = repository.loadProfiles()
                mutableSpeechSettingsState.value = SpeechSettingsUiState(
                    summary = profiles.active.settings, profiles = profiles, isLoading = false,
                )
            } catch (error: CancellationException) {
                throw error
            } catch (_: IllegalStateException) {
                mutableSpeechSettingsState.update { it.copy(isLoading = false, loadFailed = true, feedback = "Speech connections could not be loaded. Stored settings have not been replaced.") }
            } catch (_: IOException) {
                mutableSpeechSettingsState.update { it.copy(isLoading = false, loadFailed = true, feedback = "Speech connections could not be loaded. Stored settings have not been replaced.") }
            }
        }
    }

    private fun loadAgentContext() {
        val settingsRepository = agentSettingsRepository
        if (settingsRepository == null) {
            mutableAgentSettingsState.value =
                AgentSettingsUiState(isLoading = false)
            val repository = personaRepository
            if (repository == null) {
                mutablePersonaState.value = PersonaUiState(isLoading = false)
            } else {
                viewModelScope.launch(ioDispatcher) {
                    loadPersona(repository)
                }
            }
            return
        }
        viewModelScope.launch(ioDispatcher) {
            val (settings, settingsFeedback) = try {
                settingsRepository.load() to null
            } catch (error: IOException) {
                AgentSettings() to
                    "Could not load Agent settings; using defaults"
            }
            withContext(mainDispatcher) {
                val companion = savedStateHandle.get<Boolean>("mochi_companion") ?: settings.companionMode
                executionHost?.setCompanionMode(companion)
                savedStateHandle["mochi_companion"] = companion
                if (navigationVersion == 0L) {
                    mutableSurface.value = if (companion) MochiSurface.Face else MochiSurface.Conversation
                    mutableConversationState.update {
                        it.copy(quickEntry = !companion && !it.isSending &&
                            !pipelineState.value.isActive && it.dictation == DictationPhase.IDLE)
                    }
                }
                mutableAgentSettingsState.value = AgentSettingsUiState(
                    settings = settings.copy(companionMode = companion),
                    isLoading = false,
                    feedback = settingsFeedback,
                )
            }
            loadPersistedConversation(settings.recentConversationTurns)
            personaRepository?.let { repository ->
                loadPersona(repository)
            } ?: run {
                mutablePersonaState.value =
                    PersonaUiState(isLoading = false)
            }
        }
    }

    private suspend fun loadPersistedConversation(turns: Int) {
        if (conversationRuntime != null) return
        val memoryRepository = agentMemoryRepository ?: return
        val context = try {
            memoryRepository.loadContext(
                query = "",
                recentTurns = turns,
            )
        } catch (error: SQLiteException) {
            mutableConversationState.update {
                it.copy(
                    errorMessage =
                        "Could not load persisted conversation history",
                )
            }
            return
        }
        val messages = context.recentConversation.map { message ->
            ConversationMessage(
                id = UUID.randomUUID().toString(),
                role = if (message.role == "assistant") {
                    ConversationRole.ASSISTANT
                } else {
                    ConversationRole.USER
                },
                text = message.content,
                sentAt = message.createdAt,
                sourceRunId = message.sourceRunId,
                imageId = message.imageId,
                fileId = message.fileId,
            )
        }
        mutableConversationState.update {
            if (it.isSending) it else it.copy(messages = messages)
        }
    }

    private suspend fun loadPersona(repository: PersonaRepository) {
        mutablePersonaState.value = try {
            PersonaUiState(
                context = repository.load(),
                isLoading = false,
            )
        } catch (error: IOException) {
            PersonaUiState(
                isLoading = false,
                feedback = "Could not load persona files",
            )
        }
    }

    private suspend fun persistSuccessfulTurn(
        userText: String,
        assistantText: String,
    ): String? {
        val repository = agentMemoryRepository ?: return null
        return try {
            repository.saveTurn(
                userText = userText,
                assistantText = assistantText,
            )
            null
        } catch (error: SQLiteException) {
            "Reply succeeded, but conversation memory was not saved"
        }
    }

    private fun loadSkills() {
        val repository = skillRepository
        if (repository == null) {
            mutableSkillsState.value = SkillsUiState(isLoading = false)
            return
        }

        viewModelScope.launch(ioDispatcher) {
            refreshSkills()
        }
    }

    private fun loadTools() {
        val repository = toolCatalogRepository
        if (repository == null) {
            mutableToolsState.value = ToolsUiState(isLoading = false)
            return
        }
        mutableToolsState.update {
            it.copy(
                isLoading = true,
                catalog = it.catalog.copy(agentLink = it.catalog.agentLink.copy(
                    connected = false, status = "stale",
                )),
            )
        }
        viewModelScope.launch(ioDispatcher) {
            runCatching { repository.loadSummary() }
                .onSuccess { catalog ->
                    mutableToolsState.update {
                        it.copy(catalog = catalog, isLoading = false)
                    }
                    refreshSkillReadiness(catalog)
                }
                .onFailure(::showToolError)
        }
    }

    private fun observeExtensionAttachments() {
        val client = extensionClient ?: return
        viewModelScope.launch {
            client.attachmentEvents.collect { attachment ->
                runCatching {
                    withContext(ioDispatcher) {
                        val bitmap = BitmapFactory.decodeByteArray(
                            attachment.bytes,
                            0,
                            attachment.bytes.size,
                        ) ?: throw IllegalStateException(
                            "Camera event image could not be decoded.",
                        )
                        if (
                            bitmap.width !=
                            attachment.descriptor.widthPixels ||
                            bitmap.height !=
                            attachment.descriptor.heightPixels
                        ) {
                            bitmap.recycle()
                            throw IllegalStateException(
                                "Camera event image dimensions are invalid.",
                            )
                        }
                        val metadata = AgentToolJson.format
                            .parseToJsonElement(
                                attachment.descriptor.metadataJson,
                            ).jsonObject
                        CameraSnapshotUiState(
                            bitmap = bitmap,
                            readyForModel = attachment.readyForModel,
                            cameraName = metadata.stringValue("camera_name")
                                ?: "Mi Home camera",
                            home = metadata.stringValue("home"),
                            room = metadata.stringValue("room"),
                            eventType = metadata.stringValue("event_type"),
                            capturedAt = metadata.stringValue("captured_at"),
                        )
                    }
                }.onSuccess { snapshot ->
                    mutableCameraSnapshot.value = snapshot
                    mutableSurface.value = MochiSurface.Card
                }.onFailure { error ->
                    mutableConversationState.update {
                        it.copy(
                            errorMessage = error.message
                                ?: "Camera event image could not be opened.",
                        )
                    }
                }
            }
        }
    }

    private fun updateTools(
        successFeedback: String? = null,
        operation: suspend () -> ToolCatalogSummary,
    ) {
        mutableToolsState.update {
            it.copy(
                isLoading = true,
                feedback = null,
                catalog = it.catalog.copy(agentLink = it.catalog.agentLink.copy(
                    connected = false, status = "stale",
                )),
            )
        }
        viewModelScope.launch(ioDispatcher) {
            runCatching { operation() }
                .onSuccess { catalog ->
                    mutableToolsState.update {
                        it.copy(
                            catalog = catalog, isLoading = false, feedback = successFeedback,
                        )
                    }
                    refreshSkillReadiness(catalog)
                }
                .onFailure(::showToolError)
        }
    }

    private fun requireRepository(): ToolCatalogRepository =
        toolCatalogRepository
            ?: throw IllegalStateException("Tool catalog is unavailable")

    private fun showToolError(error: Throwable) {
        mutableToolsState.update {
            it.copy(
                isLoading = false,
                feedback = error.message ?: "Tool configuration failed",
            )
        }
    }

    private suspend fun refreshSkills(feedback: String? = null) {
        val repository = skillRepository ?: return
        try {
            val skills = repository.listSkills()
            val catalog = mutableToolsState.value.catalog
            mutableSkillsState.update {
                it.copy(
                    skills = skills,
                    readinessById = skills.associate { skill ->
                        skill.id to catalog.skillReadiness(
                            skill,
                        )
                    },
                    isLoading = false,
                    feedback = feedback,
                )
            }
        } catch (error: SQLiteException) {
            showSkillError(error, "Could not load Skills")
        }
    }

    private fun refreshSkillReadiness(catalog: ToolCatalogSummary) {
        mutableSkillsState.update { state ->
            state.copy(
                readinessById = state.skills.associate { skill ->
                    skill.id to catalog.skillReadiness(
                        skill,
                    )
                },
            )
        }
    }

    private fun showSkillError(
        error: Throwable,
        fallback: String,
    ) {
        mutableSkillsState.update {
            it.copy(
                isLoading = false,
                isSearching = false,
                feedback = error.message ?: fallback,
            )
        }
    }

    private fun load(target: MochiSurface) {
        val version = ++loadVersion
        when (target) {
            MochiSurface.Face,
            MochiSurface.DateTime,
            MochiSurface.Card,
            MochiSurface.Settings,
            MochiSurface.Lab,
            MochiSurface.Skills,
            MochiSurface.Tools,
            MochiSurface.Channels,
            -> {
                mutablePlannerState.value = PlannerSurfaceState()
                return
            }
            MochiSurface.Conversation -> {
                mutablePlannerState.value = PlannerSurfaceState()
                viewModelScope.launch(ioDispatcher) {
                    loadPersistedConversation(
                        mutableAgentSettingsState.value.settings
                            .recentConversationTurns,
                    )
                }
                return
            }
            MochiSurface.Weather -> {
                mutablePlannerState.value = PlannerSurfaceState()
                loadWeather()
                return
            }
            MochiSurface.Today, is MochiSurface.CalendarDay, is MochiSurface.CalendarMonth ->
                mutablePlannerState.update { it.copy(isLoading = true, errorMessage = null) }
            else -> mutablePlannerState.value = PlannerSurfaceState(
                isLoading = true,
                date = target.selectedDate(),
            )
        }

        viewModelScope.launch(ioDispatcher) {
            runCatching {
                loadPlannerState(target)
            }.onSuccess { state ->
                if (version == loadVersion && target == mutableSurface.value) {
                    mutablePlannerState.value = state.copy(highlightIds = plannerHighlights)
                }
            }.onFailure { error ->
                if (version == loadVersion && target == mutableSurface.value) {
                    showError(error)
                }
            }
        }
    }

    private suspend fun loadPlannerState(target: MochiSurface): PlannerSurfaceState =
        when (target) {
            MochiSurface.Today -> loadAgenda(LocalDate.now(clock))
            is MochiSurface.CalendarDay -> loadAgenda(target.date)
            is MochiSurface.CalendarMonth -> {
                loadAgenda(LocalDate.now(clock).takeIf { YearMonth.from(it) == target.month } ?: target.month.atDay(1))
            }
            is MochiSurface.Todo -> {
                val todos = if (target.date == null) {
                    plannerStore.listTodosByStatus(
                        target.status ?: TodoStatus.ACTIVE,
                    )
                } else {
                    plannerStore.listTodosForDate(target.date)
                }
                PlannerSurfaceState(
                    date = target.date,
                    todos = todos,
                )
            }
            else -> PlannerSurfaceState()
        }

    private fun loadWeather() {
        val repository = weatherRepository
        if (repository == null) {
            mutableWeatherState.value = WeatherUiState(
                errorMessage = "Weather runtime is unavailable",
            )
            return
        }
        mutableWeatherState.update {
            it.copy(isLoading = true, errorMessage = null)
        }
        viewModelScope.launch(ioDispatcher) {
            try {
                showWeather(repository.currentWeather())
            } catch (error: DeviceLocationException) {
                showWeatherError(error.message)
            } catch (error: WeatherException) {
                showWeatherError(error.message)
            }
        }
    }

    private fun showWeatherError(message: String?) {
        mutableWeatherState.value = WeatherUiState(
            errorMessage = message ?: "Could not load weather",
        )
    }

    private fun showWeather(weather: CurrentWeather) {
        mutableWeatherState.value = WeatherUiState(weather = weather)
    }

    private fun completeCardTodo(
        cardId: String,
        todoId: String,
    ) {
        viewModelScope.launch(ioDispatcher) {
            runCatching {
                plannerStore.completeTodo(todoId)
            }.onSuccess {
                updateCard(cardId) { card ->
                    val remainingItems = card.items.filterNot {
                        it.id == todoId
                    }
                    card.copy(
                        hero = if (
                            card.items.firstOrNull()?.id == todoId
                        ) {
                            remainingItems.firstOrNull()?.title
                        } else {
                            card.hero
                        },
                        items = remainingItems,
                        actions = card.actions.filterNot {
                            it.type == CardActionType.COMPLETE_TODO &&
                                it.targetId == todoId
                        },
                    )
                }
                load(mutableSurface.value)
            }.onFailure { error ->
                mutableConversationState.update {
                    it.copy(
                        errorMessage =
                            error.message ?: "Could not complete todo",
                    )
                }
            }
        }
    }

    private fun dismissCard(cardId: String) {
        if (mutableHomeCard.value?.id == cardId) {
            mutableHomeCard.value = null
            if (mutableSurface.value == MochiSurface.Card) {
                navigate(MochiNavigationIntent.ShowFace)
            }
        }
        updateCard(cardId) { null }
    }

    private fun updateCard(
        cardId: String,
        transform: (CardPresentation) -> CardPresentation?,
    ) {
        mutableHomeCard.update { card ->
            if (card?.id == cardId) transform(card) else card
        }
        mutableConversationState.update { state ->
            state.copy(
                messages = state.messages.map { message ->
                    if (message.card?.id == cardId) {
                        message.copy(card = transform(message.card))
                    } else {
                        message
                    }
                },
            )
        }
    }

    private fun AgentReply.presentationReply(
        weather: CurrentWeather?,
    ): String =
        when (uiDirective?.surface) {
            "date_time" -> currentDateTimeSpokenSummary()
            "weather" -> weather?.spokenSummary() ?: reply
            else -> reply
        }

    private fun currentDateTimeSpokenSummary(): String {
        val now = ZonedDateTime.now(clock)
        return if (
            AppLanguage.resolveContentLocale().language ==
            Locale.CHINESE.language
        ) {
            "现在是${now.hour}点${now.minute}分，今天是" +
                "${now.year}年${now.monthValue}月${now.dayOfMonth}日。"
        } else {
            "It is ${
                now.format(
                    DateTimeFormatter.ofPattern(
                        "h:mm a 'on' EEEE, MMMM d",
                        Locale.ENGLISH,
                    ),
                )
            }."
        }
    }

    private fun CurrentWeather.spokenSummary(): String =
        if (
            AppLanguage.resolveContentLocale().language ==
            Locale.CHINESE.language
        ) {
            "现在天气${weatherConditionChinese()}，温度" +
                "${temperatureC.roundToInt()}度，体感温度" +
                "${apparentTemperatureC.roundToInt()}度，湿度" +
                "${humidityPercent}%。"
        } else {
            "It is $condition and ${temperatureC.roundToInt()} degrees. " +
                "It feels like ${apparentTemperatureC.roundToInt()} degrees, " +
                "with $humidityPercent percent humidity."
        }

    private fun CurrentWeather.weatherConditionChinese(): String =
        when (weatherCode) {
            0 -> "晴朗"
            1 -> "大致晴朗"
            2 -> "局部多云"
            3 -> "阴天"
            45, 48 -> "有雾"
            51, 53, 55, 56, 57 -> "有毛毛雨"
            61, 63, 65, 66, 67 -> "有雨"
            71, 73, 75, 77 -> "有雪"
            80, 81, 82 -> "有阵雨"
            85, 86 -> "有阵雪"
            95, 96, 99 -> "有雷暴"
            else -> "多变"
        }

    private suspend fun loadAgenda(selected: LocalDate): PlannerSurfaceState {
        val month = YearMonth.from(selected)
        val start = month.atDay(1).with(java.time.temporal.TemporalAdjusters.previousOrSame(java.time.DayOfWeek.MONDAY))
        val end = month.atEndOfMonth().with(java.time.temporal.TemporalAdjusters.nextOrSame(java.time.DayOfWeek.SUNDAY)).plusDays(1)
        val zone = clock.zone
        val dates = mutableSetOf<LocalDate>()
        plannerStore.listCalendarEvents(start.atStartOfDay(zone).toInstant(), end.atStartOfDay(zone).toInstant()).forEach { event ->
            var day = maxOf(start, event.startAt.atZone(zone).toLocalDate())
            val last = minOf(end.minusDays(1), (event.endAt?.minusNanos(1) ?: event.startAt).atZone(zone).toLocalDate())
            while (day <= last) { dates += day; day = day.plusDays(1) }
        }
        plannerStore.listTodosInRange(start, end).mapNotNullTo(dates) { it.scheduledDate }
        val taskDates = agentScheduleStore?.markedDates(start, end, zone).orEmpty()
        return loadDay(selected).copy(userDates = dates, taskDates = taskDates, occupiedDates = dates + taskDates)
    }

    private suspend fun loadDay(date: LocalDate): PlannerSurfaceState {
        val range = dayRange(date, clock.zone)
        return coroutineScope {
            val events = async(ioDispatcher) {
                plannerStore.listCalendarEvents(range.start, range.end)
            }
            val todos = async(ioDispatcher) {
                plannerStore.listAgendaTodos(date, LocalDate.now(clock))
            }
            val schedules = async(ioDispatcher) {
                agentScheduleStore?.agenda(date, clock.zone).orEmpty()
            }
            val allSchedules = async(ioDispatcher) { agentScheduleStore?.list().orEmpty() }
            val taskDays = schedules.await()
            PlannerSurfaceState(
                date = date,
                events = events.await(),
                todos = todos.await(),
                schedules = taskDays.mapNotNull { it.plan },
                taskDays = taskDays,
                allSchedules = allSchedules.await(),
            )
        }
    }

    private fun showError(error: Throwable) {
        mutablePlannerState.value = mutablePlannerState.value.copy(
            isLoading = false,
            errorMessage = error.message ?: "Planner operation failed",
        )
    }

    private fun MochiSurface.selectedDate(): LocalDate? =
        when (this) {
            MochiSurface.Today -> LocalDate.now(clock)
            is MochiSurface.CalendarDay -> date
            is MochiSurface.Todo -> date
            else -> null
        }

    override fun onCleared() {
        companionVisible = false
        visibleAssistanceId?.let(::hideAssistance)
        releaseLocalInput()
        cancelDictation()
        wakeRuntime?.setCaptureAllowed(false)
        cancelExtensionDownload()
        closeManualBrowser()
        stopVoicePreview()
        voiceCatalogJob?.cancel()
        interactionVersion += 1
        agentJob?.cancel()
        mutableCameraSnapshot.value = null
        voiceRuntime?.stopListening()
        voiceRuntime?.stopSpeaking()
        wakeRuntime?.resume()
        super.onCleared()
    }

    companion object {
        private const val AGENT_LOG_TAG = "MochiAgent"
        private val AGENT_LOGGER = Logger.getLogger(AGENT_LOG_TAG)
        private const val TENCENT_DOCS_TOKEN_URL =
            "https://docs.qq.com/open/auth/mcp.html"

        fun factory(
            application: MochiApplication,
            voiceRuntime: VoiceRuntime,
            wakeRuntime: WakeRuntime,
        ): ViewModelProvider.Factory =
            viewModelFactory {
                initializer {
                    val connectionCheckClient by lazy { com.example.mochi_pet.core.agent.llm.OkHttpOpenAiChatClient() }
                    MochiHomeViewModel(
                        plannerStore = application.plannerStore,
                        agentScheduleStore = application.agentScheduleStore,
                        agentScheduleController =
                            application.agentScheduleController,
                        userReminderController = application.userReminderController,
                        providerSettingsRepository =
                            application.providerSettingsRepository,
                        providerRuns = application.providerRuns,
                        speechSettingsRepository =
                            application.speechSettingsRepository,
                        providerShareManager =
                            application.providerShareManager,
                        agentSettingsRepository =
                            application.agentSettingsRepository,
                        personaRepository = application.personaRepository,
                        agentMemoryRepository =
                            application.agentMemoryRepository,
                        agentRunnerBuilder = { sink, observer, onWeatherLoaded ->
                            application.createAgentRunner(
                                sink = sink,
                                observer = observer,
                                onWeatherLoaded = onWeatherLoaded,
                                includeBrowser = true,
                            )
                        },
                        voiceRuntime = voiceRuntime,
                        wakeRuntime = wakeRuntime,
                        executionHost = application.executionHost,
                        conversationRuntime = application.conversationRuntime,
                        chatImages = application.chatImages,
                        chatFiles = application.chatFiles,
                        cameraRuntime = application.cameraRuntime,
                        providerConnectionCheck = { checkProviderConnection(it, connectionCheckClient) },
                        skillRepository = application.skillRepository,
                        skillMarketClient = application.skillMarketClient,
                        toolCatalogRepository =
                            application.toolCatalogRepository,
                        extensionClient = application.extensionClient,
                        extensionDownload = { extension ->
                            application.appUpdateClient.extensionDownload(
                                extension, android.content.res.Resources.getSystem().configuration.locales[0],
                            )
                        },
                        agentLinkClient = application.agentLinkClient,
                        agentLinkResults = application.agentLinkResults,
                        followUpReports = application.followUpReports,
                        acknowledgeReports = application::acknowledgeReports,
                        contextManagementProvider = { application.contextManagement },
                        termuxRuntime = application.termuxRuntime,
                        agentBrowserRuntime = application.agentBrowserRuntime,
                        browserCredentialVault = application.browserCredentialVault,
                        weatherRepository = application.weatherRepository,
                        locationPermissionGate =
                            application.locationPermissionGate,
                        savedStateHandle = createSavedStateHandle(),
                    )
                }
            }

    }
}

internal fun conversationPipelineState(
    active: String,
    progress: com.example.mochi_pet.platform.channels.ConversationProgress?,
): ChatPipelineUiState = progress?.takeIf { it.taskId == active }?.let {
    ChatPipelineUiState(it.stage.toUiStage(), it.detail)
} ?: ChatPipelineUiState(ChatPipelineStage.SKILLING)

internal fun AgentPipelineStage.toUiStage(): ChatPipelineStage =
    when (this) {
        AgentPipelineStage.SKILLING -> ChatPipelineStage.SKILLING
        AgentPipelineStage.THINKING -> ChatPipelineStage.THINKING
        AgentPipelineStage.SUBAGENT -> ChatPipelineStage.SUBAGENT
        AgentPipelineStage.TOOL -> ChatPipelineStage.TOOL
        AgentPipelineStage.SUMMARY -> ChatPipelineStage.SUMMARY
        AgentPipelineStage.COMPACTING -> ChatPipelineStage.COMPACTING
    }

private fun kotlinx.serialization.json.JsonObject.stringValue(
    name: String,
): String? =
    this[name]?.jsonPrimitive?.contentOrNull
