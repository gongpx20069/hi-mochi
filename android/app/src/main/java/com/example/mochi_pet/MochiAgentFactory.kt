package com.example.mochi_pet

import com.example.mochi_pet.core.resources.AgentPromptMessage
import com.example.mochi_pet.core.diagnostics.inRun

import android.util.Log
import com.example.mochi_pet.core.agent.AgentDiagnosticEvent
import com.example.mochi_pet.core.agent.AgentDiagnosticEventType
import com.example.mochi_pet.core.agent.AgentDiagnosticLogger
import com.example.mochi_pet.core.agent.AgentOrchestrator
import com.example.mochi_pet.core.agent.AgentPipelineObserver
import com.example.mochi_pet.core.agent.AgentPipelineStage
import com.example.mochi_pet.core.agent.AgentRunRequest
import com.example.mochi_pet.core.agent.AgentRunner
import com.example.mochi_pet.core.agent.DelegateAgentTool
import com.example.mochi_pet.core.agent.IsolatedSubagentImageAnalyzer
import com.example.mochi_pet.core.agent.SerialSubagentCoordinator
import com.example.mochi_pet.core.agent.SubagentExecutor
import com.example.mochi_pet.core.agent.SubagentType
import com.example.mochi_pet.core.agent.tool.AgentTool
import com.example.mochi_pet.core.agentlink.AgentLinkExecution
import com.example.mochi_pet.core.agentlink.AgentLinkTool
import com.example.mochi_pet.core.agent.tool.ManageMochiCalendarTool
import com.example.mochi_pet.core.agent.tool.ModelImageAttachment
import com.example.mochi_pet.core.agent.tool.ModelImageRelay
import com.example.mochi_pet.core.agent.tool.SandboxedJavaScriptTool
import com.example.mochi_pet.core.agent.tool.ToolExecutionContext
import com.example.mochi_pet.core.agent.tool.ToolRegistry
import com.example.mochi_pet.core.agent.llm.OpenAiChatClient
import com.example.mochi_pet.core.skills.prepareForModel
import com.example.mochi_pet.core.browser.agentBrowserTools
import com.example.mochi_pet.core.browser.AssistanceMode
import com.example.mochi_pet.core.browser.readOnlyAgentBrowserTools
import com.example.mochi_pet.core.extensions.ExtensionToolScope
import com.example.mochi_pet.core.maps.amapMapTools
import com.example.mochi_pet.core.navigation.NavigateMochiUiTool
import com.example.mochi_pet.core.navigation.MochiNavigationIntent
import com.example.mochi_pet.core.navigation.NavigationDecision
import com.example.mochi_pet.core.navigation.NavigationPolicy
import com.example.mochi_pet.core.navigation.UiDirectiveSink
import com.example.mochi_pet.core.location.CurrentLocationTool
import com.example.mochi_pet.core.resources.AgentResources
import com.example.mochi_pet.core.schedule.ManageMochiScheduleTool
import com.example.mochi_pet.core.skills.LoadSkillTool
import com.example.mochi_pet.core.weather.CurrentWeather
import com.example.mochi_pet.core.weather.CurrentWeatherTool
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.job
import kotlinx.coroutines.withContext

