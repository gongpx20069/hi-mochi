package com.example.mochi_pet.ui.text

import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.LinkAnnotation
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLinkStyles
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.withLink
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import com.example.mochi_pet.core.text.markdownChildren
import com.example.mochi_pet.core.text.parseMarkdown
import com.example.mochi_pet.core.text.safeMarkdownLink
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.commonmark.ext.gfm.tables.TableBlock
import org.commonmark.ext.gfm.tables.TableCell
import org.commonmark.node.BlockQuote
import org.commonmark.node.BulletList
import org.commonmark.node.Code
import org.commonmark.node.Emphasis
import org.commonmark.node.FencedCodeBlock
import org.commonmark.node.HardLineBreak
import org.commonmark.node.Heading
import org.commonmark.node.HtmlBlock
import org.commonmark.node.HtmlInline
import org.commonmark.node.IndentedCodeBlock
import org.commonmark.node.Link
import org.commonmark.node.Node
import org.commonmark.node.OrderedList
import org.commonmark.node.Paragraph
import org.commonmark.node.SoftLineBreak
import org.commonmark.node.StrongEmphasis
import org.commonmark.node.Text as MarkdownText
import org.commonmark.node.ThematicBreak

/** Native selectable Markdown. The caller owns vertical scrolling and height constraints. */
@Composable
fun MarkdownContent(text: String, modifier: Modifier = Modifier) {
    key(text) {
        val document by produceState<Node?>(null, text) {
            value = withContext(Dispatchers.Default) { parseMarkdown(text) }
        }
        SelectionContainer(modifier) {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                document?.let { MarkdownBlocks(it) }
            }
        }
    }
}

@Composable
private fun MarkdownBlocks(parent: Node, depth: Int = 0) {
    // Avoid unbounded Compose recursion on hostile nested Markdown.
    if (depth > 24) {
        MarkdownInline(parent)
        return
    }
    markdownChildren(parent).forEach { node ->
        when (node) {
            is Heading -> MarkdownInline(node)
            is Paragraph -> MarkdownInline(node)
            is FencedCodeBlock -> MarkdownCode(node.literal)
            is IndentedCodeBlock -> MarkdownCode(node.literal)
            is HtmlBlock -> Unit
            is ThematicBreak -> HorizontalDivider()
            is BlockQuote -> Surface(color = MaterialTheme.colorScheme.primary.copy(alpha = 0.08f)) {
                Column(Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    MarkdownBlocks(node, depth + 1)
                }
            }
            is BulletList, is OrderedList -> {
                markdownChildren(node).forEachIndexed { index, item ->
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(
                            if (node is OrderedList) "${(node.markerStartNumber ?: 1) + index}." else "•",
                            style = MaterialTheme.typography.bodyMedium,
                        )
                        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            MarkdownBlocks(item, depth + 1)
                        }
                    }
                }
            }
            is TableBlock -> Column(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState())) {
                markdownChildren(node).forEach { section ->
                    markdownChildren(section).forEach { row ->
                        Row {
                            markdownChildren(row).forEach { cell ->
                                MarkdownInline(
                                    cell,
                                    Modifier.width(160.dp)
                                        .background(MaterialTheme.colorScheme.surfaceVariant)
                                        .padding(8.dp),
                                )
                            }
                        }
                    }
                }
            }
            else -> MarkdownBlocks(node, depth + 1)
        }
    }
}

@Composable
private fun MarkdownCode(code: String) {
    Surface(color = MaterialTheme.colorScheme.surfaceVariant) {
        Text(
            text = code.trimEnd('\n'),
            fontFamily = FontFamily.Monospace,
            style = MaterialTheme.typography.bodySmall,
            modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(10.dp),
        )
    }
}

@Composable
private fun MarkdownInline(node: Node, modifier: Modifier = Modifier) {
    val colors = MaterialTheme.colorScheme
    val uriHandler = LocalUriHandler.current
    val annotated = remember(node, colors.primary, colors.surfaceVariant, uriHandler) {
        markdownAnnotatedText(node, colors.primary, colors.surfaceVariant) { url ->
            // A valid web URL can still lack an installed handler; keep the conversation usable.
            runCatching { uriHandler.openUri(url) }
        }
    }
    Text(
        text = annotated,
        modifier = modifier,
        color = colors.onSurface,
        style = when ((node as? Heading)?.level) {
            1 -> MaterialTheme.typography.headlineSmall
            2 -> MaterialTheme.typography.titleLarge
            3, 4, 5, 6 -> MaterialTheme.typography.titleMedium
            else -> MaterialTheme.typography.bodyMedium
        },
        fontWeight = if (node is Heading || (node is TableCell && node.isHeader)) FontWeight.Bold else null,
        textAlign = when ((node as? TableCell)?.alignment) {
            TableCell.Alignment.CENTER -> TextAlign.Center
            TableCell.Alignment.RIGHT -> TextAlign.End
            else -> TextAlign.Start
        },
    )
}

internal fun markdownAnnotatedText(
    root: Node,
    linkColor: Color,
    codeBackground: Color,
    openLink: (String) -> Unit,
): AnnotatedString = buildAnnotatedString {
    fun appendNode(node: Node, depth: Int = 0) {
        if (depth > 64) return
        fun children() = markdownChildren(node).forEach { appendNode(it, depth + 1) }
        when (node) {
            is MarkdownText -> append(node.literal)
            is Code -> withStyle(SpanStyle(fontFamily = FontFamily.Monospace, background = codeBackground)) {
                append(node.literal)
            }
            is StrongEmphasis -> withStyle(SpanStyle(fontWeight = FontWeight.Bold)) { children() }
            is Emphasis -> withStyle(SpanStyle(fontStyle = FontStyle.Italic)) { children() }
            is Link -> {
                val url = safeMarkdownLink(node.destination)
                if (url == null) children() else withLink(
                    LinkAnnotation.Url(
                        url,
                        TextLinkStyles(SpanStyle(color = linkColor, textDecoration = TextDecoration.Underline)),
                        linkInteractionListener = { openLink(url) },
                    ),
                ) { children() }
            }
            is HardLineBreak -> append('\n')
            is SoftLineBreak -> append(' ')
            is HtmlInline, is HtmlBlock -> Unit
            else -> children()
        }
    }
    appendNode(root)
}
