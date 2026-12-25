package nanbin.boost.ui.chat

/** Block-level Markdown model used by the chat message renderer. */
sealed interface MarkdownBlock {
    data class Heading(val level: Int, val text: String) : MarkdownBlock
    data class Paragraph(val text: String) : MarkdownBlock
    data class CodeBlock(val language: String, val code: String) : MarkdownBlock
    data class Quote(val text: String) : MarkdownBlock
    data class ListItem(val ordered: Boolean, val marker: String, val text: String) : MarkdownBlock
    data class Table(val header: List<String>, val rows: List<List<String>>) : MarkdownBlock
    data object Rule : MarkdownBlock
}

/**
 * Small dependency-free Markdown block parser tailored to assistant replies:
 * headings, paragraphs, fenced code, blockquotes, ordered/unordered lists,
 * horizontal rules and simple pipe tables. Inline formatting is handled by
 * the renderer in Markdown.kt.
 */
object MarkdownParser {
    private val HEADING = Regex("^(#{1,6})\\s+(.*?)\\s*#*\\s*$")
    private val RULE = Regex("^\\s*([-*_])(\\s*\\1){2,}\\s*$")
    private val LIST = Regex("^\\s*([-*+]|\\d+[.)])\\s+(.*)$")
    private val TABLE_SEPARATOR = Regex("^\\s*\\|?\\s*:?-{3,}:?\\s*(\\|\\s*:?-{3,}:?\\s*)+\\|?\\s*$")

    fun parse(markdown: String): List<MarkdownBlock> {
        val lines = markdown.replace("\r\n", "\n").replace('\r', '\n').split('\n')
        val blocks = mutableListOf<MarkdownBlock>()
        var i = 0
        while (i < lines.size) {
            val line = lines[i]
            val trimmed = line.trim()
            if (trimmed.isEmpty()) { i++; continue }

            if (trimmed.startsWith("```") || trimmed.startsWith("~~~")) {
                val fence = trimmed.take(3)
                val language = trimmed.removePrefix(fence).trim()
                val code = mutableListOf<String>()
                i++
                while (i < lines.size && !lines[i].trim().startsWith(fence)) {
                    code.add(lines[i])
                    i++
                }
                if (i < lines.size) i++
                blocks.add(MarkdownBlock.CodeBlock(language, code.joinToString("\n")))
                continue
            }

            val heading = HEADING.find(line)
            if (heading != null) {
                blocks.add(MarkdownBlock.Heading(heading.groupValues[1].length, heading.groupValues[2].trim()))
                i++
                continue
            }

            if (RULE.matches(line)) {
                blocks.add(MarkdownBlock.Rule)
                i++
                continue
            }

            if (trimmed.startsWith(">")) {
                val quoted = mutableListOf<String>()
                while (i < lines.size && lines[i].trimStart().startsWith(">")) {
                    quoted.add(lines[i].trimStart().removePrefix(">").removePrefix(" ").trimEnd())
                    i++
                }
                blocks.add(MarkdownBlock.Quote(quoted.joinToString("\n")))
                continue
            }

            val list = LIST.find(line)
            if (list != null) {
                val marker = list.groupValues[1]
                val ordered = marker.firstOrNull()?.isDigit() == true
                blocks.add(MarkdownBlock.ListItem(ordered, marker, list.groupValues[2].trim()))
                i++
                continue
            }

            if (line.contains('|') && i + 1 < lines.size && TABLE_SEPARATOR.matches(lines[i + 1])) {
                val header = splitCells(line)
                val rows = mutableListOf<List<String>>()
                i += 2
                while (i < lines.size) {
                    val rowLine = lines[i]
                    if (rowLine.isBlank() || !rowLine.contains('|')) break
                    rows.add(splitCells(rowLine))
                    i++
                }
                blocks.add(MarkdownBlock.Table(header, rows))
                continue
            }

            // Paragraph: gather following non-blank lines until another block starts.
            val paragraph = mutableListOf(line.trim())
            i++
            while (i < lines.size) {
                val next = lines[i]
                val nextTrim = next.trim()
                if (nextTrim.isEmpty()) break
                if (nextTrim.startsWith("```") || nextTrim.startsWith("~~~")) break
                if (HEADING.matches(next)) break
                if (RULE.matches(next)) break
                if (next.trimStart().startsWith(">")) break
                if (LIST.matches(next)) break
                if (next.contains('|') && i + 1 < lines.size && TABLE_SEPARATOR.matches(lines[i + 1])) break
                paragraph.add(nextTrim)
                i++
            }
            blocks.add(MarkdownBlock.Paragraph(paragraph.joinToString("\n")))
        }
        return blocks
    }

    private fun splitCells(line: String): List<String> {
        var body = line.trim()
        if (body.startsWith("|")) body = body.removePrefix("|")
        if (body.endsWith("|")) body = body.removeSuffix("|")
        return body.split('|').map { it.trim() }
    }
}
