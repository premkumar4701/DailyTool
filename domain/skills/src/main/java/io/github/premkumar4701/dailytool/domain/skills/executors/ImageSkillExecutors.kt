package io.github.premkumar4701.dailytool.domain.skills.executors

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Rect
import android.net.Uri
import io.github.premkumar4701.dailytool.core.common.RecoveryAction
import io.github.premkumar4701.dailytool.core.common.SkillExecutionResult
import io.github.premkumar4701.dailytool.domain.skills.GarmentRecolorSkill
import io.github.premkumar4701.dailytool.domain.skills.InpaintBlemishSkill
import io.github.premkumar4701.dailytool.domain.skills.PassportPhotoSkill
import io.github.premkumar4701.dailytool.engine.image.inpaint.InpaintBox
import io.github.premkumar4701.dailytool.domain.skills.registry.dispatch.SkillDispatchMetadata
import io.github.premkumar4701.dailytool.domain.skills.registry.dispatch.SkillExecutor
import io.github.premkumar4701.dailytool.domain.skills.registry.dispatch.SkillNotice
import io.github.premkumar4701.dailytool.domain.skills.registry.model.FitMode
import io.github.premkumar4701.dailytool.domain.skills.registry.request.SkillExecutionRequest
import io.github.premkumar4701.dailytool.engine.image.CanvasTransformTool
import io.github.premkumar4701.dailytool.engine.image.ImageSegmenterEngine
import io.github.premkumar4701.dailytool.engine.image.SegmentationModelUnavailableException
import io.github.premkumar4701.dailytool.engine.image.model.InpaintWarningCode
import io.github.premkumar4701.dailytool.engine.image.model.PassportPhotoPreset
import java.util.Locale
import kotlin.math.min
import kotlin.math.roundToInt

internal const val IMAGE_BACKGROUND_UNSUPPORTED_WARNING =
    "image backgrounds are not supported; used solid color"

internal fun kbBudgetMissWarning(
    sizeKb: Double,
    quality: Int,
    maxKb: Int,
    withinTargetBudget: Boolean
): String? = if (withinTargetBudget) {
    null
} else {
    "Output is ${String.format(Locale.US, "%.1f", sizeKb)} KB at Q=$quality, exceeding the $maxKb KB budget."
}

internal fun removeBackgroundWarnings(replacementImageId: String?): List<String> =
    if (replacementImageId.isNullOrBlank()) emptyList() else listOf(IMAGE_BACKGROUND_UNSUPPORTED_WARNING)

internal fun inpaintNotices(hasLargeArea: Boolean): List<SkillNotice> =
    if (hasLargeArea) listOf(SkillNotice.LargeArea) else emptyList()

data class ImageSkillOutput(
    val beforePreviewBitmap: Bitmap,
    val afterBitmap: Bitmap,
    val summary: String,
    override val warnings: List<String> = emptyList(),
    override val notices: List<SkillNotice> = emptyList(),
    val outputWidthPx: Int? = null,
    val outputHeightPx: Int? = null,
    val outputSizeKb: Double? = null,
    val targetMaxKb: Int? = null,
    val withinTargetBudget: Boolean? = null,
    val passportInfo: String? = null,
) : SkillDispatchMetadata

