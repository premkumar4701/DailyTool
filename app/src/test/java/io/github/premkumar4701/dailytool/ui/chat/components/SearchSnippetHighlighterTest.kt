package io.github.premkumar4701.dailytool.ui.chat.components

import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SearchSnippetHighlighterTest {

    @Test
    fun `highlights all case-insensitive query occurrences with bold and underline`() {
        val annotated = SearchSnippetHighlighter.highlight(
            snippet = "Total due is $100; grand total after tax.",
            query = "total",
        )
        assertEquals("Total due is $100; grand total after tax.", annotated.text)
        assertEquals(2, annotated.spanStyles.size)
        for (span in annotated.spanStyles) {
            assertEquals(FontWeight.Bold, span.item.fontWeight)
            assertEquals(TextDecoration.Underline, span.item.textDecoration)
        }
        assertTrue(annotated.spanStyles.any { annotated.text.substring(it.start, it.end) == "Total" })
        assertTrue(annotated.spanStyles.any { annotated.text.substring(it.start, it.end) == "total" })
    }

    @Test
    fun `strips FTS square bracket markers and keeps match bold and underlined`() {
        val raw = "…Chapter 15 [Lorem] ipsum dolor sit amet…"
        assertEquals("…Chapter 15 Lorem ipsum dolor sit amet…", SearchSnippetHighlighter.stripMarkers(raw))

        val annotated = SearchSnippetHighlighter.highlight(snippet = raw, query = "lorem")
        assertEquals("…Chapter 15 Lorem ipsum dolor sit amet…", annotated.text)
        assertEquals(1, annotated.spanStyles.size)
        val span = annotated.spanStyles.single()
        assertEquals("Lorem", annotated.text.substring(span.start, span.end))
        assertEquals(FontWeight.Bold, span.item.fontWeight)
        assertEquals(TextDecoration.Underline, span.item.textDecoration)
    }
}
