package io.github.premkumar4701.dailytool.spikec2

import android.content.Context
import android.graphics.pdf.PdfRenderer
import android.os.Build
import android.os.Debug
import android.os.ParcelFileDescriptor
import android.os.ext.SdkExtensions
import android.util.Log
import io.github.premkumar4701.dailytool.engine.document.PdfException
import io.github.premkumar4701.dailytool.engine.document.PdfTextExtractor
import io.github.premkumar4701.dailytool.engine.document.PdfiumTextExtractor
import java.io.File
import java.util.Locale

internal object SpikeC2PdfiumRunner {
    private const val TAG = "DAILYTOOL_SPIKEC2"
    private const val INPUT_DIR = "spikec_inputs"
    private const val OUTPUT_DIR = "spikec2_outputs"

    fun runBenchmark(
        context: Context,
        onProgress: (String) -> Unit = {},
    ): String {
        val baseDir = context.getExternalFilesDir(null)
            ?: return "ERROR: getExternalFilesDir(null) returned null"
        val inputDir = File(baseDir, INPUT_DIR)
        val outputDir = File(baseDir, OUTPUT_DIR).apply { mkdirs() }

        val sb = StringBuilder()
        sb.appendLine("=== Spike C2: PDFium (chromium/8230, 162.0.8230.0) ===")
        sb.appendLine("Device: ${Build.MANUFACTURER} ${Build.MODEL} (SDK ${Build.VERSION.SDK_INT})")
        sb.appendLine("InputDir: ${inputDir.absolutePath}")
        sb.appendLine(probePdfRendererInfo())
        sb.appendLine()

        val pdfTest = File(inputDir, "pdf_test.pdf")
        val embedded = File(inputDir, "embedded_images.pdf")
        val encrypted = File(inputDir, "encrypted.pdf")
        val corrupted = File(inputDir, "corrupted.pdf")

        // 1. 100-page benchmark (pdf_test.pdf)
        if (pdfTest.exists()) {
            onProgress("PDFium: extracting pdf_test.pdf (100p)...")
            sb.appendLine("--- 1. pdf_test.pdf (${pdfTest.length()} B) ---")
            val pssBefore = readPssMiB()
            val hwmBefore = readVmHwmMiB()
            var peakPss = pssBefore
            var peakHwm = hwmBefore
            var peakDalvik = readDalvikMiB()
            val pageTimesMs = ArrayList<Long>(128)
            var totalChars = 0
            var totalNbsp = 0
            var totalWj = 0
            var totalLig = 0
            var totalMapErr = 0
            val multiColPages = ArrayList<Int>()
            val samples = StringBuilder()

            val tStartNs = System.nanoTime()
            val openStartNs = System.nanoTime()
            val extractor: PdfTextExtractor = PdfiumTextExtractor()
            try {
                ParcelFileDescriptor.open(pdfTest, ParcelFileDescriptor.MODE_READ_ONLY).use { pfd ->
                    extractor.open(pfd, null)
                }
                val openMs = (System.nanoTime() - openStartNs) / 1_000_000L
                val count = extractor.pageCount

                for (i in 0 until count) {
                    val pStartNs = System.nanoTime()
                    val page = extractor.extractPage(i)
                    val pMs = (System.nanoTime() - pStartNs) / 1_000_000L
                    pageTimesMs.add(pMs)
                    totalChars += page.text.length
                    totalNbsp += page.normalizedNbspCount
                    totalWj += page.strippedWordJoinerCount
                    totalLig += page.ligatureCount
                    totalMapErr += page.unicodeMapErrorCount
                    if (page.columnCount > 1) {
                        multiColPages.add(i + 1)
                    }
                    if (i in listOf(0, 1, 2, 49, 99) || i == count - 1) {
                        samples.appendLine("=== Page ${i + 1} (cols=${page.columnCount}, len=${page.text.length}, ${pMs}ms, lig=${page.ligatureCount}, nbsp=${page.normalizedNbspCount}, wj=${page.strippedWordJoinerCount}, mapErr=${page.unicodeMapErrorCount}) ===")
                        samples.appendLine(page.text.take(1500))
                        samples.appendLine()
                    }
                    if (i % 10 == 0 || i == count - 1) {
                        val pss = readPssMiB()
                        val hwm = readVmHwmMiB()
                        val dalvik = readDalvikMiB()
                        if (pss > peakPss) peakPss = pss
                        if (hwm > peakHwm) peakHwm = hwm
                        if (dalvik > peakDalvik) peakDalvik = dalvik
                    }
                }
                val totalMs = (System.nanoTime() - tStartNs) / 1_000_000L
                val sorted = pageTimesMs.sorted()
                val avgMs = if (sorted.isNotEmpty()) sorted.average() else 0.0
                val p50 = percentile(sorted, 50)
                val p95 = percentile(sorted, 95)
                val maxMs = sorted.lastOrNull() ?: 0L

                File(outputDir, "pdf_test_samples.txt").writeText(samples.toString())
                sb.appendLine(
                    String.format(
                        Locale.US,
                        "pages=%d | open=%dms | total=%dms | avg=%.2fms/p | p50=%dms | p95=%dms | max=%dms",
                        count, openMs, totalMs, avgMs, p50, p95, maxMs
                    )
                )
                sb.appendLine(
                    String.format(
                        Locale.US,
                        "chars=%d | nbspNorm=%d | wjStripped=%d | ligatures=%d | mapErr=%d | multiColPages=%s",
                        totalChars, totalNbsp, totalWj, totalLig, totalMapErr, multiColPages
                    )
                )
                sb.appendLine(
                    String.format(
                        Locale.US,
                        "mem: pssBefore=%.1f -> peakPSS=%.1f MiB | hwmBefore=%.1f -> peakVmHWM=%.1f MiB | peakDalvik=%.1f MiB",
                        pssBefore, peakPss, hwmBefore, peakHwm, peakDalvik
                    )
                )
            } catch (e: Exception) {
                sb.appendLine("ERROR: ${e::class.simpleName}: ${e.message}")
                Log.e(TAG, "pdf_test.pdf failed", e)
            } finally {
                extractor.close()
            }
            sb.appendLine()
        } else {
            sb.appendLine("--- 1. pdf_test.pdf MISSING ---")
        }

        // 2. embedded_images.pdf (2-column + amounts + ligatures)
        if (embedded.exists()) {
            onProgress("PDFium: extracting embedded_images.pdf...")
            sb.appendLine("--- 2. embedded_images.pdf (${embedded.length()} B) ---")
            val fullText = StringBuilder()
            val tStartNs = System.nanoTime()
            val extractor: PdfTextExtractor = PdfiumTextExtractor()
            try {
                ParcelFileDescriptor.open(embedded, ParcelFileDescriptor.MODE_READ_ONLY).use { pfd ->
                    extractor.open(pfd, null)
                }
                val count = extractor.pageCount
                val pageCols = ArrayList<String>()
                var totalLig = 0
                var totalMapErr = 0
                for (i in 0 until count) {
                    val pStartNs = System.nanoTime()
                    val page = extractor.extractPage(i)
                    val pMs = (System.nanoTime() - pStartNs) / 1_000_000L
                    pageCols.add("p${i + 1}:cols=${page.columnCount}(${pMs}ms)")
                    totalLig += page.ligatureCount
                    totalMapErr += page.unicodeMapErrorCount
                    fullText.appendLine("=== Page ${i + 1} (cols=${page.columnCount}, len=${page.text.length}, lig=${page.ligatureCount}, mapErr=${page.unicodeMapErrorCount}) ===")
                    fullText.appendLine(page.text)
                    fullText.appendLine()
                }
                val totalMs = (System.nanoTime() - tStartNs) / 1_000_000L
                val textStr = fullText.toString()
                File(outputDir, "embedded_images_text.txt").writeText(textStr)
                val checks = listOf(
                    "$1,971.50", "$10,000.00", "$1,234,567.89", "$987,654.32",
                    "-$98.58", "$5,000.00", "$14,000.50", "INV-2026-001", "19/12/2026",
                    "office", "affine", "flight", "flag", "efficient"
                )
                val found = checks.count { textStr.contains(it) }
                val missing = checks.filterNot { textStr.contains(it) }
                sb.appendLine("pages=$count | total=${totalMs}ms | ${pageCols.joinToString(", ")} | lig=$totalLig | mapErr=$totalMapErr")
                sb.appendLine("qualityChecks=$found/${checks.size} | missing=$missing")
            } catch (e: Exception) {
                sb.appendLine("ERROR: ${e::class.simpleName}: ${e.message}")
                Log.e(TAG, "embedded_images.pdf failed", e)
            } finally {
                extractor.close()
            }
            sb.appendLine()
        } else {
            sb.appendLine("--- 2. embedded_images.pdf MISSING ---")
        }

        // 3. encrypted.pdf (no password, wrong password, correct password)
        if (encrypted.exists()) {
            onProgress("PDFium: testing encrypted.pdf...")
            sb.appendLine("--- 3. encrypted.pdf (${encrypted.length()} B) ---")
            sb.appendLine("noPassword -> " + tryOpenEncrypted(encrypted, null))
            sb.appendLine("wrongPassword -> " + tryOpenEncrypted(encrypted, "wrong_pw"))
            val okText = StringBuilder()
            val okResult = tryOpenEncrypted(encrypted, "secret123", okText)
            sb.appendLine("correctPassword -> $okResult")
            if (okText.isNotEmpty()) {
                File(outputDir, "encrypted_text.txt").writeText(okText.toString())
            }
            sb.appendLine()
        } else {
            sb.appendLine("--- 3. encrypted.pdf MISSING ---")
        }

        // 4. corrupted.pdf
        if (corrupted.exists()) {
            onProgress("PDFium: testing corrupted.pdf...")
            sb.appendLine("--- 4. corrupted.pdf (${corrupted.length()} B) ---")
            val extractor: PdfTextExtractor = PdfiumTextExtractor()
            try {
                ParcelFileDescriptor.open(corrupted, ParcelFileDescriptor.MODE_READ_ONLY).use { pfd ->
                    extractor.open(pfd, null)
                }
                sb.appendLine("UNEXPECTED: opened with pages=${extractor.pageCount}")
            } catch (e: PdfException) {
                sb.appendLine("EXPECTED_ERROR: ${e.error} | ${e.message}")
            } catch (e: Exception) {
                sb.appendLine("ERROR: ${e::class.simpleName}: ${e.message}")
            } finally {
                extractor.close()
            }
            sb.appendLine()
        } else {
            sb.appendLine("--- 4. corrupted.pdf MISSING ---")
        }

        val report = sb.toString()
        File(outputDir, "spike_c2_report.txt").writeText(report)
        Log.i(TAG, "\n$report")
        return report
    }

