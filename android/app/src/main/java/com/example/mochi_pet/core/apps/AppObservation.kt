package com.example.mochi_pet.core.apps

import com.example.mochi_pet.core.agent.tool.ToolErrorCode
import com.example.mochi_pet.core.media.MediaFailure
import java.text.Normalizer
import kotlin.time.TimeSource
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.add
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

private val confidential = Regex(
    "密码|口令|验证码|校验码|动态码|密钥|助记词|银行卡|身份证|password|passcode|one.?time.?code|verification.?code|" +
        "\\b(?:otp|pin|cvv|cvc|bearer)\\b|api.?key|secret|private.?key|(?:\\p{Nd}[ -]?){4,8}$|(?:\\p{Nd}[ -]?){12,}|[A-Za-z0-9_+/=-]{24,}",
    RegexOption.IGNORE_CASE,
)

internal fun ordinaryAppText(text: String): Boolean =
    !confidential.containsMatchIn(Normalizer.normalize(text, Normalizer.Form.NFKC)) &&
        text.none { Character.getType(it) == Character.FORMAT.toInt() || it == '\u2028' || it == '\u2029' }

internal fun AppUiSnapshot.sameContent(other: AppUiSnapshot): Boolean =
    elements.size == other.elements.size && elements.indices.all { index ->
        elements[index].copy(ref = "") == other.elements[index].copy(ref = "")
    }

internal fun AppUiSnapshot.compact(): JsonObject = buildJsonObject {
    val controls = elements.filter { it.actions.isNotEmpty() }
    val labels = elements.filter { it.actions.isEmpty() }.map { it.label }.distinct()
    put("foreground", true)
    put("readable", elements.isNotEmpty())
    if (controls.isEmpty()) {
        put("state", when {
            labels.isNotEmpty() -> "text_only"
            emptyReason == "root_not_visible" || emptyReason == "empty_accessibility_tree" -> "empty_root"
            else -> "unreadable"
        })
        put("reason", if (labels.isNotEmpty()) "text_only" else emptyReason ?: "no_readable_elements")
        if (elements.isEmpty()) put("recovery", "handoff_or_return")
    }
    val scope = controls.firstOrNull()?.ref?.substringBefore('.')?.takeIf { prefix ->
        controls.indices.all { controls[it].ref == "$prefix.$it" }
    }
    if (scope != null) put("scope", scope)
    put("controls", buildJsonArray {
        for ((index, control) in controls.withIndex()) add(buildJsonArray {
            if (scope != null) add(index) else add(control.ref)
            add(control.label)
            add(control.actions.joinToString(" "))
            (control.role?.name?.lowercase() ?: control.kind?.takeIf { control.checked != null })?.let { add(it) }
            control.checked?.let { add(it) }
        })
    })
    if (labels.isNotEmpty()) put("text", buildJsonArray { labels.forEach { add(it) } })
    put("truncated", truncated)
}

internal data class AppPages(
    val latest: AppUiSnapshot?, val observed: Int, val labels: List<String>, val partial: Boolean,
)

internal suspend fun collectPages(
    platform: AppPlatform, id: String, action: AppUiAction, ref: String, owner: String,
    initial: AppUiSnapshot?, pages: Int, checkActive: suspend () -> Unit,
): AppPages {
    checkActive()
    val direction = action.name.lowercase()
    val forward = action == AppUiAction.SCROLL_FORWARD
    val key = initial?.elements?.singleOrNull { it.ref == ref && direction in it.actions }?.listKey
        ?: throw MediaFailure(ToolErrorCode.STALE_REF, "Read the app and select a current list before paging.")
    var current = initial
    var nextRef = ref
    val start = TimeSource.Monotonic.markNow()
    val earlier = mutableListOf<String>()
    var previous = emptyList<String>()
    var size = 0
    var observed = 0
    var partial = false
    while (observed < pages && start.elapsedNow().inWholeSeconds < 40) {
        val screen = current ?: break
        val labels = screen.elements.filter { it.listKey == key && it.actions.none { a -> a.startsWith("scroll_") } }
            .map { it.label }
        partial = partial || screen.truncated
        // Remove only the shared edge; different items may have identical labels.
        val ordered = if (forward) labels else labels.asReversed()
        if (ordered.isEmpty() || ordered == previous) break
        val overlap = (minOf(previous.size, ordered.size) downTo 1).firstOrNull { count ->
            previous.subList(previous.size - count, previous.size) == ordered.subList(0, count)
        } ?: 0
        for (label in ordered.drop(overlap)) {
            if (earlier.size >= 60 || size + label.length > 2400) {
                partial = true
                break
            }
            earlier += label
            size += label.length
        }
        previous = ordered
        if (partial && observed > 0) break
        checkActive()
        current = platform.appUi(id, action, nextRef, null, owner, checkActive)
        checkActive()
        val fresh = current ?: break
        observed++
        nextRef = fresh.elements.singleOrNull { it.listKey == key && direction in it.actions }?.ref ?: break
    }
    val labels = if (forward) earlier else earlier.asReversed()
    return AppPages(current, observed, labels, partial || observed < pages || current?.truncated != false)
}
