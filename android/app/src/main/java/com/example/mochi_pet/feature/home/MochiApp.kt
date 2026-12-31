package com.example.mochi_pet.feature.home

import com.example.mochi_ui.mochiColor
import com.example.mochi_pet.core.extensions.ExtensionActivityTarget
import com.example.mochi_pet.core.update.ExtensionApk
import android.Manifest
import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.ComponentName
import android.content.Intent
import android.content.res.Configuration
import android.content.res.Resources
import android.content.pm.PackageManager
import android.os.Build
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.example.mochi_pet.core.diagnostics.RepairTarget
import androidx.core.content.ContextCompat
import androidx.core.net.toUri
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import com.example.mochi_pet.MochiApplication
import com.example.mochi_pet.feature.lab.LabScreen
import com.example.mochi_pet.core.update.AppUpdate
import com.example.mochi_pet.core.model.MochiSurface
import com.example.mochi_pet.core.model.isHomePresentation
import com.example.mochi_pet.core.navigation.MochiNavigationIntent
import com.example.mochi_pet.core.presentation.CardAction
import com.example.mochi_pet.core.presentation.CardActionType
import com.example.mochi_pet.core.presentation.CardPresentation
import com.example.mochi_pet.core.settings.AppLanguage
import com.example.mochi_pet.core.settings.ProviderShareSelection
import com.example.mochi_pet.core.settings.SpeechProvider
import com.example.mochi_pet.core.skills.MarketSkillSummary
import com.example.mochi_pet.core.tools.ManualMcpServerInput
import com.example.mochi_pet.core.agentlink.AgentLinkActivityRequest
import com.example.mochi_pet.core.agentlink.AgentLinkAuthorizationResult
import com.example.mochi_pet.core.agentlink.AgentLinkUiAction
import com.example.mochi_pet.core.browser.AssistanceMode
import com.example.mochi_pet.core.voice.VoiceInputTrigger
import com.example.mochi_pet.core.voice.VoiceRuntimeState
import com.example.mochi_pet.core.wake.WakeCaptureStatus
import com.example.mochi_pet.core.wake.WakeKeyword
import com.example.mochi_pet.core.wake.WakeRuntime
import com.example.mochi_pet.core.wake.WakeRuntimeState
import com.example.mochi_pet.core.web.PublicWebUrlPolicy
import com.example.mochi_pet.core.web.WebContentException
import com.example.mochi_pet.platform.browser.AgentBrowserUiState
import com.example.mochi_extension.MochiExtensionProtocol
import java.time.LocalDate
import java.time.YearMonth
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private data class AddTodoRequest(
    val scheduledDate: LocalDate?,
)

