package io.github.premkumar4701.dailytool.engine.document

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PdfTextLayoutTest {

    private fun lineChars(text: String, startX: Float, y: Float, stepX: Float = 6f, h: Float = 10f): List<PdfCharBox> {
        var x = startX
        return text.map { ch ->
            if (ch == '\u2060') {
                PdfCharBox(
                    codepoint = ch.code,
                    left = x,
                    top = y,
                    right = x,
                    bottom = y + h,
                )
            } else {
                val box = PdfCharBox(
                    codepoint = ch.code,
                    left = x,
                    top = y,
                    right = x + stepX * 0.8f,
                    bottom = y + h,
                )
                x += stepX
                box
            }
        }
    }

    @Test
    fun normalizesNbspAndStripsWordJoiner() {
        val chars = lineChars("A\u00A0B\u2060C—\u2060D", startX = 40f, y = 50f)
        val result = PdfTextLayout.build(chars, pageWidth = 595f, pageHeight = 842f)
        assertEquals("A BC—D", result.text)
        assertEquals(1, result.normalizedNbspCount)
        assertEquals(2, result.strippedWordJoinerCount)
    }

    @Test
    fun clustersTwoColumnPageIntoColumnOrder() {
        val chars = buildList {
            // Title spanning across gutter
            addAll(lineChars("Annual Summary Title Across Columns Here", startX = 40f, y = 30f, stepX = 11f, h = 14f))
            // Left column (x ~ 40..220)
            addAll(lineChars("Left line one", startX = 40f, y = 80f))
            addAll(lineChars("Left line two", startX = 40f, y = 100f))
            addAll(lineChars("Left line three", startX = 40f, y = 120f))
            // Right column (x ~ 330..510)
            addAll(lineChars("Right line one", startX = 330f, y = 80f))
            addAll(lineChars("Right line two", startX = 330f, y = 100f))
            addAll(lineChars("Right line three", startX = 330f, y = 120f))
            // Footer spanning across gutter
            addAll(lineChars("Footer Note Spanning Full Width Of Page", startX = 40f, y = 200f, stepX = 11f, h = 14f))
        }

        val result = PdfTextLayout.build(chars, pageWidth = 595f, pageHeight = 842f)
        assertEquals(2, result.columnCount)
        val lines = result.text.lines()
        assertEquals("Annual Summary Title Across Columns Here", lines.first())
        assertTrue(lines.indexOf("Left line three") < lines.indexOf("Right line one"))
        assertEquals("Footer Note Spanning Full Width Of Page", lines.last())
    }

    @Test
    fun keepsSingleColumnAmountsAndPunctuationClean() {
        val chars = buildList {
            addAll(lineChars("Invoice INV-2026-001", startX = 40f, y = 50f))
            addAll(lineChars("Total $1,971.50", startX = 40f, y = 70f))
        }
        val result = PdfTextLayout.build(chars, pageWidth = 595f, pageHeight = 842f)
        assertEquals(1, result.columnCount)
        assertEquals("Invoice INV-2026-001\n\nTotal $1,971.50", result.text)
        assertFalse(result.text.contains("\u2060"))
    }

    @Test
    fun separatesParagraphBlocksByVerticalGap() {
        val chars = buildList {
            addAll(lineChars("Para one line one", startX = 40f, y = 50f, h = 10f))
            addAll(lineChars("Para one line two", startX = 40f, y = 63f, h = 10f)) // gap 3
            addAll(lineChars("Para two line one", startX = 40f, y = 92f, h = 10f)) // gap 19
        }
        val result = PdfTextLayout.build(chars, pageWidth = 595f, pageHeight = 842f)
        assertEquals("Para one line one\nPara one line two\n\nPara two line one", result.text)
    }
}
