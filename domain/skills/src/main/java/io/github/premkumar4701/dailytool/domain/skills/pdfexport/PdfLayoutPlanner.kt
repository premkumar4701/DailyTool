package io.github.premkumar4701.dailytool.domain.skills.pdfexport

import io.github.premkumar4701.dailytool.core.storage.search.DocumentParagraph
import io.github.premkumar4701.dailytool.domain.skills.isLikelyTableRow
import kotlin.math.ceil

const val PDF_FIRST_PAGE_FOOTER_NOTE = "Edited copy generated from extracted text"
const val PDF_MISSING_GLYPHS_WARNING = "some characters may not display"

/**
 * Page geometry and typography spec for clean A4 synthesized PDF export.
 * All units are PostScript points (1 pt = 1/72 in; A4 = 595 x 842 pt).
 */
data class PdfPageSpec(
    val pageWidthPt: Int = 595,
    val pageHeightPt: Int = 842,
    val marginLeftPt: Float = 48f,
    val marginRightPt: Float = 48f,
    val marginTopPt: Float = 48f,
    val marginBottomPt: Float = 56f,
    val footerBaselineOffsetPt: Float = 26f,
    val bodyFontSizePt: Float = 10.5f,
    val footerFontSizePt: Float = 8.5f,
    val paragraphSpacingPt: Float = 7f,
    val headingSpacingBeforePt: Float = 10f,
    val headingSpacingAfterPt: Float = 5f,
    val listIndentPt: Float = 14f,
    val tableCellPaddingPt: Float = 4f,
    val tableSpacingPt: Float = 8f,
) {
    val contentWidthPt: Float get() = (pageWidthPt - marginLeftPt - marginRightPt).coerceAtLeast(100f)
    val contentTopPt: Float get() = marginTopPt
    val contentBottomPt: Float get() = pageHeightPt - marginBottomPt
    val contentHeightPt: Float get() = (contentBottomPt - contentTopPt).coerceAtLeast(100f)

    fun headingFontSize(level: Int): Float = when (level.coerceIn(1, 4)) {
        1 -> 20f
        2 -> 16f
        3 -> 13.5f
        else -> 12f
    }
}

sealed interface PdfBlock {
    data class Heading(val level: Int, val text: String) : PdfBlock
    data class ListItem(val indentLevel: Int, val bullet: String, val text: String) : PdfBlock
    data class Paragraph(val text: String) : PdfBlock
    data class Table(val rows: List<List<String>>) : PdfBlock
}

/**
 * Pure-JVM seam so pagination and wrapping math can be unit-tested without Android framework APIs.
 */
interface PdfTextMeasurer {
    fun wrapLines(text: String, maxWidthPt: Float, fontSizePt: Float, isBold: Boolean): List<String>
    fun lineHeightPt(fontSizePt: Float, isBold: Boolean): Float
    fun findMissingScriptGlyphs(text: String): List<String> = emptyList()
}

sealed interface PdfDrawCommand {
    data class TextLine(
        val x: Float,
        val y: Float,
        val text: String,
        val fontSizePt: Float,
        val isBold: Boolean,
    ) : PdfDrawCommand

    data class TableRow(
        val x: Float,
        val y: Float,
        val widthPt: Float,
        val heightPt: Float,
        val colWidths: List<Float>,
        val cellLines: List<List<String>>,
        val fontSizePt: Float,
        val lineHeightPt: Float,
        val isHeader: Boolean,
        val paddingPt: Float,
    ) : PdfDrawCommand
}

data class PdfPlannedPage(
    val pageNumber: Int,
    val commands: List<PdfDrawCommand>,
)

data class PdfLayoutPlan(
    val spec: PdfPageSpec,
    val pages: List<PdfPlannedPage>,
    val warnings: List<String>,
) {
    val pageCount: Int get() = pages.size
}

/**
 * Converts extracted (and optionally patched) [DocumentParagraph] rows into structured
 * headings, lists, paragraphs, and grouped tables for clean PDF rendering.
 */
