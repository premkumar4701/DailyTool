package io.github.premkumar4701.dailytool.task35

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.os.Environment
import android.util.Log
import io.github.premkumar4701.dailytool.core.common.SkillExecutionResult
import io.github.premkumar4701.dailytool.domain.skills.GarmentRecolorSkill
import io.github.premkumar4701.dailytool.engine.image.CanvasTransformTool
import io.github.premkumar4701.dailytool.engine.image.GarmentRecolorEngine
import io.github.premkumar4701.dailytool.engine.image.ImageSegmenterEngine
import io.github.premkumar4701.dailytool.telemetry.MemoryTelemetry
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.Locale

/**
 * Debug/staging runner executing Task 3.5 garment recolor across all 4 regression photos
 * with 3 target colors each, exporting JPEGs to `Pictures/spike3_task35/` and reporting
 * per-stage timings, warnings, and peak `VmHWM`.
 */
object Task35RecolorRunner {

    private const val TAG = "Task35Recolor"
    private const val EXPORT_SUBDIR = "spike3_task35b"

    private val TARGETS = listOf(
        "maroon" to "#800000",
        "navy" to "#000080",
        "red" to "#FF0000"
    )

    private val PHOTO_NAMES = listOf(
        "SimpleStraight.jpg",
        "WithSpecsSideAngle.jpg",
        "Large size.jpg",
        "IMG_20240325_190947461.MP.jpg"
    )

    suspend fun runBatch(
        context: Context,
        segmenterEngine: ImageSegmenterEngine,
        onProgress: (String) -> Unit = {}
    ): String {
        val appDir = File(context.getExternalFilesDir(null), "spike3_originals")
        val publicDir = File(
            Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_PICTURES),
            "spike3_originals"
        )
        val originalsDir = if (appDir.isDirectory && appDir.listFiles()?.isNotEmpty() == true) {
            appDir
        } else {
            publicDir
        }
        val recolorSkill = GarmentRecolorSkill(segmenterEngine)
        val report = StringBuilder()
        report.appendLine("=== TASK 3.5 GARMENT RECOLOR BATCH (4 photos x 3 colors) ===")

        val baselineMem = MemoryTelemetry.capture(context)
        report.appendLine(
            "Baseline: VmHWM=${mb(baselineMem.procStatus.vmHwmKb)} MiB, " +
                "PSS=${mb(baselineMem.totalPssKb.toLong())} MiB"
        )
        var peakHwmKb = baselineMem.procStatus.vmHwmKb
        var peakPssKb = baselineMem.totalPssKb.toLong()

        val baos = ByteArrayOutputStream(256 * 1024)

