package com.example.mochi_pet.core.followup

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject

internal enum class Logic { ALL, ANY, NOT }

internal sealed interface Condition<out T> {
    class Leaf<T>(val predicate: T) : Condition<T>
    class Group<T>(val logic: Logic, val children: List<Condition<T>>) : Condition<T>
}

internal fun <T> Condition<T>.leaves(): List<T> = when (this) {
    is Condition.Leaf -> listOf(predicate)
    is Condition.Group -> children.flatMap { it.leaves() }
}

// Null means unavailable, not false. A partial sample cannot satisfy even a negated condition.
internal fun <T> Condition<T>.evaluate(sample: (T) -> List<String>?): List<String>? = when (this) {
    is Condition.Leaf -> sample(predicate)
    is Condition.Group -> {
        val results = children.map { it.evaluate(sample) ?: return null }
        when (logic) {
            Logic.ALL -> if (results.all { it.isNotEmpty() }) results.flatten() else emptyList()
            Logic.ANY -> results.flatten()
            Logic.NOT -> if (results.single().isEmpty()) listOf("Negated condition matched") else emptyList()
        }
    }
}

internal fun <T> parseConditions(root: JsonObject, predicate: (JsonObject) -> T): Condition<T> {
    var leaves = 0
    fun parse(node: JsonElement, depth: Int): Condition<T> {
        require(node is JsonObject) { "Expected a condition object." }
        val key = node.keys.singleOrNull()
        val logic = Logic.entries.firstOrNull { it.name.lowercase() == key }
        if (logic == null) {
            require(++leaves <= 8) { "Use at most eight conditions." }
            return Condition.Leaf(predicate(node))
        }
        require(depth < 2) { "Use at most two nested logic groups." }
        val child = node.getValue(logic.name.lowercase())
        val items = if (logic == Logic.NOT) listOf(child) else {
            require(child is JsonArray && child.size in 1..8) { "A group needs 1-8 conditions." }
            child
        }
        return Condition.Group(logic, items.map { parse(it, depth + 1) })
    }
    return parse(root, 0)
}
