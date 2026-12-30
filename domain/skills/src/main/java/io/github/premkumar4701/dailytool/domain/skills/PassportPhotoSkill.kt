package io.github.premkumar4701.dailytool.domain.skills

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import io.github.premkumar4701.dailytool.core.common.RecoveryAction
import io.github.premkumar4701.dailytool.core.common.SkillExecutionResult
import io.github.premkumar4701.dailytool.engine.image.CanvasTransformTool
import io.github.premkumar4701.dailytool.engine.image.ForegroundComponentsResult
import io.github.premkumar4701.dailytool.engine.image.HeadAwareCropper
import io.github.premkumar4701.dailytool.engine.image.ImageSegmenterEngine
import io.github.premkumar4701.dailytool.engine.image.LiteRtImageSegmenter
import io.github.premkumar4701.dailytool.engine.image.SegmentationModelUnavailableException
import io.github.premkumar4701.dailytool.engine.image.model.HeadDetectionResult
import io.github.premkumar4701.dailytool.engine.image.model.PassportPhotoPreset
import io.github.premkumar4701.dailytool.engine.image.model.PassportPhotoResult
import io.github.premkumar4701.dailytool.engine.image.model.PassportStageTimings
import java.io.File
import java.util.Locale

/**
 * Orchestrates the end-to-end Passport Photo pipeline:
 * Decode -> LiteRT Segmentation -> Largest-Component Cleanup -> Head-Aware Crop/Pad
 * -> Canvas Background Replace -> Binary-Search JPEG Compress.
 */
