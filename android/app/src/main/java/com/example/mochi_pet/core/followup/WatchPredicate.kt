package com.example.mochi_pet.core.followup

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

internal class WatchPredicate(expression: String) {
    private val root = Parser(expression).parse()

    fun evaluate(current: JsonObject, baseline: JsonObject): Boolean? {
        val frame = Frame(current, baseline)
        val result = root.read(frame) as? Boolean
        return result.takeIf { frame.available() }
    }

    private class Frame(val current: JsonObject, val baseline: JsonObject) {
        val bindings = arrayOfNulls<JsonElement>(24)
        private val start = System.nanoTime()
        private var remaining = 8192

        fun available() = --remaining >= 0 && System.nanoTime() - start <= 50_000_000L
    }

    private enum class Kind { FIELD, UNKNOWN, BOOL, NUMBER, STRING, OBJECT, ARRAY }

    // Compile only approved operations. FIELD is checked against the snapshot at read time.
    private class Node(val kind: Kind, private val operation: (Frame) -> Any?) {
        fun read(frame: Frame): Any? = if (frame.available()) operation(frame) else null

        fun expect(vararg allowed: Kind) {
            if (kind != Kind.FIELD && kind != Kind.UNKNOWN && kind !in allowed) invalid()
        }
    }

    private class Parser(private val source: String) {
        private var offset = 0
        private var depth = 0
        private var nodes = 0
        private val names = mutableListOf<String>()
        private var token = ""

        fun parse(): Node {
            if (source.length !in 1..2048) invalid()
            advance()
            val root = expression()
            if (token.isNotEmpty()) invalid()
            root.expect(Kind.BOOL)
            return root
        }

        private fun advance(): String {
            val previous = token
            while (offset < source.length && source[offset].isWhitespace()) offset++
            token = if (offset == source.length) "" else {
                val match = TOKEN.matchAt(source, offset) ?: invalid()
                offset = match.range.last + 1
                match.value
            }
            return previous
        }

        private fun take(value: String): Boolean {
            if (token != value) return false
            advance()
            return true
        }

        private fun need(value: String) {
            if (!take(value)) invalid()
        }

        private fun node(kind: Kind, operation: (Frame) -> Any?): Node {
            if (++nodes > 128) invalid()
            return Node(kind, operation)
        }

        private fun expression(min: Int = 0): Node {
            if (++depth > 24) invalid()
            var left = when (token) {
                "!", "-", "+" -> unary(advance(), expression(7))
                else -> primary()
            }
            while (true) {
                val precedence = when (token) {
                    "||" -> 1
                    "&&" -> 2
                    "===", "!==" -> 3
                    "<", "<=", ">", ">=" -> 4
                    "+", "-" -> 5
                    "*", "/", "%" -> 6
                    else -> break
                }
                if (precedence < min) break
                left = binary(left, advance(), expression(precedence + 1))
            }
            if (min == 0 && take("?")) {
                val condition = left
                condition.expect(Kind.BOOL)
                val yes = expression()
                need(":")
                val no = expression()
                val kind = when {
                    yes.kind == Kind.UNKNOWN -> no.kind
                    no.kind == Kind.UNKNOWN -> yes.kind
                    yes.kind == no.kind -> yes.kind
                    else -> Kind.FIELD
                }
                left = node(kind) {
                    when (condition.read(it)) {
                        true -> yes.read(it)
                        false -> no.read(it)
                        else -> null
                    }
                }
            }
            depth--
            return left
        }

        private fun primary(): Node {
            val value = advance()
            var result = when (value) {
                "(" -> expression().also { need(")") }
                "true", "false" -> node(Kind.BOOL) { value == "true" }
                "null" -> node(Kind.UNKNOWN) { null }
                "current" -> node(Kind.OBJECT) { it.current }
                "baseline" -> node(Kind.OBJECT) { it.baseline }
                else -> when (value.firstOrNull() ?: invalid()) {
                    '\'', '"' -> {
                        val text = value.substring(1, value.lastIndex).replace(ESCAPE) { it.value.last().toString() }
                        node(Kind.STRING) { text }
                    }
                    in '0'..'9' -> {
                        val number = value.toDoubleOrNull()?.takeIf(Double::isFinite) ?: invalid()
                        node(Kind.NUMBER) { number }
                    }
                    else -> {
                        val index = names.indexOf(value)
                        if (index < 0) invalid()
                        node(Kind.FIELD) { unpack(it.bindings[index]) }
                    }
                }
            }
            while (take(".")) {
                val target = result
                val key = identifier()
                result = when {
                    take("(") -> arrayCall(target, key)
                    key == "length" -> {
                        target.expect(Kind.ARRAY)
                        node(Kind.NUMBER) { (target.read(it) as? JsonArray)?.size?.toDouble() }
                    }
                    else -> {
                        target.expect(Kind.OBJECT)
                        node(Kind.FIELD) { unpack((target.read(it) as? JsonObject)?.get(key)) }
                    }
                }
            }
            return result
        }

