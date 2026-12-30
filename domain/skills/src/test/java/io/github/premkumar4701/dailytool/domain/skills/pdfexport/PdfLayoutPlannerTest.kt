package io.github.premkumar4701.dailytool.domain.skills.pdfexport

import io.github.premkumar4701.dailytool.core.storage.search.DocumentParagraph
import io.github.premkumar4701.dailytool.core.storage.search.PageKind
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class PdfLayoutPlannerTest {

    private class FakeTextMeasurer(
        private val missingScriptsForText: (String) -> List<String> = { emptyList() },
    ) : PdfTextMeasurer {
        override fun wrapLines(text: String, maxWidthPt: Float, fontSizePt: Float, isBold: Boolean): List<String> {
            val charWidth = fontSizePt * (if (isBold) 0.58f else 0.5f)
            val maxChars = (maxWidthPt / charWidth).toInt().coerceAtLeast(4)
            val words = text.split(Regex("""\s+""")).filter { it.isNotEmpty() }
            if (words.isEmpty()) return emptyList()
            val lines = ArrayList<String>()
            val cur = StringBuilder()
            for (w in words) {
                if (cur.isEmpty()) {
                    if (w.length <= maxChars) {
                        cur.append(w)
                    } else {
                        var pos = 0
                        while (pos < w.length) {
                            val end = (pos + maxChars).coerceAtMost(w.length)
                            lines.add(w.substring(pos, end))
                            pos = end
                        }
                    }
                } else if (cur.length + 1 + w.length <= maxChars) {
                    cur.append(' ').append(w)
                } else {
                    lines.add(cur.toString())
                    cur.setLength(0)
                    cur.append(w)
                }
            }
            if (cur.isNotEmpty()) lines.add(cur.toString())
            return lines
        }

        override fun lineHeightPt(fontSizePt: Float, isBold: Boolean): Float = fontSizePt * 1.4f

        override fun findMissingScriptGlyphs(text: String): List<String> = missingScriptsForText(text)
    }

    private fun para(index: Int, text: String, page: Int = 1) =
        DocumentParagraph(index = index, pageNum = page, kind = PageKind.SECTION, text = text)

    @Test
    fun wrapsLinesPaginatesAndNeverSplitsLinesAcrossMargin() {
        val spec = PdfPageSpec(pageWidthPt = 595, pageHeightPt = 842)
        val planner = PdfLayoutPlanner(FakeTextMeasurer(), spec)
        val longPara = (1..500).joinToString(" ") { "word$it" }
        val paras = listOf(
            para(1, "# Heading One"),
            para(2, "## Heading Two"),
            para(3, "- Bullet item alpha"),
            para(4, "- Bullet item beta"),
            para(5, longPara),
            para(6, longPara),
        )
        val plan = planner.plan(paras)
        assertTrue("Expected multi-page output, got ${plan.pageCount}", plan.pageCount >= 2)

        // Check every TextLine sits strictly inside page content bounds (no split/clipped lines)
        for (page in plan.pages) {
            for (cmd in page.commands) {
                if (cmd is PdfDrawCommand.TextLine) {
                    assertTrue("Line above top margin: ${cmd.y}", cmd.y >= spec.contentTopPt)
                    assertTrue("Line below bottom margin: ${cmd.y}", cmd.y <= spec.contentBottomPt)
                }
            }
        }

        // Heading levels 1 & 2 should be bold and larger than body
        val textLines = plan.pages.flatMap { it.commands.filterIsInstance<PdfDrawCommand.TextLine>() }
        val h1 = textLines.first { it.text.contains("Heading One") }
        val h2 = textLines.first { it.text.contains("Heading Two") }
        assertTrue(h1.isBold && h2.isBold)
        assertTrue(h1.fontSizePt > h2.fontSizePt && h2.fontSizePt > spec.bodyFontSizePt)
    }

    @Test
    fun slicesVeryLongTableRowAcrossPagesOnLineBoundaries() {
        val spec = PdfPageSpec(pageWidthPt = 595, pageHeightPt = 842)
        val planner = PdfLayoutPlanner(FakeTextMeasurer(), spec)
        val hugeCell = (1..600).joinToString(" ") { "celltoken$it" }
        val paras = listOf(
            para(1, "Column A | Column B"),
            para(2, "$hugeCell | Short"),
        )
        val plan = planner.plan(paras)
        assertTrue("Expected oversized row to span >= 2 pages, got ${plan.pageCount}", plan.pageCount >= 2)

        val rows = plan.pages.flatMap { it.commands.filterIsInstance<PdfDrawCommand.TableRow>() }
        val emittedText = rows.flatMap { r -> r.cellLines.getOrElse(0) { emptyList() } }.joinToString(" ")
        assertTrue(emittedText.contains("celltoken1"))
        assertTrue(emittedText.contains("celltoken600"))

        // Every table slice must stay inside content vertical bounds.
        for (page in plan.pages) {
            for (cmd in page.commands.filterIsInstance<PdfDrawCommand.TableRow>()) {
                assertTrue(cmd.y >= spec.contentTopPt)
                assertTrue(cmd.y + cmd.heightPt <= spec.contentBottomPt + 0.5f)
            }
        }
    }

    @Test
    fun warnsWhenDevanagariOrTamilGlyphsAreMissingAndFormatsFileName() {
        val measurer = FakeTextMeasurer { text ->
            buildList {
                if (text.any { it.code in 0x0900..0x097F }) add("Devanagari")
                if (text.any { it.code in 0x0B80..0x0BFF }) add("Tamil")
            }
        }
        val plan = PdfLayoutPlanner(measurer).plan(
            listOf(para(1, "नमस्ते வணக்கம் Hello"))
        )
        assertEquals(1, plan.warnings.size)
        assertTrue(plan.warnings[0].contains(PDF_MISSING_GLYPHS_WARNING))
        assertTrue(plan.warnings[0].contains("Devanagari"))
        assertTrue(plan.warnings[0].contains("Tamil"))

        assertEquals("sample-long_edited.pdf", PdfLayoutPlanner.suggestedFileName("sample-long.docx"))
        assertEquals("pdf_test_edited.pdf", PdfLayoutPlanner.suggestedFileName("pdf_test.pdf"))
        assertEquals("doc_edited.pdf", PdfLayoutPlanner.suggestedFileName("doc_edited.md"))
    }
}
