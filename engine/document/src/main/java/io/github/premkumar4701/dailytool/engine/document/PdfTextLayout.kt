package io.github.premkumar4701.dailytool.engine.document

import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

data class PdfLayoutResult(
    val text: String,
    val columnCount: Int,
    val normalizedNbspCount: Int,
    val strippedWordJoinerCount: Int,
    val ligatureCount: Int,
    val unicodeMapErrorCount: Int,
)

/**
 * Pure-Kotlin row-wise reading order reconstruction with vertical gutter column
 * clustering and Unicode normalization from per-character bounding boxes.
 */
object PdfTextLayout {
    private const val NBSP = 0x00A0
    private const val WORD_JOINER = 0x2060

    private data class PositionedGlyph(
        val codepoint: Int,
        val left: Float,
        val top: Float,
        val right: Float,
        val bottom: Float,
        val precededBySpace: Boolean,
    ) {
        val centerY: Float get() = (top + bottom) * 0.5f
        val height: Float get() = max(0f, bottom - top)
    }

    private data class Span(
        val glyphs: List<PositionedGlyph>,
        val left: Float,
        val top: Float,
        val right: Float,
        val bottom: Float,
    ) {
        val centerX: Float get() = (left + right) * 0.5f
    }

    private data class PreliminaryLine(
        val glyphs: List<PositionedGlyph>,
        val centerY: Float,
        val top: Float,
        val bottom: Float,
        val spans: List<Span>,
    )

    private data class Gutter(
        val left: Float,
        val right: Float,
    ) {
        val mid: Float get() = (left + right) * 0.5f
    }

    fun build(
        chars: List<PdfCharBox>,
        pageWidth: Float,
        pageHeight: Float,
    ): PdfLayoutResult {
        var nbspCount = 0
        var wordJoinerCount = 0
        var ligatureCount = 0
        var mapErrorCount = 0

        val glyphs = ArrayList<PositionedGlyph>(chars.size)
        var pendingSpace = false

        for (ch in chars) {
            if (ch.hasUnicodeMapError) mapErrorCount++
            var cp = ch.codepoint
            if (cp == 0 || cp == '\r'.code || cp == '\n'.code) {
                pendingSpace = true
                continue
            }
            if (cp == WORD_JOINER) {
                wordJoinerCount++
                continue
            }
            if (cp == NBSP) {
                nbspCount++
                cp = ' '.code
            }
            if (cp in 0xFB00..0xFB06) {
                ligatureCount++
            }
            if (Character.isWhitespace(cp)) {
                pendingSpace = true
                continue
            }
            val w = ch.right - ch.left
            val h = ch.bottom - ch.top
            if (w < 0f && h < 0f) continue

            glyphs.add(
                PositionedGlyph(
                    codepoint = cp,
                    left = ch.left,
                    top = ch.top,
                    right = max(ch.left, ch.right),
                    bottom = max(ch.top, ch.bottom),
                    precededBySpace = pendingSpace,
                )
            )
            pendingSpace = false
        }

        if (glyphs.isEmpty()) {
            return PdfLayoutResult(
                text = "",
                columnCount = 1,
                normalizedNbspCount = nbspCount,
                strippedWordJoinerCount = wordJoinerCount,
                ligatureCount = ligatureCount,
                unicodeMapErrorCount = mapErrorCount,
            )
        }

        val heights = glyphs.mapNotNull { g -> g.height.takeIf { it > 0.5f } }.sorted()
        val medianHeight = if (heights.isNotEmpty()) heights[heights.size / 2] else 10f
        val lineTolerance = max(medianHeight * 0.48f, 2.5f)
        val spanGapThreshold = max(medianHeight * 1.6f, 12f)

        val preliminaryLines = groupIntoLines(glyphs, lineTolerance, spanGapThreshold)
        val effectiveWidth = if (pageWidth > 0f) pageWidth else glyphs.maxOf { it.right }
        val gutters = detectGutters(preliminaryLines, effectiveWidth, medianHeight)

        if (gutters.isEmpty()) {
            val orderedLines = preliminaryLines.sortedBy { it.centerY }
            val text = joinLinesWithParagraphGaps(orderedLines, medianHeight)
            return PdfLayoutResult(
                text = text,
                columnCount = 1,
                normalizedNbspCount = nbspCount,
                strippedWordJoinerCount = wordJoinerCount,
                ligatureCount = ligatureCount,
                unicodeMapErrorCount = mapErrorCount,
            )
        }

        val colCount = gutters.size + 1
        val headerLines = ArrayList<String>()
        val footerLines = ArrayList<String>()
        val columns = Array(colCount) { ArrayList<PreliminaryLine>() }

        // Separate lines that genuinely belong to a single column from lines
        // that span across a detected gutter (headers/titles/footers).
        val multiColTop = preliminaryLines
            .filter { it.spans.size >= 2 && spansCrossAnyGutter(it.spans, gutters) }
            .minOfOrNull { it.centerY } ?: Float.MIN_VALUE
        val multiColBottom = preliminaryLines
            .filter { it.spans.size >= 2 && spansCrossAnyGutter(it.spans, gutters) }
            .maxOfOrNull { it.centerY } ?: Float.MAX_VALUE

        for (line in preliminaryLines.sortedBy { it.centerY }) {
            val singleSpanCrosses = line.spans.any { span ->
                gutters.any { g -> span.left < g.left && span.right > g.right }
            }
            if (singleSpanCrosses) {
                if (line.centerY <= multiColTop) {
                    headerLines.add(renderLine(line.glyphs, medianHeight))
                } else if (line.centerY >= multiColBottom) {
                    footerLines.add(renderLine(line.glyphs, medianHeight))
                } else {
                    // Rare mid-page full-width banner; emit in first column bucket by order.
                    columns[0].add(line)
                }
                continue
            }

            // Partition spans into their respective column buckets.
            val spansByCol = HashMap<Int, ArrayList<PositionedGlyph>>()
            for (span in line.spans) {
                val colIdx = columnIndex(span.centerX, gutters)
                spansByCol.getOrPut(colIdx) { ArrayList() }.addAll(span.glyphs)
            }
            for ((colIdx, colGlyphs) in spansByCol) {
                columns[colIdx].add(
                    PreliminaryLine(
                        glyphs = colGlyphs,
                        centerY = line.centerY,
                        top = colGlyphs.minOf { it.top },
                        bottom = colGlyphs.maxOf { it.bottom },
                        spans = emptyList(),
                    )
                )
            }
        }

        val outBuilder = StringBuilder()
        var prevBottom = Float.NaN
        val paraGapThreshold = max(medianHeight * 0.9f, 6f)

        fun appendBlockLine(text: String, top: Float, bottom: Float, forceGap: Boolean = false) {
            if (text.isEmpty()) return
            if (outBuilder.isNotEmpty()) {
                val gap = if (!prevBottom.isNaN() && !top.isNaN()) top - prevBottom else 0f
                if (forceGap || gap > paraGapThreshold) {
                    outBuilder.append("\n\n")
                } else {
                    outBuilder.append('\n')
                }
            }
            outBuilder.append(text)
            prevBottom = bottom
        }

        for (line in headerLines) {
            appendBlockLine(line, Float.NaN, Float.NaN, forceGap = outBuilder.isNotEmpty())
        }
        for (col in columns) {
            prevBottom = Float.NaN
            var firstInCol = true
            for (line in col.sortedBy { it.centerY }) {
                appendBlockLine(renderLine(line.glyphs, medianHeight), line.top, line.bottom, forceGap = firstInCol)
                firstInCol = false
            }
        }
        for (line in footerLines) {
            appendBlockLine(line, Float.NaN, Float.NaN, forceGap = true)
        }

        return PdfLayoutResult(
            text = outBuilder.toString(),
            columnCount = colCount,
            normalizedNbspCount = nbspCount,
            strippedWordJoinerCount = wordJoinerCount,
            ligatureCount = ligatureCount,
            unicodeMapErrorCount = mapErrorCount,
        )
    }

