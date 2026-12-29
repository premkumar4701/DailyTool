package io.github.premkumar4701.dailytool.engine.document.ocr

import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

data class OcrLayoutOutput(
    val text: String,
    val lines: List<OcrCleanedLine>,
    val columnCount: Int,
    val hasUncertainAmount: Boolean,
)

/**
 * Pure-Kotlin row-wise OCR layout builder.
 *
 * - Sorts recognized lines by `top` then `left`.
 * - Clusters lines into rows by vertical overlap (`>= 40%` of shorter line height).
 * - Joins horizontal cells with `" | "` when the gap is large (`>= 1.8x` median height).
 * - Detects two-column layouts with the same vertical gutter logic as `PdfTextLayout`.
 * - Applies [OcrNumberCleanup] (whitespace only) to every emitted line.
 */
object OcrTextLayout {

    private data class PositionedLine(
        val text: String,
        val box: OcrRect,
    ) {
        val height: Float get() = max(box.height, 1f)
    }

    private data class Row(
        val items: MutableList<PositionedLine>,
        var top: Float,
        var bottom: Float,
    ) {
        val centerY: Float get() = (top + bottom) * 0.5f
    }

    private data class Gutter(
        val left: Float,
        val right: Float,
    ) {
        val mid: Float get() = (left + right) * 0.5f
    }

    fun build(
        result: OcrRecognitionResult,
        pageWidth: Float = 0f,
    ): OcrLayoutOutput {
        val rawLines = result.allLines()
            .filter { it.text.isNotBlank() }
            .map { PositionedLine(it.text.trim(), it.box) }
            .sortedWith(compareBy<PositionedLine> { it.box.top }.thenBy { it.box.left })

        if (rawLines.isEmpty()) {
            return OcrLayoutOutput(
                text = "",
                lines = emptyList(),
                columnCount = 1,
                hasUncertainAmount = false,
            )
        }

        val heights = rawLines.map { it.height }.sorted()
        val medianHeight = heights[heights.size / 2]
        val cellGapThreshold = max(medianHeight * 1.8f, 18f)
        val effectiveWidth = if (pageWidth > 0f) pageWidth else rawLines.maxOf { it.box.right }

        val rows = clusterRows(rawLines, medianHeight)
        val gutters = detectGutters(rows, effectiveWidth, medianHeight)

        val rawOutputLines = if (gutters.isEmpty()) {
            rows.sortedBy { it.top }.map { row -> joinRow(row.items, cellGapThreshold) }
        } else {
            buildColumnOrder(rows, gutters, cellGapThreshold)
        }

        val cleanedLines = rawOutputLines
            .filter { it.isNotBlank() }
            .map { OcrNumberCleanup.cleanLine(it) }

        val hasUncertain = cleanedLines.any { it.hasUncertainAmount }
        return OcrLayoutOutput(
            text = cleanedLines.joinToString("\n") { it.text },
            lines = cleanedLines,
            columnCount = if (gutters.isEmpty()) 1 else gutters.size + 1,
            hasUncertainAmount = hasUncertain,
        )
    }

    private fun clusterRows(
        sortedLines: List<PositionedLine>,
        medianHeight: Float,
    ): List<Row> {
        val rows = ArrayList<Row>()
        val centerTol = max(medianHeight * 0.45f, 4f)

        for (line in sortedLines) {
            var bestIdx = -1
            var bestDist = Float.MAX_VALUE
            for (i in rows.indices) {
                val r = rows[i]
                val overlap = min(line.box.bottom, r.bottom) - max(line.box.top, r.top)
                val minH = max(1f, min(line.height, r.bottom - r.top))
                val overlapOk = overlap >= minH * 0.40f
                val dist = abs(line.box.centerY - r.centerY)
                if ((overlapOk || dist <= centerTol) && dist < bestDist) {
                    bestDist = dist
                    bestIdx = i
                }
            }
            if (bestIdx >= 0) {
                val r = rows[bestIdx]
                r.items.add(line)
                r.top = min(r.top, line.box.top)
                r.bottom = max(r.bottom, line.box.bottom)
            } else {
                rows.add(Row(mutableListOf(line), line.box.top, line.box.bottom))
            }
        }
        for (r in rows) {
            r.items.sortBy { it.box.left }
        }
        return rows
    }

    private fun joinRow(items: List<PositionedLine>, cellGapThreshold: Float): String {
        if (items.isEmpty()) return ""
        val sb = StringBuilder()
        var prevRight = items[0].box.right
        sb.append(items[0].text)
        for (i in 1 until items.size) {
            val item = items[i]
            val gap = item.box.left - prevRight
            if (gap >= cellGapThreshold) {
                sb.append(" | ")
            } else {
                sb.append(' ')
            }
            sb.append(item.text)
            prevRight = max(prevRight, item.box.right)
        }
        return sb.toString()
    }

