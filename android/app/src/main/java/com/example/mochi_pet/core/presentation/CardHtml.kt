package com.example.mochi_pet.core.presentation

import org.jsoup.nodes.Element
import org.jsoup.nodes.Entities
import org.jsoup.nodes.Node
import org.jsoup.nodes.TextNode
import org.jsoup.parser.Parser

/** Only reconstructed, validated fragments can reach the card renderer. */
class CardHtml private constructor(val fragment: String) {
    fun document(accent: Int): String {
        val color = "#" + (accent and 0xffffff).toString(16).padStart(6, '0')
        return """<!doctype html><html><head><meta charset="utf-8">
            |<meta name="viewport" content="width=device-width,initial-scale=1">
            |<meta http-equiv="Content-Security-Policy" content="default-src 'none'; script-src 'none'; style-src 'unsafe-inline'; base-uri 'none'; form-action 'none'; frame-src 'none'">
            |<style>
            |:root{--accent:$color;--text:#352832;--muted:#6f5964;--surface:#fff7f9;color:var(--text);font:16px sans-serif}
            |*{box-sizing:border-box}body{margin:0;padding:12px;overflow-wrap:anywhere}
            |html,body{max-width:100%;overflow-x:hidden}svg{display:block;max-width:100%;height:auto}
            |table{width:100%;border-collapse:collapse}th,td{padding:8px;text-align:start;border-bottom:1px solid #dacbd0}
            |h1,h2,h3,p{margin:0 0 12px}summary{padding:8px;cursor:pointer}
            |.grid{display:grid;grid-template-columns:repeat(2,minmax(0,1fr));gap:12px}
            |.row{display:flex;flex-wrap:wrap;gap:12px}.panel{background:var(--surface);border-radius:16px;padding:16px}
            |.metric{font-size:2rem;font-weight:700;color:var(--accent)}.muted{color:var(--muted)}
            |.badge{display:inline-block;padding:4px 8px;border-radius:12px;background:var(--surface)}
            |@media(max-width:320px){.grid{grid-template-columns:1fr}}
            |</style></head><body>$fragment</body></html>""".trimMargin()
    }

