package com.example.mochi_pet.core.apps

import com.example.mochi_pet.core.agent.tool.ToolErrorCode
import com.example.mochi_pet.core.agent.tool.ToolInputException
import com.example.mochi_pet.core.agent.tool.optionalBoolean
import com.example.mochi_pet.core.agent.tool.optionalInt
import com.example.mochi_pet.core.media.MediaFailure
import kotlin.time.TimeSource
import kotlinx.coroutines.delay
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

private val conditions = setOf("if_shown", "if_not_shown", "if_on", "if_off")
private val targeting = setOf("ref", "find", "role")
private val roles = setOf("button", "input", "list", "image", "text", "switch", "checkbox", "other", "search", "dismiss")

private fun invalid(message: String): Nothing = throw ToolInputException(message)
private fun stop(message: String): Nothing = throw MediaFailure(ToolErrorCode.CONFLICT, message)

internal class AppStep(val args: JsonObject) {
    fun value(key: String) = if (key in args) args.bounded(key, 200) else null
    val tool = args.bounded("tool", 30).removePrefix("phone_")
    val permission = when (tool) {
        "launch", "key" -> "app_navigate"
        "tap" -> "app_click"
        "type" -> "app_input"
        "swipe" -> "app_scroll"
        "wait_for" -> "app_read"
        else -> invalid("Unsupported batch tool")
    }
    val condition = conditions.singleOrNull { it in args }
    val texts: List<String>

    init {
        val fields = when (tool) {
            "tap" -> targeting + "long_press"
            "type" -> targeting + "text"
            "swipe" -> targeting + setOf("direction", "until", "max_swipes")
            "key" -> setOf("key")
            "wait_for" -> setOf("text", "any", "gone", "timeout_ms", "role")
            else -> emptySet()
        }
        if (conditions.count { it in args } > 1) invalid("Use one condition per step")
        for ((key, item) in args) {
            if (key != "tool" && key !in fields && key !in conditions) invalid("Unexpected $tool argument: $key")
            when (key) {
                "any" -> if (item !is JsonArray) invalid("any requires a list of texts")
                "max_swipes", "timeout_ms", "long_press", "gone" ->
                    if (item !is JsonPrimitive || item.isString || item is JsonNull) invalid("Invalid $key")
                else -> {
                    if (item !is JsonPrimitive || !item.isString) invalid("Expected string: $key")
                    args.bounded(key, if (key == "ref") 100 else 200)
                }
            }
        }
        if ("ref" in fields) {
            if ("ref" in args && "find" in args || tool != "swipe" && "ref" !in args && "find" !in args)
                invalid("Specify one target by ref or find")
            if ("role" in args && ("find" !in args || value("role") !in roles)) invalid("Invalid find role")
        }
        val alternatives = (args["any"] as? JsonArray).orEmpty()
        if (alternatives.size > 10) invalid("At most 10 wait texts")
        texts = listOfNotNull(value("text")) + alternatives.map {
            if (it !is JsonPrimitive || !it.isString || it.content.isBlank() || it.content.length > 200 ||
                it.content.any(Char::isISOControl)) invalid("Invalid wait text")
            it.content.trim()
        }
        when (tool) {
            "key" -> if (value("key") != "back") invalid("Only back is allowed inside the selected app")
            "tap" -> args.optionalBoolean("long_press")
            "type" -> if (!ordinaryAppText(args.bounded("text", 200))) invalid("Enter confidential data yourself")
            "swipe" -> {
                if (value("direction") !in setOf("up", "down", "forward", "backward", "left", "right")) invalid("Invalid swipe direction")
                if ("max_swipes" in args && ("until" !in args || (args.optionalInt("max_swipes") ?: 0) !in 1..30))
                    invalid("max_swipes needs until and must be 1 to 30")
            }
            "wait_for" -> {
                if ("role" in args && value("role") !in roles) invalid("Invalid wait role")
                if ((texts.isEmpty() && "role" !in args) || texts.size > 10 || (args.optionalInt("timeout_ms") ?: 10000) !in 0..45000)
                    invalid("Wait for a role or 1 to 10 texts, up to 45000 ms")
                args.optionalBoolean("gone")
            }
        }
    }
}

