package io.github.premkumar4701.dailytool.task43

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Rect
import android.graphics.pdf.PdfDocument
import android.net.Uri
import android.os.Build
import android.os.Debug
import android.os.ParcelFileDescriptor
import android.util.Log
import io.github.premkumar4701.dailytool.core.common.SkillExecutionResult
import io.github.premkumar4701.dailytool.core.storage.search.PatchEligibility
import io.github.premkumar4701.dailytool.core.storage.search.SessionSearchStore
import io.github.premkumar4701.dailytool.core.storage.search.checkPatchEligibility
import io.github.premkumar4701.dailytool.domain.skills.executors.DocumentSearchSkillOutput
import io.github.premkumar4701.dailytool.domain.skills.executors.createDocumentSkillDispatcher
import io.github.premkumar4701.dailytool.domain.skills.registry.SkillRegistry
import io.github.premkumar4701.dailytool.domain.skills.registry.router.RoutingResult
import io.github.premkumar4701.dailytool.engine.document.DocumentMimeTypes
import io.github.premkumar4701.dailytool.engine.document.ingest.DocumentIngestResult
import io.github.premkumar4701.dailytool.engine.document.ingest.DocumentIngestor
import io.github.premkumar4701.dailytool.engine.document.ocr.PdfRendererOcrBridge
import kotlinx.coroutines.runBlocking
import java.io.File
import java.io.FileOutputStream
import java.util.Locale

internal object Task43OcrRunner {
    private const val TAG = "DAILYTOOL_TASK43"
    private const val OUTPUT_DIR = "task43_outputs"

