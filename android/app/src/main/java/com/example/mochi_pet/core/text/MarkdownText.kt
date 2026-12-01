package com.example.mochi_pet.core.text

import java.net.URI
import org.commonmark.ext.gfm.tables.TableCell
import org.commonmark.ext.gfm.tables.TableRow
import org.commonmark.ext.gfm.tables.TablesExtension
import org.commonmark.node.Code
import org.commonmark.node.FencedCodeBlock
import org.commonmark.node.HardLineBreak
import org.commonmark.node.Heading
import org.commonmark.node.HtmlBlock
import org.commonmark.node.HtmlInline
import org.commonmark.node.IndentedCodeBlock
import org.commonmark.node.Node
import org.commonmark.node.Paragraph
import org.commonmark.node.SoftLineBreak
import org.commonmark.node.Text
import org.commonmark.parser.Parser

private val parser = Parser.builder().extensions(listOf(TablesExtension.create())).build()
private val bareUrl = Regex("""(?i)(?:[a-z][a-z0-9+.-]*://|www\.)[^\s<>]+""")
private val whitespace = Regex("""\s+""")
private val grapheme = Regex("""\X""")

/** Call from a worker dispatcher for large documents. No document is retained globally. */
fun parseMarkdown(text: String): Node = parser.parse(text)

fun markdownChildren(node: Node): Sequence<Node> = generateSequence(node.firstChild) { it.next }

/** Only explicit web links are interactive; relative, credential-bearing and executable URIs are text. */
fun safeMarkdownLink(destination: String): String? {
    val uri = runCatching { URI(destination) }.getOrNull() ?: return null
    return destination.takeIf {
        uri.scheme?.lowercase() in setOf("http", "https") &&
            !uri.host.isNullOrBlank() && uri.rawUserInfo == null &&
            destination.none { character -> character.isISOControl() || character.isWhitespace() }
    }
}

fun stripMarkdownFrontmatter(text: String): String {
    val lines = text.trim().lines()
    if (lines.firstOrNull() != "---") return text
    val end = (1 until lines.size).firstOrNull { lines[it] == "---" || lines[it] == "..." }
        ?: return text
    return lines.drop(end + 1).joinToString("\n").trim()
}

fun markdownSpeechText(text: String, codeBlockCue: String): String =
    markdownPlainText(parseMarkdown(text), codeBlockCue, includeInlineCode = true)

/** A bounded, grapheme-safe excerpt; code and link destinations never enter notification text. */
fun notificationPreview(text: String, maxCharacters: Int = 60): String {
    require(maxCharacters >= 0)
    if (maxCharacters == 0) return ""
    val plain = markdownPlainText(parseMarkdown(text), codeBlockCue = "", includeInlineCode = false)
    return grapheme.findAll(plain).take(maxCharacters).joinToString("") { it.value }
}

private fun markdownPlainText(root: Node, codeBlockCue: String, includeInlineCode: Boolean): String {
    val output = StringBuilder()
    // Iterative traversal also bounds stack usage for deeply nested model-authored lists/quotes.
    val pending = ArrayDeque<Pair<Node, Boolean>>()
    pending.addLast(root to false)
    while (pending.isNotEmpty()) {
        val (node, closing) = pending.removeLast()
        if (closing) {
            when (node) {
                is TableCell -> if (node.next != null) output.append("; ")
                is Paragraph, is Heading, is TableRow -> output.append('\n')
            }
            continue
        }
        when (node) {
            is Text -> output.append(node.literal)
            is Code -> if (includeInlineCode) output.append(node.literal) else output.append(' ')
            is FencedCodeBlock, is IndentedCodeBlock -> {
                output.append('\n').append(codeBlockCue).append('\n')
            }
            is HtmlBlock, is HtmlInline -> Unit
            is SoftLineBreak, is HardLineBreak -> output.append(' ')
            else -> {
                pending.addLast(node to true)
                markdownChildren(node).toList().asReversed().forEach { pending.addLast(it to false) }
            }
        }
    }
    return whitespace.replace(bareUrl.replace(output.toString(), ""), " ").trim()
}
