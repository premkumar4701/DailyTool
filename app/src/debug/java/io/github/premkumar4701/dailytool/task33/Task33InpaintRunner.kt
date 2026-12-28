package io.github.premkumar4701.dailytool.task33

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.os.Environment
import android.util.Log
import io.github.premkumar4701.dailytool.core.common.SkillExecutionResult
import io.github.premkumar4701.dailytool.domain.skills.InpaintBlemishSkill
import io.github.premkumar4701.dailytool.engine.image.CanvasTransformTool
import io.github.premkumar4701.dailytool.engine.image.inpaint.InpaintBox
import io.github.premkumar4701.dailytool.telemetry.MemoryTelemetry
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.Locale

/**
 * Debug/staging runner executing Task 3.3 inpainting across 2 real photos with 3 box sizes each:
 * - small blemish
 * - thin scratch
 * - larger watermark-sized object
 * Exports side-by-side before/after comparison JPEGs to `Pictures/spike3_task33/`.
 */
object Task33InpaintRunner {

    private const val TAG = "Task33Inpaint"
    private const val EXPORT_SUBDIR = "spike3_task33"

    private data class CaseSpec(
        val fileName: String,
        val label: String,
        val box: InpaintBox
    )

    private val CASES = listOf(
        // Photo 1: IMG_20240325_190947461.MP.jpg (3000x4000, 12 MP)
        CaseSpec("IMG_20240325_190947461.MP.jpg", "blemish", InpaintBox(1620, 1300, 1656, 1336)),
        CaseSpec("IMG_20240325_190947461.MP.jpg", "scratch", InpaintBox(1500, 1800, 1680, 1816)),
        CaseSpec("IMG_20240325_190947461.MP.jpg", "watermark", InpaintBox(2000, 900, 2480, 1040)),
        // Photo 2: Large size.jpg (3149x4724, 14.88 MP)
        CaseSpec("Large size.jpg", "blemish", InpaintBox(1450, 1320, 1482, 1352)),
        CaseSpec("Large size.jpg", "scratch", InpaintBox(1200, 1750, 1380, 1766)),
        CaseSpec("Large size.jpg", "watermark", InpaintBox(1800, 600, 2320, 740))
    )