        private fun identifier(): String {
            val name = advance()
            if (!IDENTIFIER.matches(name) || name in FORBIDDEN) invalid()
            return name
        }

        private fun arrayCall(target: Node, method: String): Node {
            target.expect(Kind.ARRAY)
            if (method != "every" && method != "some" && method != "filter") invalid()
            val grouped = take("(")
            val name = identifier()
            if (name in names || name in RESERVED) invalid()
            if (grouped) need(")")
            need("=>")
            val slot = names.size
            names.add(name)
            val body = expression()
            body.expect(Kind.BOOL)
            names.removeAt(slot)
            need(")")
            return node(if (method == "filter") Kind.ARRAY else Kind.BOOL) { frame ->
                val array = target.read(frame) as? JsonArray ?: return@node null
                val matches = if (method == "filter") mutableListOf<JsonElement>() else null
                var count = 0
                for (item in array) {
                    frame.bindings[slot] = item
                    if (body.read(frame) as? Boolean ?: return@node null) {
                        count++
                        matches?.add(item)
                    }
                }
                when (method) {
                    "every" -> count == array.size
                    "some" -> count > 0
                    else -> JsonArray(matches!!)
                }
            }
        }

        private fun unary(op: String, operand: Node): Node {
            if (op == "!") {
                operand.expect(Kind.BOOL)
                return node(Kind.BOOL) { (operand.read(it) as? Boolean)?.not() }
            }
            operand.expect(Kind.NUMBER)
            return node(Kind.NUMBER) {
                val n = operand.read(it) as? Double ?: return@node null
                if (op == "-") -n else n
            }
        }

        private fun binary(left: Node, op: String, right: Node): Node {
            if (op == "&&" || op == "||") {
                left.expect(Kind.BOOL)
                right.expect(Kind.BOOL)
                // Validate both operands: even a decisive value must not mask a partial snapshot.
                return node(Kind.BOOL) {
                    val a = left.read(it) as? Boolean ?: return@node null
                    val b = right.read(it) as? Boolean ?: return@node null
                    if (op == "&&") a && b else a || b
                }
            }
            if (op == "===" || op == "!==") {
                left.expect(Kind.BOOL, Kind.NUMBER, Kind.STRING)
                right.expect(Kind.BOOL, Kind.NUMBER, Kind.STRING)
                if (right.kind != Kind.FIELD && right.kind != Kind.UNKNOWN) left.expect(right.kind)
                return node(Kind.BOOL) {
                    val a = left.read(it)
                    val b = right.read(it)
                    val equal = when {
                        a is Double && b is Double -> a == b
                        a is Boolean && b is Boolean -> a == b
                        a is String && b is String -> a == b
                        else -> return@node null
                    }
                    if (op == "===") equal else !equal
                }
            }
            left.expect(Kind.NUMBER)
            right.expect(Kind.NUMBER)
            val comparison = op.first() == '<' || op.first() == '>'
            return node(if (comparison) Kind.BOOL else Kind.NUMBER) {
                val a = left.read(it) as? Double ?: return@node null
                val b = right.read(it) as? Double ?: return@node null
                when (op) {
                    "<" -> a < b
                    ">" -> a > b
                    "<=" -> a <= b
                    ">=" -> a >= b
                    else -> when (op) {
                        "+" -> a + b
                        "-" -> a - b
                        "*" -> a * b
                        "/" -> a / b
                        else -> a % b
                    }.takeIf(Double::isFinite)
                }
            }
        }
    }

    private companion object {
        val IDENTIFIER = Regex("[a-zA-Z_][a-zA-Z_0-9]*")
        val FORBIDDEN = setOf("__proto__", "constructor", "prototype")
        val RESERVED = setOf("current", "baseline", "null", "true", "false", "this", "new")
        val ESCAPE = Regex("""\\['"\\]""")
        val TOKEN = Regex(
            """[a-zA-Z_][a-zA-Z_0-9]*|(?:0|[1-9]\d*)(?:\.\d+)?(?:[eE][+-]?\d+)?|""" +
                """'(?:[^'\\\r\n]|\\['"\\])*+'|"(?:[^"\\\r\n]|\\['"\\])*+"|""" +
                """===|!==|=>|&&|\|\||<=|>=|\+\+|--|[().!?*/%+:<>-]"""
        )

        fun invalid(): Nothing = throw IllegalArgumentException("Invalid or overly complex watch predicate.")

        fun unpack(value: JsonElement?): Any? = when (value) {
            null, JsonNull -> null
            is JsonArray -> value.takeIf { it.size <= 256 }
            is JsonObject -> value
            is JsonPrimitive -> when {
                value.content.length > 4096 -> null
                value.isString -> value.content
                value.content == "true" -> true
                value.content == "false" -> false
                else -> value.content.toDoubleOrNull()?.takeIf(Double::isFinite)
            }
        }
    }
}