class PassportPhotoSkillExecutor(
    private val context: Context,
    private val imageUri: Uri,
    private val passportSkill: PassportPhotoSkill,
    private val requirePersonDetected: Boolean = false,
    private val onProgress: (label: String, progress: Float?) -> Unit = { _, _ -> },
) : SkillExecutor<SkillExecutionRequest.PassportPhoto, ImageSkillOutput> {

    override suspend fun execute(
        request: SkillExecutionRequest.PassportPhoto
    ): SkillExecutionResult<ImageSkillOutput> {
        val preset = PassportPhotoPreset(
            name = request.preset.displayName,
            aspectWidth = request.aspectRatio.width,
            aspectHeight = request.aspectRatio.height,
            targetWidthPx = request.widthPx,
            targetHeightPx = request.heightPx,
            backgroundColor = Color.parseColor(request.backgroundColorHex),
            maxFileSizeKb = request.maxKb ?: request.preset.maxFileSizeKb ?: 240,
            headHeightRange = request.preset.headHeightRange
        )
        return when (val outcome = passportSkill.execute(context, imageUri, preset, requirePersonDetected, onProgress)) {
            is SkillExecutionResult.Success -> SkillExecutionResult.Success(
                data = ImageSkillOutput(
                    beforePreviewBitmap = outcome.data.beforePreviewBitmap,
                    afterBitmap = outcome.data.afterBitmap,
                    summary = outcome.summary,
                    warnings = outcome.data.warnings.map { it.message },
                    outputWidthPx = outcome.data.outputWidth,
                    outputHeightPx = outcome.data.outputHeight,
                    outputSizeKb = outcome.data.compression.sizeKb,
                    targetMaxKb = preset.maxFileSizeKb,
                    withinTargetBudget = outcome.data.compression.withinTargetBudget,
                    passportInfo = outcome.data.headFractionMessage.replaceFirstChar { it.uppercase() },
                ),
                summary = outcome.summary
            )
            is SkillExecutionResult.PartialFailure -> outcome
            is SkillExecutionResult.Unrecoverable -> outcome
        }
    }
}

class ResizeCompressSkillExecutor(
    private val context: Context,
    private val imageUri: Uri,
    private val segmenterEngine: ImageSegmenterEngine,
    private val onProgress: (label: String, progress: Float?) -> Unit = { _, _ -> },
) : SkillExecutor<SkillExecutionRequest.ResizeCompressPhoto, ImageSkillOutput> {

    override suspend fun execute(
        request: SkillExecutionRequest.ResizeCompressPhoto
    ): SkillExecutionResult<ImageSkillOutput> = try {
        val startNs = System.nanoTime()
        onProgress("Reading photo…", null)
        val decoded = CanvasTransformTool.decodeBitmapWithExif(context, imageUri)
        val before = CanvasTransformTool.createPreviewThumbnail(decoded)

        var bgInfo = "seg=no"
        val source = if (request.backgroundColorHex != null) {
            onProgress("Finding the person", 0.25f)
            val maskResult = segmenterEngine.segmentForegroundMask(decoded)
            onProgress("Replacing background", 0.5f)
            val replaced = CanvasTransformTool.replaceBackground(
                source = decoded,
                alphaMask = maskResult.maskBitmap,
                backgroundColor = Color.parseColor(request.backgroundColorHex)
            )
            decoded.recycle()
            maskResult.maskBitmap.recycle()
            bgInfo = "seg=yes(${request.backgroundColorHex}, fg=${(maskResult.foregroundCoverage * 100).toInt()}%)"
            replaced
        } else {
            decoded
        }

        onProgress("Resizing", 0.7f)
        val outW = request.widthPx ?: source.width
        val outH = request.heightPx ?: source.height
        val ratio = request.aspectRatio
        val transformed = when {
            request.widthPx != null && request.heightPx != null && request.fitMode == FitMode.STRETCH -> {
                Bitmap.createScaledBitmap(source, outW, outH, true)
            }
            request.widthPx != null && request.heightPx != null && request.fitMode == FitMode.PAD -> {
                padAndScale(source, outW, outH, Color.parseColor(request.padColorHex))
            }
            ratio != null -> {
                val crop = CanvasTransformTool.calculateCenterCropRect(source.width, source.height, ratio.width, ratio.height)
                val w = request.widthPx ?: crop.width
                val h = request.heightPx ?: crop.height
                CanvasTransformTool.cropAndScale(source, ratio.width, ratio.height, w, h)
            }
            request.widthPx != null && request.heightPx != null -> {
                CanvasTransformTool.cropAndScale(source, outW, outH, outW, outH)
            }
            else -> source.copy(Bitmap.Config.ARGB_8888, false)
        }
        if (transformed !== source) source.recycle()

        val maxKb = request.maxKb
        val warnings = mutableListOf<String>()
        var measuredSizeKb: Double? = null
        var withinBudget: Boolean? = null
        val summary = if (maxKb != null) {
            onProgress("Compressing", 0.85f)
            val compressed = CanvasTransformTool.compressJpegBinarySearch(transformed, maxKb)
            measuredSizeKb = compressed.sizeKb
            withinBudget = compressed.withinTargetBudget
            kbBudgetMissWarning(
                sizeKb = compressed.sizeKb,
                quality = compressed.quality,
                maxKb = maxKb,
                withinTargetBudget = compressed.withinTargetBudget
            )?.let(warnings::add)
            val ms = (System.nanoTime() - startNs) / 1_000_000L
            "Resize/Compress: ${transformed.width}x${transformed.height} | $bgInfo " +
                "(${String.format(Locale.US, "%.1f", compressed.sizeKb)} KB @ Q=${compressed.quality}, ${compressed.iterations} iters, budget<=${maxKb}KB=${compressed.withinTargetBudget}) in ${ms}ms"
        } else {
            val ms = (System.nanoTime() - startNs) / 1_000_000L
            "Resize: ${transformed.width}x${transformed.height} (${request.fitMode.wireName}) | $bgInfo in ${ms}ms"
        }

        SkillExecutionResult.Success(
            data = ImageSkillOutput(
                beforePreviewBitmap = before,
                afterBitmap = transformed,
                summary = summary,
                warnings = warnings,
                outputWidthPx = transformed.width,
                outputHeightPx = transformed.height,
                outputSizeKb = measuredSizeKb,
                targetMaxKb = maxKb,
                withinTargetBudget = withinBudget,
            ),
            summary = summary
        )
    } catch (e: SegmentationModelUnavailableException) {
        SkillExecutionResult.PartialFailure(
            rollbackState = null,
            reason = e.diagnostic,
            recoveryAction = RecoveryAction.MODEL_PACK_UNAVAILABLE
        )
    } catch (t: Throwable) {
        SkillExecutionResult.Unrecoverable(
            cause = t,
            userMessage = "Resize/Compress failed: ${t.message ?: "unexpected error"}"
        )
    }
}

