package com.example.mochi_pet.platform.followup

import com.example.mochi_pet.core.agentlink.AgentLinkResultState
import com.example.mochi_pet.core.browser.BrowserMode
import com.example.mochi_pet.core.followup.FollowUpObserver
import com.example.mochi_pet.core.followup.FollowUpOutcome
import com.example.mochi_pet.core.followup.FollowUpRound
import com.example.mochi_pet.core.followup.FollowUpWatch
import com.example.mochi_pet.core.followup.Observation
import com.example.mochi_pet.platform.browser.BrowserFollowUpObserver
import com.example.mochi_pet.platform.browser.PageMark
import com.example.mochi_pet.platform.browser.PageRule
import com.example.mochi_pet.core.followup.FollowUpManager
import com.example.mochi_pet.core.followup.DEFAULT_INTERVAL_MINUTES
import com.example.mochi_pet.core.followup.FollowUpRequest
import com.example.mochi_pet.core.followup.followUpTime
import com.example.mochi_pet.core.channels.ConversationTask
import com.example.mochi_pet.core.resources.AgentPromptMessage
import kotlinx.serialization.SerialName
import kotlinx.serialization.json.Json
import okhttp3.HttpUrl.Companion.toHttpUrl
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.JsonTransformingSerializer
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

typealias Watch = FollowUpWatch<WatchTarget>
typealias FollowUps = FollowUpManager<WatchTarget>

@Serializable
sealed interface WatchTarget {
    val source: String
    val title: String
}

@Serializable
internal data class FollowUpEvent(
    val originalTask: String,
    val url: String,
    val peer: String,
    val outcome: String,
    val preview: String?,
    val expiresAt: Long,
    val rule: PageRule? = null,
    val source: String = "browser",
    val title: String? = null,
    val intervalMinutes: Int = DEFAULT_INTERVAL_MINUTES,
    val context: String? = null,
    val request: FollowUpRequest? = null,
    val evidence: JsonObject? = null,
) {
    fun permits(target: WatchTarget) = target is BrowserTarget && source == target.source &&
        rule == target.rule && peer == target.peer && url == target.url

    fun prompt(original: ConversationTask?, triggeredAt: Long, canContinue: Boolean): String {
        val data = buildJsonObject {
            put("source", source)
            put("original_request", buildJsonObject {
                (original?.createdAt ?: request?.time)?.let { put("time", followUpTime(it)) }
                put("content", original?.query ?: request?.content)
            })
            context?.let { put("context", it) }
            put("triggered_at", followUpTime(triggeredAt))
            put("outcome", outcome)
            put("evidence", evidence ?: buildJsonObject {
                if (url.isNotEmpty()) put("url", url)
                if (peer.isNotEmpty()) put("peer", peer)
                preview?.let { put("preview", it) }
            })
        }
        return buildString {
            appendLine(AgentPromptMessage.FOLLOW_UP_EVENT.text)
            if (canContinue) {
                appendLine(AgentPromptMessage.FOLLOW_UP_BROWSER.text)
                if (rule == null) appendLine(AgentPromptMessage.FOLLOW_UP_REPLY.text)
            }
            appendLine()
            append("Follow-up event:\n$data")
        }
    }
    override fun toString() = "FollowUpEvent($source, $outcome)"
}

@Serializable
@SerialName("browser")
data class BrowserTarget(
    val url: String,
    val mode: BrowserMode,
    val peer: String = "",
    val sent: String = "",
    val layout: String = "",
    val rule: PageRule? = null,
    val baseline: Map<String, PageMark> = emptyMap(),
) : WatchTarget {
    override val source get() = "browser"
    override val title get() = peer.ifEmpty { rule?.label.orEmpty() }.ifEmpty { url.toHttpUrl().host }
    override fun toString() = "BrowserTarget(<redacted>)"
}

// Accept both web formats and retire only local watches, never the underlying plans or events.
internal object WatchListCodec : JsonTransformingSerializer<List<Watch>>(
    ListSerializer(FollowUpWatch.serializer(WatchTarget.serializer())),
) {
    override fun transformDeserialize(element: JsonElement): JsonElement {
        require(element is JsonArray)
        return JsonArray(element.mapNotNull { item ->
            require(item is JsonObject)
            val target = item["target"]
            require(target is JsonObject)
            when (target["type"]) {
                JsonPrimitive("local") -> null
                null -> JsonObject(item + ("target" to JsonObject(target + ("type" to JsonPrimitive("browser")))))
                else -> item
            }
        })
    }
}

