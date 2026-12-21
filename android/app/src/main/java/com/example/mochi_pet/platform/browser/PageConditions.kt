package com.example.mochi_pet.platform.browser

import com.example.mochi_pet.core.followup.parseConditions
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

internal enum class PageSource { TEXT, NUMBER, BUTTON, LIST, INBOX }
internal enum class Comparison { CHANGED, EQ, CONTAINS, LT, GT, INCREASED, APPEARS, DISAPPEARS, ENABLED, NEW_ITEM, UNREAD }
internal data class Binding(val source: PageSource, val label: String)

internal data class PagePredicate(val binding: Binding, val operator: Comparison, val value: String? = null)

private fun JsonElement?.literal(field: String, limit: Int): String {
    require(this is JsonPrimitive && isString && content.isNotBlank() &&
        content.length <= limit && content.none(Char::isISOControl)) { "Use a short literal $field." }
    return content
}

internal val decimal = Regex("""\d{1,12}(\.\d{1,6})?""")

internal fun parsePageConditions(root: JsonObject) =
    parseConditions(root) { node ->
        require(node.keys.all { it in setOf("target", "operator", "value") }) {
            "Use at most eight conditions with only target, operator and optional value."
            }
        val target = node["target"].literal("target", 100)
        val op = node["operator"].literal("operator", 24)
        val operator = Comparison.entries.firstOrNull { it.name.lowercase() == op }
            ?: throw IllegalArgumentException("Unsupported comparison.")
        val value = node["value"]
        val source = when (operator) {
            Comparison.LT, Comparison.GT -> PageSource.NUMBER
            Comparison.EQ -> if (value is JsonPrimitive && value.isString) PageSource.TEXT else PageSource.NUMBER
            Comparison.INCREASED -> if (target == "unread_count") PageSource.INBOX else PageSource.NUMBER
            Comparison.ENABLED -> PageSource.BUTTON
            Comparison.NEW_ITEM -> if (target == "conversation_list") PageSource.INBOX else PageSource.LIST
            Comparison.UNREAD -> PageSource.INBOX
            else -> PageSource.TEXT
        }
        val operand = when (operator) {
            Comparison.LT, Comparison.GT, Comparison.EQ -> if (source == PageSource.NUMBER) {
                require(value is JsonPrimitive && !value.isString && decimal.matches(value.content)) {
                    "Use a non-negative decimal number."
                }
                value.content
            } else value.literal("value", 256)
            Comparison.CONTAINS, Comparison.APPEARS, Comparison.DISAPPEARS -> value.literal("value", 256)
            else -> {
                require(value == null) { "$op does not take a value." }
                null
            }
        }
        val label = if (source == PageSource.INBOX && (operator != Comparison.UNREAD || target == "inbox")) "" else target
        PagePredicate(Binding(source, label), operator, operand)
}