    fun runBatch(
        context: Context,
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
        val skill = InpaintBlemishSkill()
        val sb = StringBuilder()
        sb.appendLine("=== TASK 3.3 INPAINT BATCH (2 real photos x 3 cases) ===")

        val baseline = MemoryTelemetry.capture(context)
        sb.appendLine("Baseline: VmHWM=${mb(baseline.procStatus.vmHwmKb)} MiB, PSS=${mb(baseline.totalPssKb.toLong())} MiB")
        var peakHwmKb = baseline.procStatus.vmHwmKb
        var peakPssKb = baseline.totalPssKb.toLong()
        val baos = ByteArrayOutputStream(256 * 1024)

        val byPhoto = CASES.groupBy { it.fileName }
        for ((fileName, cases) in byPhoto) {
            val file = File(originalsDir, fileName)
            if (!file.exists()) {
                sb.appendLine("MISSING: ${file.absolutePath}")
                continue
            }
            val safeBase = fileName.substringBeforeLast('.').replace(Regex("[^A-Za-z0-9._-]"), "_")
            onProgress("Task 3.3: decoding $fileName...")
            val decStart = System.nanoTime()
            val source = BitmapFactory.decodeFile(
                file.absolutePath,
                BitmapFactory.Options().apply {
                    inPreferredConfig = Bitmap.Config.ARGB_8888
                    inMutable = false
                }
            ) ?: error("Failed to decode ${file.absolutePath}")
            val decodeMs = (System.nanoTime() - decStart) / 1_000_000L
            sb.appendLine("$fileName (${source.width}x${source.height}) decode=${decodeMs}ms")

            try {
                for (spec in cases) {
                    onProgress("Task 3.3: $fileName [${spec.label}]...")
                    when (val outcome = skill.executeBitmap(source, spec.box, decodeMs = decodeMs)) {
                        is SkillExecutionResult.Success -> {
                            val d = outcome.data
                            val mem = MemoryTelemetry.capture(context)
                            if (mem.procStatus.vmHwmKb > peakHwmKb) peakHwmKb = mem.procStatus.vmHwmKb
                            if (mem.totalPssKb.toLong() > peakPssKb) peakPssKb = mem.totalPssKb.toLong()

                            val r = d.roiRect
                            val beforeCrop = Bitmap.createBitmap(source, r.left, r.top, r.width, r.height)
                            val afterCrop = Bitmap.createBitmap(d.afterBitmap, r.left, r.top, r.width, r.height)
                            val compare = makeSideBySide(beforeCrop, afterCrop, spec.label, d.clampedBox, r)

                            baos.reset()
                            compare.compress(Bitmap.CompressFormat.JPEG, 92, baos)
                            val outName = "${safeBase}_${spec.label}_compare.jpg"
                            val exported = CanvasTransformTool.exportJpegToPictures(
                                context = context,
                                jpegBytes = baos.toByteArray(),
                                fileName = outName,
                                subDir = EXPORT_SUBDIR
                            ).getOrElse { err -> "EXPORT_ERR:${err.message}" }

                            val warns = d.warnings.joinToString(",") { it.code.name }
                            val line = "  -> ${spec.label}: box=${d.clampedBox.width}x${d.clampedBox.height} " +
                                "roi=${r.width}x${r.height} r=${String.format(Locale.US, "%.1f", d.radiusUsed)} " +
                                "mask=${d.maskedPixelCount}px | inpaint=${d.timings.inpaintMs}ms " +
                                "blend=${d.timings.blendMs}ms total=${d.timings.totalMs}ms | " +
                                "VmHWM=${mb(mem.procStatus.vmHwmKb)}MiB PSS=${mb(mem.totalPssKb.toLong())}MiB " +
                                "warn=[$warns] -> $exported"
                            sb.appendLine(line)
                            Log.i(TAG, line)

                            beforeCrop.recycle()
                            afterCrop.recycle()
                            compare.recycle()
                            d.beforePreviewBitmap.recycle()
                            d.afterPreviewBitmap.recycle()
                            d.afterBitmap.recycle()
                        }
                        is SkillExecutionResult.PartialFailure -> {
                            sb.appendLine("  -> ${spec.label}: PARTIAL_FAIL ${outcome.reason}")
                        }
                        is SkillExecutionResult.Unrecoverable -> {
                            sb.appendLine("  -> ${spec.label}: ERROR ${outcome.userMessage}")
                        }
                    }
                }
            } finally {
                if (!source.isRecycled) source.recycle()
            }
        }
        sb.appendLine("Peak: VmHWM=${mb(peakHwmKb)} MiB, PSS=${mb(peakPssKb)} MiB")
        return sb.toString()
    }

    private fun makeSideBySide(
        before: Bitmap,
        after: Bitmap,
        label: String,
        box: InpaintBox,
        roi: io.github.premkumar4701.dailytool.engine.image.CropRect
    ): Bitmap {
        val pad = 12
        val header = 32
        val w = before.width
        val h = before.height
        val out = Bitmap.createBitmap(w * 2 + pad * 3, h + header + pad * 2, Bitmap.Config.ARGB_8888)
        val c = Canvas(out)
        c.drawColor(Color.WHITE)
        val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.BLACK
            textSize = 20f
        }
        c.drawText("BEFORE ($label)", pad.toFloat(), 24f, textPaint)
        c.drawText("AFTER (TELEA)", (w + pad * 2).toFloat(), 24f, textPaint)
        c.drawBitmap(before, pad.toFloat(), (header + pad).toFloat(), null)
        c.drawBitmap(after, (w + pad * 2).toFloat(), (header + pad).toFloat(), null)
        // Draw dashed/thin box outline on BEFORE only so user sees exact target region.
        val boxPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.RED
            style = Paint.Style.STROKE
            strokeWidth = 2f
        }
        c.drawRect(
            (pad + box.x1 - roi.left).toFloat(),
            (header + pad + box.y1 - roi.top).toFloat(),
            (pad + box.x2 - roi.left).toFloat(),
            (header + pad + box.y2 - roi.top).toFloat(),
            boxPaint
        )
        return out
    }

    private fun mb(kb: Long): String = String.format(Locale.US, "%.1f", kb / 1024.0)
}
