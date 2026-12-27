package io.github.premkumar4701.dailytool.spikeocr

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.os.Debug
import android.os.SystemClock
import android.util.Log
import com.google.android.gms.tasks.Tasks
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.latin.TextRecognizerOptions
import java.io.File
import java.util.Locale

data class OcrSampleResult(
    val fileName: String,
    val width: Int,
    val height: Int,
    val decodeMs: Long,
    val ocrMs: Long,
    val totalPssKbBefore: Int,
    val totalPssKbAfter: Int,
    val rssAnonKbAfter: Long,
    val rssFileKbAfter: Long,
    val vmHwmKbAfter: Long,
    val nativeHeapBytesAfter: Long,
    val recognizedText: String
)

object MlKitOcrSpikeRunner {
    const val TAG = "MLKIT_OCR_SPIKE"

    val SAMPLE_FILES = listOf(
        "sample1_printed_page.png",
        "sample2_receipt.png",
        "sample3_phone_photo.jpg"
    )

    private data class ProcStatus(
        val vmRssKb: Long = -1L,
        val rssAnonKb: Long = -1L,
        val rssFileKb: Long = -1L,
        val vmHwmKb: Long = -1L
    )

    private fun readProcStatus(): ProcStatus {
        var vmRss = -1L
        var rssAnon = -1L
        var rssFile = -1L
        var vmHwm = -1L
        runCatching {
            File("/proc/self/status").forEachLine { line ->
                when {
                    line.startsWith("VmRSS:") -> vmRss = parseKb(line)
                    line.startsWith("RssAnon:") -> rssAnon = parseKb(line)
                    line.startsWith("RssFile:") -> rssFile = parseKb(line)
                    line.startsWith("VmHWM:") -> vmHwm = parseKb(line)
                }
            }
        }
        return ProcStatus(vmRss, rssAnon, rssFile, vmHwm)
    }

    private fun parseKb(line: String): Long =
        line.substringAfter(':').trim().substringBefore(' ').toLongOrNull() ?: -1L

    private fun readTotalPssKb(): Int {
        val mi = Debug.MemoryInfo()
        Debug.getMemoryInfo(mi)
        return mi.totalPss
    }

    private fun decodeAssetBitmap(context: Context, assetPath: String): Bitmap {
        val opts = BitmapFactory.Options().apply {
            inPreferredConfig = Bitmap.Config.ARGB_8888
        }
        return context.assets.open(assetPath).use { stream ->
            requireNotNull(BitmapFactory.decodeStream(stream, null, opts)) {
                "Failed to decode bitmap: $assetPath"
            }
        }
    }

    fun runAllSamples(
        context: Context,
        runLabel: String = "RUN",
        onProgress: (String) -> Unit = {}
    ): String {
        val sb = StringBuilder()
        val baselinePss = readTotalPssKb()
        val baselineProc = readProcStatus()
        sb.appendLine("=== ML Kit Latin OCR Spike ($runLabel) ===")
        sb.appendLine(
            String.format(
                Locale.US,
                "Baseline: PSS=%.1f MiB | VmRSS=%.1f MiB | RssAnon=%.1f MiB | RssFile=%.1f MiB | VmHWM=%.1f MiB | NatHeap=%.1f MiB",
                baselinePss / 1024.0,
                baselineProc.vmRssKb / 1024.0,
                baselineProc.rssAnonKb / 1024.0,
                baselineProc.rssFileKb / 1024.0,
                baselineProc.vmHwmKb / 1024.0,
                Debug.getNativeHeapAllocatedSize() / (1024.0 * 1024.0)
            )
        )
        Log.i(TAG, sb.toString().trimEnd())

        val clientInitStart = SystemClock.elapsedRealtime()
        val recognizer = TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS)
        val clientInitMs = SystemClock.elapsedRealtime() - clientInitStart
        val initMsg = "getClient() took ${clientInitMs} ms"
        sb.appendLine(initMsg)
        Log.i(TAG, initMsg)

