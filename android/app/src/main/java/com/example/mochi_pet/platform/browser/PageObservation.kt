package com.example.mochi_pet.platform.browser

import com.example.mochi_pet.core.resources.AgentResourceCatalog
import com.example.mochi_pet.core.followup.Condition
import com.example.mochi_pet.core.followup.Logic
import com.example.mochi_pet.core.followup.evaluate
import com.example.mochi_pet.core.followup.leaves
import kotlinx.serialization.Serializable
import kotlinx.serialization.Transient
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.decodeFromJsonElement
import kotlinx.serialization.json.put

enum class PageCondition { UNREAD, TEXT_CHANGED, NUMBER_BELOW, BUTTON_ENABLED, NEW_ITEM, CUSTOM, FIELDS }

@Serializable
data class PageValue(val label: String, val type: String)

@Serializable
data class PageRule(
    val condition: PageCondition,
    val label: String = "",
    val threshold: String? = null,
    val expression: JsonObject? = null,
    val fields: Map<String, PageValue> = emptyMap(),
) {
    init {
        require((condition == PageCondition.CUSTOM) == (expression != null)) { "Invalid condition expression." }
        require(label.length <= 100 && label.none(Char::isISOControl) &&
            (condition == PageCondition.UNREAD || condition == PageCondition.CUSTOM || condition == PageCondition.FIELDS || label.isNotBlank())) { "Use an exact visible label." }
        require(if (condition == PageCondition.FIELDS) fields.size in 1..8 else fields.isEmpty())
        require(if (condition == PageCondition.NUMBER_BELOW) {
            threshold != null && decimal.matches(threshold)
        } else threshold == null) { "Only number_below takes a non-negative decimal threshold." }
    }

    @Transient internal val test = when (condition) {
        PageCondition.FIELDS -> Condition.Group(Logic.ALL, fields.map { (name, field) ->
            require(name.matches(Regex("[a-zA-Z][a-zA-Z0-9_]{0,31}")) && field.label.isNotBlank() &&
                field.label.length <= 100 && field.label.none(Char::isISOControl))
            Condition.Leaf(when (field.type) {
                "number" -> PagePredicate(Binding(PageSource.NUMBER, field.label), Comparison.INCREASED)
                "button" -> PagePredicate(Binding(PageSource.BUTTON, field.label), Comparison.ENABLED)
                else -> throw IllegalArgumentException("Fields support number or button.")
            })
        })
        PageCondition.CUSTOM -> parsePageConditions(requireNotNull(expression))
        PageCondition.UNREAD -> Condition.Leaf(PagePredicate(Binding(PageSource.INBOX, label), Comparison.UNREAD))
        PageCondition.NEW_ITEM -> Condition.Leaf(PagePredicate(Binding(PageSource.LIST, label), Comparison.NEW_ITEM))
        PageCondition.NUMBER_BELOW -> Condition.Leaf(PagePredicate(Binding(PageSource.NUMBER, label), Comparison.LT, threshold))
        PageCondition.BUTTON_ENABLED -> Condition.Leaf(PagePredicate(Binding(PageSource.BUTTON, label), Comparison.ENABLED))
        PageCondition.TEXT_CHANGED -> Condition.Leaf(PagePredicate(Binding(PageSource.TEXT, label), Comparison.CHANGED))
    }
    @Transient internal val bindings = test.leaves().map { it.binding }.distinct().also {
        require(fields.isEmpty() || it.size == fields.size) { "Use distinct field bindings." }
    }

    override fun toString() = "PageRule($condition)"
}

@Serializable
data class PageMark(val digest: String, val unread: Int, val number: String? = null)

@Serializable
internal data class PageField(val key: String, val name: String, val value: String, val unread: Int = 0, val slot: Int = 0) {
    override fun toString() = "PageField(<redacted>)"
}

internal fun PageRule.readFields(result: JsonObject): List<PageField>? {
    val fields = result["fields"]?.let { Json.decodeFromJsonElement<List<PageField>>(it) } ?: return null
    if (fields.size !in 1..64 || fields.distinctBy { it.slot to it.key }.size != fields.size) return null
    if (fields.any { it.key.length !in 1..256 || it.name.length !in 1..100 || it.value.length !in 1..256 || it.unread < 0 }) return null
    if (fields.any { it.slot !in bindings.indices }) return null
    for ((index, binding) in bindings.withIndex()) {
        val group = fields.filter { it.slot == index }
        val multiple = binding.source == PageSource.LIST || (binding.source == PageSource.INBOX && binding.label.isEmpty())
        if (group.isEmpty() || (!multiple && group.size != 1)) return null
        if (binding.source == PageSource.NUMBER && amount(group.single().value) == null) return null
    }
    return fields
}

private val price = Regex("""([¥￥$€£]?)\s*(\d{1,12}(?:\.\d{1,6})?)\s*(元|USD|CNY|EUR|GBP)?""")
private fun amount(value: String) = price.matchEntire(value)?.groupValues?.get(2)?.toBigDecimal()

// Keep legacy keys for existing watches; isolate all slots in expressions.
private fun PageRule.identity(field: PageField) =
    AgentResourceCatalog.sha256(if (expression == null && fields.isEmpty()) field.key else "${field.slot}:${field.key}")

