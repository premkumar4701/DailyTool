package io.github.premkumar4701.dailytool.spikeb

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.BitmapRegionDecoder
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Rect
import android.os.Build
import android.os.Debug
import android.os.SystemClock
import android.util.Log
import io.github.premkumar4701.dailytool.engine.image.inpaint.OpenCvInpaintNative
import java.io.File
import java.io.FileOutputStream
import java.util.Locale

object SpikeBInpaintRunner {
    const val TAG = "OPENCV_INPAINT_SPIKE"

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

    private fun decodeRoi(file: File, rect: Rect): Bitmap {
        val opts = BitmapFactory.Options().apply {
            inPreferredConfig = Bitmap.Config.ARGB_8888
        }
        val decoder = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            BitmapRegionDecoder.newInstance(file.absolutePath)
        } else {
            @Suppress("DEPRECATION")
            BitmapRegionDecoder.newInstance(file.absolutePath, false)
        }
        try {
            return requireNotNull(decoder.decodeRegion(rect, opts)) {
                "decodeRegion returned null for $rect in ${file.name}"
            }
        } finally {
            decoder.recycle()
        }
    }

    private fun savePng(bitmap: Bitmap, outFile: File) {
        outFile.parentFile?.mkdirs()
        FileOutputStream(outFile).use { fos ->
            bitmap.compress(Bitmap.CompressFormat.PNG, 100, fos)
        }
    }

    private fun saveComparison(before: Bitmap, masked: Bitmap, afterTelea: Bitmap, afterNs: Bitmap, outFile: File) {
        val pad = 8
        val w = before.width
        val h = before.height
        val totalW = w * 4 + pad * 5
        val totalH = h + pad * 2 + 28
        val canvasBmp = Bitmap.createBitmap(totalW, totalH, Bitmap.Config.ARGB_8888)
        val c = Canvas(canvasBmp)
        c.drawColor(Color.WHITE)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.BLACK
            textSize = 18f
        }
        val labels = listOf("BEFORE", "MASK", "TELEA", "NS")
        val bmps = listOf(before, masked, afterTelea, afterNs)
        for (i in 0 until 4) {
            val x = pad + i * (w + pad)
            c.drawText(labels[i], x.toFloat(), 22f, paint)
            c.drawBitmap(bmps[i], x.toFloat(), (pad + 24).toFloat(), null)
        }
        savePng(canvasBmp, outFile)
        canvasBmp.recycle()
    }

    /**
     * Benchmarks ROI-only OpenCV inpainting on 2 real photos pushed to external files/spikeb_inputs/.
     * Never decodes the full multi-megapixel bitmap into memory.
     */
    fun runBenchmark(context: Context, onProgress: (String) -> Unit = {}): String {
        val baseDir = context.getExternalFilesDir(null) ?: context.filesDir
        val inputDir = File(baseDir, "spikeb_inputs")
        val outDir = File(baseDir, "spikeb_outputs").apply {
            deleteRecursively()
            mkdirs()
        }

        val sb = StringBuilder()
        fun log(line: String) {
            sb.appendLine(line)
            Log.i(TAG, line)
        }

        val photo1 = File(inputDir, "photo1_12mp.jpg")
        val photo2 = File(inputDir, "photo2_15mp.jpg")
        if (!photo1.exists() || !photo2.exists()) {
            val msg = "Missing inputs in ${inputDir.absolutePath}: p1=${photo1.exists()}, p2=${photo2.exists()}"
            log(msg)
            return sb.toString()
        }

        val basePss = readPssKb()
        val baseProc = readProcStatus()
        log("=== PHASE 2 SPIKE B: MINIMAL OPENCV INPAINT (arm64-v8a static) ===")
        log(
            String.format(
                Locale.US,
                "Baseline: PSS=%.1f MiB | VmRSS=%.1f MiB | RssAnon=%.1f MiB | VmHWM=%.1f MiB | NatHeap=%.1f MiB",
                basePss / 1024.0,
                baseProc.vmRssKb / 1024.0,
                baseProc.rssAnonKb / 1024.0,
                baseProc.vmHwmKb / 1024.0,
                Debug.getNativeHeapAllocatedSize() / (1024.0 * 1024.0)
            )
        )

        // Centered around the requested 412,580,448,616 box (center = 430, 598) on photo1 (12 MP).
        val p1CenterX = 430
        val p1CenterY = 598
        val roiSizes = listOf(64, 256, 512)
        val methods = listOf(
            OpenCvInpaintNative.METHOD_TELEA to "TELEA",
            OpenCvInpaintNative.METHOD_NS to "NS"
        )

        // First trigger library load explicitly and measure baseline after load.
        val loadStart = SystemClock.elapsedRealtime()
        val loadedCheck = OpenCvInpaintNative.inpaint(IntArray(4), 2, 2, ByteArray(4), OpenCvInpaintNative.METHOD_TELEA, 1.0)
        val loadMs = SystemClock.elapsedRealtime() - loadStart
        log("Native lib load + sanity call: ok=$loadedCheck, ${loadMs}ms")

        for (size in roiSizes) {
            onProgress("Spike B photo1 ${size}x${size}...")
            val half = size / 2
            val rect = Rect(
                (p1CenterX - half).coerceAtLeast(0),
                (p1CenterY - half).coerceAtLeast(0),
                (p1CenterX - half).coerceAtLeast(0) + size,
                (p1CenterY - half).coerceAtLeast(0) + size
            )
            val maskBoxHalf = when (size) {
                64 -> 18 // 36x36 box matching 412..448 x 580..616
                256 -> 32 // 64x64 box inside 256x256 ROI
                else -> 48 // 96x96 box inside 512x512 ROI
            }
            val mask = ByteArray(size * size)
            var maskedCount = 0
            for (y in (half - maskBoxHalf) until (half + maskBoxHalf)) {
                for (x in (half - maskBoxHalf) until (half + maskBoxHalf)) {
                    mask[y * size + x] = 255.toByte()
                    maskedCount++
                }
            }

            val tDec0 = SystemClock.elapsedRealtime()
            val roiBmp = decodeRoi(photo1, rect)
            val decodeMs = SystemClock.elapsedRealtime() - tDec0
            val origPixels = IntArray(size * size)
            roiBmp.getPixels(origPixels, 0, size, 0, 0, size, size)
            val maskedBmp = roiBmp.copy(Bitmap.Config.ARGB_8888, true)
            for (y in 0 until size) {
                for (x in 0 until size) {
                    if (mask[y * size + x] != 0.toByte()) {
                        maskedBmp.setPixel(x, y, Color.MAGENTA)
                    }
                }
            }

            val results = mutableMapOf<String, Bitmap>()
            for ((methodCode, methodName) in methods) {
                val work = origPixels.copyOf()
                val pssBefore = readPssKb()
                val t0 = SystemClock.elapsedRealtime()
                val ok = OpenCvInpaintNative.inpaint(work, size, size, mask, methodCode, 3.0)
                val elapsedMs = SystemClock.elapsedRealtime() - t0
                val pssAfter = readPssKb()
                val procAfter = readProcStatus()
                val natMb = Debug.getNativeHeapAllocatedSize() / (1024.0 * 1024.0)
                log(
                    String.format(
                        Locale.US,
                        "photo1 %dx%d [%s r=3.0] box=%s mask=%dpx: ok=%s | decode=%dms | inpaint=%dms | PSS=%.1f->%.1f MiB | RssAnon=%.1f MiB | VmHWM=%.1f MiB | NatHeap=%.1f MiB",
                        size, size, methodName, rect.toShortString(), maskedCount, ok, decodeMs, elapsedMs,
                        pssBefore / 1024.0, pssAfter / 1024.0,
                        procAfter.rssAnonKb / 1024.0, procAfter.vmHwmKb / 1024.0, natMb
                    )
                )
                val outBmp = Bitmap.createBitmap(work, size, size, Bitmap.Config.ARGB_8888)
                results[methodName] = outBmp
            }

            savePng(roiBmp, File(outDir, "photo1_${size}_before.png"))
            savePng(results.getValue("TELEA"), File(outDir, "photo1_${size}_after_telea.png"))
            savePng(results.getValue("NS"), File(outDir, "photo1_${size}_after_ns.png"))
            saveComparison(roiBmp, maskedBmp, results.getValue("TELEA"), results.getValue("NS"), File(outDir, "photo1_${size}_compare.png"))

            roiBmp.recycle()
            maskedBmp.recycle()
            results.values.forEach { it.recycle() }
        }

        // Photo 2 (14.88 MP Large size.jpg): test a 256x256 ROI around a visible background/subject patch
        // (1100, 1400) -> high-contrast textured/edge area to show real before/after quality.
        onProgress("Spike B photo2 256x256...")
        val p2Size = 256
        val p2Rect = Rect(1100, 1400, 1100 + p2Size, 1400 + p2Size)
        val p2Mask = ByteArray(p2Size * p2Size)
        var p2MaskCount = 0
        for (y in 96 until 160) {
            for (x in 96 until 160) {
                p2Mask[y * p2Size + x] = 255.toByte()
                p2MaskCount++
            }
        }
        val tP2Dec = SystemClock.elapsedRealtime()
        val p2Before = decodeRoi(photo2, p2Rect)
        val p2DecMs = SystemClock.elapsedRealtime() - tP2Dec
        val p2Orig = IntArray(p2Size * p2Size)
        p2Before.getPixels(p2Orig, 0, p2Size, 0, 0, p2Size, p2Size)
        val p2Masked = p2Before.copy(Bitmap.Config.ARGB_8888, true)
        for (y in 0 until p2Size) {
            for (x in 0 until p2Size) {
                if (p2Mask[y * p2Size + x] != 0.toByte()) p2Masked.setPixel(x, y, Color.MAGENTA)
            }
        }
        val p2Results = mutableMapOf<String, Bitmap>()
        for ((methodCode, methodName) in methods) {
            val work = p2Orig.copyOf()
            val t0 = SystemClock.elapsedRealtime()
            val ok = OpenCvInpaintNative.inpaint(work, p2Size, p2Size, p2Mask, methodCode, 3.0)
            val elapsedMs = SystemClock.elapsedRealtime() - t0
            val procAfter = readProcStatus()
            log(
                String.format(
                    Locale.US,
                    "photo2 %dx%d [%s r=3.0] box=%s mask=%dpx: ok=%s | decode=%dms | inpaint=%dms | VmHWM=%.1f MiB | NatHeap=%.1f MiB",
                    p2Size, p2Size, methodName, p2Rect.toShortString(), p2MaskCount, ok, p2DecMs, elapsedMs,
                    procAfter.vmHwmKb / 1024.0, Debug.getNativeHeapAllocatedSize() / (1024.0 * 1024.0)
                )
            )
            p2Results[methodName] = Bitmap.createBitmap(work, p2Size, p2Size, Bitmap.Config.ARGB_8888)
        }
        savePng(p2Before, File(outDir, "photo2_256_before.png"))
        savePng(p2Results.getValue("TELEA"), File(outDir, "photo2_256_after_telea.png"))
        savePng(p2Results.getValue("NS"), File(outDir, "photo2_256_after_ns.png"))
        saveComparison(p2Before, p2Masked, p2Results.getValue("TELEA"), p2Results.getValue("NS"), File(outDir, "photo2_256_compare.png"))
        p2Before.recycle()
        p2Masked.recycle()
        p2Results.values.forEach { it.recycle() }

        val endProc = readProcStatus()
        log(
            String.format(
                Locale.US,
                "Final: PSS=%.1f MiB | VmRSS=%.1f MiB | RssAnon=%.1f MiB | VmHWM=%.1f MiB | NatHeap=%.1f MiB",
                readPssKb() / 1024.0,
                endProc.vmRssKb / 1024.0,
                endProc.rssAnonKb / 1024.0,
                endProc.vmHwmKb / 1024.0,
                Debug.getNativeHeapAllocatedSize() / (1024.0 * 1024.0)
            )
        )
        File(outDir, "spikeb_report.txt").writeText(sb.toString())
        log("=== DONE (SPIKE_B) ===")
        return sb.toString()
    }
}
