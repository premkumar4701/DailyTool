package io.github.premkumar4701.dailytool.domain.skills.pdfexport

import android.graphics.Color
import android.graphics.Paint
import android.graphics.Typeface
import android.graphics.pdf.PdfDocument
import android.text.Layout
import android.text.StaticLayout
import android.text.TextPaint
import io.github.premkumar4701.dailytool.core.storage.search.DocumentParagraph
import io.github.premkumar4701.dailytool.domain.skills.SMART_PATCH_EDITED_COPY_NOTICE
import java.io.File
import java.io.FileOutputStream
import java.io.OutputStream

data class PdfExportResult(
    val suggestedFileName: String,
    val pageCount: Int,
    val bytesWritten: Long,
    val elapsedMs: Long,
    val appliedPatchCount: Int,
    val warnings: List<String>,
    val firstPageFooterNote: String = PDF_FIRST_PAGE_FOOTER_NOTE,
    val notice: String = SMART_PATCH_EDITED_COPY_NOTICE,
)

/**
 * Android [PdfTextMeasurer] backed by the system default sans font ([Typeface.SANS_SERIF])
 * and [StaticLayout] so wrapping matches drawing identically with zero bundled font bytes.
 */
class AndroidPdfTextMeasurer : PdfTextMeasurer {
    private val regularTypeface: Typeface = Typeface.SANS_SERIF
    private val boldTypeface: Typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD)
    private val paint = TextPaint(Paint.ANTI_ALIAS_FLAG)
    private val checkedDevanagariMissing = HashSet<Int>()
    private val checkedTamilMissing = HashSet<Int>()

    override fun wrapLines(text: String, maxWidthPt: Float, fontSizePt: Float, isBold: Boolean): List<String> {
        if (text.isEmpty()) return emptyList()
        configurePaint(fontSizePt, isBold)
        val widthPx = maxWidthPt.toInt().coerceAtLeast(1)
        val layout = StaticLayout.Builder.obtain(text, 0, text.length, paint, widthPx)
            .setAlignment(Layout.Alignment.ALIGN_NORMAL)
            .setIncludePad(false)
            .build()
        val out = ArrayList<String>(layout.lineCount)
        for (i in 0 until layout.lineCount) {
            val start = layout.getLineStart(i)
            val end = layout.getLineEnd(i)
            out.add(text.substring(start, end).trimEnd('\n'))
        }
        return out
    }

    override fun lineHeightPt(fontSizePt: Float, isBold: Boolean): Float {
        configurePaint(fontSizePt, isBold)
        val fm = paint.fontMetrics
        return (fm.descent - fm.ascent + fm.leading).coerceAtLeast(fontSizePt * 1.2f)
    }

    override fun findMissingScriptGlyphs(text: String): List<String> {
        configurePaint(10.5f, isBold = false)
        var missingDev = false
        var missingTam = false
        var idx = 0
        while (idx < text.length) {
            val cp = text.codePointAt(idx)
            val charStr = String(Character.toChars(cp))
            if (cp in 0x0900..0x097F && !Character.isWhitespace(cp)) {
                if (cp in checkedDevanagariMissing || !paint.hasGlyph(charStr)) {
                    checkedDevanagariMissing.add(cp)
                    missingDev = true
                }
            } else if (cp in 0x0B80..0x0BFF && !Character.isWhitespace(cp)) {
                if (cp in checkedTamilMissing || !paint.hasGlyph(charStr)) {
                    checkedTamilMissing.add(cp)
                    missingTam = true
                }
            }
            idx += Character.charCount(cp)
        }
        val scripts = mutableListOf<String>()
        if (missingDev) scripts.add("Devanagari")
        if (missingTam) scripts.add("Tamil")
        return scripts
    }

    private fun configurePaint(fontSizePt: Float, isBold: Boolean) {
        paint.typeface = if (isBold) boldTypeface else regularTypeface
        paint.textSize = fontSizePt
    }
}

/**
 * Synthesizes a clean A4 PDF copy from extracted (and optionally patched) paragraphs
 * using platform [PdfDocument], drawing **one page at a time** for bounded memory.
 */