suspend fun MochiApplication.createAgentRunner(
    sink: UiDirectiveSink,
    observer: AgentPipelineObserver,
    onWeatherLoaded: (CurrentWeather) -> Unit,
    includeBrowser: Boolean,
    includeBrowserInteractions: Boolean = includeBrowser,
    extensionScope: ExtensionToolScope = ExtensionToolScope.FOREGROUND_MAIN,
    includeAgentLink: Boolean = true,
    taskScheduleId: String? = null,
    taskTitle: String = "Conversation",
    chatClient: OpenAiChatClient = openAiChatClient,
    taskOwner: Job? = null,
    cameraTaskId: String? = null,
    includeAppControl: Boolean = true,
    followUpContinuation: Boolean = false,
    followUpTool: AgentTool? = null,
    localInteraction: Boolean = true,
    assistanceMode: AssistanceMode = AssistanceMode.SCREEN,
    assistanceTaskId: String? = null,
): AgentRunner {
    withContext(Dispatchers.IO) { AgentResources.catalog.preloadToolDefinitions() }
    val owner = taskOwner ?: currentCoroutineContext().job
    val diagnosticLogger = taskDiagnosticLogger(taskScheduleId, taskTitle, owner)
    val navigationPolicy = NavigationPolicy()
    var appliedNavigation: NavigationDecision? = null
    val drafts = java.util.concurrent.ConcurrentHashMap.newKeySet<String>()
    val recordingSink = UiDirectiveSink { decision ->
        if (decision.intent == MochiNavigationIntent.ShowLab) {
            require(localInteraction) { "Lab requires a local request" }
            decision.directive.miniappId?.let { id ->
                if (id in drafts) {
                    miniAppStore.preview(id)
                    drafts.remove(id)
                } else miniAppStore.select(id)
            }
        }
        if (decision.intent != MochiNavigationIntent.EndVoiceSession) {
            appliedNavigation = decision
        }
        sink.apply(decision)
    }
    val builtInTools = mutableListOf(
        ManageMochiCalendarTool(plannerStore, userReminderController),
        CurrentLocationTool(deviceLocationProvider),
        CurrentWeatherTool(weatherRepository, onWeatherLoaded),
        SandboxedJavaScriptTool(javaScriptExecutor),
    )
    if (extensionScope == ExtensionToolScope.FOREGROUND_MAIN) {
        builtInTools += com.example.mochi_pet.core.channels.DeliverMessageToChannelTool(messageOutbox, cameraTaskId) {
            toolCatalogRepository.isBuiltInEnabled("deliver_message_to_channel")
        }
        builtInTools += com.example.mochi_pet.core.files.workspaceFileTools(
            workspaceFiles, toolCatalogRepository::isBuiltInEnabled,
            onMiniAppWrite = if (localInteraction) ({ id -> drafts.add(id); Unit }) else null,
        ) deliver@{ path, version, connectionId ->
            val route = fileOutbox.route(cameraTaskId, connectionId)
            if (route != null) {
                fileOutbox.existing(requireNotNull(cameraTaskId), route.id, version)?.let { return@deliver it }
            }
            val attachment = chatFiles.freeze(path, version, "generated")
            check(toolCatalogRepository.isBuiltInEnabled("deliver_file")) { "File delivery was disabled." }
            if (route == null) {
                chatFiles.recordResult(attachment, cameraTaskId)
                com.example.mochi_pet.core.agent.tool.ToolResultEnvelope.success(
                    kotlinx.serialization.json.buildJsonObject {
                        put("attachment_id", JsonPrimitive(attachment.id))
                        put("delivery", JsonPrimitive("local"))
                    },
                )
            } else {
                chatFiles.recordResult(attachment, cameraTaskId)
                fileOutbox.deliver(requireNotNull(cameraTaskId), route, attachment.id,
                    chatFiles.channelFile(attachment.id), requireEnabled = connectionId != null) {
                    toolCatalogRepository.isBuiltInEnabled("deliver_file")
                }
            }
        }
        builtInTools += ManageMochiScheduleTool(agentScheduleStore, agentScheduleController,
            if (localInteraction) miniAppStore else null)
        builtInTools += com.example.mochi_pet.core.memory.RecallMemoryTool(memoryRecallStore)
        builtInTools += com.example.mochi_pet.core.images.CameraCaptureTool(
            camera = { facing ->
                val image = cameraRuntime.capture(facing, automatic = true) {
                    toolCatalogRepository.isBuiltInEnabled("camera_capture")
                }
                chatImages.recordCapture(image.id, cameraTaskId)
                chatImages.modelImage(image.id)
            },
            enabled = { toolCatalogRepository.isBuiltInEnabled("camera_capture") },
        )
    }
    builtInTools += mediaToolRuntime.tools(extensionScope, toolCatalogRepository::isBuiltInEnabled)
    if (includeAppControl) builtInTools += appToolRuntime.tools(extensionScope, toolCatalogRepository::isBuiltInEnabled)
    val foregroundInteractions = includeBrowserInteractions && extensionScope == ExtensionToolScope.FOREGROUND_MAIN
    if (foregroundInteractions) {
        builtInTools += NavigateMochiUiTool(
            navigationPolicy,
            recordingSink,
        )
    }
    if (followUpContinuation) builtInTools.clear()
    if (followUpTool != null) builtInTools += followUpTool
    if (includeBrowser) {
        builtInTools += if (includeBrowserInteractions) {
            agentBrowserTools(agentBrowserRuntime)
        } else {
            readOnlyAgentBrowserTools(agentBrowserRuntime)
        }
    }
    val enabledBuiltInNames = toolCatalogRepository.availableToolNames(builtInTools.mapTo(mutableSetOf()) { it.name })
    val enabledBuiltIns = builtInTools.filter { it.name in enabledBuiltInNames }.toMutableList()
    if (!followUpContinuation) toolCatalogRepository.loadAmapCredentials()?.let { credentials ->
        val mapTools = amapMapTools(
            client = amapMapsClient,
            credentials = credentials,
        )
        val availableMaps = toolCatalogRepository.availableToolNames(mapTools.mapTo(mutableSetOf()) { it.name })
        enabledBuiltIns += mapTools.filter { it.name in availableMaps }
    }
    val tools = if (followUpContinuation) enabledBuiltIns else (
        enabledBuiltIns +
            toolCatalogRepository.loadEnabledMcpTools().filterNot {
                extensionScope != ExtensionToolScope.FOREGROUND_MAIN && it.name.startsWith("dingtalk_chat_")
            } +
            toolCatalogRepository.loadEnabledExtensionTools(extensionScope)
    ).toMutableList()
    if (extensionScope == ExtensionToolScope.FOREGROUND_MAIN) {
        tools += com.example.mochi_pet.core.browser.RequestUserAssistanceTool(agentBrowserRuntime, assistanceMode, assistanceTaskId)
    }
    if (extensionScope == ExtensionToolScope.FOREGROUND_MAIN) {
        tools += toolCatalogRepository.loadEnabledRestTools()
    }
    if (includeAgentLink) {
        val state = agentLinkClient.refresh()
        if (state.authorized && state.connected && state.enabled) {
            val execution = AgentLinkExecution()
            tools += state.enabledTools.map { AgentLinkTool(it, agentLinkClient, execution) }
        }
    }
    val availableSkills = skillRepository.listEnabledMetadata(
        tools.mapTo(mutableSetOf()) { it.name },
    ).prepareForModel(englishToolSchemas::prepareInstruction)
    if (availableSkills.isNotEmpty()) {
        tools += LoadSkillTool(
            repository = skillRepository,
            availableToolNames = tools.mapTo(mutableSetOf()) { it.name },
            prepareText = englishToolSchemas::prepareInstruction,
            availableToolNamesProvider = {
                availableAgentToolNames(tools.mapTo(mutableSetOf()) { it.name })
            },
        )
    }
    return AgentOrchestrator(
        chatClient = chatClient,
        contextManagement = contextManagement,
        telemetry = modelTelemetry,
        toolRegistry = ToolRegistry(tools, ::availableAgentToolNames, englishToolSchemas::prepareSchema,
            channelDestinations::discoveryContext) { isAgentToolAvailable(it) },
        appliedNavigationDecision = { appliedNavigation },
        skillCatalogProvider = { availableSkills },
        skillProvider = skillRepository::loadEnabledSkill,
        toolRegistryProvider = if (followUpContinuation) null else { parentRequest ->
            val coordinator = SerialSubagentCoordinator(
                executor = SubagentExecutor { type, task, context, modelImage ->
                    executeSubagent(
                        type = type,
                        task = task,
                        context = context,
                        modelImage = modelImage,
                        parentRequest = parentRequest,
                        parentObserver = observer,
                        includeBrowser = includeBrowser,
                        includeBrowserInteractions = foregroundInteractions,
                        taskScheduleId = taskScheduleId,
                        owner = owner,
                        chatClient = chatClient,
                    )
                },
            )
            ToolRegistry(tools + DelegateAgentTool(coordinator), ::availableAgentToolNames, englishToolSchemas::prepareSchema,
                channelDestinations::discoveryContext) {
                isAgentToolAvailable(it)
            }
        },
        pipelineObserver = observer,
        diagnosticLogger = diagnosticLogger,
    )
}