class RemoveBackgroundSkillExecutor(
    private val context: Context,
    private val imageUri: Uri,
    private val segmenterEngine: ImageSegmenterEngine,
    private val onProgress: (label: String, progress: Float?) -> Unit = { _, _ -> },
) : SkillExecutor<SkillExecutionRequest.RemoveBackground, ImageSkillOutput> {

    override suspend fun execute(
        request: SkillExecutionRequest.RemoveBackground
    ): SkillExecutionResult<ImageSkillOutput> = try {
        val startNs = System.nanoTime()
        onProgress("Reading photo…", null)
        val source = CanvasTransformTool.decodeBitmapWithExif(context, imageUri)
        val before = CanvasTransformTool.createPreviewThumbnail(source)
        onProgress("Finding the person", 0.25f)
        val maskResult = segmenterEngine.segmentForegroundMask(source)
        onProgress("Replacing background", 0.65f)
        val replaced = CanvasTransformTool.replaceBackground(
            source = source,
            alphaMask = maskResult.maskBitmap,
            backgroundColor = Color.parseColor(request.replacementColorHex)
        )
        onProgress("Finishing", 0.9f)
        val after = CanvasTransformTool.createPreviewThumbnail(replaced)
        source.recycle()
        maskResult.maskBitmap.recycle()
        replaced.recycle()
        val ms = (System.nanoTime() - startNs) / 1_000_000L
        val warnings = removeBackgroundWarnings(request.replacementImageId)
        val summary = "Remove BG -> ${request.replacementColorHex} (fg=${(maskResult.foregroundCoverage * 100).toInt()}%) in ${ms}ms"
        SkillExecutionResult.Success(
            data = ImageSkillOutput(
                beforePreviewBitmap = before,
                afterBitmap = after,
                summary = summary,
                warnings = warnings,
                outputWidthPx = after.width,
                outputHeightPx = after.height,
            ),
            summary = summary
        )
    } catch (e: SegmentationModelUnavailableException) {
        SkillExecutionResult.PartialFailure(
            rollbackState = null,
            reason = e.diagnostic,
            recoveryAction = RecoveryAction.MODEL_PACK_UNAVAILABLE
        )
    } catch (t: Throwable) {
        SkillExecutionResult.Unrecoverable(
            cause = t,
            userMessage = "Remove background failed: ${t.message ?: "unexpected error"}"
        )
    }
}