object PdfDocumentParser {
    private val HEADING_REGEX = Regex("""^(#{1,6})\s+(.+)$""")
    private val LIST_ITEM_REGEX = Regex("""^(\s*)([-*•]|\d+\.)\s+(.+)$""")

    fun parseBlocks(paragraphs: List<DocumentParagraph>): List<PdfBlock> {
        val ordered = paragraphs.sortedBy { it.index }
        val blocks = ArrayList<PdfBlock>(ordered.size)
        var i = 0
        while (i < ordered.size) {
            val raw = ordered[i].text.replace("\r\n", "\n").replace('\r', '\n')
            val trimmed = raw.trim()
            if (trimmed.isEmpty()) {
                i++
                continue
            }
            if (isLikelyTableRow(trimmed)) {
                val rows = ArrayList<List<String>>()
                while (i < ordered.size) {
                    val rowText = ordered[i].text.replace("\r\n", "\n").replace('\r', '\n').trim()
                    if (!isLikelyTableRow(rowText)) break
                    rows.add(rowText.split(" | ").map { it.trim() })
                    i++
                }
                val colCount = rows.maxOf { it.size }.coerceAtLeast(1)
                val normalized = rows.map { r ->
                    if (r.size == colCount) r else List(colCount) { c -> r.getOrElse(c) { "" } }
                }
                blocks.add(PdfBlock.Table(normalized))
                continue
            }
            val headingMatch = HEADING_REGEX.matchEntire(trimmed)
            if (headingMatch != null) {
                val level = headingMatch.groupValues[1].length.coerceIn(1, 4)
                blocks.add(PdfBlock.Heading(level, headingMatch.groupValues[2].trim()))
                i++
                continue
            }
            val listMatch = LIST_ITEM_REGEX.matchEntire(raw.trimEnd())
            if (listMatch != null) {
                val spaces = listMatch.groupValues[1].length
                val indentLevel = (spaces / 2).coerceIn(0, 4)
                val marker = listMatch.groupValues[2].let { if (it == "*" || it == "-") "•" else it }
                blocks.add(PdfBlock.ListItem(indentLevel, marker, listMatch.groupValues[3].trim()))
                i++
                continue
            }
            blocks.add(PdfBlock.Paragraph(trimmed))
            i++
        }
        return blocks
    }
}

/**
 * Computes exact page slices line-by-line (and row-by-row for tables) so no line is ever
 * split across a page boundary and even multi-page table rows slice cleanly without clipping.
 */
