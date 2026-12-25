package nanbin.boost.ui.chat

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.LinkAnnotation
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLinkStyles
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.withLink
import androidx.compose.ui.unit.dp

/**
 * Markdown renderer for assistant replies and streaming drafts.
 * It has no external dependency: block parsing lives in MarkdownModel.kt and
 * inline spans (bold/italic/code/strike/link) are built here.
 */
@Composable
fun MarkdownText(
    markdown: String,
    modifier: Modifier = Modifier,
    style: TextStyle = MaterialTheme.typography.bodyLarge,
    color: Color = MaterialTheme.colorScheme.onSurface,
) {
    val scheme = MaterialTheme.colorScheme
    val blocks = remember(markdown) { MarkdownParser.parse(markdown) }
    val base = SpanStyle(color = color)
    SelectionContainer {
        Column(modifier, verticalArrangement = Arrangement.spacedBy(8.dp)) {
            blocks.forEach { block ->
                when (block) {
                    is MarkdownBlock.Heading -> {
                        val headingStyle = when (block.level) {
                            1 -> MaterialTheme.typography.titleLarge
                            2 -> MaterialTheme.typography.titleMedium
                            3 -> MaterialTheme.typography.titleSmall
                            else -> MaterialTheme.typography.bodyLarge
                        }.copy(fontWeight = FontWeight.Bold)
                        Text(
                            text = buildInline(block.text, base, scheme.surfaceContainerHighest, scheme.primary),
                            style = headingStyle,
                            color = color,
                        )
                    }
                    is MarkdownBlock.Paragraph -> {
                        Text(
                            text = buildInline(block.text, base, scheme.surfaceContainerHighest, scheme.primary),
                            style = style,
                            color = color,
                        )
                    }
                    is MarkdownBlock.CodeBlock -> {
                        Surface(
                            color = scheme.surfaceContainerHighest,
                            shape = RoundedCornerShape(10.dp),
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Column(Modifier.padding(horizontal = 11.dp, vertical = 9.dp)) {
                                if (block.language.isNotBlank()) {
                                    Text(
                                        text = block.language,
                                        style = MaterialTheme.typography.labelSmall,
                                        color = scheme.onSurfaceVariant,
                                    )
                                }
                                Box(Modifier.horizontalScroll(rememberScrollState())) {
                                    Text(
                                        text = block.code,
                                        style = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace),
                                        color = scheme.onSurface,
                                        softWrap = false,
                                    )
                                }
                            }
                        }
                    }
                    is MarkdownBlock.Quote -> {
                        Row(
                            modifier = Modifier.fillMaxWidth().height(IntrinsicSize.Min),
                        ) {
                            Box(
                                Modifier
                                    .width(3.dp)
                                    .fillMaxHeight()
                                    .background(scheme.primary, RoundedCornerShape(2.dp)),
                            )
                            Spacer(Modifier.width(10.dp))
                            Text(
                                text = buildInline(block.text, base, scheme.surfaceContainerHighest, scheme.primary),
                                style = style,
                                color = scheme.onSurfaceVariant,
                                modifier = Modifier.weight(1f),
                            )
                        }
                    }
                    is MarkdownBlock.ListItem -> {
                        Row(
                            modifier = Modifier.fillMaxWidth().padding(start = if (block.ordered) 2.dp else 4.dp),
                            verticalAlignment = Alignment.Top,
                        ) {
                            Text(
                                text = if (block.ordered) block.marker else "•",
                                style = style,
                                color = scheme.primary,
                                fontWeight = FontWeight.Bold,
                                modifier = Modifier.widthIn(min = 20.dp),
                            )
                            Spacer(Modifier.width(4.dp))
                            Text(
                                text = buildInline(block.text, base, scheme.surfaceContainerHighest, scheme.primary),
                                style = style,
                                color = color,
                                modifier = Modifier.weight(1f),
                            )
                        }
                    }
                    is MarkdownBlock.Table -> {
                        val columns = maxOf(block.header.size, block.rows.maxOfOrNull { it.size } ?: 0)
                        if (columns > 0) {
                            Surface(
                                color = scheme.surfaceContainerLow,
                                shape = RoundedCornerShape(10.dp),
                                border = BorderStroke(1.dp, scheme.outlineVariant),
                                modifier = Modifier.fillMaxWidth(),
                            ) {
                                Column {
                                    val allRows = listOf(block.header) + block.rows
                                    allRows.forEachIndexed { rowIndex, row ->
                                        Row(Modifier.fillMaxWidth()) {
                                            for (column in 0 until columns) {
                                                val cell = row.getOrElse(column) { "" }
                                                Box(Modifier.weight(1f).padding(horizontal = 7.dp, vertical = 7.dp)) {
                                                    Text(
                                                        text = buildInline(cell, base, scheme.surfaceContainerHighest, scheme.primary),
                                                        style = MaterialTheme.typography.bodySmall.copy(
                                                            fontWeight = if (rowIndex == 0) FontWeight.Bold else FontWeight.Normal,
                                                        ),
                                                        color = color,
                                                    )
                                                }
                                            }
                                        }
                                        if (rowIndex < allRows.lastIndex) HorizontalDivider(color = scheme.outlineVariant)
                                    }
                                }
                            }
                        }
                    }
                    MarkdownBlock.Rule -> {
                        HorizontalDivider(color = scheme.outlineVariant, modifier = Modifier.padding(vertical = 2.dp))
                    }
                }
            }
        }
    }
}

