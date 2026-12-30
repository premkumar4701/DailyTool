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
}