    companion object {
        private val htmlTags = setOf(
            "section", "div", "span", "p", "h1", "h2", "h3", "h4", "strong", "b", "em", "i",
            "small", "br", "hr", "ul", "ol", "li", "dl", "dt", "dd", "table", "caption",
            "thead", "tbody", "tfoot", "tr", "th", "td", "figure", "figcaption", "details", "summary",
        )
        private val svgTags = setOf("svg", "g", "rect", "circle", "ellipse", "line", "polyline", "polygon", "path", "text", "tspan", "title", "desc")
        private val svgNames = mapOf("viewbox" to "viewBox", "preserveaspectratio" to "preserveAspectRatio")
        private val svgNumbers = setOf("x", "y", "x1", "x2", "y1", "y2", "cx", "cy", "r", "rx", "ry", "width", "height", "dx", "dy", "stroke-width", "opacity", "fill-opacity", "stroke-opacity", "font-size")
        private val properties = setOf(
            "display", "flex", "flex-direction", "flex-wrap", "flex-grow", "flex-shrink", "flex-basis",
            "grid-template-columns", "grid-column", "gap", "row-gap", "column-gap",
            "align-items", "justify-content", "align-self", "text-align", "vertical-align",
            "padding", "padding-top", "padding-right", "padding-bottom", "padding-left",
            "margin", "margin-top", "margin-right", "margin-bottom", "margin-left",
            "width", "max-width", "min-width", "height", "max-height", "min-height",
            "color", "background-color", "border", "border-color", "border-width", "border-style",
            "border-radius", "font-size", "font-weight", "line-height", "letter-spacing",
            "white-space", "overflow-wrap", "fill", "stroke", "stroke-width", "opacity",
        )
        private val variables = setOf("--accent", "--text", "--muted", "--surface")
        private val functions = setOf("rgb", "rgba", "hsl", "hsla", "var", "repeat", "minmax")
        private val number = Regex("""[+-]?(?:\d+\.?\d*|\.\d+)(?:[eE][+-]?\d+)?""")
        private val cssCharacters = Regex("""[a-zA-Z0-9#.,%()+\s-]+""")
        private val cssFunctions = Regex("""([a-zA-Z-]+)\s*\(""")
        private val cssVariables = Regex("--[a-zA-Z-]+")
        private val cssRepeats = Regex("""repeat\(\s*(\d+)""")
        private val relativeDimensions = Regex("""([\d.]+)(?:rem|em|fr)\b""")
        private val hexColors = Regex("#[a-fA-F0-9]{3,8}\\b")
        private val classNames = Regex("[a-zA-Z0-9 _-]{0,160}")
        private val coordinates = Regex("""[0-9+.,eE\s-]+""")
        private val dimensions = Regex("""[0-9+.,%eE\s-]+""")
        private val geometry = Regex("""[MmZzLlHhVvCcSsQqTtAa0-9eE+.,\s-]+""")
        private val aspectRatio = Regex("""(?:none|x(?:Min|Mid|Max)Y(?:Min|Mid|Max)(?: (?:meet|slice))?)""")

        fun parse(input: String): CardHtml {
            require(input.isNotBlank() && input.length <= 32768 && input.toByteArray(Charsets.UTF_8).size <= 32768) {
                "html must contain 1-32768 UTF-8 bytes"
            }
            val parser = Parser.htmlParser().setTrackErrors(1)
            val nodes = parser.parseFragmentInput(input, Element("body"), "")
            require(parser.errors.isEmpty()) { "html must be a valid fragment" }
            var count = 0
            fun render(node: Node, depth: Int, inSvg: Boolean): String {
                require(++count <= 500 && depth <= 20) { "html exceeds 500 nodes or depth 20" }
                if (node is TextNode) return Entities.escape(node.wholeText)
                require(node is Element) { "html contains unsupported markup" }
                val tag = node.normalName()
                val svg = inSvg || tag == "svg"
                require(if (svg) tag in svgTags else tag in htmlTags) { "Unsupported html element: $tag" }
                val attributes = node.attributes().joinToString("") { attribute ->
                    val name = attribute.key.lowercase()
                    val value = attribute.value
                    validateAttribute(tag, name, value, svg)
                    " ${svgNames[name] ?: name}=\"${Entities.escape(value).replace("\"", "&quot;")}\""
                }
                val children = node.childNodes().joinToString("") { render(it, depth + 1, svg) }
                return if (tag == "br" || tag == "hr") "<$tag$attributes>" else "<$tag$attributes>$children</$tag>"
            }
            return CardHtml(nodes.joinToString("") { render(it, 1, false) })
        }

        private fun validateAttribute(tag: String, name: String, value: String, svg: Boolean) {
            when {
                name == "style" -> validateStyle(value)
                name == "class" -> require(classNames.matches(value)) { "Invalid html class" }
                name in setOf("aria-label", "title") -> require(value.length <= 320) { "html label exceeds 320 characters" }
                name == "role" -> require(value in setOf("img", "presentation", "group", "list", "listitem", "table")) { "Unsupported html role" }
                name == "open" && tag == "details" -> require(value in setOf("", "open")) { "Invalid details state" }
                name in setOf("colspan", "rowspan") && tag in setOf("th", "td") ->
                    require(value.toIntOrNull() in 1..12) { "Table span must be 1-12" }
                svg && name == "xmlns" && tag == "svg" ->
                    require(value == "http://www.w3.org/2000/svg") { "Invalid SVG namespace" }
                svg && name == "viewbox" -> {
                    require(coordinates.matches(value)) { "Invalid SVG viewBox" }
                    validateNumbers(value, 4)
                }
                svg && name in svgNumbers -> {
                    require(dimensions.matches(value)) { "Invalid SVG dimension" }
                    validateNumbers(value)
                }
                svg && name in setOf("fill", "stroke") -> {
                    require(!value.contains('(') || value.startsWith("rgb") || value.startsWith("hsl") || value.startsWith("var(")) { "Unsupported SVG paint" }
                    validateCssValue(value)
                }
                svg && name in setOf("points", "d") -> {
                    require(geometry.matches(value)) { "Invalid SVG geometry" }
                    validateNumbers(value)
                }
                svg && name == "text-anchor" -> require(value in setOf("start", "middle", "end")) { "Invalid SVG anchor" }
                svg && name == "dominant-baseline" -> require(value in setOf("auto", "middle", "central", "hanging")) { "Invalid SVG baseline" }
                svg && name == "preserveaspectratio" -> require(aspectRatio.matches(value)) { "Invalid SVG aspect ratio" }
                else -> throw IllegalArgumentException("Unsupported html attribute: $name")
            }
        }

        private fun validateStyle(style: String) {
            require(style.length <= 2048) { "html style exceeds 2048 characters" }
            for (declaration in style.split(';').filter { it.isNotBlank() }) {
                val pair = declaration.split(':', limit = 2)
                require(pair.size == 2 && pair[0].trim().lowercase() in properties) { "Unsupported CSS property: ${pair[0].trim().take(64)}" }
                validateCssValue(pair[1].trim())
            }
        }

        private fun validateCssValue(value: String) {
            require(value.length <= 256 && cssCharacters.matches(value)) { "Unsupported CSS value" }
            require(cssFunctions.findAll(value).all { it.groupValues[1] in functions }) { "Unsupported CSS function" }
            require(cssVariables.findAll(value).all { it.value in variables }) { "Unsupported CSS variable" }
            var depth = 0
            for (character in value) {
                if (character == '(') depth++
                if (character == ')') depth--
                require(depth in 0..3) { "Invalid CSS nesting" }
            }
            require(depth == 0) { "Unbalanced CSS function" }
            require(cssRepeats.findAll(value).all {
                it.groupValues[1].toIntOrNull() in 1..12
            }) { "CSS repeat count must be 1-12" }
            require(relativeDimensions.findAll(value).all {
                it.groupValues[1].toDoubleOrNull()?.let { n -> n <= 64 } == true
            }) { "CSS relative dimension exceeds 64" }
            validateNumbers(value.replace(hexColors, ""))
        }

        private fun validateNumbers(value: String, expected: Int? = null) {
            val numbers = number.findAll(value).toList()
            require(expected == null || numbers.size == expected) { "Invalid SVG coordinate count" }
            require(numbers.size <= 1024 && numbers.all {
                it.value.toDoubleOrNull()?.let { n -> n.isFinite() && kotlin.math.abs(n) <= 10000 } == true
            }) { "HTML geometry exceeds numeric limits" }
        }
    }
}
