package com.example.mochi_pet.platform.browser

import com.example.mochi_pet.core.resources.AgentResourceCatalog
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.decodeFromJsonElement
import kotlinx.serialization.json.put

enum class PageCondition { UNREAD, TEXT_CHANGED, NUMBER_BELOW, BUTTON_ENABLED, NEW_ITEM }

@Serializable
data class PageRule(val condition: PageCondition, val label: String = "", val threshold: String? = null) {
    init {
        require(label.length <= 100 && label.none(Char::isISOControl) &&
            (condition == PageCondition.UNREAD || label.isNotBlank())) { "Use an exact visible label." }
        require(if (condition == PageCondition.NUMBER_BELOW) {
            threshold != null && threshold.matches(Regex("""\d{1,12}(\.\d{1,6})?"""))
        } else threshold == null) { "Only number_below takes a non-negative decimal threshold." }
    }

    override fun toString() = "PageRule($condition)"
}

@Serializable
data class PageMark(val digest: String, val unread: Int)

@Serializable
internal data class PageField(val key: String, val name: String, val value: String, val unread: Int = 0) {
    override fun toString() = "PageField(<redacted>)"
}

internal fun PageRule.readFields(result: JsonObject): List<PageField>? {
    val fields = result["fields"]?.let { Json.decodeFromJsonElement<List<PageField>>(it) } ?: return null
    if (fields.size !in 1..64 || fields.distinctBy { it.key }.size != fields.size) return null
    if (fields.any { it.key.length !in 1..256 || it.name.length !in 1..100 || it.value.length !in 1..256 || it.unread < 0 }) return null
    if (condition != PageCondition.NEW_ITEM && (condition != PageCondition.UNREAD || label.isNotEmpty()) && fields.size != 1) return null
    if (condition == PageCondition.NUMBER_BELOW && amount(fields.single().value) == null) return null
    return fields
}

private val price = Regex("""([¥￥$€£]?)\s*(\d{1,12}(?:\.\d{1,6})?)\s*(元|USD|CNY|EUR|GBP)?""")
private fun amount(value: String) = price.matchEntire(value)?.groupValues?.get(2)?.toBigDecimal()

private fun PageRule.matches(field: PageField) = when (condition) {
    PageCondition.NUMBER_BELOW -> checkNotNull(amount(field.value)) < checkNotNull(threshold).toBigDecimal()
    PageCondition.BUTTON_ENABLED -> field.value == "enabled"
    else -> false
}

internal fun PageRule.baseline(fields: List<PageField>): Map<String, PageMark> {
    check(fields.none { matches(it) }) { "The condition is already satisfied. Report it instead of waiting." }
    return fields.associate {
        AgentResourceCatalog.sha256(it.key) to PageMark(AgentResourceCatalog.sha256(it.value), it.unread)
    }
}

internal fun PageRule.compare(fields: List<PageField>, previous: Map<String, PageMark>): JsonObject {
    var overlap = false
    val changed = fields.filter { field ->
        val old = previous[AgentResourceCatalog.sha256(field.key)]
        if (old != null) overlap = true
        when (condition) {
            PageCondition.UNREAD -> field.unread > 0 && (old == null || field.unread > old.unread ||
                (field.unread == old.unread && AgentResourceCatalog.sha256(field.value) != old.digest))
            PageCondition.NEW_ITEM -> old == null
            PageCondition.TEXT_CHANGED -> old != null && AgentResourceCatalog.sha256(field.value) != old.digest
            else -> old != null && matches(field)
        }
    }
    return buildJsonObject {
        when {
            !overlap && condition != PageCondition.NEW_ITEM -> put("state", "unavailable")
            changed.isEmpty() -> put("state", "waiting")
            else -> {
                put("state", "changed")
                put("preview", changed.joinToString("\n") {
                    if (condition == PageCondition.UNREAD) "${it.name}: ${it.unread} unread" else "${it.name}: ${it.value}"
                }.take(1000))
            }
        }
    }
}