internal fun parseAppSteps(raw: JsonElement?): List<AppStep> {
    if (raw !is JsonArray || raw.size !in 1..50) invalid("Expected 1 to 50 steps")
    return raw.mapIndexed { index, item ->
        val args = item as? JsonObject ?: invalid("Expected a step object")
        if ((args["tool"] as? JsonPrimitive)?.isString != true) invalid("Expected a tool name")
        if ("ref" in args && (index != 0 || conditions.any { it in args }))
            invalid("Use find after the first step or with a condition")
        AppStep(args)
    }
}

private fun matcher(text: String): Regex {
    val word = "[a-zA-Z0-9_]"
    val start = if (text.first().isLetterOrDigit() && text.first().code < 128) "(?<!$word)" else ""
    val end = if (text.last().isLetterOrDigit() && text.last().code < 128) "(?!$word)" else ""
    return Regex(start + Regex.escape(text) + end, RegexOption.IGNORE_CASE)
}

private fun AppUiSnapshot.shows(pattern: Regex): Boolean {
    if (elements.isEmpty()) stop("No readable elements; cannot infer absence.")
    if (elements.any { pattern.containsMatchIn(it.label) }) return true
    if (truncated) stop("Cannot infer absence from a truncated page.")
    return false
}

private fun AppUiSnapshot.allows(step: AppStep): Boolean {
    val condition = step.condition ?: return true
    val pattern = matcher(requireNotNull(step.value(condition)))
    if (condition == "if_shown" || condition == "if_not_shown") return shows(pattern) == (condition == "if_shown")
    if (truncated) stop("Cannot identify a unique switch on a truncated page.")
    val checked = elements.singleOrNull { it.checked != null && pattern.containsMatchIn(it.label) }?.checked
        ?: stop("Missing or ambiguous switch.")
    return checked == (condition == "if_on")
}

internal data class AppBatchResult(val latest: AppUiSnapshot, val skipped: List<Int>)

