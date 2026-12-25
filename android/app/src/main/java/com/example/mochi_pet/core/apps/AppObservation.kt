package com.example.mochi_pet.core.apps

import com.example.mochi_pet.core.agent.tool.ToolErrorCode
import com.example.mochi_pet.core.media.MediaFailure
import java.text.Normalizer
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

// Keep all actionable rows self-contained: every observation rotates the reference scope.
internal fun AppUiSnapshot.compact(previous: AppUiSnapshot? = null): JsonObject = buildJsonObject {
    val controls = elements.filter { it.actions.isNotEmpty() }
    val labels = elements.filter { it.actions.isEmpty() }.map { it.label }.distinct()
    val sameText = labels.isNotEmpty() && !truncated && previous?.truncated == false &&
        previous.elements.filter { it.actions.isEmpty() }.map { it.label } == labels &&
        previous.elements.map { it.copy(ref = "") } == elements.map { it.copy(ref = "") }
    put("controls", buildJsonArray {
        for (control in controls) add(buildJsonArray {
            add(control.ref)
            add(control.label)
            add(control.actions.joinToString(" "))
            control.role?.let { add(it.name.lowercase()) }
        })
    })
    if (sameText) put("textUnchanged", true)
    else if (labels.isNotEmpty()) put("text", buildJsonArray { labels.forEach { add(it) } })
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
    val key = initial?.elements?.singleOrNull { it.ref == ref && direction in it.actions }?.listKey
        ?: throw MediaFailure(ToolErrorCode.STALE_REF, "Read the app and select a current list before paging.")
    var current = initial
    var nextRef = ref
    val earlier = linkedSetOf<String>()
    val seen = mutableSetOf<List<String>>()
    var size = 0
    var observed = 0
    var partial = false
    while (observed < pages) {
        val screen = current ?: break
        val labels = screen.elements.filter { it.listKey == key && it.actions.none { a -> a.startsWith("scroll_") } }
            .map { it.label }
        if (labels.isEmpty() || !seen.add(labels)) break
        partial = partial || screen.truncated
        for (label in labels) {
            if (label in earlier) continue
            if (earlier.size >= 60 || size + label.length > 2400) {
                partial = true
                break
            }
            earlier += label
            size += label.length
        }
        if (partial && observed > 0) break
        checkActive()
        current = platform.appUi(id, action, nextRef, null, owner, checkActive)
        checkActive()
        val fresh = current ?: break
        observed++
        nextRef = fresh.elements.singleOrNull { it.listKey == key && direction in it.actions }?.ref ?: break
    }
    return AppPages(current, observed, earlier.toList(), partial || observed < pages || current?.truncated != false)
}