    private fun tryOpenEncrypted(file: File, password: String?, captureText: StringBuilder? = null): String {
        val extractor: PdfTextExtractor = PdfiumTextExtractor()
        return try {
            val t0 = System.nanoTime()
            ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY).use { pfd ->
                extractor.open(pfd, password)
            }
            val count = extractor.pageCount
            val page = if (count > 0) extractor.extractPage(0) else null
            val ms = (System.nanoTime() - t0) / 1_000_000L
            val hasAmount = page?.text?.contains("$12,345.67") == true
            if (captureText != null && page != null) {
                captureText.append(page.text)
            }
            "OPENED pages=$count hasAmount12345=$hasAmount (${ms}ms) snippet='${page?.text?.replace('\n', ' ')?.take(100)}'"
        } catch (e: PdfException) {
            "EXPECTED_ERROR: ${e.error} | ${e.message}"
        } catch (e: Exception) {
            "ERROR: ${e::class.simpleName}: ${e.message}"
        } finally {
            extractor.close()
        }
    }

    private fun probePdfRendererInfo(): String {
        val sExt = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            SdkExtensions.getExtensionVersion(Build.VERSION_CODES.S).toString()
        } else {
            "N/A (SDK < 30)"
        }
        val hasGetTextContents = runCatching {
            PdfRenderer.Page::class.java.methods.any { it.name == "getTextContents" }
        }.getOrDefault(false)
        return "InfoOnly: SdkExtensions.S=$sExt | PdfRenderer.Page.getTextContents()=$hasGetTextContents"
    }

    private fun percentile(sorted: List<Long>, p: Int): Long {
        if (sorted.isEmpty()) return 0L
        val idx = ((p / 100.0) * (sorted.size - 1)).toInt().coerceIn(0, sorted.size - 1)
        return sorted[idx]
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

    private fun readDalvikMiB(): Double {
        val rt = Runtime.getRuntime()
        return (rt.totalMemory() - rt.freeMemory()) / (1024.0 * 1024.0)
    }
}