    fun runBenchmark(
        context: Context,
        onProgress: (String) -> Unit = {},
    ): String {
        val baseDir = context.getExternalFilesDir(null)
            ?: return "ERROR: getExternalFilesDir(null) returned null"
        val outDir = File(baseDir, OUTPUT_DIR).apply { mkdirs() }
        val photoDir = File("/sdcard/Pictures/ocr_test")
        val fallbackDir = File(baseDir, "ocr_test")
        val inputDir = if (photoDir.isDirectory && !photoDir.listFiles().isNullOrEmpty()) photoDir else fallbackDir

        val tempDir = File(context.cacheDir, "task43_bench_${System.nanoTime()}").apply { mkdirs() }
        val dbFile = File(tempDir, SessionSearchStore.DEFAULT_DB_NAME)
        val scannedPdf = File(outDir, "scanned_3page_from_photos.pdf")

        val sb = StringBuilder()
        sb.appendLine("=== Task 4.3: OCR Bridge Benchmark ===")
        sb.appendLine("Device: ${Build.MANUFACTURER} ${Build.MODEL} (SDK ${Build.VERSION.SDK_INT})")
        sb.appendLine("InputDir: ${inputDir.absolutePath}")
        sb.appendLine()

        val photos = inputDir.listFiles { f ->
            f.isFile && f.extension.lowercase() in setOf("jpg", "jpeg", "png")
        }?.sortedBy { it.name }.orEmpty()

        val pssStart = readPssMiB()
        val hwmStart = readVmHwmMiB()
        var peakPss = pssStart
        var peakHwm = hwmStart

        // 1. OCR each photo individually via PdfRendererOcrBridge
        sb.appendLine("--- 1. Individual Photos (${photos.size}) ---")
        val photoTexts = StringBuilder()
        for ((idx, photo) in photos.withIndex()) {
            onProgress("OCR photo ${idx + 1}/${photos.size}: ${photo.name}...")
            val bridge = PdfRendererOcrBridge()
            try {
                ParcelFileDescriptor.open(photo, ParcelFileDescriptor.MODE_READ_ONLY).use { pfd ->
                    bridge.setImageSource(pfd)
                    val res = bridge.ocrImage()
                    peakPss = maxOf(peakPss, readPssMiB())
                    peakHwm = maxOf(peakHwm, readVmHwmMiB())
                    if (res != null) {
                        sb.appendLine(
                            String.format(
                                Locale.US,
                                "%s: %dms | rot=%d | cols=%d | chars=%d | lines=%d | uncertainAmt=%s | conf=%s",
                                photo.name, res.elapsedMs, res.rotationUsed, res.columnCount,
                                res.text.length, res.lines.size, res.hasUncertainAmount,
                                res.confidence?.let { String.format(Locale.US, "%.2f", it) } ?: "n/a"
                            )
                        )
                        photoTexts.appendLine("=== PHOTO: ${photo.name} (rot=${res.rotationUsed}, cols=${res.columnCount}, ${res.elapsedMs}ms, uncertainAmt=${res.hasUncertainAmount}) ===")
                        res.lines.forEach { line ->
                            val flagStr = line.flags.joinToString(",") { it.name }
                            photoTexts.appendLine("[$flagStr] ${line.text}")
                        }
                        photoTexts.appendLine()
                    } else {
                        sb.appendLine("${photo.name}: NULL result")
                    }
                }
            } catch (e: Exception) {
                sb.appendLine("${photo.name}: ERROR ${e::class.simpleName}: ${e.message}")
                Log.e(TAG, "Photo OCR failed: ${photo.name}", e)
            } finally {
                bridge.close()
            }
        }
        File(outDir, "photos_ocr_output.txt").writeText(photoTexts.toString())
        sb.appendLine()

        // 2. Build scanned-style PDF (image-only pages) from those photos & ingest end-to-end
        if (photos.isNotEmpty()) {
            onProgress("Building scanned-style PDF (${photos.size}p)...")
            buildScannedPdfFromImages(photos, scannedPdf)
            sb.appendLine("--- 2. Scanned PDF End-to-End (${scannedPdf.length()} B, ${photos.size}p) ---")

            val store = SessionSearchStore(context, dbFile, batchSize = 10)
            val bridge = PdfRendererOcrBridge()
            val statusMessages = mutableListOf<String>()
            val t0 = System.nanoTime()
            try {
                val res = DocumentIngestor(ocrCharThreshold = 30).ingestUri(
                    context = context,
                    uri = Uri.fromFile(scannedPdf),
                    mimeType = DocumentMimeTypes.PDF,
                    fileName = scannedPdf.name,
                    docId = "scanned-pdf",
                    searchStore = store,
                    ocrBridge = bridge,
                    onStatusMessage = { msg ->
                        statusMessages.add(msg)
                        onProgress(msg)
                    },
                )
                val totalMs = (System.nanoTime() - t0) / 1_000_000L
                peakPss = maxOf(peakPss, readPssMiB())
                peakHwm = maxOf(peakHwm, readVmHwmMiB())

                when (res) {
                    is DocumentIngestResult.Success -> {
                        val info = res.info
                        sb.appendLine(
                            String.format(
                                Locale.US,
                                "pages=%d | ocrPages=%s | paras=%d | chars=%d | total=%dms | avg=%dms/p | uncertainAmt=%s | warnings=%s",
                                info.unitCount, info.ocrProcessedPages, info.paragraphCount,
                                info.characterCount, totalMs,
                                if (info.unitCount > 0) totalMs / info.unitCount else 0L,
                                info.hasUncertainAmounts,
                                info.warnings.map { it.code.name }
                            )
                        )
                        sb.appendLine("progressMsgs=$statusMessages")

                        // Dump extracted scanned PDF text for inspection
                        val pdfTextDump = StringBuilder()
                        for (p in 1..info.unitCount) {
                            pdfTextDump.appendLine("=== SCANNED PDF PAGE $p (prov=${store.getPageProvenance("scanned-pdf", p)}) ===")
                            pdfTextDump.appendLine(store.getPageText("scanned-pdf", p).orEmpty())
                            pdfTextDump.appendLine()
                        }
                        File(outDir, "scanned_pdf_ocr_output.txt").writeText(pdfTextDump.toString())

                        // Verify Smart Patch refusal type guard on paragraph 1
                        val firstPara = store.getParagraph("scanned-pdf", 1)
                        val patchCheck = firstPara?.checkPatchEligibility()
                        sb.appendLine(
                            "patchGuard(p1): isOcr=${firstPara?.isOcrDerived} | eligibility=${patchCheck?.let { it::class.simpleName }}"
                        )

                        // Verify search over OCR text via SkillDispatcher carries OCR verification notice
                        val dispatcher = createDocumentSkillDispatcher(store)
                        runBlocking {
                            val checks = listOf(
                                Triple("Flame", "exact", "word 'Flame'"),
                                Triple("Total", "exact", "word 'Total'"),
                                Triple("290.00", "exact", "amount '290.00'"),
                                Triple("27.01.2026", "exact", "date '27.01.2026'"),
                                Triple("logicsoft.co.in", "exact", "spaced-source 'logicsoft.co.in'"),
                            )
                            for ((q, mode, label) in checks) {
                                val searchOut = dispatcher.dispatch(
                                    RoutingResult.Dispatch(
                                        skillId = SkillRegistry.ID_SEARCH_DOCUMENT,
                                        slots = mapOf("query" to q, "search_type" to mode),
                                        matchedKeyword = "search",
                                    )
                                )
                                val sRes = searchOut.result
                                if (sRes is SkillExecutionResult.Success) {
                                    val data = sRes.data as DocumentSearchSkillOutput
                                    sb.appendLine(
                                        "search($label): hits=${data.hits.size} | containsOcr=${data.containsOcrText} | " +
                                            "notice='${data.ocrNotice}' | ${data.elapsedMs}ms"
                                    )
                                } else {
                                    sb.appendLine("search($label): $sRes")
                                }
                            }
                        }
                    }
                    else -> sb.appendLine("Scanned PDF ingest result: $res")
                }
            } catch (e: Exception) {
                sb.appendLine("Scanned PDF ERROR: ${e::class.simpleName}: ${e.message}")
                Log.e(TAG, "Scanned PDF OCR failed", e)
            } finally {
                bridge.close()
                store.close()
            }
        }
        sb.appendLine()

        // 3. Memory & telemetry DB check
        sb.appendLine(
            String.format(
                Locale.US,
                "mem: pss=%.1f -> peakPSS=%.1f MiB | hwm=%.1f -> peakVmHWM=%.1f MiB",
                pssStart, peakPss, hwmStart, peakHwm
            )
        )
        val dbDir = File(context.applicationInfo.dataDir, "databases")
        val dbs = dbDir.listFiles()?.map { "${it.name} (${it.length()} B)" }?.sorted().orEmpty()
        sb.appendLine("appDatabasesDir(${dbDir.exists()}): $dbs")
        val eventsDb = File(dbDir, "com.google.android.datatransport.events")
        if (eventsDb.isFile) {
            try {
                android.database.sqlite.SQLiteDatabase.openDatabase(
                    eventsDb.absolutePath,
                    null,
                    android.database.sqlite.SQLiteDatabase.OPEN_READONLY
                ).use { dtDb ->
                    val eventsCount = dtDb.rawQuery("SELECT COUNT(*) FROM events", null).use { c ->
                        if (c.moveToFirst()) c.getInt(0) else -1
                    }
                    val ctxCount = dtDb.rawQuery("SELECT COUNT(*) FROM transport_contexts", null).use { c ->
                        if (c.moveToFirst()) c.getInt(0) else -1
                    }
                    sb.appendLine("datatransportRows: events=$eventsCount | transport_contexts=$ctxCount")
                }
            } catch (e: Exception) {
                sb.appendLine("datatransportRows ERROR: ${e.message}")
            }
        }

        tempDir.deleteRecursively()
        val report = sb.toString()
        File(outDir, "task43_ocr_report.txt").writeText(report)
        Log.i(TAG, "\n$report")
        return report
    }

    private fun buildScannedPdfFromImages(images: List<File>, outFile: File) {
        val doc = PdfDocument()
        try {
            images.forEachIndexed { idx, file ->
                val bmp = BitmapFactory.decodeFile(file.absolutePath) ?: return@forEachIndexed
                try {
                    // Use A4-ish point size matched to aspect ratio so OCR gets ~300 dpi
                    val pageW = 595
                    val pageH = 842
                    val info = PdfDocument.PageInfo.Builder(pageW, pageH, idx + 1).create()
                    val page = doc.startPage(info)
                    val canvas: Canvas = page.canvas
                    canvas.drawColor(Color.WHITE)
                    val scale = minOf(pageW.toFloat() / bmp.width, pageH.toFloat() / bmp.height)
                    val dw = (bmp.width * scale).toInt()
                    val dh = (bmp.height * scale).toInt()
                    val left = (pageW - dw) / 2
                    val top = (pageH - dh) / 2
                    canvas.drawBitmap(bmp, null, Rect(left, top, left + dw, top + dh), null)
                    doc.finishPage(page)
                } finally {
                    bmp.recycle()
                }
            }
            FileOutputStream(outFile).use { fos -> doc.writeTo(fos) }
        } finally {
            doc.close()
        }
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