internal class AppBatch(
    private val platform: AppPlatform,
    private val id: String,
    private val owner: String,
    private val enabled: suspend (String) -> Boolean,
    private val checkRead: suspend () -> Unit,
) {
    private val start = TimeSource.Monotonic.markNow()
    private val elapsed get() = start.elapsedNow().inWholeMilliseconds
    private var reserve = 5000L

    suspend fun run(steps: List<AppStep>, prior: AppUiSnapshot?): AppBatchResult {
        val skipped = mutableListOf<Int>()
        var page: AppUiSnapshot? = null
        for ((index, step) in steps.withIndex()) {
            try {
                if (elapsed + reserve > 45000) stop("Insufficient time for another step.")
                val before = elapsed
                if (page == null && (step.tool != "launch" || step.condition != null)) {
                    page = if ("ref" in step.args) prior ?: stop("Read current refs first.") else read()
                }
                if (page?.allows(step) == false) {
                    skipped += index + 1
                    continue
                }
                suspend fun check() {
                    checkRead()
                    if (elapsed >= 45000) throw MediaFailure(ToolErrorCode.TIMEOUT, "Batch budget exhausted.")
                    if (step.permission != "app_read" && !enabled(step.permission))
                        throw MediaFailure(ToolErrorCode.PERMISSION_DENIED, "${step.permission} disabled.")
                }
                check()
                page = when (step.tool) {
                    "launch" -> {
                        platform.open(id, ::check)
                        platform.observeOpenedApp(id, owner, ::check) ?: stop("Launch not observed.")
                    }
                    "wait_for" -> waitFor(step, requireNotNull(page))
                    else -> act(step, requireNotNull(page), ::check)
                }
                check()
                if (step.tool != "wait_for") reserve = maxOf(reserve, elapsed - before)
            } catch (error: MediaFailure) {
                throw MediaFailure(error.code, "Stopped at ${index + 1}/${steps.size}; skipped: $skipped. " +
                    "${error.message} Later steps not run. Read before continuing; do not replay.")
            }
        }
        return AppBatchResult(requireNotNull(page), skipped)
    }

    private suspend fun read(): AppUiSnapshot =
        platform.appUi(id, AppUiAction.READ, null, null, owner, checkRead) ?: stop("Page unavailable.")

    private suspend fun waitFor(step: AppStep, initial: AppUiSnapshot): AppUiSnapshot {
        val timeout = minOf(45000L - elapsed, (step.args.optionalInt("timeout_ms") ?: 10000).toLong())
        val patterns = step.texts.map(::matcher)
        val gone = step.args.optionalBoolean("gone") == true
        val role = step.value("role")
        fun matches(page: AppUiSnapshot): Boolean {
            val found = page.elements.any { row ->
                (role == null || row.kind == role || row.role?.name?.lowercase() == role) &&
                    (patterns.isEmpty() || patterns.any { it.containsMatchIn(row.label) })
            }
            return found != gone && (!gone || (!page.truncated && page.elements.isNotEmpty()))
        }
        if (matches(initial)) return initial
        return withTimeoutOrNull(timeout) {
            var page: AppUiSnapshot
            do {
                delay(minOf(300L, timeout / 2 + 1))
                page = read()
            } while (!matches(page))
            page
        } ?: throw MediaFailure(ToolErrorCode.TIMEOUT, "Wait condition not met.")
    }

    private suspend fun act(step: AppStep, initial: AppUiSnapshot, check: suspend () -> Unit): AppUiSnapshot {
        val action = when (step.tool) {
            "tap" -> if (step.args.optionalBoolean("long_press") == true) AppUiAction.LONG_CLICK else AppUiAction.CLICK
            "type" -> AppUiAction.INPUT
            "key" -> AppUiAction.BACK
            else -> when (step.value("direction")) {
                "left" -> AppUiAction.SCROLL_LEFT
                "right" -> AppUiAction.SCROLL_RIGHT
                "up", "forward" -> AppUiAction.SCROLL_FORWARD
                else -> AppUiAction.SCROLL_BACKWARD
            }
        }
        val find = step.value("find")?.let(::matcher)
        val role = step.value("role")
        val ref = step.value("ref")
        val until = step.value("until")?.let(::matcher)
        val limit = if (until == null) 1 else step.args.optionalInt("max_swipes") ?: 10
        var page = initial
        var listKey: String? = null
        repeat(limit) { index ->
            if (until != null && page.shows(until)) return page
            if (index > 0 && elapsed + reserve > 45000) stop("Stopped after $index swipes: time budget.")
            if (page.truncated && ref == null && action != AppUiAction.BACK) stop("Use an explicit ref on truncated pages.")
            val required = action.name.lowercase()
            val target = if (action == AppUiAction.BACK) null else page.elements.singleOrNull {
                required in it.actions && when {
                    index > 0 -> it.listKey == listKey
                    ref != null -> it.ref == ref
                    else -> (find == null || find.containsMatchIn(it.label)) &&
                        (role == null || it.kind == role || it.role?.name?.lowercase() == role)
                }
            } ?: stop("Missing or ambiguous target after $index swipes.")
            if (target?.role == AppUiRole.SEND) stop("Verify the recipient and draft before sending with app_click.")
            check()
            val before = elapsed
            val next = try {
                platform.appUi(id, action, target?.ref, step.value("text"), owner, check)
            } catch (error: MediaFailure) {
                // Only re-resolve a named list for a rejected, pre-dispatch scroll. Never replay a click or input.
                if (error.code != ToolErrorCode.STALE_REF || find == null || target?.listKey == null ||
                    !required.startsWith("scroll_")) throw error
                val fresh = read()
                if (fresh.truncated || !fresh.allows(step)) stop("The scroll condition changed.")
                if (until != null && fresh.shows(until)) return fresh
                val updated = fresh.elements.singleOrNull {
                    it.listKey == target.listKey && it.label == target.label && required in it.actions
                } ?: stop("List changed or became ambiguous.")
                check()
                platform.appUi(id, action, updated.ref, null, owner, check)
            } ?: stop("No observation after dispatch.")
            reserve = maxOf(reserve, elapsed - before)
            if (target?.checked != null && action == AppUiAction.CLICK) {
                val state = next.elements.singleOrNull { it.label == target.label && it.kind == target.kind }?.checked
                if (next.truncated || state == null || state == target.checked) stop("Switch change not confirmed.")
            }
            if (until == null || next.shows(until)) return next
            listKey = target?.listKey ?: stop("Cannot track this list.")
            if (next.elements.map { it.label } == page.elements.map { it.label }) stop("No scroll progress.")
            page = next
        }
        stop("Text not found after $limit swipes.")
    }
}