class PassportPhotoSkill(
    private val segmenter: ImageSegmenterEngine
) {

    suspend fun execute(
        context: Context,
        imageUri: Uri,
        preset: PassportPhotoPreset = PassportPhotoPreset.US_PASSPORT,
        requirePersonDetected: Boolean = true,
        onProgress: (label: String, progress: Float?) -> Unit = { _, _ -> },
    ): SkillExecutionResult<PassportPhotoResult> = executeInternal(
        preset = preset,
        requirePersonDetected = requirePersonDetected,
        onProgress = onProgress,
    ) {
        CanvasTransformTool.decodeBitmapWithExif(context, imageUri)
    }

    suspend fun executeFile(
        imageFile: File,
        preset: PassportPhotoPreset = PassportPhotoPreset.US_PASSPORT,
        requirePersonDetected: Boolean = true,
        onProgress: (label: String, progress: Float?) -> Unit = { _, _ -> },
    ): SkillExecutionResult<PassportPhotoResult> = executeInternal(
        preset = preset,
        requirePersonDetected = requirePersonDetected,
        onProgress = onProgress,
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
        onProgress: (label: String, progress: Float?) -> Unit,
        decodeSource: () -> Bitmap
    ): SkillExecutionResult<PassportPhotoResult> {
        var sourceBitmap: Bitmap? = null
        var beforePreview: Bitmap? = null
        var maskBitmap: Bitmap? = null
        var cleanedMaskBitmap: Bitmap? = null
        var bgReplacedBitmap: Bitmap? = null
        var croppedBitmap: Bitmap? = null

        return try {
            val totalStartNs = System.nanoTime()

            onProgress("Reading photo…", null)
            val decodeStartNs = System.nanoTime()
            sourceBitmap = decodeSource()
            val decodeMs = elapsedMs(decodeStartNs)
            val inputWidth = sourceBitmap.width
            val inputHeight = sourceBitmap.height

            beforePreview = CanvasTransformTool.createPreviewThumbnail(sourceBitmap)

            onProgress("Finding the person", 0.2f)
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

            val hasClassMap = maskResult.classConfidences.isNotEmpty() &&
                maskResult.classConfidences.size >= maskResult.maskWidth * maskResult.maskHeight * maskResult.classCount

            val components: ForegroundComponentsResult
            val headDetection: HeadDetectionResult
            val activeMask: Bitmap
            if (hasClassMap) {
                components = HeadAwareCropper.filterLargestForegroundComponent(
                    maskWidth = maskResult.maskWidth,
                    maskHeight = maskResult.maskHeight,
                    classConfidences = maskResult.classConfidences,
                    classCount = maskResult.classCount
                )
                headDetection = HeadAwareCropper.detectHead(
                    maskWidth = maskResult.maskWidth,
                    maskHeight = maskResult.maskHeight,
                    classConfidences = maskResult.classConfidences,
                    keepMask = components.keepMask,
                    classCount = maskResult.classCount
                )
                cleanedMaskBitmap = if (components.removedSpeckPixels > 0) {
                    CanvasTransformTool.applyKeepMaskToAlphaMask(maskBitmap, components.keepMask)
                } else {
                    null
                }
                activeMask = cleanedMaskBitmap ?: maskBitmap
            } else {
                components = ForegroundComponentsResult(
                    keepMask = BooleanArray(0),
                    regionCount = if (maskResult.foregroundCoverage > 0f) 1 else 0,
                    largestArea = 0,
                    secondLargestArea = 0,
                    hasMultiplePeople = false,
                    removedSpeckPixels = 0
                )
                headDetection = HeadDetectionResult(
                    hasFace = false,
                    faceBox = null,
                    headBox = null,
                    faceCenterX = null,
                    faceCenterY = null,
                    faceHeightFraction = 0f,
                    headHeightFraction = 0f,
                    asymmetryScore = 0f,
                    isLikelyNotFrontal = false,
                    hairIncluded = false
                )
                activeMask = maskBitmap
            }

            onProgress("Replacing background", 0.55f)
            val bgReplaceStartNs = System.nanoTime()
            bgReplacedBitmap = CanvasTransformTool.replaceBackground(
                source = sourceBitmap,
                alphaMask = activeMask,
                backgroundColor = preset.backgroundColor
            )
            val bgReplaceMs = elapsedMs(bgReplaceStartNs)

            // Recycle large input and mask buffers eagerly before allocating output/compression buffers.
            sourceBitmap.recycle()
            sourceBitmap = null
            if (cleanedMaskBitmap != null) {
                cleanedMaskBitmap.recycle()
                cleanedMaskBitmap = null
            }
            maskBitmap.recycle()
            maskBitmap = null

            onProgress("Cropping", 0.75f)
            val cropStartNs = System.nanoTime()
            val cropPlan = HeadAwareCropper.computeCropPlan(
                sourceWidth = inputWidth,
                sourceHeight = inputHeight,
                maskWidth = maskResult.maskWidth,
                maskHeight = maskResult.maskHeight,
                targetWidthPx = preset.targetWidthPx,
                targetHeightPx = preset.targetHeightPx,
                headHeightRange = preset.headHeightRange,
                headDetection = headDetection
            )
            val qualityMetrics = CanvasTransformTool.computeQualityMetricsFromBitmap(
                previewBitmap = beforePreview,
                faceBoxInMask = headDetection.faceBox,
                maskWidth = maskResult.maskWidth,
                maskHeight = maskResult.maskHeight
            )
            val warnings = HeadAwareCropper.buildWarnings(
                components = components,
                headDetection = headDetection,
                cropPlan = cropPlan,
                headHeightRange = preset.headHeightRange,
                qualityMetrics = qualityMetrics
            )
            croppedBitmap = CanvasTransformTool.cropAndPadWithPlan(
                source = bgReplacedBitmap,
                plan = cropPlan,
                backgroundColor = preset.backgroundColor
            )
            val cropScaleMs = elapsedMs(cropStartNs)

            bgReplacedBitmap.recycle()
            bgReplacedBitmap = null

            onProgress("Compressing", 0.9f)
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
                compression = compression,
                warnings = warnings,
                measuredHeadFraction = cropPlan.measuredHeadFraction,
                wasPadded = cropPlan.wasPadded,
                scaleFactor = cropPlan.scaleFactor,
                headDetection = headDetection,
                qualityMetrics = qualityMetrics,
                removedSpeckPixels = components.removedSpeckPixels
            )
            beforePreview = null
            croppedBitmap = null

            val budgetNote = if (compression.withinTargetBudget) {
                "<= ${preset.maxFileSizeKb} KB"
            } else {
                "EXCEEDED ${preset.maxFileSizeKb} KB budget (min Q=${compression.quality})"
            }
            val warnNote = if (warnings.isEmpty()) "" else " | warnings=${warnings.size}"
            val summary = "${preset.name}: ${inputWidth}x$inputHeight -> ${preset.targetWidthPx}x${preset.targetHeightPx} " +
                "(${result.headFractionMessage}, ${String.format(Locale.US, "%.1f", compression.sizeKb)} KB @ Q=${compression.quality}, " +
                "${compression.iterations} iters, $budgetNote$warnNote) in ${totalMs}ms"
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
                userMessage = "Passport pipeline failed: ${t.message ?: "unexpected error"}"
            )
        } finally {
            sourceBitmap?.let { if (!it.isRecycled) it.recycle() }
            cleanedMaskBitmap?.let { if (!it.isRecycled) it.recycle() }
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