/**
 * Parses inline spans recursively. Unsupported constructs are appended as
 * literal text instead of being dropped, which is important for streaming.
 */
internal fun buildInline(source: String, base: SpanStyle, codeBackground: Color, linkColor: Color): AnnotatedString {
    val out = AnnotatedString.Builder()
    fun appendStyled(text: String, style: SpanStyle) {
        val start = out.length
        out.append(text)
        out.addStyle(style, start, out.length)
    }

    fun appendInline(text: String, style: SpanStyle) {
        val literal = StringBuilder()
        fun flush() {
            if (literal.isNotEmpty()) {
                appendStyled(literal.toString(), style)
                literal.clear()
            }
        }
        var i = 0
        while (i < text.length) {
            val ch = text[i]
            if (ch == '`') {
                val end = text.indexOf('`', i + 1)
                if (end > i + 1) {
                    flush()
                    appendStyled(
                        text.substring(i + 1, end),
                        style.merge(SpanStyle(fontFamily = FontFamily.Monospace, background = codeBackground)),
                    )
                    i = end + 1
                    continue
                }
            } else if (text.startsWith("**", i) || text.startsWith("__", i)) {
                val marker = text.substring(i, i + 2)
                val end = text.indexOf(marker, i + 2)
                if (end > i + 2) {
                    flush()
                    appendInline(text.substring(i + 2, end), style.merge(SpanStyle(fontWeight = FontWeight.Bold)))
                    i = end + 2
                    continue
                }
            } else if (text.startsWith("~~", i)) {
                val end = text.indexOf("~~", i + 2)
                if (end > i + 2) {
                    flush()
                    appendInline(text.substring(i + 2, end), style.merge(SpanStyle(textDecoration = TextDecoration.LineThrough)))
                    i = end + 2
                    continue
                }
            } else if (ch == '*' || (ch == '_' && (i == 0 || !text[i - 1].isLetterOrDigit()))) {
                val end = text.indexOf(ch, i + 1)
                if (end > i + 1 && !text[i + 1].isWhitespace() && !text[end - 1].isWhitespace()
                    && (ch == '*' || end + 1 >= text.length || !text[end + 1].isLetterOrDigit())) {
                    flush()
                    appendInline(text.substring(i + 1, end), style.merge(SpanStyle(fontStyle = FontStyle.Italic)))
                    i = end + 1
                    continue
                }
            } else if (ch == '[') {
                val labelEnd = text.indexOf("](", i + 1)
                val urlEnd = if (labelEnd > i) text.indexOf(')', labelEnd + 2) else -1
                if (labelEnd > i + 1 && urlEnd > labelEnd + 2) {
                    val label = text.substring(i + 1, labelEnd)
                    val url = text.substring(labelEnd + 2, urlEnd).trim()
                    flush()
                    val linkStyle = style.merge(SpanStyle(color = linkColor, textDecoration = TextDecoration.Underline))
                    if (url.startsWith("http://") || url.startsWith("https://") || url.startsWith("mailto:")) {
                        out.withLink(LinkAnnotation.Url(url, TextLinkStyles(style = linkStyle))) {
                            appendInline(label, linkStyle)
                        }
                    } else {
                        appendInline(label, linkStyle)
                    }
                    i = urlEnd + 1
                    continue
                }
            }
            literal.append(ch)
            i++
        }
        flush()
    }
    appendInline(source, base)
    return out.toAnnotatedString()
}
