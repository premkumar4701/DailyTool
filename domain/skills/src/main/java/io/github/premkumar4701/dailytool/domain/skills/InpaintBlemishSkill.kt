package io.github.premkumar4701.dailytool.domain.skills

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import io.github.premkumar4701.dailytool.core.common.SkillExecutionResult
import io.github.premkumar4701.dailytool.engine.image.CanvasTransformTool
import io.github.premkumar4701.dailytool.engine.image.inpaint.InpaintBox
import io.github.premkumar4701.dailytool.engine.image.inpaint.OpenCvInpaintingTool
import io.github.premkumar4701.dailytool.engine.image.model.InpaintResult
import java.io.File
import java.util.Locale

/**
 * Non-destructive blemish/object removal skill (FR-06):
 * Decode EXIF upright -> Clamp box & compute padded ROI -> Tight feathered ellipse mask
 * -> OpenCV TELEA native inpaint -> Bit-exact blend back outside mask -> Preview-able result.
 */
class InpaintBlemishSkill {

    fun execute(
        context: Context,
        imageUri: Uri,
        box: InpaintBox,
        onProgress: (label: String, progress: Float?) -> Unit = { _, _ -> },
    ): SkillExecutionResult<InpaintResult> = executeInternal(box, onProgress) {
        CanvasTransformTool.decodeBitmapWithExif(context, imageUri)
    }

    fun executeFile(
        imageFile: File,
        box: InpaintBox,
        onProgress: (label: String, progress: Float?) -> Unit = { _, _ -> },
    ): SkillExecutionResult<InpaintResult> = executeInternal(box, onProgress) {
        val options = BitmapFactory.Options().apply {
            inPreferredConfig = Bitmap.Config.ARGB_8888
            inMutable = false
        }
        BitmapFactory.decodeFile(imageFile.absolutePath, options)
            ?: error("Unable to decode image file: ${imageFile.absolutePath}")
    }

    fun executeBitmap(
        source: Bitmap,
        box: InpaintBox,
        decodeMs: Long = 0L,
        onProgress: (label: String, progress: Float?) -> Unit = { _, _ -> },
    ): SkillExecutionResult<InpaintResult> = try {
        onProgress("Removing blemish", 0.4f)
        val result = OpenCvInpaintingTool.inpaintBitmap(
            source = source,
            boxInDisplayedSpace = box,
            decodeMs = decodeMs
        )
        onProgress("Finishing", 0.9f)
        val warnSuffix = if (result.warnings.isEmpty()) "" else " | warnings=${result.warnings.size}"
        val summary = if (result.maskedPixelCount > 0) {
            "Inpaint TELEA: box=${result.clampedBox.width}x${result.clampedBox.height} " +
                "roi=${result.roiRect.width}x${result.roiRect.height} " +
                "r=${String.format(Locale.US, "%.1f", result.radiusUsed)} " +
                "mask=${result.maskedPixelCount}px$warnSuffix in ${result.timings.totalMs}ms"
        } else {
            "Inpaint TELEA: box outside image (original preview preserved)$warnSuffix in ${result.timings.totalMs}ms"
        }
        SkillExecutionResult.Success(data = result, summary = summary)
    } catch (t: Throwable) {
        SkillExecutionResult.Unrecoverable(
            cause = t,
            userMessage = "Inpainting failed: ${t.message ?: "unexpected error"}"
        )
    }

    private fun executeInternal(
        box: InpaintBox,
        onProgress: (label: String, progress: Float?) -> Unit,
        decodeSource: () -> Bitmap
    ): SkillExecutionResult<InpaintResult> {
        var source: Bitmap? = null
        return try {
            onProgress("Reading photo…", null)
            val decodeStartNs = System.nanoTime()
            source = decodeSource()
            val decodeMs = (System.nanoTime() - decodeStartNs) / 1_000_000L
            executeBitmap(source = source, box = box, decodeMs = decodeMs, onProgress = onProgress)
        } catch (t: Throwable) {
            SkillExecutionResult.Unrecoverable(
                cause = t,
                userMessage = "Inpainting failed: ${t.message ?: "unexpected error"}"
            )
        } finally {
            source?.let { if (!it.isRecycled) it.recycle() }
        }
    }
}