        try {
            // Pass 1 (Cold on sample 1), then Warm pass on all 3 samples
            for (pass in listOf("COLD_PASS", "WARM_PASS")) {
                sb.appendLine("\n--- $pass ---")
                Log.i(TAG, "--- $pass ---")
                for (fileName in SAMPLE_FILES) {
                    onProgress("$runLabel [$pass]: $fileName...")
                    val pssBefore = readTotalPssKb()
                    val tDecodeStart = SystemClock.elapsedRealtime()
                    val bitmap = decodeAssetBitmap(context, "ocr_samples/$fileName")
                    val decodeMs = SystemClock.elapsedRealtime() - tDecodeStart

                    val image = InputImage.fromBitmap(bitmap, 0)
                    val tOcrStart = SystemClock.elapsedRealtime()
                    val visionText = Tasks.await(recognizer.process(image))
                    val ocrMs = SystemClock.elapsedRealtime() - tOcrStart

                    val pssAfter = readTotalPssKb()
                    val procAfter = readProcStatus()
                    val natHeapAfter = Debug.getNativeHeapAllocatedSize()

                    val res = OcrSampleResult(
                        fileName = fileName,
                        width = bitmap.width,
                        height = bitmap.height,
                        decodeMs = decodeMs,
                        ocrMs = ocrMs,
                        totalPssKbBefore = pssBefore,
                        totalPssKbAfter = pssAfter,
                        rssAnonKbAfter = procAfter.rssAnonKb,
                        rssFileKbAfter = procAfter.rssFileKb,
                        vmHwmKbAfter = procAfter.vmHwmKb,
                        nativeHeapBytesAfter = natHeapAfter,
                        recognizedText = visionText.text
                    )
                    bitmap.recycle()

                    val summary = String.format(
                        Locale.US,
                        "%s [%s] (%dx%d): decode=%dms | ocr=%dms | PSS=%.1f->%.1f MiB | RssAnon=%.1f MiB | RssFile=%.1f MiB | VmHWM=%.1f MiB | NatHeap=%.1f MiB | chars=%d | blocks=%d",
                        res.fileName,
                        pass,
                        res.width,
                        res.height,
                        res.decodeMs,
                        res.ocrMs,
                        res.totalPssKbBefore / 1024.0,
                        res.totalPssKbAfter / 1024.0,
                        res.rssAnonKbAfter / 1024.0,
                        res.rssFileKbAfter / 1024.0,
                        res.vmHwmKbAfter / 1024.0,
                        res.nativeHeapBytesAfter / (1024.0 * 1024.0),
                        res.recognizedText.length,
                        visionText.textBlocks.size
                    )
                    sb.appendLine(summary)
                    Log.i(TAG, summary)

                    if (pass == "WARM_PASS") {
                        Log.i(TAG, ">>> TEXT_BEGIN [$fileName] <<<")
                        res.recognizedText.lines().forEach { line ->
                            Log.i(TAG, "TXT: $line")
                        }
                        Log.i(TAG, ">>> TEXT_END [$fileName] <<<")
                        sb.appendLine("  [chars=${res.recognizedText.length}]")
                    }
                }
            }
        } catch (t: Throwable) {
            val err = "ERROR: ${t::class.java.name}: ${t.message}"
            sb.appendLine(err)
            Log.e(TAG, err, t)
        } finally {
            recognizer.close()
        }

        val finalPss = readTotalPssKb()
        val finalProc = readProcStatus()
        val endMsg = String.format(
            Locale.US,
            "After close(): PSS=%.1f MiB | RssAnon=%.1f MiB | RssFile=%.1f MiB | VmHWM=%.1f MiB | NatHeap=%.1f MiB",
            finalPss / 1024.0,
            finalProc.rssAnonKb / 1024.0,
            finalProc.rssFileKb / 1024.0,
            finalProc.vmHwmKb / 1024.0,
            Debug.getNativeHeapAllocatedSize() / (1024.0 * 1024.0)
        )
        sb.appendLine(endMsg)
        Log.i(TAG, endMsg)
        Log.i(TAG, "=== DONE ($runLabel) ===")

        return sb.toString()
    }
}
