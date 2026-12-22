package io.github.premkumar4701.dailytool.domain.skills

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import io.github.premkumar4701.dailytool.core.common.RecoveryAction
import io.github.premkumar4701.dailytool.core.common.SkillExecutionResult
import io.github.premkumar4701.dailytool.engine.image.CanvasTransformTool
import io.github.premkumar4701.dailytool.engine.image.ImageSegmenterEngine
import io.github.premkumar4701.dailytool.engine.image.LiteRtImageSegmenter
import io.github.premkumar4701.dailytool.engine.image.SegmentationModelUnavailableException
import io.github.premkumar4701.dailytool.engine.image.model.PassportPhotoPreset
import io.github.premkumar4701.dailytool.engine.image.model.PassportPhotoResult
import io.github.premkumar4701.dailytool.engine.image.model.PassportStageTimings
import java.io.File

/**
 * Orchestrates the end-to-end Passport Photo pipeline:
 * Decode -> LiteRT Segmentation -> Canvas Background Replace -> Center Crop/Scale -> Binary-Search JPEG Compress.
 */
class PassportPhotoSkill(
    private val segmenter: ImageSegmenterEngine
) {

    suspend fun execute(
        context: Context,
        imageUri: Uri,
        preset: PassportPhotoPreset = PassportPhotoPreset.US_PASSPORT,
        requirePersonDetected: Boolean = true
    ): SkillExecutionResult<PassportPhotoResult> = executeInternal(
        preset = preset,
        requirePersonDetected = requirePersonDetected
    ) {
        CanvasTransformTool.decodeBitmapWithExif(context, imageUri)
    }

    suspend fun executeFile(
        imageFile: File,
        preset: PassportPhotoPreset = PassportPhotoPreset.US_PASSPORT,
        requirePersonDetected: Boolean = true
    ): SkillExecutionResult<PassportPhotoResult> = executeInternal(
        preset = preset,
        requirePersonDetected = requirePersonDetected
    ) {
        val options = BitmapFactory.Options().apply {
            inPreferredConfig = Bitmap.Config.ARGB_8888
            inMutable = false
        }
        BitmapFactory.decodeFile(imageFile.absolutePath, options)
            ?: error("Unable to decode image file: ${imageFile.absolutePath}")
    }

    private suspend fun executeInternal(
        preset: PassportPhotoPreset,
        requirePersonDetected: Boolean,
        decodeSource: () -> Bitmap
    ): SkillExecutionResult<PassportPhotoResult> {
        var sourceBitmap: Bitmap? = null
        var beforePreview: Bitmap? = null
        var maskBitmap: Bitmap? = null
        var bgReplacedBitmap: Bitmap? = null
        var croppedBitmap: Bitmap? = null

        return try {
            val totalStartNs = System.nanoTime()

            val decodeStartNs = System.nanoTime()
            sourceBitmap = decodeSource()
            val decodeMs = elapsedMs(decodeStartNs)
            val inputWidth = sourceBitmap.width
            val inputHeight = sourceBitmap.height

            beforePreview = CanvasTransformTool.createPreviewThumbnail(sourceBitmap)

            val segmentStartNs = System.nanoTime()
            val maskResult = segmenter.segmentForegroundMask(sourceBitmap)
            val segmentMs = elapsedMs(segmentStartNs)
            maskBitmap = maskResult.maskBitmap

            if (requirePersonDetected && maskResult.foregroundCoverage < MIN_FOREGROUND_COVERAGE) {
                val safeRollback = beforePreview
                beforePreview = null
                return SkillExecutionResult.PartialFailure(
                    rollbackState = safeRollback,
                    reason = "No person detected in photo (foreground coverage ${(maskResult.foregroundCoverage * 100).toInt()}%).",
                    recoveryAction = RecoveryAction.MANUAL_CROP_FALLBACK
                )
            }

            val bgReplaceStartNs = System.nanoTime()
            bgReplacedBitmap = CanvasTransformTool.replaceBackground(
                source = sourceBitmap,
                alphaMask = maskBitmap,
                backgroundColor = preset.backgroundColor
            )
            val bgReplaceMs = elapsedMs(bgReplaceStartNs)

            // Recycle large input and mask buffers eagerly before allocating output/compression buffers.
            sourceBitmap.recycle()
            sourceBitmap = null
            maskBitmap.recycle()
            maskBitmap = null

            val cropStartNs = System.nanoTime()
            croppedBitmap = CanvasTransformTool.cropAndScale(
                source = bgReplacedBitmap,
                aspectWidth = preset.aspectWidth,
                aspectHeight = preset.aspectHeight,
                targetWidthPx = preset.targetWidthPx,
                targetHeightPx = preset.targetHeightPx
            )
            val cropScaleMs = elapsedMs(cropStartNs)

            bgReplacedBitmap.recycle()
            bgReplacedBitmap = null

            val compressStartNs = System.nanoTime()
            val compression = CanvasTransformTool.compressJpegBinarySearch(
                bitmap = croppedBitmap,
                targetMaxKb = preset.maxFileSizeKb
            )
            val compressMs = elapsedMs(compressStartNs)

            val totalMs = elapsedMs(totalStartNs)
            val timings = PassportStageTimings(
                decodeMs = decodeMs,
                segmentMs = segmentMs,
                bgReplaceMs = bgReplaceMs,
                cropScaleMs = cropScaleMs,
                compressMs = compressMs,
                totalMs = totalMs
            )

            val result = PassportPhotoResult(
                beforePreviewBitmap = beforePreview,
                afterBitmap = croppedBitmap,
                inputWidth = inputWidth,
                inputHeight = inputHeight,
                outputWidth = preset.targetWidthPx,
                outputHeight = preset.targetHeightPx,
                foregroundCoverage = maskResult.foregroundCoverage,
                runtimeLabel = LiteRtImageSegmenter.RUNTIME_LABEL,
                modelInitMs = maskResult.modelInitMs,
                modelLoadMs = maskResult.modelLoadMs,
                modelLoadSource = maskResult.modelLoadSource,
                zeroCopyMmap = maskResult.zeroCopyMmap,
                timings = timings,
                compression = compression
            )
            beforePreview = null
            croppedBitmap = null

            val budgetNote = if (compression.withinTargetBudget) {
                "<= ${preset.maxFileSizeKb} KB"
            } else {
                "EXCEEDED ${preset.maxFileSizeKb} KB budget (min Q=${compression.quality})"
            }
            val summary = "${preset.name}: ${inputWidth}x$inputHeight -> ${preset.targetWidthPx}x${preset.targetHeightPx} " +
                "(${String.format("%.1f", compression.sizeKb)} KB @ Q=${compression.quality}, ${compression.iterations} iters, $budgetNote) in ${totalMs}ms"
            SkillExecutionResult.Success(data = result, summary = summary)
        } catch (e: SegmentationModelUnavailableException) {
            val safeRollback = beforePreview
            beforePreview = null
            SkillExecutionResult.PartialFailure(
                rollbackState = safeRollback,
                reason = e.diagnostic,
                recoveryAction = RecoveryAction.MODEL_PACK_UNAVAILABLE
            )
        } catch (t: Throwable) {
            SkillExecutionResult.Unrecoverable(
                cause = t,
                userMessage = "Passport pipeline failed: ${t.message ?: t::class.simpleName}"
            )
        } finally {
            sourceBitmap?.let { if (!it.isRecycled) it.recycle() }
            maskBitmap?.let { if (!it.isRecycled) it.recycle() }
            bgReplacedBitmap?.let { if (!it.isRecycled) it.recycle() }
            beforePreview?.let { if (!it.isRecycled) it.recycle() }
            croppedBitmap?.let { if (!it.isRecycled) it.recycle() }
        }
    }

    private fun elapsedMs(startNs: Long): Long = (System.nanoTime() - startNs) / 1_000_000L

    companion object {
        const val MIN_FOREGROUND_COVERAGE = 0.01f
    }
}
