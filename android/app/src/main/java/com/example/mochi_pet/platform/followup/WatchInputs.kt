package com.example.mochi_pet.platform.followup

import com.example.mochi_pet.core.agent.tool.requiredString
import com.example.mochi_pet.core.followup.Observation
import com.example.mochi_pet.core.followup.WatchPredicate
import com.example.mochi_pet.platform.browser.BrowserFollowUpObserver
import com.example.mochi_pet.platform.browser.values
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

@Serializable
data class WatchInput(val name: String, val arguments: JsonObject, val page: BrowserTarget? = null) {
    val title get() = page?.title ?: "${arguments.requiredString("owner")}/${arguments.requiredString("repo")}#${arguments["pull_number"]}"
    override fun toString() = "WatchInput(<redacted>)"
}

@Serializable
@SerialName("inputs")
data class InputPlan(val inputs: List<WatchInput>, val predicate: String, val baseline: JsonObject) : WatchTarget {
    override val source get() = if (inputs.any { it.page != null }) "web_inputs" else "inputs"
    override val title get() = inputs.joinToString { it.title }.take(160)
    fun replies(progress: JsonObject?): JsonObject? {
        if (progress == null) return null
        return buildJsonObject {
            for (input in inputs) {
                if (input.page == null || input.page.rule != null) continue
                val saved = progress[input.name] as? JsonObject ?: continue
                if (saved["replied"] == JsonPrimitive(true)) put(input.name, saved)
            }
        }.takeIf { it.isNotEmpty() }
    }
    fun sameSubject(other: InputPlan) = predicate == other.predicate && inputs.size == other.inputs.size &&
        inputs.zip(other.inputs).all { (a, b) ->
            a.name == b.name && a.arguments == b.arguments && a.page?.url == b.page?.url
        }
    override fun toString() = "InputPlan(${inputs.size})"
}

internal class WatchInputs(
    private val browser: BrowserFollowUpObserver,
    private val readPull: suspend (JsonObject) -> JsonObject,
) {
    suspend fun bind(args: JsonObject, requireBrowser: suspend () -> Unit): InputPlan {
        require(args.keys == setOf("inputs", "predicate")) { "Use inputs and predicate together." }
        val items = requireNotNull(args["inputs"] as? JsonArray)
        require(items.size in 1..4) { "Use one to four named inputs." }
        val expression = args.requiredString("predicate")
        val predicate = WatchPredicate(expression)
        val baseline = linkedMapOf<String, JsonObject>()
        val inputs = items.map { item ->
            require(item is JsonObject && item.keys.all { it in setOf("name", "source", "arguments") })
            val name = item.requiredString("name")
            require(name.matches(Regex("[a-zA-Z][a-zA-Z0-9_]{0,31}")) && name !in baseline) { "Use unique input names." }
            val params = requireNotNull(item["arguments"] as? JsonObject) { "Supply the source arguments." }
            when (item.requiredString("source")) {
                "github_pr" -> {
                    baseline[name] = readPull(params)
                    WatchInput(name, params)
                }
                "browser" -> {
                    requireBrowser()
                    val page = browser.bindInput(params)
                    baseline[name] = page.rule?.takeIf { it.fields.isNotEmpty() }?.values(page.baseline) ?: flag(page, false)
                    WatchInput(name, params, page)
                }
                else -> throw IllegalArgumentException("Unsupported read-only input.")
            }
        }
        val plan = InputPlan(inputs, expression, JsonObject(baseline))
        when (predicate.evaluate(plan.baseline, plan.baseline)) {
            null -> error("Cannot evaluate predicate. Verify the input fields and types.")
            true -> error("The condition is already satisfied. Report it instead of waiting.")
            false -> return plan
        }
    }

    suspend fun observe(plan: InputPlan, progress: JsonObject?, onProgress: (JsonObject?) -> Unit = {}): Observation {
        val current = linkedMapOf<String, JsonObject>()
        var replies = plan.replies(progress)
        onProgress(replies)
        for (input in plan.inputs) {
            val page = input.page
            val saved = replies?.get(input.name) as? JsonObject
            current[input.name] = when {
                page == null -> readPull(input.arguments)
                saved != null -> saved
                else -> when (val sample = browser.observe(page)) {
                    is Observation.Progress -> sample.data
                    is Observation.Match -> flag(page, true, sample.evidence).also { value ->
                        if (page.rule == null) {
                            replies = JsonObject(replies.orEmpty() + (input.name to value))
                            onProgress(replies)
                        }
                    }
                    Observation.Waiting -> flag(page, false)
                    else -> return sample
                }
            }
        }
        val snapshot = JsonObject(current)
        return when (WatchPredicate(plan.predicate).evaluate(snapshot, plan.baseline)) {
            true -> Observation.Match(snapshot.toString())
            false -> Observation.Waiting
            null -> Observation.Unavailable
        }
    }

    private fun flag(page: BrowserTarget, matched: Boolean, preview: String? = null) = buildJsonObject {
        put(if (page.rule == null) "replied" else "matched", matched)
        if (page.peer.isNotEmpty()) put("peer", page.peer)
        preview?.let { put("preview", it.take(128)) }
    }
}
