package com.example.mochi_pet.platform.followup

import com.example.mochi_pet.core.agentlink.AgentLinkResultState
import com.example.mochi_pet.core.browser.BrowserMode
import com.example.mochi_pet.core.followup.FollowUpObserver
import com.example.mochi_pet.core.followup.FollowUpOutcome
import com.example.mochi_pet.core.followup.FollowUpWatch
import com.example.mochi_pet.core.followup.Observation
import com.example.mochi_pet.platform.browser.BrowserFollowUpObserver
import com.example.mochi_pet.platform.browser.PageMark
import com.example.mochi_pet.platform.browser.PageRule
import com.example.mochi_pet.core.followup.FollowUpManager
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.JsonTransformingSerializer
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

typealias Watch = FollowUpWatch<BrowserTarget>
typealias FollowUps = FollowUpManager<BrowserTarget>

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
) {
    fun permits(target: BrowserTarget) = source == target.source &&
        rule == target.rule && peer == target.peer && url == target.url
    override fun toString() = "FollowUpEvent($source, $outcome)"
}

@Serializable
data class BrowserTarget(
    val url: String,
    val mode: BrowserMode,
    val peer: String = "",
    val sent: String = "",
    val layout: String = "",
    val rule: PageRule? = null,
    val baseline: Map<String, PageMark> = emptyMap(),
) {
    val source get() = "browser"
    override fun toString() = "BrowserTarget(<redacted>)"
}

// Accept both web formats and retire only local watches, never the underlying plans or events.
internal object WatchListCodec : JsonTransformingSerializer<List<Watch>>(
    ListSerializer(FollowUpWatch.serializer(BrowserTarget.serializer())),
) {
    override fun transformDeserialize(element: JsonElement): JsonElement {
        require(element is JsonArray)
        return JsonArray(element.mapNotNull { item ->
            require(item is JsonObject)
            val target = item["target"]
            require(target is JsonObject)
            when (target["type"]) {
                JsonPrimitive("local") -> null
                JsonPrimitive("browser") -> JsonObject(item + ("target" to JsonObject(target - "type")))
                else -> item
            }
        })
    }
}

internal class FollowUpSources(
    private val browser: BrowserFollowUpObserver,
    private val availableTools: suspend (Set<String>) -> Set<String>,
    private val subscriptions: suspend () -> AgentLinkResultState,
    private val submit: suspend (String, FollowUpEvent) -> Unit,
) : FollowUpObserver<BrowserTarget> {
    override val serializer = WatchListCodec
    override fun source(target: BrowserTarget) = target.source

    override suspend fun checkSubscription(source: String, targetId: String) = buildJsonObject {
        require(source == "agentlink" && targetId.length in 1..256) { "Use a submitted AgentLink operation ID." }
        check("follow_up" in availableTools(setOf("follow_up"))) { "Follow-up is disabled." }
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
        require(source == "browser") { "Only browser watches can be created." }
        val required = setOf("follow_up", "browser_read", "browser_navigate")
        return availableTools(required).containsAll(required)
    }

    override suspend fun bind(source: String, arguments: JsonObject): BrowserTarget {
        require(source == "browser") { "Only browser watches can be created." }
        return browser.bind(arguments)
    }

    override fun sameSubject(previous: BrowserTarget, target: BrowserTarget) = browser.sameSubject(previous, target)

    override fun canReuse(previous: BrowserTarget, target: BrowserTarget) = target.rule != null || previous == target

    override suspend fun observe(target: BrowserTarget): Observation = browser.observe(target)

    override fun describe(target: BrowserTarget) = browser.describe(target)

    override suspend fun dispatch(watch: Watch, outcome: FollowUpOutcome, evidence: String?) {
        val target = watch.target
        val state = when {
            outcome != FollowUpOutcome.MATCHED -> outcome.name.lowercase()
            target.rule == null -> "reply"
            else -> "changed"
        }
        submit(watch.id, FollowUpEvent(watch.originalTask, target.url, target.peer,
            state, evidence, watch.expiresAt, target.rule, target.source))
    }
}
