package io.github.premkumar4701.dailytool.task45

import android.content.Context
import android.os.Build
import android.os.ParcelFileDescriptor
import android.util.Log
import io.github.premkumar4701.dailytool.core.storage.search.DocumentParagraph
import io.github.premkumar4701.dailytool.core.storage.search.PageKind
import io.github.premkumar4701.dailytool.core.storage.search.SessionSearchStore
import io.github.premkumar4701.dailytool.core.storage.search.TextProvenance
import io.github.premkumar4701.dailytool.domain.skills.DocumentExportFormat
import io.github.premkumar4701.dailytool.domain.skills.DocumentExporter
import io.github.premkumar4701.dailytool.domain.skills.PatchSession
import io.github.premkumar4701.dailytool.domain.skills.SmartPatchOutcome
import io.github.premkumar4701.dailytool.domain.skills.SmartPatchSkill
import io.github.premkumar4701.dailytool.domain.skills.isLikelyTableRow
import io.github.premkumar4701.dailytool.engine.document.DocumentMimeTypes
import io.github.premkumar4701.dailytool.engine.document.ingest.DocumentIngestor
import io.github.premkumar4701.dailytool.engine.document.ingest.SessionSearchStoreIndexSink
import io.github.premkumar4701.dailytool.engine.document.ocr.PdfRendererOcrBridge
import java.io.File
import java.util.Locale

internal object Task45PatchRunner {
    private const val TAG = "DAILYTOOL_TASK45"
    private const val OUTPUT_DIR = "task45_outputs"

