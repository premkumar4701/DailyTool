package io.github.premkumar4701.dailytool.task46

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.pdf.PdfRenderer
import android.os.Build
import android.os.Debug
import android.os.ParcelFileDescriptor
import android.util.Log
import io.github.premkumar4701.dailytool.core.storage.search.DocumentParagraph
import io.github.premkumar4701.dailytool.core.storage.search.PageKind
import io.github.premkumar4701.dailytool.core.storage.search.SessionSearchStore
import io.github.premkumar4701.dailytool.domain.skills.PatchSession
import io.github.premkumar4701.dailytool.domain.skills.SmartPatchOutcome
import io.github.premkumar4701.dailytool.domain.skills.SmartPatchSkill
import io.github.premkumar4701.dailytool.domain.skills.isLikelyTableRow
import io.github.premkumar4701.dailytool.domain.skills.pdfexport.PlatformPdfExporter
import io.github.premkumar4701.dailytool.engine.document.DocumentMimeTypes
import io.github.premkumar4701.dailytool.engine.document.ingest.DocumentIngestor
import io.github.premkumar4701.dailytool.engine.document.ingest.SessionSearchStoreIndexSink
import java.io.File
import java.io.FileOutputStream
import java.util.Locale

internal object Task46PdfExportRunner {
    private const val TAG = "DAILYTOOL_TASK46"
    private const val OUTPUT_DIR = "task46_outputs"

    fun runBenchmark(context: Context, onProgress: (String) -> Unit = {}): String {
        val baseDir = context.getExternalFilesDir(null)
            ?: return "ERROR: getExternalFilesDir(null) returned null"
        val outDir = File(baseDir, OUTPUT_DIR).apply {
            deleteRecursively()
            mkdirs()
        }
        val tempDir = File(context.cacheDir, "task46_bench_${System.nanoTime()}").apply { mkdirs() }
        val dbFile = File(tempDir, SessionSearchStore.DEFAULT_DB_NAME)

        val sb = StringBuilder()
        sb.appendLine("=== Task 4.6: Tier 3 PDF Export Benchmark ===")
        sb.appendLine("Device: ${Build.MANUFACTURER} ${Build.MODEL} (SDK ${Build.VERSION.SDK_INT})")
        sb.appendLine()

        val exporter = PlatformPdfExporter()
        val skill = SmartPatchSkill()
        val store = SessionSearchStore(context, dbFile, batchSize = 20)
        val ingestor = DocumentIngestor()

        try {
            // 1. sample-long.docx -> patched PDF
            val docxFile = File(baseDir, "task41_inputs/sample-long.docx")
            if (docxFile.exists()) {
                onProgress("Task 4.6: exporting sample-long.docx to PDF...")
                ParcelFileDescriptor.open(docxFile, ParcelFileDescriptor.MODE_READ_ONLY).use { pfd ->
                    ingestor.ingest(
                        docId = "docx-long",
                        mimeType = DocumentMimeTypes.DOCX,
                        fileName = docxFile.name,
                        sink = SessionSearchStoreIndexSink(store),
                        openExtractor = { it.open(pfd, null) },
                    )
                }
                val paras = store.getAllParagraphs("docx-long")
                val targetIdx = paras.firstOrNull { !isLikelyTableRow(it.text) && it.text.length > 40 }?.index ?: 2
                val prop = (skill.propose(paras, targetIdx, "[PATCHED DOCX] Clean A4 PDF copy generated from sample-long.docx without modifying the original.") as SmartPatchOutcome.Proposed).proposal
                val session = PatchSession().apply { accept(prop) }
                val patched = session.applyTo(paras)

                val pss0 = readPssMiB()
                val hwm0 = readVmHwmMiB()
                val outPdf = File(outDir, "sample-long_edited.pdf")
                val res = exporter.exportToFile(patched, outPdf, docxFile.name, session.acceptedPatches.size)
                val pss1 = readPssMiB()
                val hwm1 = readVmHwmMiB()
                val rendered = renderSamplePages(outPdf, outDir, "sample_long", listOf(0, 1))
                sb.appendLine(
                    String.format(
                        Locale.US,
                        "1. sample-long_edited.pdf | pages=%d | bytes=%d | export=%dms | PSS=%.1f->%.1f MiB | VmHWM=%.1f->%.1f MiB | warnings=%s | rendered=%s",
                        res.pageCount, res.bytesWritten, res.elapsedMs, pss0, pss1, hwm0, hwm1, res.warnings, rendered
                    )
                )
            } else {
                sb.appendLine("1. sample-long.docx MISSING")
            }

            // 2. pdf_test.pdf (100 pages) -> patched PDF
            val pdfFile = File(baseDir, "spikec_inputs/pdf_test.pdf")
            if (pdfFile.exists()) {
                onProgress("Task 4.6: exporting pdf_test.pdf (100p) to PDF...")
                ParcelFileDescriptor.open(pdfFile, ParcelFileDescriptor.MODE_READ_ONLY).use { pfd ->
                    ingestor.ingest(
                        docId = "pdf-100",
                        mimeType = DocumentMimeTypes.PDF,
                        fileName = pdfFile.name,
                        sink = SessionSearchStoreIndexSink(store),
                        openExtractor = { it.open(pfd, null) },
                    )
                }
                val paras = store.getAllParagraphs("pdf-100")
                val prop = (skill.propose(paras, targetParagraph = 1, replacementText = "[PATCHED PDF PAGE 2] Clean A4 PDF copy generated from pdf_test.pdf.", page = 2) as SmartPatchOutcome.Proposed).proposal
                val session = PatchSession().apply { accept(prop) }
                val patched = session.applyTo(paras)

                val pss0 = readPssMiB()
                val hwm0 = readVmHwmMiB()
                val outPdf = File(outDir, "pdf_test_edited.pdf")
                val res = exporter.exportToFile(patched, outPdf, pdfFile.name, session.acceptedPatches.size)
                val pss1 = readPssMiB()
                val hwm1 = readVmHwmMiB()
                val lastIdx = (res.pageCount - 1).coerceAtLeast(0)
                val rendered = renderSamplePages(outPdf, outDir, "pdf_test", listOf(0, 1, lastIdx).distinct())
                sb.appendLine(
                    String.format(
                        Locale.US,
                        "2. pdf_test_edited.pdf | pages=%d | bytes=%d | export=%dms | PSS=%.1f->%.1f MiB | VmHWM=%.1f->%.1f MiB | warnings=%s | rendered=%s",
                        res.pageCount, res.bytesWritten, res.elapsedMs, pss0, pss1, hwm0, hwm1, res.warnings, rendered
                    )
                )
            } else {
                sb.appendLine("2. pdf_test.pdf MISSING")
            }

            // 3. Synthetic headings (1-4), lists, wrapped table, Devanagari/Tamil check
            onProgress("Task 4.6: exporting synthetic layout check PDF...")
            val synthParas = listOf(
                DocumentParagraph(1, 1, PageKind.SECTION, "# Heading Level 1 — Clean Copy"),
                DocumentParagraph(2, 1, PageKind.SECTION, "## Heading Level 2 — Details"),
                DocumentParagraph(3, 1, PageKind.SECTION, "### Heading Level 3 — Bullet List"),
                DocumentParagraph(4, 1, PageKind.SECTION, "- First bullet point with enough words to verify wrapping and alignment across lines in the synthesized A4 PDF."),
                DocumentParagraph(5, 1, PageKind.SECTION, "- Second bullet item"),
                DocumentParagraph(6, 1, PageKind.SECTION, "#### Heading Level 4 — Summary Table"),
                DocumentParagraph(7, 1, PageKind.SECTION, "Item | Description | Qty | Amount"),
                DocumentParagraph(8, 1, PageKind.SECTION, "A4 Print | High-quality laser print with crisp wrapped description text inside a table cell | 10 | INR 450.00"),
                DocumentParagraph(9, 1, PageKind.SECTION, "Binding | Spiral binding with clear plastic front cover and matte backing sheet | 2 | INR 120.00"),
                DocumentParagraph(10, 1, PageKind.SECTION, "Script probe (Devanagari / Tamil): नमस्ते भारत · வணக்கம் தமிழ்நாடு"),
            )
            val synthPdf = File(outDir, "synthetic_mixed_edited.pdf")
            val synthRes = exporter.exportToFile(synthParas, synthPdf, "synthetic_mixed.docx", appliedPatchCount = 1)
            val synthRendered = renderSamplePages(synthPdf, outDir, "synthetic_mixed", listOf(0))
            sb.appendLine(
                String.format(
                    Locale.US,
                    "3. synthetic_mixed_edited.pdf | pages=%d | bytes=%d | export=%dms | warnings=%s | rendered=%s",
                    synthRes.pageCount, synthRes.bytesWritten, synthRes.elapsedMs, synthRes.warnings, synthRendered
                )
            )
        } catch (e: Exception) {
            sb.appendLine("ERROR: ${e.message ?: "unexpected error"}")
            Log.e(TAG, "Task 4.6 bench failed", e)
        } finally {
            store.close()
            tempDir.deleteRecursively()
        }

        val report = sb.toString()
        File(outDir, "task46_pdf_export_report.txt").writeText(report)
        Log.i(TAG, "\n$report")
        return report
    }