    private fun groupIntoLines(
        glyphs: List<PositionedGlyph>,
        lineTolerance: Float,
        spanGapThreshold: Float,
    ): List<PreliminaryLine> {
        val sortedByY = glyphs.sortedBy { it.centerY }
        val clusters = ArrayList<MutableList<PositionedGlyph>>()
        val clusterCenters = ArrayList<Float>()
        val clusterHeights = ArrayList<Float>()

        for (g in sortedByY) {
            var bestIdx = -1
            var bestDist = Float.MAX_VALUE
            for (i in clusters.indices) {
                val tol = max(min(g.height, clusterHeights[i]) * 0.45f, lineTolerance)
                val d = abs(g.centerY - clusterCenters[i])
                if (d <= tol && d < bestDist) {
                    bestDist = d
                    bestIdx = i
                }
            }
            if (bestIdx >= 0) {
                val list = clusters[bestIdx]
                list.add(g)
                val n = list.size
                clusterCenters[bestIdx] = (clusterCenters[bestIdx] * (n - 1) + g.centerY) / n
                clusterHeights[bestIdx] = (clusterHeights[bestIdx] * (n - 1) + g.height) / n
            } else {
                clusters.add(mutableListOf(g))
                clusterCenters.add(g.centerY)
                clusterHeights.add(g.height)
            }
        }

        return clusters.map { cluster ->
            val ordered = cluster.sortedBy { it.left }
            val spans = splitIntoSpans(ordered, spanGapThreshold)
            PreliminaryLine(
                glyphs = ordered,
                centerY = ordered.map { it.centerY }.average().toFloat(),
                top = ordered.minOf { it.top },
                bottom = ordered.maxOf { it.bottom },
                spans = spans,
            )
        }
    }