@Composable
fun MochiApp(
    viewModel: MochiHomeViewModel,
    wakeRuntime: WakeRuntime,
    voiceTriggers: Flow<VoiceInputTrigger>,
    oauthCallbacks: Flow<String>,
    providerShareCallbacks: Flow<String>,
    agentLinkResults: Flow<AgentLinkAuthorizationResult>,
    launchAgentLink: (AgentLinkActivityRequest) -> Unit,
    plannerDates: Flow<com.example.mochi_pet.core.model.PlannerDestination> = kotlinx.coroutines.flow.emptyFlow(),
    appVisibility: Flow<Boolean> = kotlinx.coroutines.flow.emptyFlow(),
    conversationRequests: Flow<Unit> = kotlinx.coroutines.flow.emptyFlow(),
) {
    val context = LocalContext.current
    val application = context.applicationContext as MochiApplication
    val coroutineScope = rememberCoroutineScope()
    val setupSettings by viewModel.agentSettingsState.collectAsStateWithLifecycle()
    val setupTools by viewModel.toolsState.collectAsStateWithLifecycle()
    var showPermissionSetup by rememberSaveable { mutableStateOf<Boolean?>(null) }
    val permissions = remember(setupSettings.settings, setupTools.catalog) {
        setupPermissions(setupSettings.settings, setupTools.catalog)
    }
    LaunchedEffect(setupSettings.isLoading, setupTools.isLoading, setupSettings.settings.permissionSetupCompleted, permissions) {
        if (showPermissionSetup == null && !setupSettings.isLoading && !setupTools.isLoading) {
            showPermissionSetup = shouldOfferPermissionSetup(setupSettings.settings, permissions) {
                setupPermissionGranted(context, it)
            }
        }
    }
    val permissionSetupBlocked by rememberUpdatedState(showPermissionSetup != false)
    val conversationState by viewModel.conversationState.collectAsStateWithLifecycle()
    LaunchedEffect(conversationRequests) {
        conversationRequests.collect {
            viewModel.navigate(MochiNavigationIntent.ShowConversation)
            viewModel.showConversationHistory()
        }
    }
    val journal: com.example.mochi_pet.feature.journal.JournalViewModel = viewModel(factory = remember(application) {
        viewModelFactory { initializer {
            com.example.mochi_pet.feature.journal.JournalViewModel(application.journalRepository, application.journalController)
        } }
    })
    LaunchedEffect(plannerDates) {
        plannerDates.collect(viewModel::openPlannerDestination)
    }
    val taskCenter: TaskCenterViewModel = viewModel(factory = remember(application) {
        viewModelFactory { initializer { TaskCenterViewModel(application) } }
    })
    val taskCenterState by taskCenter.state.collectAsStateWithLifecycle()
    val agentTasks by taskCenter.agentTasks.collectAsStateWithLifecycle()
    LifecycleResumeEffect(taskCenterState.visible, taskCenterState.diagnosticsPage) {
        val polling = coroutineScope.launch {
            if (taskCenterState.visible && !taskCenterState.diagnosticsPage) {
                while (true) {
                    delay(5_000)
                    taskCenter.refresh(includeRemote = false)
                }
            }
        }
        onPauseOrDispose { polling.cancel() }
    }
    val termuxTasks by viewModel.termuxTasks.collectAsStateWithLifecycle()
    val showTermuxTasks by viewModel.showTermuxTasks.collectAsStateWithLifecycle()
    LifecycleResumeEffect(Unit) {
        viewModel.refreshTools()
        journal.refresh()
        onPauseOrDispose { }
    }
    LaunchedEffect(agentLinkResults) {
        agentLinkResults.collect(viewModel::completeAgentLinkAuthorization)
    }
    var pendingVoiceTrigger by remember {
        mutableStateOf(VoiceInputTrigger.DIRECT)
    }
    val permissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission(),
    ) { granted ->
        if (granted) {
            viewModel.startVoiceInput(
                acknowledgeWake =
                    pendingVoiceTrigger == VoiceInputTrigger.WAKE_WORD,
            )
        } else {
            viewModel.reportMicrophonePermissionDenied()
        }
        pendingVoiceTrigger = VoiceInputTrigger.DIRECT
    }
    val dictationPermissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission(),
    ) { granted ->
        if (granted) {
            Toast.makeText(context, localizeUiText("Microphone ready. Hold again to dictate."), Toast.LENGTH_SHORT).show()
        } else viewModel.reportMicrophonePermissionDenied()
    }
    val wakePermissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions(),
    ) { grants ->
        if (grants.values.all { it }) {
            viewModel.enableWakeWord()
        } else {
            viewModel.reportWakePermissionDenied()
        }
    }
    val locationPermissionRequest by
        viewModel.locationPermissionRequest.collectAsStateWithLifecycle()
    val locationPermissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions(),
    ) { grants ->
        viewModel.resolveLocationPermission(
            grants[Manifest.permission.ACCESS_COARSE_LOCATION] == true ||
                grants[Manifest.permission.ACCESS_FINE_LOCATION] == true,
        )
    }
    val plannerResult by viewModel.plannerResults.collectAsStateWithLifecycle()
    plannerResult?.let {
        ScheduleResultsSheet(it, viewModel.plannerActions, viewModel::dismissPlannerResults)
    }
    val startVoice = { trigger: VoiceInputTrigger ->
        val provider = viewModel.providerSettingsState.value
        if (permissionSetupBlocked) {
            Unit
        } else if (viewModel.assistanceRequest.value != null) {
            viewModel.startVoiceInput(acknowledgeWake = trigger == VoiceInputTrigger.WAKE_WORD)
        } else if (provider.isLoading || provider.loadFailed || !provider.summary.isReady) {
            viewModel.startVoiceInput()
        } else if (
            ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.RECORD_AUDIO,
            ) == PackageManager.PERMISSION_GRANTED
        ) {
            viewModel.startVoiceInput(
                acknowledgeWake = trigger == VoiceInputTrigger.WAKE_WORD,
            )
        } else {
            pendingVoiceTrigger = trigger
            permissionLauncher.launch(Manifest.permission.RECORD_AUDIO)
        }
    }
    val enableWake = {
        val permissions = buildList {
            add(Manifest.permission.RECORD_AUDIO)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                add(Manifest.permission.POST_NOTIFICATIONS)
            }
        }
        if (
            permissions.all {
                ContextCompat.checkSelfPermission(context, it) ==
                    PackageManager.PERMISSION_GRANTED
            }
        ) {
            viewModel.enableWakeWord()
        } else {
            wakePermissionLauncher.launch(permissions.toTypedArray())
        }
    }

    LaunchedEffect(showTermuxTasks) {
        if (showTermuxTasks) {
            viewModel.onTermuxAction(TermuxUiAction.CloseTasks)
            taskCenter.open()
        }
    }
    if (taskCenterState.visible) {
        TaskCenterDialog(
            onViewRemoteResult = taskCenter::viewRemoteResult,
            onReplyWatch = taskCenter::manageReplyWatch,
            state = taskCenterState, agents = agentTasks, termux = termuxTasks,
            onClose = taskCenter::close, onPage = taskCenter::showDiagnostics,
            onRefresh = { taskCenter.refresh() }, onCheck = taskCenter::checkConfiguration,
            onCancelCheck = taskCenter::cancelChecks,
            onTelemetryQuery = taskCenter::refreshTelemetry,
            onClearTelemetry = taskCenter::clearTelemetry,
            onStopAgent = taskCenter::stopAgent, onStopSchedule = taskCenter::stopSchedule,
            onRunSchedule = taskCenter::runSchedule, onScheduleEnabled = taskCenter::setScheduleEnabled,
            onTermux = taskCenter::termuxAction,
            onChat = { link ->
                taskCenter.close()
                viewModel.onAgentLinkAction(AgentLinkUiAction.OpenChat(link))
            },
            onConversation = {
                taskCenter.close()
                viewModel.navigate(MochiNavigationIntent.ShowConversation)
            },
            onPlanner = {
                taskCenter.close()
                viewModel.navigate(MochiNavigationIntent.ShowToday)
            },
            onRepair = { target ->
                taskCenter.close()
                viewModel.navigate(MochiNavigationIntent.ShowSettings)
                when (target) {
                    RepairTarget.MODEL -> viewModel.openSettingsPart(SettingsPart.AI)
                    RepairTarget.SPEECH -> viewModel.openSettingsPart(SettingsPart.SPEECH)
                    RepairTarget.PERMISSIONS -> context.startActivity(Intent(
                        android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                        "package:${context.packageName}".toUri(),
                    ))
                }
            },
        )
    }

    PermissionAwareVoiceTriggers(voiceTriggers, showPermissionSetup, startVoice)
    LaunchedEffect(oauthCallbacks) {
        oauthCallbacks.collect(viewModel::completeNotionAuthorization)
    }
    LaunchedEffect(providerShareCallbacks) {
        providerShareCallbacks.collect(viewModel::stageProviderImport)
    }
    LaunchedEffect(locationPermissionRequest, permissionSetupBlocked) {
        if (locationPermissionRequest && !permissionSetupBlocked) {
            locationPermissionLauncher.launch(
                arrayOf(
                    Manifest.permission.ACCESS_COARSE_LOCATION,
                    Manifest.permission.ACCESS_FINE_LOCATION,
                ),
            )
        }
    }

    MochiAppContent(
        permissionSetupActive = permissionSetupBlocked,
        viewModel = viewModel,
        appVisibility = appVisibility,
        journal = journal,
        taskCenter = taskCenter,
        wakeRuntime = wakeRuntime,
        onStartDictation = {
            if (ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) {
                viewModel.startDictation()
            } else dictationPermissionLauncher.launch(Manifest.permission.RECORD_AUDIO)
        },
        onEnableWake = enableWake,
        launchAgentLink = launchAgentLink,
    )
    if (showPermissionSetup == true) {
        PermissionSetupDialog(permissions, onDismiss = {
            showPermissionSetup = false
            viewModel.completePermissionSetup()
        })
    }
    BrowserExperience(viewModel)
}

