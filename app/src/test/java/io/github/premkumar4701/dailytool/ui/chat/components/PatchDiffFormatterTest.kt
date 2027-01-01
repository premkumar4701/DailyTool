package io.github.premkumar4701.dailytool.ui.chat.components

import androidx.compose.ui.text.style.TextDecoration
import io.github.premkumar4701.dailytool.domain.skills.DiffOp
import io.github.premkumar4701.dailytool.domain.skills.DiffToken
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class PatchDiffFormatterTest {

    @Test
    fun `formats deletions with strike-through and insertions with underline`() {
        val tokens = listOf(
            DiffToken(DiffOp.EQUAL, "Due"),
            DiffToken(DiffOp.DELETE, "14"),
            DiffToken(DiffOp.INSERT, "10"),
            DiffToken(DiffOp.EQUAL, "days."),
        )
        val formatted = PatchDiffFormatter.format(tokens)
        assertEquals("Due 14 10 days.", formatted.text)
        assertTrue(
            formatted.spanStyles.any {
                formatted.text.substring(it.start, it.end) == "14" &&
                    it.item.textDecoration == TextDecoration.LineThrough
            }
        )
        assertTrue(
            formatted.spanStyles.any {
                formatted.text.substring(it.start, it.end) == "10" &&
                    it.item.textDecoration == TextDecoration.Underline
            }
        )
    }
}