internal fun PageRule.baseline(fields: List<PageField>): Map<String, PageMark> {
    val increased = test.leaves().filter { it.operator == Comparison.INCREASED && it.binding.source == PageSource.NUMBER }
        .map { bindings.indexOf(it.binding) }
    val marks = fields.associate {
        val number = if (it.slot in increased) amount(it.value)?.toPlainString() else null
        identity(it) to PageMark(AgentResourceCatalog.sha256(it.value), it.unread, number)
    }
    check(this.fields.isNotEmpty() || compare(fields, marks)["state"] == JsonPrimitive("waiting")) {
        "The condition is already satisfied. Report it instead of waiting."
    }
    return marks
}

private fun PagePredicate.matches(field: PageField, old: PageMark?): Boolean {
    val text = field.value
    return when (operator) {
        Comparison.UNREAD -> field.unread > 0 && (old == null || field.unread > old.unread ||
            (field.unread == old.unread && AgentResourceCatalog.sha256(text) != old.digest))
        Comparison.NEW_ITEM -> old == null
        Comparison.CHANGED -> old != null && AgentResourceCatalog.sha256(text) != old.digest
        Comparison.ENABLED -> text == "enabled"
        Comparison.CONTAINS, Comparison.APPEARS -> text.contains(checkNotNull(value))
        Comparison.DISAPPEARS -> !text.contains(checkNotNull(value))
        Comparison.INCREASED -> if (binding.source == PageSource.INBOX) field.unread > (old?.unread ?: 0)
            else checkNotNull(amount(text)) > checkNotNull(old?.number).toBigDecimal()
        Comparison.LT -> checkNotNull(amount(text)) < checkNotNull(value).toBigDecimal()
        Comparison.GT -> checkNotNull(amount(text)) > checkNotNull(value).toBigDecimal()
        Comparison.EQ -> if (binding.source == PageSource.NUMBER) {
            checkNotNull(amount(text)).compareTo(checkNotNull(value).toBigDecimal()) == 0
        } else text == value
    }
}

internal fun PageRule.values(marks: Map<String, PageMark>): JsonObject = buildJsonObject {
    require(fields.size == marks.size)
    fields.keys.zip(marks.values).forEach { (name, mark) ->
        if (mark.number != null) put(name, mark.number.toBigDecimal())
        else put(name, mark.digest == AgentResourceCatalog.sha256("enabled"))
    }
}

internal fun PageRule.compare(fields: List<PageField>, previous: Map<String, PageMark>): JsonObject {
    if (this.fields.isNotEmpty()) {
        val marks = baseline(fields.sortedBy { it.slot })
        return buildJsonObject {
            if (marks.keys != previous.keys) put("state", "unavailable") else {
                put("state", "sample")
                put("values", values(marks))
            }
        }
    }
    val samples = fields.associateWith { previous[identity(it)] }
    val groups = fields.groupBy { it.slot }
    val evidence = test.evaluate { node ->
        val group = groups[bindings.indexOf(node.binding)] ?: return@evaluate null
        if (node.binding.source != PageSource.LIST && group.none { samples[it] != null }) return@evaluate null
        group.filter { node.matches(it, samples[it]) }.map {
            when {
                node.binding.source != PageSource.INBOX -> "${it.name}: ${it.value}"
                node.operator == Comparison.NEW_ITEM -> "${it.name}: new conversation"
                else -> "${it.name}: ${it.unread} unread"
            }
        }
    } ?: return buildJsonObject { put("state", "unavailable") }
    return buildJsonObject {
        if (evidence.isNotEmpty()) {
            put("state", "changed")
            put("preview", evidence.distinct().joinToString("\n").take(1000))
        } else put("state", "waiting")
    }
}

// Model arguments are JSON literals, never executable code, selectors or navigation targets.
internal fun pageObservationScript(rule: PageRule) = """
    (() => {
      const targets = ${rule.bindings.joinToString(",", "[", "]") { "['${it.source}',${JsonPrimitive(it.label)}]" }};
      const text = e => (e.innerText || '').trim().replace(/\s+/g,' ');
      const visible = e => {
        const r = e.getBoundingClientRect(), s = getComputedStyle(e);
        return r.width && r.height && r.top < innerHeight && r.left < innerWidth && r.bottom > 0 && r.right > 0 &&
          s.visibility === 'visible' && s.opacity !== '0' &&
          !e.closest('input,textarea,select,[contenteditable],[aria-hidden=true],[hidden]');
      };
      const all = document.querySelectorAll('body *');
      if (!document.body || all.length > 12000) return JSON.stringify({state:'unavailable'});
      const find = (root, selector) => Array.from(root.querySelectorAll(selector)).filter(visible);
      function collect(kind, label) {
        const fail = () => null;
        const fields = [];
        if (kind === 'INBOX') {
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
        } else if (kind === 'BUTTON') {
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
          if (kind === 'LIST') {
            if (!next.matches('ul,ol,[role=list]')) return fail();
            for (const item of find(next,':scope > li,:scope > [role=listitem]')) {
              const value = text(item);
              if (value.length > 256 || item.dataset.id?.length > 256) return fail();
              fields.push({key:item.dataset.id || value,name:label,value});
            }
          } else {
            const value = text(next);
            if (value.length > 256) return fail();
            const unit = kind === 'NUMBER' ? value.replace(/[\d.\s]/g,'') : '';
            fields.push({key:next.tagName + ':' + unit,name:label,value});
          }
        }
        return fields;
      }
      const fields = [];
      for (const [slot, target] of targets.entries()) {
        const group = collect(...target);
        if (!group?.length || fields.length + group.length > 64) return JSON.stringify({state:'unavailable'});
        for (const field of group) fields.push({...field,slot});
      }
      return JSON.stringify({fields});
    })()
""".trimIndent()