@Composable
private fun MochiAppContent(
    permissionSetupActive: Boolean,
    appVisibility: Flow<Boolean>,
    viewModel: MochiHomeViewModel,
    journal: com.example.mochi_pet.feature.journal.JournalViewModel,
    taskCenter: TaskCenterViewModel,
    wakeRuntime: WakeRuntime,
    onStartDictation: () -> Unit,
    onEnableWake: () -> Unit,
    launchAgentLink: (AgentLinkActivityRequest) -> Unit,
) {
    val surface by viewModel.surface.collectAsStateWithLifecycle()
    var expandLab by rememberSaveable(surface) { mutableStateOf(false) }
    val labFullscreen = surface == MochiSurface.Lab && expandLab
    BackHandler(enabled = surface.isPlanner(), onBack = viewModel::openMochi)
    BackHandler(enabled = labFullscreen) { expandLab = false }
    val plannerToday by journal.today.collectAsStateWithLifecycle()
    val journalSettingsState by journal.settings.collectAsStateWithLifecycle()
    LaunchedEffect(plannerToday) {
        if (surface == MochiSurface.Today) viewModel.navigate(MochiNavigationIntent.ShowToday)
    }
    val journalDates by remember(surface, journal, plannerToday) {
        val month = when (surface) {
            MochiSurface.Today -> YearMonth.from(plannerToday)
            is MochiSurface.CalendarDay -> YearMonth.from((surface as MochiSurface.CalendarDay).date)
            is MochiSurface.CalendarMonth -> (surface as MochiSurface.CalendarMonth).month
            else -> null
        }
        month?.let { journal.markers(it) }
            ?: kotlinx.coroutines.flow.flowOf(emptySet<LocalDate>())
    }.collectAsStateWithLifecycle(emptySet())
    val plannerState by viewModel.plannerState.collectAsStateWithLifecycle()
    val conversationState by viewModel.conversationState.collectAsStateWithLifecycle()
    val providerSettingsState by
        viewModel.providerSettingsState.collectAsStateWithLifecycle()
    val requestedSettingsPart by viewModel.requestedSettingsPart.collectAsStateWithLifecycle()
    val providerReady = !providerSettingsState.isLoading && !providerSettingsState.loadFailed &&
        providerSettingsState.summary.isReady
    val speechSettingsState by
        viewModel.speechSettingsState.collectAsStateWithLifecycle()
    val speechVoiceState by viewModel.speechVoiceState.collectAsStateWithLifecycle()
    val providerShareState by
        viewModel.providerShareState.collectAsStateWithLifecycle()
    val agentSettingsState by
        viewModel.agentSettingsState.collectAsStateWithLifecycle()
    if (agentSettingsState.isLoading) {
        Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background))
        return
    }
    val personaState by viewModel.personaState.collectAsStateWithLifecycle()
    val voiceState by viewModel.voiceState.collectAsStateWithLifecycle()
    val wakeState by viewModel.wakeState.collectAsStateWithLifecycle()
    val wakeFeedback by viewModel.wakeFeedback.collectAsStateWithLifecycle()
    val pipelineState by viewModel.pipelineState.collectAsStateWithLifecycle()
    val skillsState by viewModel.skillsState.collectAsStateWithLifecycle()
    val toolsState by viewModel.toolsState.collectAsStateWithLifecycle()
    val weatherState by viewModel.weatherState.collectAsStateWithLifecycle()
    val homeCard by viewModel.homeCard.collectAsStateWithLifecycle()
    val cameraSnapshot by
        viewModel.cameraSnapshot.collectAsStateWithLifecycle()
    val browserState by viewModel.browserState.collectAsStateWithLifecycle()
    val assistanceRequest by viewModel.assistanceRequest.collectAsStateWithLifecycle()
    var showBrowserManager by rememberSaveable(surface) { mutableStateOf(false) }
    var addTodoRequest by remember { mutableStateOf<AddTodoRequest?>(null) }
    val requestedFocusMode by viewModel.focusMode.collectAsStateWithLifecycle()
    val focusMode = requestedFocusMode && providerReady
    var focusStandby by rememberSaveable { mutableStateOf(false) }
    var standbyResetVersion by rememberSaveable { mutableIntStateOf(0) }
    val context = LocalContext.current
    val application = context.applicationContext as MochiApplication
    CameraCaptureHost(application.cameraRuntime)
    val cameraRequest by application.cameraRuntime.request.collectAsStateWithLifecycle()
    val awaitingCameraPermission by rememberUpdatedState(cameraRequest?.let { it.automatic && it.awaitingPermission } == true)
    val coroutineScope = rememberCoroutineScope()
    val view = LocalView.current
    val activity = context as? Activity
    val updatePresentation = remember { AppUpdatePresentation() }
    val availableUpdate = updatePresentation.update
    val homePresentation = surface.isHomePresentation()
    val taskCenterState by taskCenter.state.collectAsStateWithLifecycle()
    val companionQuestion = assistanceRequest?.let { it.mode == AssistanceMode.COMPANION && !it.browserEntered } == true
    val companionVisible = !permissionSetupActive && providerReady && homePresentation && !taskCenterState.visible &&
        (assistanceRequest == null || companionQuestion) &&
        !browserBlocksCompanionCapture(browserState, assistanceRequest) && !showBrowserManager && availableUpdate == null &&
        providerShareState.pendingImportLink == null && cameraRequest?.automatic != false
    val quickEntryAllowed by rememberUpdatedState(
        !permissionSetupActive && !taskCenterState.visible && assistanceRequest == null && !browserState.active &&
            !showBrowserManager && availableUpdate == null && providerShareState.pendingImportLink == null,
    )
    LaunchedEffect(appVisibility) {
        appVisibility.collect { viewModel.onAppVisibilityChanged(it, quickEntryAllowed) }
    }
    LaunchedEffect(quickEntryAllowed) {
        if (!quickEntryAllowed) viewModel.showConversationHistory()
    }
    LifecycleResumeEffect(companionVisible) {
        viewModel.setCompanionVisible(companionVisible)
        val startJob = coroutineScope.launch {
            if (companionVisible) {
                delay(1_000)
                if (wakeRuntime.shouldBeEnabled && (viewModel.assistanceRequest.value == null ||
                        ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) &&
                    wakeRuntime.state.value.status in setOf(WakeCaptureStatus.DISABLED, WakeCaptureStatus.ERROR)
                ) onEnableWake()
            }
        }
        onPauseOrDispose {
            startJob.cancel()
            viewModel.setCompanionVisible(false, endVoiceSession = !awaitingCameraPermission)
            viewModel.cancelDictation()
        }
    }
    val focusStandbySettings = agentSettingsState.settings
    val visiblePipelineState =
        if (pipelineState.stage == ChatPipelineStage.LISTENING) {
            pipelineState.copy(
            detail = voiceState.partialTranscript.takeIf(String::isNotBlank),
            )
        } else {
            pipelineState
        }
    val toggleFocusMode: () -> Unit = {
        focusStandby = false
        standbyResetVersion += 1
        viewModel.setFocusMode(focusModeAfterToggle(focusMode))
    }

    LaunchedEffect(homePresentation) {
        if (!homePresentation) {
            viewModel.setFocusMode(false)
            focusStandby = false
        }
    }
    val focusStandbyEligible = isFocusStandbyEligible(
        focusMode = focusMode,
        homePresentation = homePresentation,
        enabled = focusStandbySettings.focusStandbyEnabled,
        pipelineActive = visiblePipelineState.isActive,
        voiceListening = voiceState.isListening,
        browserActive = browserState.active,
    )
    LaunchedEffect(
        focusStandbyEligible,
        focusStandbySettings.focusStandbyDelaySeconds,
        standbyResetVersion,
    ) {
        if (!focusStandbyEligible) {
            focusStandby = false
            return@LaunchedEffect
        }
        focusStandby = false
        delay(focusStandbySettings.focusStandbyDelaySeconds * 1_000L)
        focusStandby = true
    }
    LifecycleResumeEffect(focusMode) {
        onPauseOrDispose {
            if (focusMode) {
                focusStandby = false
                standbyResetVersion += 1
            }
        }
    }
    LaunchedEffect(Unit) {
        updatePresentation.checkAutomatically {
            application.appUpdateClient.check(
                android.os.Build.SUPPORTED_ABIS.toList(),
                systemLocale = Resources.getSystem().configuration.locales[0],
            )
        }
    }
    LaunchedEffect(providerShareState.shareLink) {
        val shareLink = providerShareState.shareLink ?: return@LaunchedEffect
        try {
            context.startActivity(
                Intent.createChooser(
                    Intent(Intent.ACTION_SEND).apply {
                        type = "text/plain"
                        putExtra(Intent.EXTRA_SUBJECT, "Mochi Provider access")
                        putExtra(Intent.EXTRA_TEXT, shareLink)
                    },
                    "Share Mochi Providers",
                ),
            )
        } catch (_: ActivityNotFoundException) {
            Toast.makeText(
                context,
                "No sharing app is available",
                Toast.LENGTH_SHORT,
            ).show()
        } finally {
            viewModel.consumeProviderShareLink()
        }
    }
    DisposableEffect(focusMode, labFullscreen, activity, view) {
        val window = activity?.window
        val insetsController = window?.let {
            WindowCompat.getInsetsController(it, view)
        }
        view.keepScreenOn = focusMode
        if (focusMode || labFullscreen) {
            insetsController?.systemBarsBehavior =
                WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            insetsController?.hide(WindowInsetsCompat.Type.systemBars())
        } else {
            insetsController?.show(WindowInsetsCompat.Type.systemBars())
        }
        onDispose {
            view.keepScreenOn = false
            insetsController?.show(WindowInsetsCompat.Type.systemBars())
        }
    }
    DisposableEffect(focusStandby, activity) {
        val window = activity?.window
        if (!focusStandby || window == null) {
            onDispose { }
        } else {
            val originalBrightness = window.attributes.screenBrightness
            window.attributes = window.attributes.apply {
                screenBrightness = FOCUS_STANDBY_BRIGHTNESS
            }
            onDispose {
                window.attributes = window.attributes.apply {
                    screenBrightness = originalBrightness
                }
            }
        }
    }
    BackHandler(enabled = focusMode) {
        focusStandby = false
        viewModel.setFocusMode(false)
    }
    LaunchedEffect(toolsState.authorizationUrl) {
        val authorizationUrl = toolsState.authorizationUrl ?: return@LaunchedEffect
        try {
            context.startActivity(
                Intent(Intent.ACTION_VIEW, authorizationUrl.toUri()),
            )
        } catch (_: ActivityNotFoundException) {
            Toast.makeText(
                context,
                localizeUiText("No browser is available"),
                Toast.LENGTH_SHORT,
            ).show()
        } finally {
            viewModel.consumeToolAuthorizationUrl()
        }
    }
    val pendingExtensionSetup by viewModel.pendingExtensionSetup.collectAsStateWithLifecycle()
    pendingExtensionSetup?.let { kind ->
        ExtensionSetupCompletionDialog(kind, viewModel::enableConfiguredExtension, viewModel::dismissExtensionSetup)
    }
    var launchedExtensionPackage by rememberSaveable { mutableStateOf<String?>(null) }
    val extensionActivityLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.StartActivityForResult(),
    ) { result ->
        viewModel.completeExtensionSetup(launchedExtensionPackage, result.resultCode == Activity.RESULT_OK)
        launchedExtensionPackage = null
    }
    LaunchedEffect(toolsState.agentLinkActivityRequest) {
        toolsState.agentLinkActivityRequest?.let(launchAgentLink)
        viewModel.consumeAgentLinkActivityRequest()
    }
    LaunchedEffect(toolsState.extensionActivityTarget) {
        val target = toolsState.extensionActivityTarget
            ?: return@LaunchedEffect
        try {
            launchedExtensionPackage = target.packageName
            extensionActivityLauncher.launch(
                Intent().setComponent(
                    ComponentName(target.packageName, target.className),
                ).putExtra(
                    MochiExtensionProtocol.EXTRA_UI_LANGUAGE_TAG,
                    AppLanguage.resolveContentLocale().toLanguageTag(),
                ),
            )
        } catch (_: ActivityNotFoundException) {
            Toast.makeText(
                context,
                localizeUiText("The extension is unavailable"),
                Toast.LENGTH_SHORT,
            ).show()
        } catch (_: SecurityException) {
            Toast.makeText(
                context,
                localizeUiText("Android blocked the extension"),
                Toast.LENGTH_SHORT,
            ).show()
        } finally {
            viewModel.consumeExtensionActivityTarget()
        }
    }

    val companionFaceVisible = providerReady && surface == MochiSurface.Face &&
        !(browserState.active && !browserState.manual && assistanceRequest?.browser != true)
    val renderSurface: @Composable (Modifier) -> Unit = { modifier ->
        val performCardAction:
            (CardPresentation, CardAction) -> Unit = { card, action ->
            if (action.type == CardActionType.OPEN_SOURCE) {
                val url = action.url
                if (url == null) {
                    Toast.makeText(
                        context,
                        localizeUiText(
                            "This source cannot be opened safely",
                        ),
                        Toast.LENGTH_SHORT,
                    ).show()
                } else {
                    coroutineScope.launch {
                        val uri = try {
                            val validated = withContext(Dispatchers.IO) {
                                PublicWebUrlPolicy.validate(url).toString()
                            }
                            validated.toUri()
                        } catch (_: WebContentException) {
                            Toast.makeText(
                                context,
                                localizeUiText(
                                    "This source cannot be opened safely",
                                ),
                                Toast.LENGTH_SHORT,
                            ).show()
                            return@launch
                        } catch (_: IllegalArgumentException) {
                            Toast.makeText(
                                context,
                                localizeUiText("This source URL is invalid"),
                                Toast.LENGTH_SHORT,
                            ).show()
                            return@launch
                        }
                        try {
                            context.startActivity(
                                Intent(Intent.ACTION_VIEW, uri),
                            )
                        } catch (_: ActivityNotFoundException) {
                            Toast.makeText(
                                context,
                                localizeUiText("No browser is available"),
                                Toast.LENGTH_SHORT,
                            ).show()
                        } catch (_: SecurityException) {
                            Toast.makeText(
                                context,
                                localizeUiText(
                                    "The browser blocked this source",
                                ),
                                Toast.LENGTH_SHORT,
                            ).show()
                        }
                    }
                }
            } else {
                viewModel.performCardAction(card, action)
            }
        }
        SurfaceContent(
            lab = {
                LabScreen(
                    store = application.miniAppStore,
                    fullscreen = labFullscreen,
                    onFullscreen = { expandLab = it },
                    conversation = conversationState,
                    onOpen = viewModel::openLabDraft,
                    onChange = viewModel::updateLabDraft,
                    onDismiss = viewModel::dismissLabDraft,
                    onSend = viewModel::submitLabDraft,
                    onStartDictation = onStartDictation,
                    onFinishDictation = viewModel::finishDictation,
                    onCancelDictation = viewModel::cancelDictation,
                )
            },
            plannerToday = plannerToday,
            surface = surface,
            plannerState = plannerState.copy(occupiedDates = plannerState.occupiedDates + journalDates, journalDates = journalDates),
            journalSettings = { com.example.mochi_pet.feature.journal.JournalSettings(journal) },
            journalDay = { date, showControls -> com.example.mochi_pet.feature.journal.JournalDay(journal, date, showControls) },
            conversationState = conversationState,
            providerSettingsState = providerSettingsState,
            requestedSettingsPart = requestedSettingsPart,
            onSettingsPartFocused = viewModel::consumeSettingsPart,
            onOpenSettingsPart = viewModel::openSettingsPart,
            speechSettingsState = speechSettingsState,
            speechVoiceState = speechVoiceState,
            providerShareState = providerShareState,
            agentSettingsState = agentSettingsState,
            personaState = personaState,
            voiceState = voiceState,
            pipelineState = visiblePipelineState,
            wakeState = wakeState,
            wakeFeedback = wakeFeedback,
            skillsState = skillsState.copy(skills = skillsState.skills.map {
                if (it.id == "builtin:memory-recall") it.copy(enabled = journalSettingsState?.enabled == true) else it
            }),
            toolsState = toolsState.copy(catalog = toolsState.catalog.copy(builtInTools = toolsState.catalog.builtInTools.map {
                if (it.name == "recall_memory") it.copy(enabled = journalSettingsState?.enabled == true) else it
            })),
            weatherState = weatherState,
            homeCard = homeCard,
            cameraSnapshot = cameraSnapshot,
            onNavigate = viewModel::navigate,
            onSendMessage = viewModel::sendConversation,
            imageActions = remember(viewModel) {
                ConversationImageActions(viewModel::attachImage, viewModel::takePhoto, viewModel::removeImage,
                    viewModel::reuseImage, viewModel::previewImage,
                    ConversationFileActions(viewModel::attachFile, viewModel::removeFile, viewModel::describeFile,
                        viewModel::saveFile, viewModel::shareFile, viewModel::fileDeliveryState))
            },
            onCancelMessage = viewModel::cancelConversation,
            onCancelQueuedTask = viewModel::cancelQueuedTask,
            onDraftChange = viewModel::updateConversationDraft,
            onShowHistory = viewModel::showConversationHistory,
            onStartDictation = onStartDictation,
            onFinishDictation = viewModel::finishDictation,
            onCancelDictation = viewModel::cancelDictation,
            onEnableWake = onEnableWake,
            onDisableWake = viewModel::disableWakeWord,
            onSelectWakeKeyword = viewModel::selectWakeKeyword,
            onProviderProfileAction = viewModel::handleProviderProfileAction,
            onSpeechAction = viewModel::handleSpeechProfileAction,
            onLoadSpeechVoices = viewModel::loadSpeechVoices,
            onPreviewSpeechVoice = viewModel::previewSpeechVoice,
            onStopVoicePreview = viewModel::stopVoicePreview,
            onCreateProviderShareLink =
                viewModel::createProviderShareLink,
            onReceiveProviderShareLink =
                viewModel::stageProviderImport,
            onSetRecentConversationTurns =
                viewModel::setRecentConversationTurns,
            onSetFocusStandby = viewModel::setFocusStandby,
            onSetAppearance = viewModel::setAppearance,
            onSetTaskOverlayEnabled = viewModel::setTaskOverlayEnabled,
            aboutSettings = {
                AppUpdateSettings(
                    check = {
                        updatePresentation.beginManualCheck()
                        application.appUpdateClient.checkResult(android.os.Build.SUPPORTED_ABIS.toList(),
                            Resources.getSystem().configuration.locales[0])
                    },
                    onUpdate = updatePresentation::show,
                )
            },
            onSavePersona = viewModel::savePersona,
            onSearchSkills = viewModel::searchSkills,
            onLoadPopularSkills = viewModel::loadPopularSkills,
            onPreviewSkill = viewModel::previewSkill,
            onClearSkillPreview = viewModel::clearSkillPreview,
            onInstallSkill = viewModel::installSkill,
            onEditSkill = viewModel::updateSkillContent,
            onSetSkillEnabled = viewModel::setSkillEnabled,
            onDeleteSkill = viewModel::deleteSkill,
            onCheckSkillUpdates = viewModel::checkSkillUpdates,
            onApplySkillUpdate = viewModel::applySkillUpdate,
            onSetBuiltInToolEnabled = viewModel::setBuiltInToolEnabled,
            onConnectNotion = viewModel::beginNotionAuthorization,
            onDisconnectNotion = viewModel::disconnectNotion,
            onFeishuAction = viewModel::handleFeishuAction,
            onDingTalkAction = viewModel::handleDingTalkAction,
            onOpenTencentDocsTokenPage =
                viewModel::openTencentDocsTokenPage,
            onConfigureTencentDocs = viewModel::configureTencentDocs,
            onDisconnectTencentDocs = viewModel::disconnectTencentDocs,
            onOpenAmapConsole = viewModel::openAmapConsole,
            onConfigureAmap = viewModel::configureAmap,
            onDisconnectAmap = viewModel::disconnectAmap,
            onSetAmapEnabled = viewModel::setAmapEnabled,
            onSetAgentBrowserEnabled = viewModel::setAgentBrowserEnabled,
            onSetMediaEnabled = viewModel::setMediaEnabled,
            onSetAppControlEnabled = viewModel::setAppControlEnabled,
            onSetMediaAppPackages = viewModel::setMediaAppPackages,
            onManageBrowser = { showBrowserManager = true },
            onAgentLinkAction = viewModel::onAgentLinkAction,
            onAcknowledgeRemoteUpdates = viewModel::acknowledgeAllRemoteUpdates,
            onInstallExtension = viewModel::downloadExtension,
            onOpenExtension = viewModel::openExtension,
            onConfigureMijia = viewModel::configureMijiaExtension,
            onDisconnectMijia = viewModel::disconnectMijia,
            onSetMijiaEnabled = viewModel::setMijiaEnabled,
            onSetMijiaToolEnabled = viewModel::setMijiaToolEnabled,
            onTermuxAction = viewModel::onTermuxAction,
            onWebdavAction = viewModel::onWebdavAction,
            onHomeAssistantAction = viewModel::onHomeAssistantAction,
            onWorkBuddyAction = viewModel::onWorkBuddyAction,
            onAddMcpServer = viewModel::addManualMcpServer,
            restActions = RestApiActions(viewModel::changeRestApi, viewModel::testRestApi),
            onRemoveMcpServer = viewModel::removeManualMcpServer,
            onSetMcpServerEnabled = viewModel::setMcpServerEnabled,
            onSetMcpToolEnabled = viewModel::setMcpToolEnabled,
            onAddTodo = { date ->
                addTodoRequest = AddTodoRequest(date)
            },
            onCompleteTodo = viewModel::completeTodo,
            plannerActions = viewModel.plannerActions,
            onSetScheduleEnabled = viewModel::setScheduleEnabled,
            onRunSchedule = viewModel::runSchedule,
            onRemoveSchedule = viewModel::removeSchedule,
            onCardAction = performCardAction,
            onDismissCameraSnapshot = viewModel::dismissCameraSnapshot,
            onFocus = toggleFocusMode,
            focusMode = focusMode,
            modifier = modifier,
        )
    }

    Surface(
        modifier = Modifier.fillMaxSize().imePadding(),
        color = MaterialTheme.colorScheme.background,
    ) {
        if (focusMode && homePresentation) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .pointerInput(focusMode) {
                        awaitEachGesture {
                            awaitFirstDown(
                                requireUnconsumed = false,
                                pass = PointerEventPass.Initial,
                            )
                            focusStandby = false
                            standbyResetVersion += 1
                        }
                    }
                    .background(
                        Brush.verticalGradient(
                            listOf(
                                if (companionFaceVisible) mochiColor(Color(0xFF1C1B1E), Color(0xFFF5EEE7))
                                else mochiColor(Color(0xFF17131D), Color(0xFFFCF8F5)),
                                if (companionFaceVisible) mochiColor(Color(0xFF1C1B1E), Color(0xFFF5EEE7))
                                else MaterialTheme.colorScheme.background,
                            ),
                        ),
                    ),
            ) {
                if (focusStandby) {
                    FocusStandbyScreen(
                        modifier = Modifier.fillMaxSize(),
                    )
                } else if (companionFaceVisible) {
                    CompanionFocusFrame(
                        pipelineState = visiblePipelineState,
                        taskQueue = {
                            CompanionTaskUpdates(conversationState,
                                onOpen = { viewModel.onAgentLinkAction(AgentLinkUiAction.OpenChat(it.link)) },
                                onCancel = viewModel::cancelQueuedTask,
                                onAcknowledge = viewModel::acknowledgeAllRemoteUpdates)
                        },
                        onExit = {
                            focusStandby = false
                            viewModel.setFocusMode(false)
                        },
                    ) {
                        renderSurface(Modifier.fillMaxSize())
                    }
                } else {
                    if (browserState.active && !browserState.manual && assistanceRequest?.browser != true) {
                        CompanionBrowserFrame(conversationState, viewModel::cancelQueuedTask) {
                            BrowserSessionCard(
                                state = browserState,
                                hostProvider = viewModel::browserViewHost,
                                onRelease = viewModel::releaseBrowserViewHost,
                                onStop = viewModel::cancelConversation,
                                modifier = Modifier.fillMaxSize(),
                            )
                        }
                    } else {
                        renderSurface(Modifier.fillMaxSize())
                    }
                    Column(
                        modifier = Modifier
                            .align(Alignment.TopCenter)
                            .fillMaxWidth()
                            .padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.End,
                        ) {
                            FullscreenToggleButton(
                                fullscreen = true,
                                onClick = {
                                    focusStandby = false
                                    viewModel.setFocusMode(false)
                                },
                            )
                        }
                        ChatPipelineIndicator(state = visiblePipelineState)
                        TextButton({ taskCenter.open() }) { Text("Task center") }
                    }
                }
            }
        } else {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .background(
                        Brush.verticalGradient(
                            listOf(
                                if (companionFaceVisible) mochiColor(Color(0xFF1C1B1E), Color(0xFFF5EEE7))
                                else mochiColor(Color(0xFF17131D), Color(0xFFFCF8F5)),
                                if (companionFaceVisible) mochiColor(Color(0xFF1C1B1E), Color(0xFFF5EEE7))
                                else MaterialTheme.colorScheme.background,
                            ),
                        ),
                    )
                    .statusBarsPadding()
                    .navigationBarsPadding()
                    .padding(horizontal = if (labFullscreen) 0.dp else 16.dp, vertical = if (labFullscreen) 0.dp else 12.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                if (!labFullscreen) MochiTopBar(
                    surface = surface,
                    onPlanner = { viewModel.navigate(MochiNavigationIntent.ShowToday) },
                    onReturn = viewModel::openMochi,
                    onBrowse = { showBrowserManager = true },
                    onTasks = { taskCenter.open() },
                    onSettings = {
                        if (surface == MochiSurface.Settings) viewModel.openMochi()
                        else viewModel.navigate(MochiNavigationIntent.ShowSettings)
                    },
                )
                if (providerReady && (homePresentation || surface == MochiSurface.Conversation)) {
                    MochiModeSwitch(
                        companion = homePresentation,
                        onNavigate = viewModel::navigate,
                        chatMuted = agentSettingsState.settings.chatMuted,
                        muteEnabled = !agentSettingsState.isLoading && !agentSettingsState.isSavingChatMute,
                        onSetChatMuted = viewModel::setChatMuted,
                    )
                }
                if (!companionFaceVisible && !labFullscreen) {
                    ChatPipelineIndicator(state = visiblePipelineState)
                }
                if (surface == MochiSurface.Settings) {
                    TextButton({ taskCenter.open(diagnostics = true) }) { Text("Configuration check") }
                }
                Surface(
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(1f),
                    color = if (companionFaceVisible) Color.Transparent else MaterialTheme.colorScheme.surface.copy(alpha = 0.92f),
                    shape = RoundedCornerShape(if (labFullscreen) 0.dp else 28.dp),
                    tonalElevation = if (companionFaceVisible) 0.dp else 6.dp,
                ) {
                    if (homePresentation && browserState.active && !browserState.manual && assistanceRequest?.browser != true) {
                        CompanionBrowserFrame(conversationState, viewModel::cancelQueuedTask) {
                            BrowserSessionCard(
                                state = browserState,
                                hostProvider = viewModel::browserViewHost,
                                onRelease = viewModel::releaseBrowserViewHost,
                                onStop = viewModel::cancelConversation,
                                modifier = Modifier.fillMaxSize(),
                            )
                        }
                    } else if (companionFaceVisible) {
                        CompanionPipelineOverlay(
                            visiblePipelineState,
                            taskQueue = {
                                CompanionTaskUpdates(conversationState,
                                    onOpen = { viewModel.onAgentLinkAction(AgentLinkUiAction.OpenChat(it.link)) },
                                    onCancel = viewModel::cancelQueuedTask,
                                    onAcknowledge = viewModel::acknowledgeAllRemoteUpdates)
                            },
                        ) {
                            renderSurface(Modifier.fillMaxSize())
                        }
                    } else {
                        renderSurface(
                            if (homePresentation || surface == MochiSurface.Lab) {
                                Modifier
                            } else {
                                Modifier.padding(18.dp)
                            },
                        )
                    }
                }
                if (!labFullscreen) NavigationBar(
                    surface = surface,
                    onNavigate = viewModel::navigate,
                    onOpenMochi = viewModel::openMochi,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        }
    }

    availableUpdate?.takeUnless { permissionSetupActive }?.let { update ->
        AppUpdateDialog(
            update = update,
            onDismiss = updatePresentation::dismiss,
            onOpen = { url ->
                openExternalPage(context, url)
                updatePresentation.dismiss()
            },
        )
    }
    providerShareState.pendingImportLink?.let {
        AlertDialog(
            onDismissRequest = viewModel::cancelProviderImport,
            title = { Text("Import shared Providers?") },
            text = {
                Text(
                    "Import adds AI and speech connections without overwriting saved accounts and selects the shared connections. " +
                        "Changing AI cancels running local Agent tasks; changing speech stops only the current voice interaction and preview. " +
                        "Included Tool settings are replaced. Credentials stay encrypted on this device. Only import trusted links.",
                )
            },
            confirmButton = {
                TextButton(
                    onClick = viewModel::confirmProviderImport,
                    enabled = !providerShareState.isWorking,
                ) {
                    Text("Import")
                }
            },
            dismissButton = {
                TextButton(onClick = viewModel::cancelProviderImport) {
                    Text("Cancel")
                }
            },
        )
    }
    if (showBrowserManager) WebsiteManager(viewModel, onClose = { showBrowserManager = false })
    addTodoRequest?.let { request ->
        AddTodoDialog(
            scheduledDate = request.scheduledDate,
            onDismiss = { addTodoRequest = null },
            onConfirm = { content ->
                viewModel.createTodo(content, request.scheduledDate)
                addTodoRequest = null
            },
        )
    }
}