        for (fileName in PHOTO_NAMES) {
            val file = File(originalsDir, fileName)
            if (!file.exists()) {
                report.appendLine("MISSING: ${file.absolutePath}")
                continue
            }
            val safeBase = fileName.substringBeforeLast('.')
                .replace(Regex("[^A-Za-z0-9._-]"), "_")

            onProgress("Task 3.5: decoding & segmenting $fileName...")
            val decodeStart = System.nanoTime()
            val source = BitmapFactory.decodeFile(
                file.absolutePath,
                BitmapFactory.Options().apply {
                    inPreferredConfig = Bitmap.Config.ARGB_8888
                    inMutable = false
                }
            ) ?: error("Failed to decode ${file.absolutePath}")
            val decodeMs = (System.nanoTime() - decodeStart) / 1_000_000L

            try {
                val segStart = System.nanoTime()
                val segResult = segmenterEngine.segmentForegroundMask(source)
                val segMs = (System.nanoTime() - segStart) / 1_000_000L

                val maskStart = System.nanoTime()
                val clothesMask = GarmentRecolorEngine.buildClothesMask(
                    maskWidth = segResult.maskWidth,
                    maskHeight = segResult.maskHeight,
                    classConfidences = segResult.classConfidences,
                    classCount = segResult.classCount
                )
                val maskMs = (System.nanoTime() - maskStart) / 1_000_000L
                segResult.maskBitmap.recycle()

                val cached = GarmentRecolorSkill.CachedClothesMask(
                    mask = clothesMask,
                    modelInitMs = segResult.modelInitMs,
                    modelLoadMs = segResult.modelLoadMs,
                    modelLoadSource = segResult.modelLoadSource,
                    zeroCopyMmap = segResult.zeroCopyMmap
                )

                val photoHeader = "$fileName (${source.width}x${source.height}) | " +
                    "decode=${decodeMs}ms seg=${segMs}ms mask=${maskMs}ms | " +
                    "clothes=${(clothesMask.coverageFraction * 100f).toInt()}% " +
                    "conf=${(clothesMask.meanConfidence * 100f).toInt()}% " +
                    "regions=${clothesMask.keptRegionCount} specks=${clothesMask.removedSpeckPixels}"
                report.appendLine(photoHeader)
                Log.i(TAG, photoHeader)

                for ((colorName, hex) in TARGETS) {
                    onProgress("Task 3.5: $fileName -> $colorName ($hex)...")
                    when (
                        val outcome = recolorSkill.executeBitmap(
                            source = source,
                            targetColorHex = hex,
                            cachedMask = cached,
                            decodeMs = decodeMs,
                            segmentMs = segMs
                        )
                    ) {
                        is SkillExecutionResult.Success -> {
                            val data = outcome.data
                            val mem = MemoryTelemetry.capture(context)
                            if (mem.procStatus.vmHwmKb > peakHwmKb) peakHwmKb = mem.procStatus.vmHwmKb
                            if (mem.totalPssKb.toLong() > peakPssKb) peakPssKb = mem.totalPssKb.toLong()

                            baos.reset()
                            data.afterBitmap.compress(Bitmap.CompressFormat.JPEG, 92, baos)
                            val jpegBytes = baos.toByteArray()
                            val outName = "${safeBase}_${colorName}.jpg"
                            val exportedPath = CanvasTransformTool.exportJpegToPictures(
                                context = context,
                                jpegBytes = jpegBytes,
                                fileName = outName,
                                subDir = EXPORT_SUBDIR
                            ).getOrElse { err -> "EXPORT_ERR:${err.message}" }

                            val warnCodes = data.warnings.joinToString(",") { it.code.name }
                            val line = "  -> $colorName($hex): recolor=${data.timings.recolorMs}ms " +
                                "total=${data.timings.totalMs}ms " +
                                "size=${String.format(Locale.US, "%.1f", jpegBytes.size / 1024.0)}KB " +
                                "VmHWM=${mb(mem.procStatus.vmHwmKb)}MiB " +
                                "PSS=${mb(mem.totalPssKb.toLong())}MiB " +
                                "warn=[$warnCodes] -> $exportedPath"
                            report.appendLine(line)
                            Log.i(TAG, line)

                            data.beforePreviewBitmap.recycle()
                            data.afterPreviewBitmap.recycle()
                            data.afterBitmap.recycle()
                        }
                        is SkillExecutionResult.PartialFailure -> {
                            report.appendLine("  -> $colorName($hex): PARTIAL_FAIL ${outcome.reason}")
                            Log.w(TAG, "PartialFail $fileName $colorName: ${outcome.reason}")
                        }
                        is SkillExecutionResult.Unrecoverable -> {
                            report.appendLine("  -> $colorName($hex): ERROR ${outcome.userMessage}")
                            Log.e(TAG, "Error $fileName $colorName: ${outcome.userMessage}", outcome.cause)
                        }
                    }
                }
            } finally {
                if (!source.isRecycled) source.recycle()
            }
        }

        val footer = "Peak: VmHWM=${mb(peakHwmKb)} MiB, PSS=${mb(peakPssKb)} MiB"
        report.appendLine(footer)
        Log.i(TAG, footer)
        return report.toString()
    }

    private fun mb(kb: Long): String = String.format(Locale.US, "%.1f", kb / 1024.0)
}
