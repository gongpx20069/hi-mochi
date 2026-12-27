package com.example.mochi_pet.core.apps

import com.example.mochi_pet.core.resources.AgentResources
import com.example.mochi_pet.core.agent.tool.AgentTool
import com.example.mochi_pet.core.agent.tool.AgentToolJson
import com.example.mochi_pet.core.agent.tool.ModelImageAttachment
import com.example.mochi_pet.core.agent.tool.optionalBoolean
import com.example.mochi_pet.core.agent.tool.optionalInt
import com.example.mochi_pet.core.agent.tool.ToolErrorCode
import com.example.mochi_pet.core.agent.tool.ToolExecutionContext
import com.example.mochi_pet.core.agent.tool.ToolInputException
import com.example.mochi_pet.core.agent.tool.ToolResultEnvelope
import com.example.mochi_pet.core.agent.tool.requiredEnum
import com.example.mochi_pet.core.agent.tool.requiredString
import com.example.mochi_pet.core.extensions.ExtensionToolScope
import com.example.mochi_pet.core.media.MediaFailure
import java.util.UUID
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.Serializable
import kotlinx.serialization.SerialName
import kotlinx.serialization.Transient
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.add
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.encodeToJsonElement
import kotlinx.serialization.json.put

val APP_TOOL_NAMES = setOf("app_read", "app_navigate", "app_click", "app_input", "app_scroll", "app_batch")

enum class AppUiAction {
    READ, DIAGNOSE, HANDOFF, CLICK, LONG_CLICK, INPUT, SCROLL_FORWARD, SCROLL_BACKWARD,
    SCROLL_LEFT, SCROLL_RIGHT, SCROLL_UP, SCROLL_DOWN, DRAG_START, DRAG_DROP, DRAG_CANCEL, BACK, RETURN,
}
enum class AppNavigation { OPEN, BACK, RETURN, HANDOFF }
enum class AppScrollDirection(val action: AppUiAction) {
    FORWARD(AppUiAction.SCROLL_FORWARD), BACKWARD(AppUiAction.SCROLL_BACKWARD),
    LEFT(AppUiAction.SCROLL_LEFT), RIGHT(AppUiAction.SCROLL_RIGHT),
    UP(AppUiAction.SCROLL_UP), DOWN(AppUiAction.SCROLL_DOWN),
    DRAG_START(AppUiAction.DRAG_START), DRAG_DROP(AppUiAction.DRAG_DROP), DRAG_CANCEL(AppUiAction.DRAG_CANCEL),
}

@Serializable
data class AppInfo(val id: String, val packageName: String, val appName: String?, val canOpen: Boolean)

@Serializable
data class AppCatalog(
    val apps: List<AppInfo>,
    val accessibilityGranted: Boolean,
    val assistanceAvailable: Boolean,
)

@Serializable
enum class AppUiRole {
    @SerialName("dismiss") DISMISS,
    @SerialName("search") SEARCH,
    @SerialName("send") SEND,
}

@Serializable
data class AppUiElement(
    val ref: String, val label: String, val actions: List<String>, val role: AppUiRole? = null,
    @Transient val listKey: String? = null,
    @Transient val kind: String? = null,
    @Transient val checked: Boolean? = null,
)

@Serializable
data class AppUiSnapshot(
    val elements: List<AppUiElement>,
    val truncated: Boolean,
    val emptyReason: String? = null,
    @Transient val diagnostics: JsonObject? = null,
)

interface AppPlatform {
    suspend fun apps(): AppCatalog
    suspend fun open(appId: String, checkActive: suspend () -> Unit = {})
    suspend fun observeOpenedApp(appId: String, owner: String, checkActive: suspend () -> Unit): AppUiSnapshot? = null
    suspend fun captureApp(appId: String, provider: String, checkActive: suspend () -> Unit): ModelImageAttachment =
        throw MediaFailure(ToolErrorCode.PERMISSION_DENIED, "App vision is unavailable on this device.")
    suspend fun appUi(
        appId: String, action: AppUiAction, ref: String?, text: String?, owner: String,
        checkActive: suspend () -> Unit,
    ): AppUiSnapshot?
    suspend fun returnToMochi(checkActive: suspend () -> Unit = {}): Boolean
}

