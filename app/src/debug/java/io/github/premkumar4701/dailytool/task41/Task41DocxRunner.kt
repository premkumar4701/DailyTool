package io.github.premkumar4701.dailytool.task41

import android.content.Context
import android.os.Build
import android.os.Debug
import android.os.ParcelFileDescriptor
import android.util.Log
import io.github.premkumar4701.dailytool.engine.document.DocumentException
import io.github.premkumar4701.dailytool.engine.document.docx.SaxDocxExtractor
import java.io.File
import java.util.Locale

internal object Task41DocxRunner {
    private const val TAG = "DAILYTOOL_TASK41"
    private const val INPUT_DIR = "task41_inputs"
    private const val OUTPUT_DIR = "task41_outputs"

    fun runBenchmark(
        context: Context,
        onProgress: (String) -> Unit = {},
    ): String {
        val baseDir = context.getExternalFilesDir(null)
            ?: return "ERROR: getExternalFilesDir(null) returned null"
        val inputDir = File(baseDir, INPUT_DIR)
        val outputDir = File(baseDir, OUTPUT_DIR).apply { mkdirs() }

        val sb = StringBuilder()
        sb.appendLine("=== Task 4.1: SaxDocxExtractor Benchmark ===")
        sb.appendLine("Device: ${Build.MANUFACTURER} ${Build.MODEL} (SDK ${Build.VERSION.SDK_INT})")
        sb.appendLine("InputDir: ${inputDir.absolutePath}")
        sb.appendLine()

        val bigDocx = File(inputDir, "task41_35page_sample.docx")
        if (bigDocx.exists()) {
            onProgress("DOCX: streaming task41_35page_sample.docx...")
            sb.appendLine("--- 1. task41_35page_sample.docx (${bigDocx.length()} B) ---")
            val pssBefore = readPssMiB()
            val hwmBefore = readVmHwmMiB()
            var peakPss = pssBefore
            var peakHwm = hwmBefore
            var peakDalvik = readDalvikMiB()

            val t0 = System.nanoTime()
            var sectionCount = 0
            var totalChars = 0
            var deletedLeakCount = 0
            val samples = StringBuilder()

            val extractor = SaxDocxExtractor()
            try {
                ParcelFileDescriptor.open(bigDocx, ParcelFileDescriptor.MODE_READ_ONLY).use { pfd ->
                    extractor.open(pfd, null)
                }
                val openMs = (System.nanoTime() - t0) / 1_000_000L
                val streamStart = System.nanoTime()
                for (section in extractor.extractPages("task41-35p")) {
                    sectionCount++
                    totalChars += section.text.length
                    if (section.text.contains("OBSOLETE_OLD_VALUE_72_HOURS")) {
                        deletedLeakCount++
                    }
                    if (section.pageNum in listOf(1, 2, 10, 20, 35, 36)) {
                        samples.appendLine("=== Section ${section.pageNum} (len=${section.text.length}) ===")
                        samples.appendLine(section.text.take(1500))
                        samples.appendLine()
                    }
                    if (sectionCount % 5 == 0) {
                        peakPss = maxOf(peakPss, readPssMiB())
                        peakHwm = maxOf(peakHwm, readVmHwmMiB())
                        peakDalvik = maxOf(peakDalvik, readDalvikMiB())
                    }
                }
                val streamMs = (System.nanoTime() - streamStart) / 1_000_000L
                val totalMs = (System.nanoTime() - t0) / 1_000_000L
                peakPss = maxOf(peakPss, readPssMiB())
                peakHwm = maxOf(peakHwm, readVmHwmMiB())
                peakDalvik = maxOf(peakDalvik, readDalvikMiB())

                val meta = extractor.metadata
                val warningsText = extractor.warnings.joinToString("; ") { "${it.code}: ${it.message}" }
                samples.appendLine("=== Metadata ===")
                samples.appendLine("sections=$sectionCount totalChars=$totalChars tracked=${meta.hasTrackedChanges} headers=${meta.headerCount} footers=${meta.footerCount} footnotes=${meta.footnoteCount} warnings=[$warningsText]")
                File(outputDir, "docx_35p_samples.txt").writeText(samples.toString())

                sb.appendLine(
                    String.format(
                        Locale.US,
                        "sections=%d | chars=%d | open=%dms | stream=%dms | total=%dms | avg=%.2fms/sec",
                        sectionCount, totalChars, openMs, streamMs, totalMs,
                        if (sectionCount > 0) streamMs.toDouble() / sectionCount else 0.0
                    )
                )
                sb.appendLine(
                    String.format(
                        Locale.US,
                        "meta: tracked=%s | entries=%d | uncompressed=%d B | headers=%d | footers=%d | footnotes=%d | deletedLeaks=%d",
                        meta.hasTrackedChanges, meta.entryCount, meta.uncompressedBytesRead,
                        meta.headerCount, meta.footerCount, meta.footnoteCount, deletedLeakCount
                    )
                )
                sb.appendLine("warnings=[$warningsText]")
                sb.appendLine(
                    String.format(
                        Locale.US,
                        "mem: pssBefore=%.1f -> peakPSS=%.1f MiB | hwmBefore=%.1f -> peakVmHWM=%.1f MiB | peakDalvik=%.1f MiB",
                        pssBefore, peakPss, hwmBefore, peakHwm, peakDalvik
                    )
                )
            } catch (e: Exception) {
                sb.appendLine("ERROR: ${e::class.simpleName}: ${e.message}")
                Log.e(TAG, "35-page DOCX failed", e)
            } finally {
                extractor.close()
            }
            sb.appendLine()
        } else {
            sb.appendLine("--- 1. task41_35page_sample.docx MISSING ---")
        }

        val realFiles = listOf("sample-simple.docx", "sample-long.docx")
        sb.appendLine("--- 1b. Real DOCX Samples ---")
        for (name in realFiles) {
            val f = File(inputDir, name)
            if (!f.exists()) {
                sb.appendLine("$name: MISSING in ${inputDir.absolutePath}")
                continue
            }
            onProgress("DOCX: streaming $name...")
            val pssBefore = readPssMiB()
            val hwmBefore = readVmHwmMiB()
            var peakPss = pssBefore
            var peakHwm = hwmBefore
            val t0 = System.nanoTime()
            val fullText = StringBuilder()
            var sectionCount = 0
            var paraCount = 0
            var totalChars = 0
            val extractor = SaxDocxExtractor()
            try {
                ParcelFileDescriptor.open(f, ParcelFileDescriptor.MODE_READ_ONLY).use { pfd ->
                    extractor.open(pfd, null)
                }
                for (section in extractor.extractPages(name)) {
                    sectionCount++
                    paraCount += section.paragraphs.size
                    totalChars += section.text.length
                    fullText.appendLine("=== ${section.kind} ${section.pageNum} (len=${section.text.length}, paras=${section.paragraphs.firstOrNull()?.index ?: 0}..${section.paragraphs.lastOrNull()?.index ?: 0}) ===")
                    fullText.appendLine(section.text)
                    fullText.appendLine()
                    peakPss = maxOf(peakPss, readPssMiB())
                    peakHwm = maxOf(peakHwm, readVmHwmMiB())
                }
                val totalMs = (System.nanoTime() - t0) / 1_000_000L
                val meta = extractor.metadata
                val warnings = extractor.warnings.joinToString("; ") { "${it.code}: ${it.message}" }
                File(outputDir, "${name}_extracted.txt").writeText(fullText.toString())
                sb.appendLine(
                    String.format(
                        Locale.US,
                        "%s (%d B): sections=%d | paras=%d | chars=%d | time=%dms | entries=%d | uncomp=%d B | tracked=%s | warnings=[%s]",
                        name, f.length(), sectionCount, paraCount, totalChars, totalMs,
                        meta.entryCount, meta.uncompressedBytesRead, meta.hasTrackedChanges, warnings
                    )
                )
                sb.appendLine(
                    String.format(
                        Locale.US,
                        "  mem: pss=%.1f->%.1f MiB | hwm=%.1f->%.1f MiB",
                        pssBefore, peakPss, hwmBefore, peakHwm
                    )
                )
            } catch (e: Exception) {
                sb.appendLine("$name: ERROR ${e::class.simpleName}: ${e.message}")
                Log.e(TAG, "$name failed", e)
            } finally {
                extractor.close()
            }
        }
        sb.appendLine()

        val edgeFiles = listOf("empty.docx", "corrupted.docx", "encrypted_marker.docx", "legacy_fake.doc")
        sb.appendLine("--- 2. Edge Cases ---")
        for (name in edgeFiles) {
            val f = File(inputDir, name)
            if (!f.exists()) {
                sb.appendLine("$name: MISSING")
                continue
            }
            val extractor = SaxDocxExtractor()
            try {
                ParcelFileDescriptor.open(f, ParcelFileDescriptor.MODE_READ_ONLY).use { pfd ->
                    extractor.open(pfd, null)
                }
                val pages = extractor.extractPages(name).toList()
                sb.appendLine("$name: UNEXPECTED OPEN sections=${pages.size}")
            } catch (e: DocumentException) {
                sb.appendLine("$name: EXPECTED_ERROR ${e.documentError} | ${e.message}")
            } catch (e: Exception) {
                sb.appendLine("$name: ERROR ${e::class.simpleName}: ${e.message}")
            } finally {
                extractor.close()
            }
        }

        val report = sb.toString()
        File(outputDir, "task41_docx_report.txt").writeText(report)
        Log.i(TAG, "\n$report")
        return report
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