class PlatformPdfExporter(
    private val spec: PdfPageSpec = PdfPageSpec(),
    private val measurer: PdfTextMeasurer = AndroidPdfTextMeasurer(),
) {
    fun exportToFile(
        paragraphs: List<DocumentParagraph>,
        outputFile: File,
        sourceFileName: String? = null,
        appliedPatchCount: Int = 0,
    ): PdfExportResult {
        outputFile.parentFile?.mkdirs()
        val result = FileOutputStream(outputFile).use { fos ->
            exportToStream(paragraphs, fos, sourceFileName, appliedPatchCount)
        }
        return result.copy(bytesWritten = outputFile.length())
    }

    fun exportToStream(
        paragraphs: List<DocumentParagraph>,
        outputStream: OutputStream,
        sourceFileName: String? = null,
        appliedPatchCount: Int = 0,
        onProgress: (label: String, progress: Float?) -> Unit = { _, _ -> },
    ): PdfExportResult {
        val t0 = System.nanoTime()
        onProgress("Preparing PDF layout…", null)
        val plan = PdfLayoutPlanner(measurer, spec).plan(paragraphs)
        val regularTf = Typeface.SANS_SERIF
        val boldTf = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD)

        val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.BLACK }
        val borderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.rgb(160, 160, 160)
            style = Paint.Style.STROKE
            strokeWidth = 0.7f
        }
        val headerBgPaint = Paint().apply {
            color = Color.rgb(240, 240, 240)
            style = Paint.Style.FILL
        }
        val footerPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.rgb(100, 100, 100)
            typeface = regularTf
            textSize = spec.footerFontSizePt
        }

        val pdfDoc = PdfDocument()
        val countingStream = CountingOutputStream(outputStream)
        try {
            val totalPages = plan.pageCount
            for (planned in plan.pages) {
                val fraction = if (totalPages > 0) {
                    (planned.pageNumber - 1).toFloat() / totalPages.toFloat()
                } else {
                    null
                }
                onProgress("Writing page ${planned.pageNumber} of $totalPages", fraction)
                val pageInfo = PdfDocument.PageInfo.Builder(
                    spec.pageWidthPt,
                    spec.pageHeightPt,
                    planned.pageNumber,
                ).create()
                val page = pdfDoc.startPage(pageInfo)
                val canvas = page.canvas
                canvas.drawColor(Color.WHITE)

                for (cmd in planned.commands) {
                    when (cmd) {
                        is PdfDrawCommand.TextLine -> {
                            textPaint.typeface = if (cmd.isBold) boldTf else regularTf
                            textPaint.textSize = cmd.fontSizePt
                            canvas.drawText(cmd.text, cmd.x, cmd.y, textPaint)
                        }
                        is PdfDrawCommand.TableRow -> {
                            var cellX = cmd.x
                            for (c in cmd.colWidths.indices) {
                                val cw = cmd.colWidths[c]
                                if (cmd.isHeader) {
                                    canvas.drawRect(cellX, cmd.y, cellX + cw, cmd.y + cmd.heightPt, headerBgPaint)
                                }
                                canvas.drawRect(cellX, cmd.y, cellX + cw, cmd.y + cmd.heightPt, borderPaint)
                                val lines = cmd.cellLines.getOrElse(c) { emptyList() }
                                textPaint.typeface = if (cmd.isHeader) boldTf else regularTf
                                textPaint.textSize = cmd.fontSizePt
                                for ((li, lineText) in lines.withIndex()) {
                                    val baseY = cmd.y + cmd.paddingPt + li * cmd.lineHeightPt + cmd.fontSizePt * 0.85f
                                    canvas.drawText(lineText, cellX + cmd.paddingPt, baseY, textPaint)
                                }
                                cellX += cw
                            }
                        }
                    }
                }

                // Footer: first-page note on page 1, page numbers on every page.
                val footerY = spec.pageHeightPt - spec.footerBaselineOffsetPt
                if (planned.pageNumber == 1) {
                    canvas.drawText(PDF_FIRST_PAGE_FOOTER_NOTE, spec.marginLeftPt, footerY, footerPaint)
                }
                val pageLabel = "Page ${planned.pageNumber} of $totalPages"
                val labelWidth = footerPaint.measureText(pageLabel)
                canvas.drawText(
                    pageLabel,
                    spec.pageWidthPt - spec.marginRightPt - labelWidth,
                    footerY,
                    footerPaint,
                )

                pdfDoc.finishPage(page)
            }

            pdfDoc.writeTo(countingStream)
            countingStream.flush()
        } finally {
            pdfDoc.close()
        }

        val elapsedMs = ((System.nanoTime() - t0) / 1_000_000L).coerceAtLeast(0L)
        return PdfExportResult(
            suggestedFileName = PdfLayoutPlanner.suggestedFileName(sourceFileName),
            pageCount = plan.pageCount,
            bytesWritten = countingStream.bytesWritten,
            elapsedMs = elapsedMs,
            appliedPatchCount = appliedPatchCount,
            warnings = plan.warnings,
        )
    }

    private class CountingOutputStream(private val delegate: OutputStream) : OutputStream() {
        var bytesWritten: Long = 0L
            private set

        override fun write(b: Int) {
            delegate.write(b)
            bytesWritten++
        }

        override fun write(b: ByteArray, off: Int, len: Int) {
            delegate.write(b, off, len)
            bytesWritten += len
        }

        override fun flush() {
            delegate.flush()
        }
    }
}