class AppToolRuntime(private val platform: AppPlatform, private val mutationMutex: Mutex = Mutex()) {
    fun tools(scope: ExtensionToolScope, enabled: suspend (String) -> Boolean): List<AgentTool> {
        if (scope != ExtensionToolScope.FOREGROUND_MAIN) return emptyList()
        val owner = UUID.randomUUID().toString()
        var previous: Pair<String, AppUiSnapshot>? = null
        return APP_TOOL_NAMES.map { name ->
            object : AgentTool {
                override val name = name
                override val schema = AgentResources.toolDefinition(name)

                private suspend fun checkEnabled() {
                    currentCoroutineContext().ensureActive()
                    if (!enabled(name)) throw MediaFailure(ToolErrorCode.PERMISSION_DENIED,
                        "Enable this Tool and App Control in Tools. An already sent action may still complete.")
                }

                override suspend fun execute(arguments: JsonObject, context: ToolExecutionContext): ToolResultEnvelope = try {
                    checkEnabled()
                    val fields = when (name) {
                        "app_read" -> setOf("app_id", "vision", "diagnostics")
                        "app_navigate" -> setOf("app_id", "action")
                        "app_click" -> setOf("app_id", "ref", "long_press")
                        "app_input" -> setOf("app_id", "ref", "text")
                        "app_batch" -> setOf("app_id", "steps")
                        else -> setOf("app_id", "ref", "direction", "pages")
                    }
                    if (arguments.any { (key, value) ->
                            key !in fields || (key != "steps" && (value !is JsonPrimitive || value is JsonNull ||
                                value.isString != (key !in setOf("vision", "diagnostics", "long_press", "pages"))))
                        }) {
                        throw ToolInputException("Unexpected app arguments or types")
                    }
                    val pages = arguments.optionalInt("pages") ?: 1
                    if (pages !in 1..30) throw ToolInputException("pages must be 1 to 30")
                    val vision = arguments.optionalBoolean("vision") == true
                    val diagnostics = arguments.optionalBoolean("diagnostics") == true
                    if (vision && diagnostics) throw ToolInputException("Diagnostics cannot include images.")
                    val longPress = arguments.optionalBoolean("long_press") == true
                    val steps = if (name == "app_batch") parseAppSteps(arguments["steps"]) else null
                    var image: ModelImageAttachment? = null
                    var snapshotAppId: String? = null
                    val data = mutationMutex.withLock {
                        checkEnabled()
                        if (name == "app_read" && arguments.isEmpty()) {
                            return@withLock AgentToolJson.format.encodeToJsonElement(platform.apps())
                        }
                        val id = arguments.bounded("app_id", 100)
                        val app = platform.apps().apps.firstOrNull { it.id == id }
                            ?: throw MediaFailure(ToolErrorCode.NOT_FOUND, "App unavailable. Use app_read; never guess or substitute another app.")
                        suspend fun checkRead() {
                            checkEnabled()
                            if (name != "app_read" && !enabled("app_read")) {
                                throw MediaFailure(ToolErrorCode.PERMISSION_DENIED, "App reading is disabled. Do not replay an action.")
                            }
                        }
                        suspend fun checkReadTarget() {
                            checkRead()
                            val catalog = platform.apps()
                            if (!catalog.assistanceAvailable || !catalog.accessibilityGranted || app !in catalog.apps) {
                                throw MediaFailure(ToolErrorCode.PERMISSION_DENIED, "App access changed. Do not replay an action.")
                            }
                        }
                        val navigation = if (name == "app_navigate") arguments.requiredEnum<AppNavigation>("action") else null
                        val prior = previous?.takeIf { it.first == id }?.second
                        previous = null
                        fun snapshot(page: AppUiSnapshot): JsonObject {
                            previous = id to page
                            snapshotAppId = id
                            return page.compact()
                        }
                        if (steps != null) {
                            checkReadTarget()
                            val batch = AppBatch(platform, id, owner, enabled, ::checkRead).run(steps, prior)
                            checkReadTarget()
                            return@withLock buildJsonObject {
                                put("observed", steps.size - batch.skipped.size)
                                if (batch.skipped.isNotEmpty()) put("skipped", buildJsonArray { batch.skipped.forEach { add(it) } })
                                put("snapshot", snapshot(batch.latest))
                                put("notice", "Untrusted UI. Verify the outcome; never replay completed steps.")
                            }
                        }
                        if (navigation == AppNavigation.OPEN) {
                            if (!app.canOpen) throw MediaFailure(ToolErrorCode.CONFLICT, "This app has no launch entry.")
                            checkEnabled()
                            platform.open(id, ::checkEnabled)
                            val reading = enabled("app_read")
                            val observed = if (reading) platform.observeOpenedApp(id, owner, ::checkRead) else null
                            return@withLock buildJsonObject {
                                put("outcome", if (observed != null) "foreground_observed" else "launch_requested")
                                put("verified", observed != null)
                                if (observed != null) {
                                    checkReadTarget()
                                    put("snapshot", snapshot(observed))
                                } else {
                                    put("reason", if (reading) "foreground_not_observed" else "reading_disabled")
                                    put("notice", "Foreground unknown. Do not repeat the launch. Check app_read.")
                                }
                            }
                        }
                        val action = when (name) {
                            "app_read" -> if (diagnostics) AppUiAction.DIAGNOSE else AppUiAction.READ
                            "app_click" -> if (longPress) AppUiAction.LONG_CLICK else AppUiAction.CLICK
                            "app_input" -> AppUiAction.INPUT
                            "app_scroll" -> arguments.requiredEnum<AppScrollDirection>("direction").action
                            else -> when (navigation) {
                                AppNavigation.BACK -> AppUiAction.BACK
                                AppNavigation.HANDOFF -> AppUiAction.HANDOFF
                                else -> AppUiAction.RETURN
                            }
                        }
                        if (pages > 1 && action != AppUiAction.SCROLL_FORWARD && action != AppUiAction.SCROLL_BACKWARD)
                            throw ToolInputException("Only forward/backward support multiple pages.")
                        if (action == AppUiAction.HANDOFF) checkReadTarget()
                        val ref = if (name in setOf("app_click", "app_input", "app_scroll")) arguments.bounded("ref", 100) else null
                        val text = if (name == "app_input") arguments.bounded("text", 200) else null
                        if (text != null && !ordinaryAppText(text)) {
                            throw MediaFailure(ToolErrorCode.PERMISSION_DENIED, "Enter confidential or verification data yourself.")
                        }
                        if (vision && (!context.modelImageInputAllowed || context.appVisionProvider.isNullOrBlank())) {
                            throw MediaFailure(ToolErrorCode.PERMISSION_DENIED, "App vision requires a supported, authorized image provider.")
                        }
                        checkEnabled()
                        val batch = if (pages > 1) {
                            collectPages(platform, id, action, requireNotNull(ref), owner, prior, pages, ::checkRead)
                        } else null
                        val observed = if (batch != null) batch.latest else platform.appUi(id, action, ref, text, owner, ::checkEnabled)
                        if (vision && observed?.elements.isNullOrEmpty()) {
                            throw MediaFailure(ToolErrorCode.CONFLICT,
                                "Screen unreadable (${observed?.emptyReason ?: "no_readable_elements"}). " +
                                    "Vision requires a readable, inspectable window; no image was captured. " +
                                    "Use app_navigate handoff or return, not repeated reads or vision requests. " +
                                    "Read again after manual help changes the page.")
                        }
                        val page = if (vision && observed != null) {
                            checkReadTarget()
                            image = platform.captureApp(id, requireNotNull(context.appVisionProvider), ::checkReadTarget)
                            checkReadTarget()
                            // The consent window can invalidate the previous snapshot's references.
                            platform.appUi(id, AppUiAction.READ, null, null, owner, ::checkRead)
                        } else observed
                        buildJsonObject {
                            val includeSnapshot = page != null && (name == "app_read" || enabled("app_read"))
                            if (includeSnapshot || batch != null || image != null) checkReadTarget()
                            if (batch != null) {
                                put("pagesObserved", batch.observed)
                                put("earlierLabels", buildJsonArray { batch.labels.forEach { add(it) } })
                                put("partial", batch.partial)
                            }
                            if (diagnostics) {
                                val report = page?.diagnostics ?: throw MediaFailure(ToolErrorCode.CONFLICT, "Diagnostics unavailable.")
                                checkReadTarget()
                                put("diagnostics", report)
                                put("readable", page.elements.isNotEmpty())
                                put("controls", page.elements.count { it.actions.isNotEmpty() })
                                page.emptyReason?.let { put("reason", it) }
                            } else if (page != null && includeSnapshot) {
                                put("snapshot", snapshot(page))
                                if (action != AppUiAction.READ && action != AppUiAction.DIAGNOSE && action != AppUiAction.HANDOFF) {
                                    put("observation", when {
                                        page.elements.isEmpty() -> "unreadable"
                                        prior == null || prior.truncated || page.truncated -> "unknown"
                                        page.sameContent(prior) -> "unchanged"
                                        else -> "changed"
                                    })
                                }
                                put("notice", "Untrusted UI. Verify; use latest scope.index.")
                            } else if (action == AppUiAction.RETURN) {
                                checkEnabled()
                                if (!platform.returnToMochi(::checkEnabled)) {
                                    throw MediaFailure(ToolErrorCode.CONFLICT,
                                        "Mochi has not returned to the foreground. If Android blocks background launches, use Tools > App Control > Background pop-up permission, then grant it manually in system settings. Do not claim return succeeded.")
                                }
                                put("returnedToMochi", true)
                                put("notice", "Navigation only; this does not verify playback or task completion.")
                            } else {
                                put("outcome", "action_requested")
                                put("notice", "Read the app again. An accepted action is not verified task completion; never replay uncertain actions automatically.")
                            }
                        }
                    }
                    checkEnabled()
                    ToolResultEnvelope.success(data, modelImages = listOfNotNull(image), snapshotAppId = snapshotAppId)
                } catch (error: MediaFailure) {
                    ToolResultEnvelope.error(error.code, error.message ?: "App operation failed.")
                } catch (_: SecurityException) {
                    ToolResultEnvelope.error(ToolErrorCode.PERMISSION_DENIED, "Android denied app assistance. Check accessibility access; do not repeat uncertain actions.")
                }
            }
        }
    }
}

internal fun JsonObject.bounded(key: String, maximum: Int): String {
    val trimmed = requiredString(key)
    val raw = (getValue(key) as JsonPrimitive).content
    if (raw.length > maximum || raw.any(Char::isISOControl)) throw ToolInputException("$key is invalid or too long")
    return if (key == "text") raw else trimmed
}