    fun runBenchmark(context: Context, onProgress: (String) -> Unit = {}): String {
        val baseDir = context.getExternalFilesDir(null)
            ?: return "ERROR: getExternalFilesDir(null) returned null"
        val outDir = File(baseDir, OUTPUT_DIR).apply {
            deleteRecursively()
            mkdirs()
        }
        val tempDir = File(context.cacheDir, "task45_bench_${System.nanoTime()}").apply { mkdirs() }
        val dbFile = File(tempDir, SessionSearchStore.DEFAULT_DB_NAME)

        val sb = StringBuilder()
        sb.appendLine("=== Task 4.5: SmartPatchSkill & Export Benchmark ===")
        sb.appendLine("Device: ${Build.MANUFACTURER} ${Build.MODEL} (SDK ${Build.VERSION.SDK_INT})")
        sb.appendLine()

        val skill = SmartPatchSkill()
        val store = SessionSearchStore(context, dbFile, batchSize = 20)
        val ingestor = DocumentIngestor()

        try {
            // 1. sample-long.docx
            val docxFile = File(baseDir, "task41_inputs/sample-long.docx")
            if (docxFile.exists()) {
                onProgress("Task 4.5: patching sample-long.docx...")
                val tIngest0 = System.nanoTime()
                ParcelFileDescriptor.open(docxFile, ParcelFileDescriptor.MODE_READ_ONLY).use { pfd ->
                    ingestor.ingest(
                        docId = "docx-long",
                        mimeType = DocumentMimeTypes.DOCX,
                        fileName = docxFile.name,
                        sink = SessionSearchStoreIndexSink(store),
                        openExtractor = { it.open(pfd, null) },
                    )
                }
                val ingestMs = elapsedMs(tIngest0)
                val paras = store.getAllParagraphs("docx-long")
                val tPatch0 = System.nanoTime()
                val targetIdx = paras.firstOrNull { !isLikelyTableRow(it.text) && it.text.length > 40 }?.index ?: 2
                val proposalOutcome = skill.propose(
                    paragraphs = paras,
                    targetParagraph = targetIdx,
                    replacementText = "[PATCHED DOCX PARAGRAPH] Verified Smart Patch edit on sample-long.docx without altering the original file.",
                    page = null,
                )
                val patchMs = elapsedMs(tPatch0)

                sb.appendLine("--- 1. sample-long.docx (paras=${paras.size}, ingest=${ingestMs}ms, propose=${patchMs}ms) ---")
                if (proposalOutcome is SmartPatchOutcome.Proposed) {
                    val p = proposalOutcome.proposal
                    val session = PatchSession(storageFile = File(tempDir, "docx_patches.bin"))
                    session.accept(p)
                    val patched = session.applyTo(paras)
                    val tExp0 = System.nanoTime()
                    val md = DocumentExporter.export(patched, DocumentExportFormat.MARKDOWN, docxFile.name, session.acceptedPatches.size)
                    val txt = DocumentExporter.export(patched, DocumentExportFormat.TXT, docxFile.name, session.acceptedPatches.size)
                    val expMs = elapsedMs(tExp0)
                    File(outDir, md.suggestedFileName).writeText(md.content)
                    File(outDir, txt.suggestedFileName).writeText(txt.content)
                    sb.appendLine("target=${p.locationLabel} | export=${expMs}ms | md=${md.suggestedFileName} (${md.content.length} chars) | txt=${txt.suggestedFileName} (${txt.content.length} chars)")
                    sb.appendLine("warnings=${p.warnings}")
                    sb.appendLine("notice=${md.notice}")
                    sb.appendLine("diff=${p.diffText.take(240)}")
                    // Undo/redo sanity
                    val undone = session.undo()
                    val redone = session.redo()
                    sb.appendLine("undoOk=${undone != null} | redoOk=${redone != null}")
                    // Reload persistence sanity
                    val reloaded = PatchSession(storageFile = File(tempDir, "docx_patches.bin"))
                    sb.appendLine("reloadedCount=${reloaded.acceptedPatches.size}")
                } else {
                    sb.appendLine("UNEXPECTED: $proposalOutcome")
                }

                // Also probe a table row warning if one exists in sample-long.docx
                val tablePara = paras.firstOrNull { isLikelyTableRow(it.text) }
                if (tablePara != null) {
                    val tr = skill.propose(paras, tablePara.index, "Cell A | Cell B")
                    if (tr is SmartPatchOutcome.Proposed) {
                        sb.appendLine("tableRowProbe(p#${tablePara.index}): warnings=${tr.proposal.warnings}")
                    }
                }
                sb.appendLine()
            } else {
                sb.appendLine("1. sample-long.docx MISSING at ${docxFile.absolutePath}")
            }

            // 2. pdf_test.pdf (page-local index resolution: page 2, local paragraph 1)
            val pdfFile = File(baseDir, "spikec_inputs/pdf_test.pdf")
            if (pdfFile.exists()) {
                onProgress("Task 4.5: patching pdf_test.pdf...")
                val tIngest0 = System.nanoTime()
                ParcelFileDescriptor.open(pdfFile, ParcelFileDescriptor.MODE_READ_ONLY).use { pfd ->
                    ingestor.ingest(
                        docId = "pdf-100",
                        mimeType = DocumentMimeTypes.PDF,
                        fileName = pdfFile.name,
                        sink = SessionSearchStoreIndexSink(store),
                        openExtractor = { it.open(pfd, null) },
                    )
                }
                val ingestMs = elapsedMs(tIngest0)
                val paras = store.getAllParagraphs("pdf-100")
                val tPatch0 = System.nanoTime()
                val proposalOutcome = skill.propose(
                    paragraphs = paras,
                    targetParagraph = 1,
                    replacementText = "[PATCHED PDF PAGE 2] Verified page-local to global paragraph mapping on pdf_test.pdf.",
                    page = 2,
                )
                val patchMs = elapsedMs(tPatch0)

                sb.appendLine("--- 2. pdf_test.pdf (paras=${paras.size}, ingest=${ingestMs}ms, propose=${patchMs}ms) ---")
                if (proposalOutcome is SmartPatchOutcome.Proposed) {
                    val p = proposalOutcome.proposal
                    val session = PatchSession(storageFile = File(tempDir, "pdf_patches.bin"))
                    session.accept(p)
                    val patched = session.applyTo(paras)
                    val tExp0 = System.nanoTime()
                    val md = DocumentExporter.export(patched, DocumentExportFormat.MARKDOWN, pdfFile.name, session.acceptedPatches.size)
                    val txt = DocumentExporter.export(patched, DocumentExportFormat.TXT, pdfFile.name, session.acceptedPatches.size)
                    val expMs = elapsedMs(tExp0)
                    File(outDir, md.suggestedFileName).writeText(md.content)
                    File(outDir, txt.suggestedFileName).writeText(txt.content)
                    sb.appendLine("target=${p.locationLabel} | resolvedLocal=${p.resolvedFromPageLocal} | export=${expMs}ms | md=${md.suggestedFileName} (${md.content.length} chars) | txt=${txt.suggestedFileName} (${txt.content.length} chars)")
                    sb.appendLine("warnings=${p.warnings}")
                    sb.appendLine("notice=${md.notice}")
                    sb.appendLine("diff=${p.diffText.take(240)}")
                } else {
                    sb.appendLine("UNEXPECTED: $proposalOutcome")
                }

                // Missing paragraph refusal check
                val missing = skill.propose(paras, targetParagraph = 9999, replacementText = "x")
                if (missing is SmartPatchOutcome.Refused) {
                    sb.appendLine("missingRefusal: code=${missing.code} msg=${missing.message}")
                }
                sb.appendLine()
            } else {
                sb.appendLine("2. pdf_test.pdf MISSING at ${pdfFile.absolutePath}")
            }

            // 3. OCR refusal check (first image in files/ocr_test)
            val ocrDir = File(baseDir, "ocr_test")
            val ocrImg = ocrDir.listFiles()?.firstOrNull {
                it.isFile && (it.name.endsWith(".jpg", true) || it.name.endsWith(".png", true))
            }
            if (ocrImg != null) {
                onProgress("Task 4.5: verifying OCR patch refusal...")
                val ocrBridge = PdfRendererOcrBridge()
                try {
                    val tOcr0 = System.nanoTime()
                    val ocrRes = ParcelFileDescriptor.open(ocrImg, ParcelFileDescriptor.MODE_READ_ONLY).use { pfd ->
                        ocrBridge.setImageSource(pfd)
                        ocrBridge.ocrImage()
                    }
                    val ocrMs = elapsedMs(tOcr0)
                    val ocrParas = if (ocrRes != null && ocrRes.text.isNotBlank()) {
                        listOf(
                            DocumentParagraph(
                                index = 1,
                                pageNum = 1,
                                kind = PageKind.PAGE,
                                text = ocrRes.text,
                                provenance = TextProvenance.OCR,
                                hasUncertainAmount = ocrRes.hasUncertainAmount,
                            )
                        )
                    } else {
                        emptyList()
                    }
                    val ocrOutcome = skill.propose(
                        paragraphs = ocrParas,
                        targetParagraph = 1,
                        replacementText = "Suggested manual edit for OCR receipt line.",
                    )
                    sb.appendLine(String.format(Locale.US, "--- 3. OCR Refusal (%s, ocr=%dms, paras=%d) ---", ocrImg.name, ocrMs, ocrParas.size))
                    when (ocrOutcome) {
                        is SmartPatchOutcome.RefusedOcrOnly -> {
                            sb.appendLine("REFUSED OK: copyOnly=${ocrOutcome.copyOnly} | para=#${ocrOutcome.paragraphIndex} | suggested='${ocrOutcome.suggestedText}'")
                            sb.appendLine("reason=${ocrOutcome.reason}")
                        }
                        else -> sb.appendLine("UNEXPECTED: $ocrOutcome")
                    }
                } finally {
                    ocrBridge.close()
                }
            } else {
                sb.appendLine("3. OCR test image MISSING in ${ocrDir.absolutePath}")
            }
        } catch (e: Exception) {
            sb.appendLine("ERROR: ${e.message ?: "unexpected error"}")
            Log.e(TAG, "Task 4.5 bench failed", e)
        } finally {
            store.close()
            tempDir.deleteRecursively()
        }

        val report = sb.toString()
        File(outDir, "task45_patch_report.txt").writeText(report)
        Log.i(TAG, "\n$report")
        return report
    }

    private fun elapsedMs(startNs: Long): Long =
        ((System.nanoTime() - startNs) / 1_000_000L).coerceAtLeast(0L)
}
