package com.example.mochi_pet.core.followup

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Test

class WatchPredicateTest {
    private fun snapshot(json: String) = Json.parseToJsonElement(json).jsonObject
    private val empty = JsonObject(emptyMap())

    @Test
    fun evaluatesNamedInputsWithPrecedenceAndLazyConditional() {
        val predicate = WatchPredicate(
            "current.item.inStock && !current.seller.closed ? " +
                "current.item.price + 2 * 5 <= baseline.item.price * 0.9 || current.item.free : null"
        )
        val current = snapshot("""{"item":{"inStock":true,"price":80,"free":false},"seller":{"closed":false}}""")
        assertEquals(true, predicate.evaluate(current, snapshot("""{"item":{"price":100}}""")))
        assertEquals(false, predicate.evaluate(current, snapshot("""{"item":{"price":99}}""")))
        assertNull(predicate.evaluate(snapshot("""{"item":{"inStock":false},"seller":{"closed":false}}"""), empty))
        assertEquals(true, WatchPredicate("true ? true : current.absent").evaluate(empty, empty))
    }

    @Test
    fun supportsScopedArrayCallbacksAndFilteredLengths() {
        val current = snapshot(
            """{"pr":{"headSha":"a","checksSha":"a","required":[
                {"status":"success","ids":[1,2]},{"status":"success","ids":[2,3]}]}}"""
        )
        val predicate = WatchPredicate(
            "current.pr.checksSha === current.pr.headSha && current.pr.required.length > 0 && " +
                "current.pr.required.every(c => c.status === 'success' && c.ids.some((id) => id === 2)) && " +
                "current.pr.required.filter(c => c.ids.some(id => id !== 1 && id > 2)).length === 1"
        )
        assertEquals(true, predicate.evaluate(current, empty))
        assertEquals(false, predicate.evaluate(snapshot("""{"pr":{"headSha":"a","checksSha":"a","required":[]}}"""), empty))
    }

    @Test
    fun unknownCannotBecomeAMatchThroughNegationOrPartialResults() {
        val current = snapshot("""{"flag":"true","value":null,"rows":[{"ok":true},{"ok":false},{}]}""")
        for (expression in listOf(
            "!current.missing", "!(current.flag === true)", "current.flag !== false",
            "!(current.value < 1)", "!(1 / 0 > 1)", "!(false && current.missing)",
            "true || current.missing", "!current.rows.every(r => r.ok)",
            "current.rows.some(r => r.ok)", "current.rows.filter(r => r.ok).length > 0"
        )) {
            assertNull(expression, WatchPredicate(expression).evaluate(current, empty))
        }
    }

    @Test
    fun rejectsUnsupportedGrammarAndExcessiveNestingWithoutEchoingInput() {
        for (expression in listOf(
            "", "current.ok == true", "current.ok = true", "true; false", "current['secret']",
            "current.__proto__.ok", "current.constructor", "current.a.map(x => x)",
            "current.a.every(x => fetch(x))", "current.a.some(x => x.ok) && x.ok",
            "current.a.filter(x => 1)", "1 && true", "true + 2 > 0", "!".repeat(1000) + "true",
            "true" + " ".repeat(2048), "(".repeat(100) + "true" + ")".repeat(100)
        )) {
            val error = assertThrows(IllegalArgumentException::class.java) { WatchPredicate(expression) }
            assertEquals("Invalid or overly complex watch predicate.", error.message)
        }
    }

    @Test
    fun oversizedArraysAndExhaustedEvaluationBudgetAreUnknown() {
        fun rows(size: Int) = snapshot("""{"rows":[${List(size) { "true" }.joinToString()}]}""")
        assertNull(WatchPredicate("current.rows.length > 0").evaluate(rows(257), empty))
        val predicate = WatchPredicate("current.rows.every(a => current.rows.every(b => a && b))")
        assertNull(predicate.evaluate(rows(128), empty))
        assertEquals(true, predicate.evaluate(rows(3), empty))
    }
}