class GarmentRecolorSkillExecutor(
    private val context: Context,
    private val imageUri: Uri,
    private val recolorSkill: GarmentRecolorSkill,
    private val onProgress: (label: String, progress: Float?) -> Unit = { _, _ -> },
) : SkillExecutor<SkillExecutionRequest.RecolorGarment, ImageSkillOutput> {

    override suspend fun execute(
        request: SkillExecutionRequest.RecolorGarment
    ): SkillExecutionResult<ImageSkillOutput> {
        return when (val outcome = recolorSkill.execute(context, imageUri, request.targetColorHex, onProgress = onProgress)) {
            is SkillExecutionResult.Success -> {
                val data = outcome.data
                // Recycle full-res bitmap after creating preview copy for Command Lab UI to save RAM.
                val preview = data.afterPreviewBitmap
                if (!data.afterBitmap.isRecycled && data.afterBitmap !== preview) {
                    data.afterBitmap.recycle()
                }
                SkillExecutionResult.Success(
                    data = ImageSkillOutput(
                        beforePreviewBitmap = data.beforePreviewBitmap,
                        afterBitmap = preview,
                        summary = outcome.summary,
                        warnings = data.warnings.map { it.message },
                        outputWidthPx = data.inputWidth,
                        outputHeightPx = data.inputHeight,
                    ),
                    summary = outcome.summary
                )
            }
            is SkillExecutionResult.PartialFailure -> outcome
            is SkillExecutionResult.Unrecoverable -> outcome
        }
    }
}

class InpaintBlemishSkillExecutor(
    private val context: Context,
    private val imageUri: Uri,
    private val inpaintSkill: InpaintBlemishSkill,
    private val onProgress: (label: String, progress: Float?) -> Unit = { _, _ -> },
) : SkillExecutor<SkillExecutionRequest.InpaintBlemish, ImageSkillOutput> {

    override suspend fun execute(
        request: SkillExecutionRequest.InpaintBlemish
    ): SkillExecutionResult<ImageSkillOutput> {
        val box = InpaintBox(
            x1 = request.boundingBox.x1,
            y1 = request.boundingBox.y1,
            x2 = request.boundingBox.x2,
            y2 = request.boundingBox.y2
        )
        return when (val outcome = inpaintSkill.execute(context, imageUri, box, onProgress = onProgress)) {
            is SkillExecutionResult.Success -> {
                val data = outcome.data
                val preview = data.afterPreviewBitmap
                if (!data.afterBitmap.isRecycled && data.afterBitmap !== preview) {
                    data.afterBitmap.recycle()
                }
                SkillExecutionResult.Success(
                    data = ImageSkillOutput(
                        beforePreviewBitmap = data.beforePreviewBitmap,
                        afterBitmap = preview,
                        summary = outcome.summary,
                        warnings = data.warnings.map { it.message },
                        notices = inpaintNotices(
                            hasLargeArea = data.warnings.any { it.code == InpaintWarningCode.LARGE_AREA }
                        ),
                        outputWidthPx = data.clampedBox.width.takeIf { it > 0 }?.let { data.beforePreviewBitmap.width },
                        outputHeightPx = data.clampedBox.height.takeIf { it > 0 }?.let { data.beforePreviewBitmap.height },
                    ),
                    summary = outcome.summary
                )
            }
            is SkillExecutionResult.PartialFailure -> outcome
            is SkillExecutionResult.Unrecoverable -> outcome
        }
    }
}

private fun padAndScale(source: Bitmap, targetW: Int, targetH: Int, padColor: Int): Bitmap {
    val output = Bitmap.createBitmap(targetW, targetH, Bitmap.Config.ARGB_8888)
    val canvas = Canvas(output)
    canvas.drawColor(padColor)
    val scale = min(targetW.toFloat() / source.width, targetH.toFloat() / source.height)
    val drawW = (source.width * scale).roundToInt().coerceAtLeast(1)
    val drawH = (source.height * scale).roundToInt().coerceAtLeast(1)
    val left = (targetW - drawW) / 2
    val top = (targetH - drawH) / 2
    val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    canvas.drawBitmap(source, Rect(0, 0, source.width, source.height), Rect(left, top, left + drawW, top + drawH), paint)
    return output
}
