package io.github.premkumar4701.dailytool.ui.chat.markdown

import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SimpleMarkdownParserTest {

    @Test
    fun `parses bold italic and inline code spans`() {
        val result = SimpleMarkdownParser.parseInline("Hello **bold**, *italic*, and `code()`!")
        assertEquals("Hello bold, italic, and code()!", result.text)
        assertTrue(result.spanStyles.any { it.item.fontWeight == FontWeight.Bold && result.text.substring(it.start, it.end) == "bold" })
        assertTrue(result.spanStyles.any { it.item.fontStyle == FontStyle.Italic && result.text.substring(it.start, it.end) == "italic" })
        assertTrue(result.spanStyles.any { it.item.fontFamily == FontFamily.Monospace && result.text.substring(it.start, it.end) == "code()" })
    }

    @Test
    fun `parses bullets numbered lists paragraphs and fenced code blocks`() {
        val raw = """
            Intro **text**

            - One
            - Two

            1. First
            2. Second

            ```kotlin
            val a = 1
            ```
        """.trimIndent()
        val blocks = SimpleMarkdownParser.parseBlocks(raw)
        assertEquals(4, blocks.size)
        assertEquals(MarkdownBlock.Paragraph("Intro **text**"), blocks[0])
        assertEquals(MarkdownBlock.BulletList(listOf("One", "Two")), blocks[1])
        assertEquals(
            MarkdownBlock.NumberedList(listOf(NumberedListItem(1, "First"), NumberedListItem(2, "Second"))),
            blocks[2],
        )
        assertEquals(MarkdownBlock.CodeBlock(code = "val a = 1", language = "kotlin"), blocks[3])
    }

    @Test
    fun `handles unclosed streaming markers and snake_case safely`() {
        val unclosedBold = SimpleMarkdownParser.parseInline("Streaming **half done")
        assertEquals("Streaming **half done", unclosedBold.text)

        val snake = SimpleMarkdownParser.parseInline("use my_variable_name here")
        assertEquals("use my_variable_name here", snake.text)
        assertTrue(snake.spanStyles.isEmpty())

        val unclosedFence = SimpleMarkdownParser.parseBlocks("```py\nprint(1)")
        assertEquals(listOf(MarkdownBlock.CodeBlock(code = "print(1)", language = "py")), unclosedFence)
    }
}