class PdfLayoutPlanner(
    private val measurer: PdfTextMeasurer,
    private val spec: PdfPageSpec = PdfPageSpec(),
) {
    fun plan(paragraphs: List<DocumentParagraph>): PdfLayoutPlan {
        val warnings = mutableListOf<String>()
        val missingScripts = LinkedHashSet<String>()
        for (p in paragraphs) {
            if (p.text.isNotEmpty()) {
                missingScripts.addAll(measurer.findMissingScriptGlyphs(p.text))
            }
        }
        if (missingScripts.isNotEmpty()) {
            warnings.add("$PDF_MISSING_GLYPHS_WARNING (${missingScripts.joinToString(", ")})")
        }

        val blocks = PdfDocumentParser.parseBlocks(paragraphs)
        val pages = ArrayList<PdfPlannedPage>()
        var currentCommands = ArrayList<PdfDrawCommand>()
        var cursorY = spec.contentTopPt

        fun commitPage() {
            pages.add(PdfPlannedPage(pageNumber = pages.size + 1, commands = currentCommands))
            currentCommands = ArrayList()
            cursorY = spec.contentTopPt
        }

        fun ensureSpace(heightNeeded: Float) {
            if (cursorY + heightNeeded > spec.contentBottomPt && currentCommands.isNotEmpty()) {
                commitPage()
            }
        }

        fun emitLines(
            lines: List<String>,
            x: Float,
            fontSizePt: Float,
            isBold: Boolean,
        ) {
            val lh = measurer.lineHeightPt(fontSizePt, isBold).coerceAtLeast(fontSizePt)
            for (line in lines) {
                ensureSpace(lh)
                val baselineY = cursorY + fontSizePt * 0.85f
                currentCommands.add(PdfDrawCommand.TextLine(x, baselineY, line, fontSizePt, isBold))
                cursorY += lh
            }
        }

        val bodySize = spec.bodyFontSizePt
        val bodyLh = measurer.lineHeightPt(bodySize, isBold = false).coerceAtLeast(bodySize)

        for (block in blocks) {
            when (block) {
                is PdfBlock.Heading -> {
                    val fontSize = spec.headingFontSize(block.level)
                    val lh = measurer.lineHeightPt(fontSize, isBold = true).coerceAtLeast(fontSize)
                    if (currentCommands.isNotEmpty()) {
                        cursorY += spec.headingSpacingBeforePt
                    }
                    // Keep heading with at least one following body line when starting near page bottom.
                    ensureSpace(lh + bodyLh)
                    val lines = measurer.wrapLines(block.text, spec.contentWidthPt, fontSize, isBold = true)
                    emitLines(lines, spec.marginLeftPt, fontSize, isBold = true)
                    cursorY += spec.headingSpacingAfterPt
                }

                is PdfBlock.ListItem -> {
                    val indentX = spec.marginLeftPt + (block.indentLevel + 1) * spec.listIndentPt
                    val bulletX = indentX - spec.listIndentPt * 0.7f
                    val availableWidth = (spec.contentWidthPt - (indentX - spec.marginLeftPt)).coerceAtLeast(60f)
                    val lines = measurer.wrapLines(block.text, availableWidth, bodySize, isBold = false)
                    if (lines.isNotEmpty()) {
                        ensureSpace(bodyLh)
                        val firstBaseline = cursorY + bodySize * 0.85f
                        currentCommands.add(
                            PdfDrawCommand.TextLine(bulletX, firstBaseline, block.bullet, bodySize, isBold = true)
                        )
                        currentCommands.add(
                            PdfDrawCommand.TextLine(indentX, firstBaseline, lines[0], bodySize, isBold = false)
                        )
                        cursorY += bodyLh
                        for (i in 1 until lines.size) {
                            ensureSpace(bodyLh)
                            currentCommands.add(
                                PdfDrawCommand.TextLine(indentX, cursorY + bodySize * 0.85f, lines[i], bodySize, isBold = false)
                            )
                            cursorY += bodyLh
                        }
                        cursorY += spec.paragraphSpacingPt * 0.5f
                    }
                }

                is PdfBlock.Paragraph -> {
                    val lines = measurer.wrapLines(block.text, spec.contentWidthPt, bodySize, isBold = false)
                    if (lines.isNotEmpty()) {
                        ensureSpace(bodyLh)
                        emitLines(lines, spec.marginLeftPt, bodySize, isBold = false)
                        cursorY += spec.paragraphSpacingPt
                    }
                }

                is PdfBlock.Table -> {
                    if (block.rows.isEmpty()) continue
                    val colCount = block.rows[0].size.coerceAtLeast(1)
                    val colWidth = spec.contentWidthPt / colCount
                    val colWidths = List(colCount) { colWidth }
                    val tableFontSize = (bodySize - 1f).coerceAtLeast(8f)
                    val cellLh = measurer.lineHeightPt(tableFontSize, isBold = false).coerceAtLeast(tableFontSize)
                    val pad = spec.tableCellPaddingPt
                    val innerWidth = (colWidth - pad * 2f).coerceAtLeast(24f)

                    val wrappedRows = block.rows.mapIndexed { rowIdx, row ->
                        val bold = rowIdx == 0
                        row.map { cell ->
                            val wrapped = measurer.wrapLines(cell, innerWidth, tableFontSize, isBold = bold)
                            if (wrapped.isEmpty()) listOf("") else wrapped
                        }
                    }

                    val headerCells = wrappedRows[0]
                    val headerLines = headerCells.maxOf { it.size }.coerceAtLeast(1)
                    val headerHeight = headerLines * cellLh + pad * 2f

                    for ((rowIdx, cellLines) in wrappedRows.withIndex()) {
                        val isHeader = rowIdx == 0
                        val maxLines = cellLines.maxOf { it.size }.coerceAtLeast(1)
                        val rowHeight = maxLines * cellLh + pad * 2f

                        if (rowHeight <= spec.contentHeightPt) {
                            val hadPageBreak = cursorY + rowHeight > spec.contentBottomPt && currentCommands.isNotEmpty()
                            ensureSpace(rowHeight)
                            if (hadPageBreak && !isHeader && headerHeight <= spec.contentHeightPt * 0.5f) {
                                // Repeat header row on continuation pages.
                                currentCommands.add(
                                    PdfDrawCommand.TableRow(
                                        x = spec.marginLeftPt,
                                        y = cursorY,
                                        widthPt = spec.contentWidthPt,
                                        heightPt = headerHeight,
                                        colWidths = colWidths,
                                        cellLines = headerCells,
                                        fontSizePt = tableFontSize,
                                        lineHeightPt = cellLh,
                                        isHeader = true,
                                        paddingPt = pad,
                                    )
                                )
                                cursorY += headerHeight
                            }
                            currentCommands.add(
                                PdfDrawCommand.TableRow(
                                    x = spec.marginLeftPt,
                                    y = cursorY,
                                    widthPt = spec.contentWidthPt,
                                    heightPt = rowHeight,
                                    colWidths = colWidths,
                                    cellLines = cellLines,
                                    fontSizePt = tableFontSize,
                                    lineHeightPt = cellLh,
                                    isHeader = isHeader,
                                    paddingPt = pad,
                                )
                            )
                            cursorY += rowHeight
                        } else {
                            // Row taller than a full page: slice cleanly on line boundaries.
                            var lineOffset = 0
                            while (lineOffset < maxLines) {
                                var remainingHeight = spec.contentBottomPt - cursorY
                                if (remainingHeight < cellLh + pad * 2f && currentCommands.isNotEmpty()) {
                                    commitPage()
                                    remainingHeight = spec.contentBottomPt - cursorY
                                }
                                val maxFitLines = ((remainingHeight - pad * 2f) / cellLh).toInt().coerceAtLeast(1)
                                val sliceEnd = (lineOffset + maxFitLines).coerceAtMost(maxLines)
                                val sliceCells = cellLines.map { lines ->
                                    if (lineOffset < lines.size) lines.subList(lineOffset, sliceEnd.coerceAtMost(lines.size))
                                    else emptyList()
                                }
                                val sliceHeight = (sliceEnd - lineOffset) * cellLh + pad * 2f
                                currentCommands.add(
                                    PdfDrawCommand.TableRow(
                                        x = spec.marginLeftPt,
                                        y = cursorY,
                                        widthPt = spec.contentWidthPt,
                                        heightPt = sliceHeight,
                                        colWidths = colWidths,
                                        cellLines = sliceCells,
                                        fontSizePt = tableFontSize,
                                        lineHeightPt = cellLh,
                                        isHeader = isHeader && lineOffset == 0,
                                        paddingPt = pad,
                                    )
                                )
                                cursorY += sliceHeight
                                lineOffset = sliceEnd
                                if (lineOffset < maxLines) commitPage()
                            }
                        }
                    }
                    cursorY += spec.tableSpacingPt
                }
            }
        }

        if (currentCommands.isNotEmpty() || pages.isEmpty()) {
            commitPage()
        }

        return PdfLayoutPlan(
            spec = spec,
            pages = pages,
            warnings = warnings,
        )
    }

    companion object {
        fun suggestedFileName(sourceFileName: String?): String {
            val base = sourceFileName
                ?.trim()
                ?.takeIf { it.isNotEmpty() }
                ?.substringBeforeLast('.')
                ?.ifBlank { "document" }
                ?: "document"
            val cleanBase = if (base.endsWith("_edited")) base else "${base}_edited"
            return "$cleanBase.pdf"
        }

        fun estimatePageCountCeil(totalHeightPt: Float, contentHeightPt: Float): Int =
            ceil((totalHeightPt / contentHeightPt).toDouble()).toInt().coerceAtLeast(1)
    }
}