private suspend fun MochiApplication.isAgentToolAvailable(name: String): Boolean =
    name in setOf("load_skill", "request_user_assistance", "delegate_agent") ||
        toolCatalogRepository.isToolAvailable(name)

private suspend fun MochiApplication.availableAgentToolNames(names: Set<String>): Set<String> {
    val runtimeNames = names.intersect(setOf("load_skill", "request_user_assistance", "delegate_agent"))
    return runtimeNames + toolCatalogRepository.availableToolNames(names - runtimeNames)
}

private suspend fun MochiApplication.executeSubagent(
    type: SubagentType,
    task: String,
    context: ToolExecutionContext,
    modelImage: ModelImageAttachment?,
    parentRequest: AgentRunRequest,
    parentObserver: AgentPipelineObserver,
    includeBrowser: Boolean,
    includeBrowserInteractions: Boolean,
    taskScheduleId: String?,
    owner: Job,
    chatClient: OpenAiChatClient,
): String = modelTelemetry.inRun(java.util.UUID.randomUUID().toString(), type.id, parentRequest.provider) {
    withContext(Dispatchers.IO) { AgentResources.catalog.preloadToolDefinitions() }
    val tools = mutableListOf<AgentTool>()
    if (includeBrowser) {
        tools += if (includeBrowserInteractions) {
            agentBrowserTools(agentBrowserRuntime)
        } else {
            readOnlyAgentBrowserTools(agentBrowserRuntime)
        }
    }
    if (type == SubagentType.ANALYST) {
        tools += SandboxedJavaScriptTool(javaScriptExecutor)
    }
    val enabledNames = toolCatalogRepository.availableToolNames(tools.mapTo(mutableSetOf()) { it.name })
    val enabledTools = tools.filter { it.name in enabledNames }.toMutableList()
    enabledTools += toolCatalogRepository.loadEnabledReadOnlyMcpTools()
    enabledTools += toolCatalogRepository.loadEnabledExtensionTools(ExtensionToolScope.SUBAGENT)
    val availableSkills = skillRepository.listEnabledMetadata(
        enabledTools.mapTo(mutableSetOf()) { it.name },
    ).prepareForModel(englishToolSchemas::prepareInstruction)
    if (availableSkills.isNotEmpty()) {
        enabledTools += LoadSkillTool(
            repository = skillRepository,
            prepareText = englishToolSchemas::prepareInstruction,
            availableToolNames =
                enabledTools.mapTo(mutableSetOf()) { it.name },
            availableToolNamesProvider = {
                availableAgentToolNames(enabledTools.mapTo(mutableSetOf()) { it.name })
            },
        )
    }

    parentObserver.onStage(AgentPipelineStage.SUBAGENT, type.displayName)
    agentBrowserRuntime.setActor(type.displayName)
    try {
        val imageAnalysis = modelImage?.let { image ->
            parentObserver.onStage(
                AgentPipelineStage.SUBAGENT,
                "${type.displayName} · analyzing image",
            )
            IsolatedSubagentImageAnalyzer(chatClient).analyze(
                type = type,
                task = task,
                provider = parentRequest.provider,
                image = image,
            )
        }
        AgentOrchestrator(
            chatClient = chatClient,
            contextManagement = contextManagement,
            telemetry = modelTelemetry,
            toolRegistry = ToolRegistry(enabledTools, ::availableAgentToolNames, englishToolSchemas::prepareSchema) {
                isAgentToolAvailable(it)
            },
            skillCatalogProvider = { availableSkills },
            skillProvider = skillRepository::loadEnabledSkill,
            pipelineObserver = AgentPipelineObserver { stage, detail ->
                parentObserver.onStage(
                    AgentPipelineStage.SUBAGENT,
                    buildSubagentPipelineDetail(type, stage, detail),
                )
            },
            diagnosticActor = type.id,
            diagnosticLogger = taskDiagnosticLogger(taskScheduleId, type.displayName, owner),
        ).run(
            AgentRunRequest(
                provider = parentRequest.provider,
                query = if (imageAnalysis == null) {
                    task
                } else {
                    buildString {
                        appendLine(task)
                        appendLine()
                        appendLine(AgentPromptMessage.IMAGE_OBSERVATIONS.text)
                        append(JsonPrimitive(imageAnalysis))
                    }
                },
                source = "agent",
                context = context.copy(
                    modelImageInputAllowed = false,
                    modelImageRelay = ModelImageRelay(),
                ),
                history = emptyList(),
                personaSections = listOf(type.instructions),
                recalledMemories = emptyList(),
                availableSkills = availableSkills,
                contextSnapshot = parentRequest.contextSnapshot,
            ),
        ).reply
    } finally {
        agentBrowserRuntime.setActor(null)
    }
}

