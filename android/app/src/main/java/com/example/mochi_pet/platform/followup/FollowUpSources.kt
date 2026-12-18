package com.example.mochi_pet.platform.followup

import com.example.mochi_pet.core.agent.tool.requiredString
import com.example.mochi_pet.core.agentlink.AgentLinkResultState
import com.example.mochi_pet.core.browser.BrowserMode
import com.example.mochi_pet.core.followup.FollowUpObserver
import com.example.mochi_pet.core.followup.FollowUpOutcome
import com.example.mochi_pet.core.followup.FollowUpWatch
import com.example.mochi_pet.core.followup.Observation
import com.example.mochi_pet.core.model.CalendarEvent
import com.example.mochi_pet.platform.browser.BrowserFollowUpObserver
import com.example.mochi_pet.platform.browser.PageMark
import com.example.mochi_pet.platform.browser.PageRule
import com.example.mochi_pet.core.followup.FollowUpManager
import kotlinx.serialization.SerialName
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
    fun permits(target: WatchTarget) = target is BrowserTarget && source == target.source &&
        rule == target.rule && peer == target.peer && url == target.url
    override fun toString() = "FollowUpEvent($source, $outcome)"
}

@Serializable
sealed interface WatchTarget {
    val source: String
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
    override fun toString() = "BrowserTarget(<redacted>)"
}

@Serializable
enum class LocalCondition(val source: String, val status: String) {
    STARTED("calendar", "Waiting for event start"),
    ENDED("calendar", "Waiting for event end"),
    CHANGED("calendar", "Waiting for event changes"),
    FINISHED("schedule", "Waiting for a run to finish"),
    SUCCESS("schedule", "Waiting for a successful run"),
    FAILED("schedule", "Waiting for a failed run"),
}

@Serializable
@SerialName("local")
data class LocalTarget(val id: String, val title: String, val condition: LocalCondition, val baseline: Long) : WatchTarget {
    override val source get() = condition.source
    override fun toString() = "LocalTarget($condition)"
}

// Existing encrypted watches contain a bare browser target, without a discriminator.
internal object WatchTargetCodec : JsonTransformingSerializer<WatchTarget>(WatchTarget.serializer()) {
    override fun transformDeserialize(element: JsonElement): JsonElement =
        if (element is JsonObject && "type" !in element && "url" in element) {
            JsonObject(element + ("type" to JsonPrimitive("browser")))
        } else element
}

internal class FollowUpSources(
    private val browser: BrowserFollowUpObserver,
    private val availableTools: suspend (Set<String>) -> Set<String>,
    private val calendar: suspend (String) -> CalendarEvent?,
    private val scheduleName: suspend (String) -> String?,
    private val finished: suspend (String, Long, String?) -> String?,
    private val subscriptions: suspend () -> AgentLinkResultState,
    private val submit: suspend (String, FollowUpEvent) -> Unit,
    private val now: () -> Long = System::currentTimeMillis,
) : FollowUpObserver<WatchTarget> {
    override val serializer = WatchTargetCodec
    override fun source(target: WatchTarget) = target.source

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
        val required = when (source) {
            "browser" -> setOf("follow_up", "browser_read", "browser_navigate")
            "calendar" -> setOf("follow_up", "manage_mochi_calendar")
            "schedule" -> setOf("follow_up", "manage_mochi_schedule")
            else -> throw IllegalArgumentException("Unsupported follow-up source.")
        }
        return availableTools(required).containsAll(required)
    }

    override suspend fun bind(source: String, arguments: JsonObject, deadline: Long): WatchTarget {
        if (source == "browser") return browser.bind(arguments)
        require(arguments.keys == setOf("target_id", "condition")) { "Use target_id and condition for a local watch." }
        val id = arguments.requiredString("target_id")
        require(id.length in 1..256 && id.none(Char::isISOControl)) { "Use the exact returned target ID." }
        val name = arguments.requiredString("condition")
        val condition = LocalCondition.entries.singleOrNull { it.source == source && it.name.lowercase() == name }
            ?: throw IllegalArgumentException("Unsupported condition for this source.")
        if (source == "schedule") {
            val title = checkNotNull(scheduleName(id)) { "Schedule not found. List schedules first." }
            return LocalTarget(id, title, condition, now())
        }
        val event = checkNotNull(calendar(id)?.takeUnless { it.cancelled }) { "Calendar event not found." }
        require(event.recurrenceRule == null || '@' in id) { "Use a specific occurrence ID." }
        if (condition != LocalCondition.CHANGED) {
            val time = requireNotNull(event.boundary(condition)) { "The event has no end time." }
            require(time > now() && time < deadline) { "The event boundary must be in the future and before expiry." }
        }
        return LocalTarget(id, event.title, condition, event.revision)
    }

    private fun CalendarEvent.boundary(condition: LocalCondition) =
        (if (condition == LocalCondition.STARTED) startAt else endAt)?.toEpochMilli()

    override fun sameSubject(previous: WatchTarget, target: WatchTarget) = when (target) {
        is BrowserTarget -> previous is BrowserTarget && browser.sameSubject(previous, target)
        is LocalTarget -> previous is LocalTarget && previous.id == target.id && previous.condition == target.condition
    }

    override fun canReuse(previous: WatchTarget, target: WatchTarget) =
        target !is BrowserTarget || target.rule != null || previous == target

    override suspend fun observe(target: WatchTarget): Observation = when (target) {
        is BrowserTarget -> browser.observe(target)
        is LocalTarget -> if (target.source == "calendar") observeEvent(target) else observeRun(target)
    }

    private suspend fun observeEvent(target: LocalTarget): Observation {
        val event = calendar(target.id)?.takeUnless { it.cancelled } ?: return Observation.Ambiguous
        val matches = if (target.condition == LocalCondition.CHANGED) event.revision != target.baseline
        else now() >= (event.boundary(target.condition) ?: return Observation.Unavailable)
        return if (matches) Observation.Match(target.condition.name.lowercase()) else Observation.Waiting
    }

    private suspend fun observeRun(target: LocalTarget): Observation {
        val filter = target.condition.takeUnless { it == LocalCondition.FINISHED }?.name
        val state = finished(target.id, target.baseline, filter)
        return when {
            state != null -> Observation.Match(state.lowercase())
            scheduleName(target.id) == null -> Observation.Ambiguous
            else -> Observation.Waiting
        }
    }

    override fun describe(target: WatchTarget) = when (target) {
        is BrowserTarget -> browser.describe(target)
        is LocalTarget -> buildJsonObject {
            put("target_id", target.id)
            put("condition", target.condition.name.lowercase())
        }
    }

    override suspend fun dispatch(watch: FollowUpWatch<WatchTarget>, outcome: FollowUpOutcome, evidence: String?) {
        val target = watch.target
        val state = when {
            outcome != FollowUpOutcome.MATCHED -> outcome.name.lowercase()
            target is BrowserTarget && target.rule == null -> "reply"
            else -> "changed"
        }
        val page = target as? BrowserTarget
        submit(watch.id, FollowUpEvent(watch.originalTask, page?.url.orEmpty(), page?.peer.orEmpty(),
            state, evidence, watch.expiresAt, page?.rule, target.source, (target as? LocalTarget)?.title?.take(120)))
    }
}
