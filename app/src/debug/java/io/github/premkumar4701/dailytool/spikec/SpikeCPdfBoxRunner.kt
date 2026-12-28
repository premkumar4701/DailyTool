package io.github.premkumar4701.dailytool.spikec

import android.content.Context
import android.graphics.Bitmap
import android.graphics.pdf.PdfRenderer
import android.os.Debug
import android.os.ParcelFileDescriptor
import android.os.SystemClock
import android.util.Log
import com.tom_roush.pdfbox.android.PDFBoxResourceLoader
import com.tom_roush.pdfbox.io.MemoryUsageSetting
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.pdmodel.encryption.InvalidPasswordException
import com.tom_roush.pdfbox.text.PDFTextStripper
import java.io.File
import java.io.StringWriter
import java.util.Locale

object SpikeCPdfBoxRunner {
    const val TAG = "PDFBOX_SPIKE"

    private data class ProcStatus(
        val vmRssKb: Long = -1L,
        val rssAnonKb: Long = -1L,
        val vmHwmKb: Long = -1L
    )

    private fun readProcStatus(): ProcStatus {
        var vmRss = -1L
        var rssAnon = -1L
        var vmHwm = -1L
        File("/proc/self/status").forEachLine { line ->
            when {
                line.startsWith("VmRSS:") -> vmRss = parseKb(line)
                line.startsWith("RssAnon:") -> rssAnon = parseKb(line)
                line.startsWith("VmHWM:") -> vmHwm = parseKb(line)
            }
        }
        return ProcStatus(vmRss, rssAnon, vmHwm)
    }

    private fun parseKb(line: String): Long =
        line.substringAfter(':').trim().substringBefore(' ').toLongOrNull() ?: -1L

    private fun readPssKb(): Int {
        val mi = Debug.MemoryInfo()
        Debug.getMemoryInfo(mi)
        return mi.totalPss
    }

    private fun readDalvikUsedMb(): Double {
        val rt = Runtime.getRuntime()
        return (rt.totalMemory() - rt.freeMemory()) / (1024.0 * 1024.0)
    }

    private fun percentile(sorted: List<Long>, p: Double): Long {
        if (sorted.isEmpty()) return 0L
        val idx = ((sorted.size - 1) * p).toInt().coerceIn(0, sorted.lastIndex)
        return sorted[idx]
    }