    private fun detectGutters(
        rows: List<Row>,
        pageWidth: Float,
        medianHeight: Float,
    ): List<Gutter> {
        if (pageWidth <= 0f || rows.size < 4) return emptyList()
        val minGutterWidth = max(medianHeight * 1.8f, 18f)
        val multiSpanRows = rows.filter { row ->
            row.items.size >= 2 && (1 until row.items.size).any { i ->
                row.items[i].box.left - row.items[i - 1].box.right >= minGutterWidth
            }
        }
        if (multiSpanRows.size < 3) return emptyList()

        val binSize = max(pageWidth / 300f, 2f)
        val binCount = (pageWidth / binSize).toInt().coerceAtLeast(1)
        val occupancy = IntArray(binCount)
        for (row in multiSpanRows) {
            val seen = BooleanArray(binCount)
            for (item in row.items) {
                val startBin = (item.box.left / binSize).toInt().coerceIn(0, binCount - 1)
                val endBin = (item.box.right / binSize).toInt().coerceIn(0, binCount - 1)
                for (b in startBin..endBin) {
                    if (!seen[b]) {
                        seen[b] = true
                        occupancy[b]++
                    }
                }
            }
        }

        val minInteriorX = pageWidth * 0.18f
        val maxInteriorX = pageWidth * 0.82f
        val rawGutters = ArrayList<Gutter>()
        var runStart = -1
        for (b in 0 until binCount) {
            val x = b * binSize
            if (x in minInteriorX..maxInteriorX && occupancy[b] == 0) {
                if (runStart < 0) runStart = b
            } else if (runStart >= 0) {
                val gLeft = runStart * binSize
                val gRight = b * binSize
                if (gRight - gLeft >= minGutterWidth) {
                    rawGutters.add(Gutter(gLeft, gRight))
                }
                runStart = -1
            }
        }
        if (runStart >= 0) {
            val gLeft = runStart * binSize
            val gRight = binCount * binSize
            if (gRight - gLeft >= minGutterWidth) {
                rawGutters.add(Gutter(gLeft, gRight))
            }
        }

        return rawGutters.filter { gutter ->
            val leftRows = multiSpanRows.count { row -> row.items.any { it.box.right <= gutter.left } }
            val rightRows = multiSpanRows.count { row -> row.items.any { it.box.left >= gutter.right } }
            leftRows >= 3 && rightRows >= 3
        }
    }

    private fun buildColumnOrder(
        rows: List<Row>,
        gutters: List<Gutter>,
        cellGapThreshold: Float,
    ): List<String> {
        val colCount = gutters.size + 1
        val headerLines = ArrayList<String>()
        val footerLines = ArrayList<String>()
        val columns = Array(colCount) { ArrayList<Pair<Float, String>>() }

        val multiSpanRows = rows.filter { row ->
            row.items.size >= 2 && gutters.any { g ->
                row.items.any { it.box.right <= g.left } && row.items.any { it.box.left >= g.right }
            }
        }
        val multiTop = multiSpanRows.minOfOrNull { it.centerY } ?: Float.MIN_VALUE
        val multiBottom = multiSpanRows.maxOfOrNull { it.centerY } ?: Float.MAX_VALUE

        for (row in rows.sortedBy { it.centerY }) {
            val crossesGutter = row.items.any { item ->
                gutters.any { g -> item.box.left < g.left && item.box.right > g.right }
            }
            if (crossesGutter) {
                val joined = joinRow(row.items, cellGapThreshold)
                if (row.centerY <= multiTop) {
                    headerLines.add(joined)
                } else if (row.centerY >= multiBottom) {
                    footerLines.add(joined)
                } else {
                    columns[0].add(row.centerY to joined)
                }
                continue
            }
            val byCol = HashMap<Int, ArrayList<PositionedLine>>()
            for (item in row.items) {
                val idx = columnIndex(item.box.centerX, gutters)
                byCol.getOrPut(idx) { ArrayList() }.add(item)
            }
            for ((colIdx, items) in byCol) {
                items.sortBy { it.box.left }
                columns[colIdx].add(row.centerY to joinRow(items, cellGapThreshold))
            }
        }

        val out = ArrayList<String>(rows.size)
        out.addAll(headerLines)
        for (col in columns) {
            for ((_, text) in col.sortedBy { it.first }) {
                out.add(text)
            }
        }
        out.addAll(footerLines)
        return out
    }

    private fun columnIndex(centerX: Float, gutters: List<Gutter>): Int {
        var idx = 0
        for (g in gutters) {
            if (centerX > g.mid) idx++
        }
        return idx
    }
}
