package nanbin.boost

import nanbin.boost.ui.chat.MarkdownBlock
import nanbin.boost.ui.chat.MarkdownParser
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class MarkdownParserTest {
    @Test
    fun parsesAssistantMarkdownBlocksInOrder() {
        val blocks = MarkdownParser.parse(
            """
            # 标题

            第一段 **粗体** 和 `code`

            - 项目 A
            - 项目 B

            1. 第一步

            > 引用内容

            ```kotlin
            val x = 1
            ```

            | 列一 | 列二 |
            | --- | --- |
            | a | b |

            ---
            """.trimIndent(),
        )
        assertTrue(blocks[0] is MarkdownBlock.Heading)
        assertEquals(1, (blocks[0] as MarkdownBlock.Heading).level)
        assertEquals("标题", (blocks[0] as MarkdownBlock.Heading).text)
        assertTrue(blocks[1] is MarkdownBlock.Paragraph)
        assertTrue(blocks[2] is MarkdownBlock.ListItem)
        assertTrue(blocks[3] is MarkdownBlock.ListItem)
        assertTrue(blocks[4] is MarkdownBlock.ListItem)
        assertTrue((blocks[4] as MarkdownBlock.ListItem).ordered)
        assertTrue(blocks[5] is MarkdownBlock.Quote)
        val code = blocks[6] as MarkdownBlock.CodeBlock
        assertEquals("kotlin", code.language)
        assertEquals("val x = 1", code.code)
        val table = blocks[7] as MarkdownBlock.Table
        assertEquals(listOf("列一", "列二"), table.header)
        assertEquals(listOf(listOf("a", "b")), table.rows)
        assertEquals(MarkdownBlock.Rule, blocks[8])
    }

    @Test
    fun streamingIncompleteFenceKeepsAllText() {
        val blocks = MarkdownParser.parse("正在写代码：\n```python\nprint(1)")
        assertEquals(2, blocks.size)
        assertTrue(blocks[0] is MarkdownBlock.Paragraph)
        val code = blocks[1] as MarkdownBlock.CodeBlock
        assertEquals("python", code.language)
        assertEquals("print(1)", code.code)
    }
}