    private fun splitIntoSpans(
        orderedGlyphs: List<PositionedGlyph>,
        spanGapThreshold: Float,
    ): List<Span> {
        if (orderedGlyphs.isEmpty()) return emptyList()
        val spans = ArrayList<Span>()
        var start = 0
        var maxRight = orderedGlyphs[0].right
        var minTop = orderedGlyphs[0].top
        var maxBottom = orderedGlyphs[0].bottom

        for (i in 1 until orderedGlyphs.size) {
            val g = orderedGlyphs[i]
            val gap = g.left - maxRight
            if (gap > spanGapThreshold) {
                spans.add(
                    Span(
                        glyphs = orderedGlyphs.subList(start, i),
                        left = orderedGlyphs[start].left,
                        top = minTop,
                        right = maxRight,
                        bottom = maxBottom,
                    )
                )
                start = i
                maxRight = g.right
                minTop = g.top
                maxBottom = g.bottom
            } else {
                maxRight = max(maxRight, g.right)
                minTop = min(minTop, g.top)
                maxBottom = max(maxBottom, g.bottom)
            }
        }

        spans.add(
            Span(
                glyphs = orderedGlyphs.subList(start, orderedGlyphs.size),
                left = orderedGlyphs[start].left,
                top = minTop,
                right = maxRight,
                bottom = maxBottom,
            )
        )
        return spans
    }

    private fun detectGutters(
        lines: List<PreliminaryLine>,
        pageWidth: Float,
        medianHeight: Float,
    ): List<Gutter> {
        if (pageWidth <= 0f || lines.size < 4) return emptyList()
        val minGutterWidth = max(medianHeight * 1.8f, 14f)
        val multiSpanLines = lines.filter { line ->
            line.spans.size >= 2 && (1 until line.spans.size).any { i ->
                line.spans[i].left - line.spans[i - 1].right >= minGutterWidth
            }
        }
        if (multiSpanLines.size < 2) return emptyList()

        val binSize = 2f
        val binCount = (pageWidth / binSize).toInt().coerceAtLeast(1)
        val occupancy = IntArray(binCount)
        for (line in multiSpanLines) {
            val seen = BooleanArray(binCount)
            for (span in line.spans) {
                val startBin = (span.left / binSize).toInt().coerceIn(0, binCount - 1)
                val endBin = (span.right / binSize).toInt().coerceIn(0, binCount - 1)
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
            val inInterior = x in minInteriorX..maxInteriorX
            if (inInterior && occupancy[b] == 0) {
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
            val leftLines = multiSpanLines.count { line -> line.spans.any { it.right <= gutter.left } }
            val rightLines = multiSpanLines.count { line -> line.spans.any { it.left >= gutter.right } }
            leftLines >= 3 && rightLines >= 3
        }
    }

    private fun spansCrossAnyGutter(spans: List<Span>, gutters: List<Gutter>): Boolean {
        for (g in gutters) {
            val hasLeft = spans.any { it.right <= g.left }
            val hasRight = spans.any { it.left >= g.right }
            if (hasLeft && hasRight) return true
        }
        return false
    }

    private fun columnIndex(centerX: Float, gutters: List<Gutter>): Int {
        var idx = 0
        for (g in gutters) {
            if (centerX > g.mid) idx++
        }
        return idx
    }

    private fun joinLinesWithParagraphGaps(
        orderedLines: List<PreliminaryLine>,
        medianHeight: Float,
    ): String {
        if (orderedLines.isEmpty()) return ""
        val sb = StringBuilder(orderedLines.size * 32)
        val paraGapThreshold = max(medianHeight * 0.9f, 6f)
        var prevBottom = Float.NaN
        for (line in orderedLines) {
            val rendered = renderLine(line.glyphs, medianHeight)
            if (rendered.isEmpty()) continue
            if (sb.isNotEmpty()) {
                val gap = if (!prevBottom.isNaN()) line.top - prevBottom else 0f
                sb.append(if (gap > paraGapThreshold) "\n\n" else "\n")
            }
            sb.append(rendered)
            prevBottom = line.bottom
        }
        return sb.toString()
    }

    private fun renderLine(glyphs: List<PositionedGlyph>, fallbackHeight: Float): String {
        if (glyphs.isEmpty()) return ""
        val ordered = glyphs.sortedBy { it.left }
        val lineHeights = ordered.mapNotNull { g -> g.height.takeIf { it > 0.5f } }.sorted()
        val lineHeight = if (lineHeights.isNotEmpty()) lineHeights[lineHeights.size / 2] else fallbackHeight
        val sb = StringBuilder(ordered.size + 16)
        val spaceThreshold = max(lineHeight * 0.25f, 1.5f)

        for (i in ordered.indices) {
            val g = ordered[i]
            if (i > 0) {
                val prev = ordered[i - 1]
                val gap = g.left - prev.right
                val needsSpace = g.precededBySpace || gap > spaceThreshold
                if (needsSpace && sb.isNotEmpty() && sb[sb.length - 1] != ' ') {
                    sb.append(' ')
                }
            }
            sb.appendCodePoint(g.codepoint)
        }
        return sb.toString().trim()
    }
}