private fun MochiSurface.displayName(): String =
    when (this) {
        MochiSurface.Face -> "Your quiet companion"
        MochiSurface.DateTime -> "Date and time"
        MochiSurface.Weather -> "Local weather"
        MochiSurface.Card -> "Mochi card"
        MochiSurface.Conversation -> "Conversation"
        MochiSurface.Settings -> "Settings"
        MochiSurface.Lab -> "Lab"
        MochiSurface.Skills -> "Skills"
        MochiSurface.Tools -> "Tools"
        MochiSurface.Channels -> "Channels"
        MochiSurface.Today -> "Today"
        is MochiSurface.CalendarMonth ->
            month.format(uiDateFormatter("MMMM yyyy", "yyyy年M月"))
        is MochiSurface.CalendarDay ->
            date.format(uiDateFormatter("EEEE, MMMM d", "M月d日 EEEE"))
        is MochiSurface.Todo -> "Todo"
    }

@Composable
private fun SurfaceContent(
    lab: @Composable () -> Unit,
    onShowHistory: () -> Unit,
    plannerToday: LocalDate,
    journalSettings: @Composable () -> Unit,
    journalDay: @Composable (LocalDate, Boolean) -> Unit,
    surface: MochiSurface,
    plannerState: PlannerSurfaceState,
    conversationState: ConversationUiState,
    providerSettingsState: ProviderSettingsUiState,
    requestedSettingsPart: SettingsPart?,
    onSettingsPartFocused: () -> Unit,
    onOpenSettingsPart: (SettingsPart) -> Unit,
    speechSettingsState: SpeechSettingsUiState,
    speechVoiceState: SpeechVoiceUiState,
    providerShareState: ProviderShareUiState,
    agentSettingsState: AgentSettingsUiState,
    personaState: PersonaUiState,
    voiceState: VoiceRuntimeState,
    pipelineState: ChatPipelineUiState,
    wakeState: WakeRuntimeState,
    wakeFeedback: String?,
    skillsState: SkillsUiState,
    toolsState: ToolsUiState,
    weatherState: WeatherUiState,
    homeCard: CardPresentation?,
    cameraSnapshot: CameraSnapshotUiState?,
    onNavigate: (MochiNavigationIntent) -> Unit,
    onSendMessage: (String) -> Unit,
    onCancelMessage: () -> Unit,
    onCancelQueuedTask: (String) -> Unit,
    onDraftChange: (String) -> Unit,
    onStartDictation: () -> Unit,
    onFinishDictation: () -> Unit,
    onCancelDictation: () -> Unit,
    onEnableWake: () -> Unit,
    onDisableWake: () -> Unit,
    onSelectWakeKeyword: (WakeKeyword?) -> Unit,
    onProviderProfileAction: (ProviderProfileAction) -> Unit,
    onSpeechAction: (SpeechProfileAction) -> Unit,
    onLoadSpeechVoices: (SpeechProvider, String?) -> Unit,
    onPreviewSpeechVoice: (SpeechProvider, String, String?) -> Unit,
    onStopVoicePreview: () -> Unit,
    onCreateProviderShareLink: (ProviderShareSelection) -> Unit,
    onReceiveProviderShareLink: (String) -> Unit,
    onSetRecentConversationTurns: (Int) -> Unit,
    onSetFocusStandby: (Boolean, Int) -> Unit,
    onSetAppearance: (com.example.mochi_pet.core.settings.AppAppearance) -> Unit,
    onSetTaskOverlayEnabled: (Boolean) -> Unit,
    aboutSettings: @Composable () -> Unit,
    onSavePersona: (String, String, String) -> Unit,
    onSearchSkills: (String) -> Unit,
    onLoadPopularSkills: () -> Unit,
    onPreviewSkill: (MarketSkillSummary) -> Unit,
    onClearSkillPreview: () -> Unit,
    onInstallSkill: (MarketSkillSummary) -> Unit,
    onEditSkill: (String, String) -> Unit,
    onSetSkillEnabled: (String, Boolean) -> Unit,
    onDeleteSkill: (String) -> Unit,
    onCheckSkillUpdates: () -> Unit,
    onApplySkillUpdate: (String) -> Unit,
    onSetBuiltInToolEnabled: (String, Boolean) -> Unit,
    onConnectNotion: () -> Unit,
    onDisconnectNotion: () -> Unit,
    onFeishuAction: (FeishuUiAction) -> Unit,
    onDingTalkAction: (DingTalkUiAction) -> Unit,
    onOpenTencentDocsTokenPage: () -> Unit,
    onConfigureTencentDocs: (String) -> Unit,
    onDisconnectTencentDocs: () -> Unit,
    onOpenAmapConsole: () -> Unit,
    onConfigureAmap: (String, String) -> Unit,
    onDisconnectAmap: () -> Unit,
    onSetAmapEnabled: (Boolean) -> Unit,
    onSetAgentBrowserEnabled: (Boolean) -> Unit,
    onSetMediaEnabled: (Boolean) -> Unit,
    onSetAppControlEnabled: (Boolean) -> Unit,
    onManageBrowser: () -> Unit,
    onAgentLinkAction: (AgentLinkUiAction) -> Unit,
    onAcknowledgeRemoteUpdates: () -> Unit,
    onInstallExtension: (ExtensionApk) -> Unit,
    onOpenExtension: (ExtensionActivityTarget) -> Unit,
    onConfigureMijia: () -> Unit,
    onDisconnectMijia: () -> Unit,
    onSetMijiaEnabled: (Boolean) -> Unit,
    onSetMijiaToolEnabled: (String, Boolean) -> Unit,
    onTermuxAction: (TermuxUiAction) -> Unit,
    onWebdavAction: (WebdavUiAction) -> Unit,
    onHomeAssistantAction: (HomeAssistantUiAction) -> Unit,
    onWorkBuddyAction: (WorkBuddyAction) -> Unit,
    onAddMcpServer: (ManualMcpServerInput) -> Unit,
    restActions: RestApiActions,
    onRemoveMcpServer: (String) -> Unit,
    onSetMcpServerEnabled: (String, Boolean) -> Unit,
    onSetMcpToolEnabled: (String, String, Boolean) -> Unit,
    onAddTodo: (LocalDate?) -> Unit,
    onCompleteTodo: (String) -> Unit,
    plannerActions: PlannerUiActions,
    onSetScheduleEnabled: (String, Boolean) -> Unit,
    onRunSchedule: (String) -> Unit,
    onRemoveSchedule: (String) -> Unit,
    onCardAction: (CardPresentation, CardAction) -> Unit,
    onDismissCameraSnapshot: () -> Unit,
    onFocus: () -> Unit,
    focusMode: Boolean,
    modifier: Modifier = Modifier,
    imageActions: ConversationImageActions? = null,
    onSetMediaAppPackages: (Set<String>) -> Unit = {},
) {
    var focusJournalSettings by rememberSaveable { mutableStateOf(false) }
    val openJournalSettings = {
        focusJournalSettings = true
        onNavigate(MochiNavigationIntent.ShowSettings)
    }
    Box(
        modifier = modifier.fillMaxSize(),
        contentAlignment = Alignment.Center,
    ) {
        if ((surface.isHomePresentation() || surface == MochiSurface.Conversation) &&
            (providerSettingsState.isLoading || providerSettingsState.loadFailed || !providerSettingsState.summary.isReady)
        ) {
            ProviderOnboarding(providerSettingsState, onProviderProfileAction, onOpenSettingsPart)
        } else when (surface) {
            MochiSurface.Lab -> lab()
            MochiSurface.Face,
            MochiSurface.DateTime,
            MochiSurface.Weather,
            MochiSurface.Card,
            -> HomePresentationSurface(
                surface = surface,
                pipelineState = pipelineState,
                wakeState = wakeState,
                focusMode = focusMode,
                weatherState = weatherState,
                card = homeCard,
                cameraSnapshot = cameraSnapshot,
                onNavigate = onNavigate,
                onCardAction = onCardAction,
                onDismissCameraSnapshot = onDismissCameraSnapshot,
                onFocus = onFocus,
            )
            MochiSurface.Conversation -> ConversationSurface(
                state = conversationState,
                onShowHistory = onShowHistory,
                providerReady = providerSettingsState.summary.isReady,
                voiceState = voiceState,
                onSend = onSendMessage,
                imageActions = imageActions,
                onCancel = onCancelMessage,
                onCancelTask = onCancelQueuedTask,
                onSource = { onNavigate(MochiNavigationIntent.ShowChannels) },
                onDraftChange = onDraftChange,
                onStartDictation = onStartDictation,
                onFinishDictation = onFinishDictation,
                onCancelDictation = onCancelDictation,
                onOpenSpeechSettings = {
                    onOpenSettingsPart(SettingsPart.SPEECH)
                },
                onCardAction = onCardAction,
                onRemoteTask = { onAgentLinkAction(AgentLinkUiAction.OpenChat(it.link)) },
                onAcknowledgeRemoteUpdates = onAcknowledgeRemoteUpdates,
            )
            MochiSurface.Settings -> ProviderSettingsSurface(
                journalSettings = journalSettings,
                focusJournalSettings = focusJournalSettings,
                onJournalSettingsFocused = { focusJournalSettings = false },
                requestedPart = requestedSettingsPart,
                onPartFocused = onSettingsPartFocused,
                state = providerSettingsState,
                speechState = speechSettingsState,
                speechVoiceState = speechVoiceState,
                playbackState = voiceState,
                providerShareState = providerShareState,
                toolsState = toolsState,
                agentSettingsState = agentSettingsState,
                personaState = personaState,
                wakeState = wakeState,
                wakeFeedback = wakeFeedback,
                onEnableWake = onEnableWake,
                onDisableWake = onDisableWake,
                onSelectWakeKeyword = onSelectWakeKeyword,
                onProviderAction = onProviderProfileAction,
                onSpeechAction = onSpeechAction,
                onLoadSpeechVoices = onLoadSpeechVoices,
                onPreviewSpeechVoice = onPreviewSpeechVoice,
                onStopVoicePreview = onStopVoicePreview,
                onCreateProviderShareLink =
                    onCreateProviderShareLink,
                onReceiveProviderShareLink =
                    onReceiveProviderShareLink,
                onSetRecentConversationTurns =
                    onSetRecentConversationTurns,
                onSetFocusStandby = onSetFocusStandby,
                onSetAppearance = onSetAppearance,
                onSetTaskOverlayEnabled = onSetTaskOverlayEnabled,
                aboutSettings = aboutSettings,
                onSavePersona = onSavePersona,
            )
            MochiSurface.Skills -> SkillsSurface(
                onOpenJournalSettings = openJournalSettings,
                state = skillsState,
                onSearch = onSearchSkills,
                onLoadPopular = onLoadPopularSkills,
                onPreview = onPreviewSkill,
                onClearPreview = onClearSkillPreview,
                onInstall = onInstallSkill,
                onEdit = onEditSkill,
                onSetEnabled = onSetSkillEnabled,
                onDelete = onDeleteSkill,
                onCheckUpdates = onCheckSkillUpdates,
                onApplyUpdate = onApplySkillUpdate,
            )
            MochiSurface.Channels -> ChannelsScreen()
            MochiSurface.Tools -> ToolsSurface(
                onOpenJournalSettings = openJournalSettings,
                state = toolsState,
                onSetBuiltInEnabled = onSetBuiltInToolEnabled,
                onConnectNotion = onConnectNotion,
                onDisconnectNotion = onDisconnectNotion,
                onFeishuAction = onFeishuAction,
                onDingTalkAction = onDingTalkAction,
                onOpenTencentDocsTokenPage =
                    onOpenTencentDocsTokenPage,
                onConfigureTencentDocs = onConfigureTencentDocs,
                onDisconnectTencentDocs = onDisconnectTencentDocs,
                onOpenAmapConsole = onOpenAmapConsole,
                onConfigureAmap = onConfigureAmap,
                onDisconnectAmap = onDisconnectAmap,
                onSetAmapEnabled = onSetAmapEnabled,
                onSetAgentBrowserEnabled = onSetAgentBrowserEnabled,
                onSetMediaEnabled = onSetMediaEnabled,
                onSetAppControlEnabled = onSetAppControlEnabled,
                onSetMediaAppPackages = onSetMediaAppPackages,
                onManageBrowser = onManageBrowser,
                onAgentLinkAction = onAgentLinkAction,
                onInstallExtension = onInstallExtension,
                onOpenExtension = onOpenExtension,
                onConfigureMijia = onConfigureMijia,
                onDisconnectMijia = onDisconnectMijia,
                onSetMijiaEnabled = onSetMijiaEnabled,
                onSetMijiaToolEnabled = onSetMijiaToolEnabled,
                onTermuxAction = onTermuxAction,
                onWebdavAction = onWebdavAction,
                onHomeAssistantAction = onHomeAssistantAction,
                onWorkBuddyAction = onWorkBuddyAction,
                onAddServer = onAddMcpServer,
                restActions = restActions,
                onRemoveServer = onRemoveMcpServer,
                onSetServerEnabled = onSetMcpServerEnabled,
                onSetToolEnabled = onSetMcpToolEnabled,
            )
            MochiSurface.Today, is MochiSurface.CalendarMonth, is MochiSurface.CalendarDay -> PlannerAgenda(
                journalDay = journalDay,
                state = plannerState,
                date = when (surface) {
                    is MochiSurface.CalendarDay -> surface.date
                    is MochiSurface.CalendarMonth -> plannerToday.takeIf { YearMonth.from(it) == surface.month }
                        ?: surface.month.atDay(1)
                    else -> plannerToday
                },
                today = plannerToday,
                monthMode = surface is MochiSurface.CalendarMonth,
                onDate = { onNavigate(MochiNavigationIntent.ShowCalendarDay(it)) },
                onMonth = { onNavigate(MochiNavigationIntent.ShowCalendarMonth(it)) },
                onToday = { onNavigate(MochiNavigationIntent.ShowToday) },
                onCompleteTodo = onCompleteTodo,
                actions = plannerActions,
                onRun = onRunSchedule,
                onRemove = onRemoveSchedule,
            )
            is MochiSurface.Todo -> TodoSurface(
                state = plannerState,
                onAddTodo = { onAddTodo(surface.date) },
                onCompleteTodo = onCompleteTodo,
            )
        }
    }
}

private const val FOCUS_STANDBY_BRIGHTNESS = 0.03f

internal fun browserBlocksCompanionCapture(
    state: com.example.mochi_pet.platform.browser.AgentBrowserUiState,
    request: com.example.mochi_pet.core.browser.UserAssistanceRequest? = null,
): Boolean = state.active && (state.manual || (state.userControl &&
    !(request?.mode == AssistanceMode.COMPANION && request.browser && !request.browserEntered)))