// Model arguments are JSON literals, never executable code, selectors or navigation targets.
internal fun pageObservationScript(rule: PageRule) = """
    (() => {
      const kind = ${JsonPrimitive(rule.condition.name)}, label = ${JsonPrimitive(rule.label)};
      const fail = () => JSON.stringify({state:'unavailable'});
      const text = e => (e.innerText || '').trim().replace(/\s+/g,' ');
      const visible = e => {
        const r = e.getBoundingClientRect(), s = getComputedStyle(e);
        return r.width && r.height && r.top < innerHeight && r.left < innerWidth && r.bottom > 0 && r.right > 0 &&
          s.visibility === 'visible' && s.opacity !== '0' &&
          !e.closest('input,textarea,select,[contenteditable],[aria-hidden=true],[hidden]');
      };
      const all = document.querySelectorAll('body *');
      if (!document.body || all.length > 12000) return fail();
      const find = (root, selector) => Array.from(root.querySelectorAll(selector)).filter(visible);
      const fields = [];
      if (kind === 'UNREAD') {
        const rows = find(document, '[data-conversation-id],[data-chat-id],[class*="conversation-item" i],[class*="chat-item" i],[class*="session-item" i]');
        if (!rows.length || rows.length > 128) return fail();
        for (const row of rows) {
          if (rows.some(o => o !== row && row.contains(o))) continue;
          const parts = find(row, '*').filter(e => !e.childElementCount && text(e) &&
            !e.closest('time,[class*="badge" i],[class*="unread" i],[aria-label*="未读"]'));
          const preview = parts.find(e => e.hasAttribute('data-preview') || /preview|snippet/i.test(e.className)) ||
            parts.find(e => getComputedStyle(e).textOverflow === 'ellipsis' &&
              e.nextElementSibling && parseFloat(getComputedStyle(e.nextElementSibling).fontSize) <
                parseFloat(getComputedStyle(e).fontSize));
          // An unloaded name can leave just the message and timestamp. Never use the message as an identity.
          const title = find(row,'[data-peer-name]')[0] || parts[0];
          if (!title || title === preview || (!preview && parts.length < 2 && !title.hasAttribute('data-peer-name'))) continue;
          const name = text(title);
          if (!name || name.length > 100 || (label && name !== label)) continue;
          const badge = find(row, '[class*="badge" i],[class*="unread" i],[aria-label*="未读"]').map(e =>
            e.getAttribute('title') || text(e)).find(v => /^[1-9]\d{0,5}\+?$/.test(v));
          const id = row.dataset.conversationId || row.dataset.chatId || '';
          if (id.length > 128) return fail();
          fields.push({key:JSON.stringify([id,name]), name, value:preview ? text(preview).slice(0,256) : '-',
            unread:badge ? parseInt(badge,10) : 0});
        }
        if (label && fields.length !== 1) return fail();
      } else if (kind === 'BUTTON_ENABLED') {
        const buttons = find(document,'button,[role=button]').filter(e => text(e) === label);
        if (buttons.length !== 1) return fail();
        const b = buttons[0];
        const disabled = b.matches(':disabled') || b.closest('[aria-disabled=true],[inert]') ||
          getComputedStyle(b).pointerEvents === 'none';
        fields.push({key:label,name:label,value:disabled ? 'disabled' : 'enabled'});
      } else {
        const labels = Array.from(all).filter(e => !e.childElementCount && e.textContent.trim() === label && visible(e));
        if (labels.length !== 1) return fail();
        const next = labels[0].nextElementSibling;
        if (!next || !visible(next) || next.querySelector('input,textarea,select,[contenteditable]')) return fail();
        if (kind === 'NEW_ITEM') {
          if (!next.matches('ul,ol,[role=list]')) return fail();
          for (const item of find(next,':scope > li,:scope > [role=listitem]')) {
            const value = text(item);
            if (value.length > 256 || item.dataset.id?.length > 256) return fail();
            fields.push({key:item.dataset.id || value,name:label,value});
          }
        } else {
          const value = text(next);
          if (value.length > 256) return fail();
          const unit = kind === 'NUMBER_BELOW' ? value.replace(/[\d.\s]/g,'') : '';
          fields.push({key:next.tagName + ':' + unit,name:label,value});
        }
      }
      return fields.length && fields.length <= 64 ? JSON.stringify({fields}) : fail();
    })()
""".trimIndent()