private fun buildSubagentPipelineDetail(
    type: SubagentType,
    stage: AgentPipelineStage,
    detail: String?,
): String {
    val activity = when (stage) {
        AgentPipelineStage.SKILLING -> "choosing skills"
        AgentPipelineStage.THINKING -> "planning"
        AgentPipelineStage.SUBAGENT -> "delegating"
        AgentPipelineStage.TOOL -> detail ?: "using tools"
        AgentPipelineStage.SUMMARY -> "preparing findings"
        AgentPipelineStage.COMPACTING -> "compacting task context"
    }
    return "${type.displayName} · $activity"
}

private fun MochiApplication.taskDiagnosticLogger(
    scheduleId: String?,
    title: String,
    owner: Job,
): AgentDiagnosticLogger =
    AgentDiagnosticLogger { event ->
        agentTaskRuntime.record(event, scheduleId, title, owner)
        val message = event.toLogMessage()
        when (event.type) {
            AgentDiagnosticEventType.RUN_FAILED,
            AgentDiagnosticEventType.RUN_CANCELLED,
            -> Log.w(AGENT_DIAGNOSTIC_TAG, message)

            else -> Log.i(AGENT_DIAGNOSTIC_TAG, message)
        }
    }

internal fun AgentDiagnosticEvent.toLogMessage(): String = buildString {
    append("event=")
    append(type.name.lowercase())
    append(" run_id=")
    append(runId)
    append(" actor=")
    append(actor)
    when (type) {
        AgentDiagnosticEventType.CONTEXT_UPDATED -> contextMetrics?.let {
            append(" estimated_input=").append(it.estimatedInput)
            append(" actual_input=").append(it.actualInput)
            append(" input_budget=").append(it.capacity)
            append(" capacity_source=").append(it.capacitySource)
            append(" metadata_state=").append(it.metadataState)
            append(" uncertain=").append(it.uncertain)
            append(" compactions=").append(it.compactions)
            it.compactionReason?.let { reason -> append(" compaction_reason=").append(reason.name) }
        }
        AgentDiagnosticEventType.RUN_STARTED -> {
            append(" available_tools=")
            append(availableToolCount)
            append(" max_tool_rounds=")
            append(maxToolRounds)
        }

        AgentDiagnosticEventType.MODEL_ROUND_STARTED -> {
            append(" model_round=")
            append(modelRound)
            append(" completed_tool_rounds=")
            append(toolRound)
        }

        AgentDiagnosticEventType.TOOL_STARTED,
        AgentDiagnosticEventType.TOOL_FINISHED,
        -> {
            append(" model_round=")
            append(modelRound)
            append(" tool_round=")
            append(toolRound)
            append(" tool_call=")
            append(toolCall)
            append(" tool=")
            append(toolName)
            toolStatus?.let {
                append(" status=")
                append(it)
            }
            toolCode?.let {
                append(" code=")
                append(it)
            }
            toolReason?.let {
                append(" reason=")
                append(it.name)
            }
            errorType?.let {
                append(" error=")
                append(it)
            }
            if (type == AgentDiagnosticEventType.TOOL_FINISHED) {
                append(" duration_ms=")
                append(durationMs)
            }
        }

        AgentDiagnosticEventType.RUN_COMPLETED,
        AgentDiagnosticEventType.RUN_CANCELLED,
        AgentDiagnosticEventType.RUN_FAILED,
        -> {
            contextFailure?.let { append(" context_failure=").append(it.name) }
            append(" model_rounds=")
            append(modelRound)
            append(" tool_rounds=")
            append(toolRound)
            append(" tool_calls=")
            append(toolCall)
            append(" duration_ms=")
            append(durationMs)
            errorType?.let {
                append(" error=")
                append(it)
            }
        }
    }
}

private const val AGENT_DIAGNOSTIC_TAG = "MochiAgent"