    fun runBenchmark(context: Context, onProgress: (String) -> Unit = {}): String {
        val baseDir = context.getExternalFilesDir(null) ?: context.filesDir
        val inputDir = File(baseDir, "spikec_inputs")
        val outDir = File(baseDir, "spikec_outputs").apply {
            deleteRecursively()
            mkdirs()
        }

        val sb = StringBuilder()
        fun log(line: String) {
            sb.appendLine(line)
            Log.i(TAG, line)
        }

        val sampleDump = StringBuilder()
        val tempDir = File(context.cacheDir, "pdfbox_tmp").apply {
            deleteRecursively()
            mkdirs()
        }

        try {
            val basePss = readPssKb()
            val baseProc = readProcStatus()
            log("=== PHASE 2 SPIKE C: PDFBOX-ANDROID 2.0.27.0 ===")
            log(
                String.format(
                    Locale.US,
                    "Baseline: PSS=%.1f MiB | VmRSS=%.1f MiB | RssAnon=%.1f MiB | VmHWM=%.1f MiB | Dalvik=%.1f MiB | NatHeap=%.1f MiB",
                    basePss / 1024.0,
                    baseProc.vmRssKb / 1024.0,
                    baseProc.rssAnonKb / 1024.0,
                    baseProc.vmHwmKb / 1024.0,
                    readDalvikUsedMb(),
                    Debug.getNativeHeapAllocatedSize() / (1024.0 * 1024.0)
                )
            )

            // 1. Initialize PDFBoxResourceLoader (Context-required, offline)
            val init0 = SystemClock.elapsedRealtime()
            PDFBoxResourceLoader.init(context.applicationContext)
            val initMs = SystemClock.elapsedRealtime() - init0
            val ready = PDFBoxResourceLoader.isReady()
            log("PDFBoxResourceLoader.init(): ready=$ready in ${initMs}ms (offline, Context-initialized)")

            // 2. Large 100-page PDF (pdf_test.pdf) with setupTempFileOnly() + page-by-page streaming
            val largePdf = File(inputDir, "pdf_test.pdf")
            if (!largePdf.exists()) {
                log("MISSING: ${largePdf.absolutePath}")
            } else {
                onProgress("Extracting 100-page pdf_test.pdf...")
                val memSetting = MemoryUsageSetting.setupTempFileOnly().setTempDir(tempDir)
                val tTotal0 = SystemClock.elapsedRealtime()
                var peakPssKb = basePss
                var peakDalvikMb = readDalvikUsedMb()
                val pageTimesMs = mutableListOf<Long>()
                var totalChars = 0L
                var pageCount = 0

                val tLoad0 = SystemClock.elapsedRealtime()
                PDDocument.load(largePdf, memSetting).use { doc ->
                    val loadMs = SystemClock.elapsedRealtime() - tLoad0
                    pageCount = doc.numberOfPages
                    log("pdf_test.pdf loaded: pages=$pageCount, bytes=${largePdf.length()}, load=${loadMs}ms, encrypted=${doc.isEncrypted}")

                    val stripper = PDFTextStripper().apply {
                        sortByPosition = true
                    }
                    val writer = StringWriter(8192)
                    for (p in 1..pageCount) {
                        writer.buffer.setLength(0)
                        stripper.startPage = p
                        stripper.endPage = p
                        val tP0 = SystemClock.elapsedRealtime()
                        stripper.writeText(doc, writer)
                        val pMs = SystemClock.elapsedRealtime() - tP0
                        pageTimesMs.add(pMs)
                        val len = writer.buffer.length
                        totalChars += len

                        if (p == 1 || p == 2 || p == 25 || p == 50 || p == 100) {
                            sampleDump.appendLine("=== pdf_test.pdf PAGE $p (chars=$len, ${pMs}ms) ===")
                            sampleDump.appendLine(writer.toString().take(1800))
                            sampleDump.appendLine()
                        }
                        if (p % 10 == 0 || p == pageCount) {
                            val pss = readPssKb()
                            if (pss > peakPssKb) peakPssKb = pss
                            val dMb = readDalvikUsedMb()
                            if (dMb > peakDalvikMb) peakDalvikMb = dMb
                            onProgress("pdf_test.pdf page $p/$pageCount...")
                        }
                    }
                }
                val totalMs = SystemClock.elapsedRealtime() - tTotal0
                val sorted = pageTimesMs.sorted()
                val procAfter = readProcStatus()
                val endPss = readPssKb()
                if (endPss > peakPssKb) peakPssKb = endPss
                log(
                    String.format(
                        Locale.US,
                        "pdf_test.pdf DONE: pages=%d | totalChars=%d | total=%dms | perPage avg=%.2fms p50=%dms p95=%dms max=%dms min=%dms",
                        pageCount, totalChars, totalMs,
                        pageTimesMs.average(),
                        percentile(sorted, 0.50),
                        percentile(sorted, 0.95),
                        sorted.lastOrNull() ?: 0L,
                        sorted.firstOrNull() ?: 0L
                    )
                )
                log(
                    String.format(
                        Locale.US,
                        "pdf_test.pdf MEM: peakPSS=%.1f MiB | endPSS=%.1f MiB | peakDalvik=%.1f MiB | VmHWM=%.1f MiB | RssAnon=%.1f MiB | NatHeap=%.1f MiB",
                        peakPssKb / 1024.0, endPss / 1024.0, peakDalvikMb,
                        procAfter.vmHwmKb / 1024.0, procAfter.rssAnonKb / 1024.0,
                        Debug.getNativeHeapAllocatedSize() / (1024.0 * 1024.0)
                    )
                )
            }

            // 3. Embedded images + multi-column + amounts + ligatures PDF
            val embPdf = File(inputDir, "embedded_images.pdf")
            if (embPdf.exists()) {
                onProgress("Testing embedded_images.pdf...")
                val memSetting = MemoryUsageSetting.setupTempFileOnly().setTempDir(tempDir)
                val t0 = SystemClock.elapsedRealtime()
                PDDocument.load(embPdf, memSetting).use { doc ->
                    val stripper = PDFTextStripper()
                    val writer = StringWriter(4096)
                    // Compare sortByPosition = false vs true on page 1
                    stripper.sortByPosition = false
                    stripper.startPage = 1
                    stripper.endPage = 1
                    stripper.writeText(doc, writer)
                    sampleDump.appendLine("=== embedded_images.pdf PAGE 1 (sortByPosition=FALSE) ===")
                    sampleDump.appendLine(writer.toString())
                    sampleDump.appendLine()

                    stripper.sortByPosition = true
                    var embChars = 0L
                    for (p in 1..doc.numberOfPages) {
                        writer.buffer.setLength(0)
                        stripper.startPage = p
                        stripper.endPage = p
                        stripper.writeText(doc, writer)
                        embChars += writer.buffer.length
                        if (p == 1) {
                            sampleDump.appendLine("=== embedded_images.pdf PAGE 1 (sortByPosition=TRUE) ===")
                            sampleDump.appendLine(writer.toString())
                            sampleDump.appendLine()
                        }
                    }
                    val ms = SystemClock.elapsedRealtime() - t0
                    log("embedded_images.pdf: PASS pages=${doc.numberOfPages}, chars=$embChars, total=${ms}ms")
                }
            }

            // 4. Encrypted PDF (no password -> expect InvalidPasswordException; with password -> PASS)
            val encPdf = File(inputDir, "encrypted.pdf")
            if (encPdf.exists()) {
                onProgress("Testing encrypted.pdf...")
                val noPwOutcome = try {
                    PDDocument.load(encPdf, MemoryUsageSetting.setupTempFileOnly().setTempDir(tempDir)).use {
                        "UNEXPECTED_OPEN(pages=${it.numberOfPages})"
                    }
                } catch (e: InvalidPasswordException) {
                    "PASS_InvalidPasswordException(${e.message})"
                } catch (t: Throwable) {
                    "OTHER_${t::class.java.simpleName}(${t.message})"
                }
                log("encrypted.pdf (no password): $noPwOutcome")

                val withPwOutcome = try {
                    PDDocument.load(encPdf, "secret123", MemoryUsageSetting.setupTempFileOnly().setTempDir(tempDir)).use { doc ->
                        val s = PDFTextStripper().apply { startPage = 1; endPage = 1 }
                        val text = s.getText(doc).trim().replace("\n", " | ")
                        "PASS_OPENED(pages=${doc.numberOfPages}, encrypted=${doc.isEncrypted}, text=\"$text\")"
                    }
                } catch (t: Throwable) {
                    "FAIL_${t::class.java.simpleName}(${t.message})"
                }
                log("encrypted.pdf (with password): $withPwOutcome")
            }

            // 5. Corrupted PDF (expect clear IOException, no crash)
            val corruptPdf = File(inputDir, "corrupted.pdf")
            if (corruptPdf.exists()) {
                onProgress("Testing corrupted.pdf...")
                val corruptOutcome = try {
                    PDDocument.load(corruptPdf, MemoryUsageSetting.setupTempFileOnly().setTempDir(tempDir)).use {
                        "UNEXPECTED_OPEN(pages=${it.numberOfPages})"
                    }
                } catch (t: Throwable) {
                    "PASS_CAUGHT_${t::class.java.simpleName}(${t.message})"
                }
                log("corrupted.pdf: $corruptOutcome")
            }

            // 6. Sanity check with Android built-in PdfRenderer (page count + render timing ONLY)
            if (largePdf.exists()) {
                onProgress("PdfRenderer sanity check...")
                ParcelFileDescriptor.open(largePdf, ParcelFileDescriptor.MODE_READ_ONLY).use { pfd ->
                    PdfRenderer(pfd).use { renderer ->
                        val renderPages = listOf(0, 24, 49, 74, 99).filter { it < renderer.pageCount }
                        val renderTimes = mutableListOf<Long>()
                        var bmp: Bitmap? = null
                        for (idx in renderPages) {
                            renderer.openPage(idx).use { page ->
                                val rw = page.width
                                val rh = page.height
                                if (bmp == null || bmp!!.width != rw || bmp!!.height != rh) {
                                    bmp?.recycle()
                                    bmp = Bitmap.createBitmap(rw, rh, Bitmap.Config.ARGB_8888)
                                }
                                bmp!!.eraseColor(android.graphics.Color.WHITE)
                                val tr0 = SystemClock.elapsedRealtime()
                                page.render(bmp!!, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                                renderTimes.add(SystemClock.elapsedRealtime() - tr0)
                            }
                        }
                        bmp?.recycle()
                        log(
                            String.format(
                                Locale.US,
                                "PdfRenderer sanity: pageCount=%d | rendered %d sample pages (indices=%s) timesMs=%s avg=%.1fms",
                                renderer.pageCount, renderPages.size, renderPages, renderTimes, renderTimes.average()
                            )
                        )
                    }
                }
            }

            val endProc = readProcStatus()
            log(
                String.format(
                    Locale.US,
                    "Final: PSS=%.1f MiB | VmRSS=%.1f MiB | RssAnon=%.1f MiB | VmHWM=%.1f MiB | Dalvik=%.1f MiB | NatHeap=%.1f MiB",
                    readPssKb() / 1024.0, endProc.vmRssKb / 1024.0, endProc.rssAnonKb / 1024.0,
                    endProc.vmHwmKb / 1024.0, readDalvikUsedMb(),
                    Debug.getNativeHeapAllocatedSize() / (1024.0 * 1024.0)
                )
            )
            File(outDir, "spikec_report.txt").writeText(sb.toString())
            File(outDir, "spikec_samples.txt").writeText(sampleDump.toString())
            log("=== DONE (SPIKE_C) ===")
        } catch (t: Throwable) {
            val err = "FATAL_CAUGHT: ${t::class.java.name}: ${t.message}"
            log(err)
            Log.e(TAG, err, t)
        } finally {
            tempDir.deleteRecursively()
        }
        return sb.toString()
    }
}