internal class FollowUpSources(
    private val browser: BrowserFollowUpObserver,
    private val availableTools: suspend (Set<String>) -> Set<String>,
    private val subscriptions: suspend () -> AgentLinkResultState,
    private val workBuddyStatus: suspend (String) -> String?,
    private val submit: suspend (String, FollowUpEvent) -> Unit,
    private val readPull: suspend (JsonObject) -> JsonObject = { publicPullRequest.read(it) },
) : FollowUpObserver<WatchTarget> {
    private val inputs = WatchInputs(browser, readPull)
    private companion object {
        val publicPullRequest by lazy { PublicPullRequest() }
    }
    override val serializer = WatchListCodec
    override fun source(target: WatchTarget) = target.source

    override suspend fun checkSubscription(source: String, targetId: String) = buildJsonObject {
        require(source in setOf("agentlink", "workbuddy") && targetId.length in 1..256) {
            "Use an AgentLink operation ID or WorkBuddy message ID."
        }
        check("follow_up" in availableTools(setOf("follow_up"))) { "Follow-up is disabled." }
        if (source == "workbuddy") {
            val status = checkNotNull(workBuddyStatus(targetId)) { "No readable WorkBuddy subscription. Do not resend." }
            put("source", source)
            put("target_id", targetId)
            put("managed_by", source)
            put("last_known_state", status)
            put("active", status == "waiting")
            return@buildJsonObject
        }
        val state = subscriptions()
        check(state.canAnnounce && state.error == null) { "AgentLink receipts are unavailable." }
        val task = checkNotNull(state.tasks.singleOrNull {
            it.taskId == targetId && it.machineId in state.readableMachineIds
        }) { "No unique readable subscription for this operation. Do not resubmit." }
        put("source", source)
        put("target_id", task.taskId)
        put("managed_by", "agentlink")
        put("last_known_state", task.receipt?.state ?: "awaiting_receipt")
        put("active", task.receipt?.terminal != true)
    }

    override suspend fun enabled(source: String): Boolean {
        require(source in setOf("browser", "inputs", "web_inputs")) { "Unsupported follow-up source." }
        val required = if (source == "inputs") setOf("follow_up") else setOf("follow_up", "browser_read", "browser_navigate")
        return availableTools(required).containsAll(required)
    }

    override suspend fun bind(source: String, arguments: JsonObject): WatchTarget {
        if (source == "inputs") return inputs.bind(arguments) { check(enabled("browser")) { "Enable browser tools first." } }
        require(source == "browser") { "Only browser watches can be created." }
        return browser.bind(arguments)
    }

    override fun sameSubject(previous: WatchTarget, target: WatchTarget) = when {
        previous is BrowserTarget && target is BrowserTarget -> browser.sameSubject(previous, target)
        previous is InputPlan && target is InputPlan -> previous.sameSubject(target)
        else -> false
    }

    override fun canReuse(previous: WatchTarget, target: WatchTarget) =
        target is InputPlan || (target is BrowserTarget && target.rule != null) || previous == target

    override fun newRound(): FollowUpRound<WatchTarget> {
        val pulls = mutableMapOf<JsonObject, Result<JsonObject>>()
        var limited: PullRateLimit? = null
        val round = WatchInputs(browser) { args ->
            pulls.getOrPut(args) {
                limited?.let { throw it }
                try {
                    Result.success(readPull(args))
                } catch (error: java.io.IOException) {
                    Result.failure(error)
                }
            }.getOrThrow()
        }
        return FollowUpRound { watch, onProgress ->
            when (val target = watch.target) {
                is BrowserTarget -> browser.observe(target)
                is InputPlan -> try {
                    round.observe(target, watch.progress, onProgress)
                } catch (limit: PullRateLimit) {
                    limited = limit
                    Observation.RateLimited(limit.retryAt)
                }
            }
        }
    }

    override fun describe(target: WatchTarget) = when (target) {
        is BrowserTarget -> browser.describe(target)
        is InputPlan -> buildJsonObject { put("title", target.title) }
    }

    override suspend fun dispatch(watch: Watch, outcome: FollowUpOutcome, evidence: String?) {
        val target = watch.target
        val web = target as? BrowserTarget
        val state = when {
            outcome != FollowUpOutcome.MATCHED -> outcome.name.lowercase()
            web == null -> "matched"
            web.rule == null -> "reply"
            else -> "changed"
        }
        val snapshot = when {
            target !is InputPlan || outcome == FollowUpOutcome.DISABLED -> null
            evidence != null -> Json.decodeFromString<JsonObject>(evidence)
            else -> target.replies(watch.progress)
        }
        submit(watch.id, FollowUpEvent(watch.originalTask, web?.url.orEmpty(), web?.peer.orEmpty(),
            state, evidence.takeIf { web != null }, watch.expiresAt, web?.rule, if (web == null) "tool" else "browser",
            title = target.title, intervalMinutes = watch.intervalMinutes, context = watch.context, request = watch.request,
            evidence = snapshot))
    }
}