    private fun renderSamplePages(pdfFile: File, outDir: File, prefix: String, pageIndices: List<Int>): List<String> {
        val names = mutableListOf<String>()
        ParcelFileDescriptor.open(pdfFile, ParcelFileDescriptor.MODE_READ_ONLY).use { pfd ->
            PdfRenderer(pfd).use { renderer ->
                for (idx in pageIndices) {
                    if (idx < 0 || idx >= renderer.pageCount) continue
                    val page = renderer.openPage(idx)
                    var bitmap: Bitmap? = null
                    try {
                        val w = (page.width * 1.5f).toInt().coerceAtLeast(1)
                        val h = (page.height * 1.5f).toInt().coerceAtLeast(1)
                        bitmap = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
                        bitmap.eraseColor(Color.WHITE)
                        page.render(bitmap, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                        val pngFile = File(outDir, "${prefix}_p${idx + 1}.png")
                        FileOutputStream(pngFile).use { fos ->
                            bitmap.compress(Bitmap.CompressFormat.PNG, 90, fos)
                        }
                        names.add(pngFile.name)
                    } finally {
                        bitmap?.recycle()
                        page.close()
                    }
                }
            }
        }
        return names
    }

    private fun readPssMiB(): Double {
        val memInfo = Debug.MemoryInfo()
        Debug.getMemoryInfo(memInfo)
        return memInfo.totalPss / 1024.0
    }

    private fun readVmHwmMiB(): Double {
        return runCatching {
            val status = File("/proc/self/status").readText()
            val match = Regex("""VmHWM:\s+(\d+)\s+kB""").find(status)
            (match?.groupValues?.get(1)?.toDouble() ?: 0.0) / 1024.0
        }.getOrDefault(0.0)
    }
}
