package io.github.premkumar4701.dailytool.domain.skills

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import io.github.premkumar4701.dailytool.core.common.RecoveryAction
import io.github.premkumar4701.dailytool.core.common.SkillExecutionResult
import io.github.premkumar4701.dailytool.engine.image.CanvasTransformTool
import io.github.premkumar4701.dailytool.engine.image.ClothesMaskResult
import io.github.premkumar4701.dailytool.engine.image.GarmentRecolorEngine
import io.github.premkumar4701.dailytool.engine.image.ImageSegmenterEngine
import io.github.premkumar4701.dailytool.engine.image.SegmentationModelUnavailableException
import io.github.premkumar4701.dailytool.engine.image.model.GarmentRecolorResult
import io.github.premkumar4701.dailytool.engine.image.model.GarmentRecolorTimings
import io.github.premkumar4701.dailytool.engine.image.model.GarmentWarning
import io.github.premkumar4701.dailytool.engine.image.model.GarmentWarningCode
import java.io.File
import java.util.Locale
import kotlin.math.min

/**
 * Non-destructive garment recoloring skill (FR-06):
 * Decode -> LiteRT Segmentation -> Clothes Mask Extraction (largest region(s), skin/hair/bg excluded,
 * feathered edge) -> Strip-Based Oklab Recolor (bounded memory) -> Preview-able Result.
 *
 * Allocates at most 1 extra full-size bitmap (`output`) plus a small reusable row strip buffer
 * (`width * stripHeight * 4` bytes, ~1.5 MB at 12 MP).
 */
class GarmentRecolorSkill(
    private val segmenter: ImageSegmenterEngine
) {

    suspend fun execute(
        context: Context,
        imageUri: Uri,
        targetColorHex: String,
        stripHeightPx: Int = GarmentRecolorEngine.DEFAULT_STRIP_HEIGHT,
        onProgress: (label: String, progress: Float?) -> Unit = { _, _ -> },
    ): SkillExecutionResult<GarmentRecolorResult> = executeInternal(
        targetColorHex = targetColorHex,
        stripHeightPx = stripHeightPx,
        onProgress = onProgress,
    ) {
        CanvasTransformTool.decodeBitmapWithExif(context, imageUri)
    }

    suspend fun executeFile(
        imageFile: File,
        targetColorHex: String,
        stripHeightPx: Int = GarmentRecolorEngine.DEFAULT_STRIP_HEIGHT,
        onProgress: (label: String, progress: Float?) -> Unit = { _, _ -> },
    ): SkillExecutionResult<GarmentRecolorResult> = executeInternal(
        targetColorHex = targetColorHex,
        stripHeightPx = stripHeightPx,
        onProgress = onProgress,
    ) {
        val options = BitmapFactory.Options().apply {
            inPreferredConfig = Bitmap.Config.ARGB_8888
            inMutable = false
        }
        BitmapFactory.decodeFile(imageFile.absolutePath, options)
            ?: error("Unable to decode image file: ${imageFile.absolutePath}")
    }

    /**
     * Variant that reuses an already-decoded [source] bitmap (never mutates or recycles [source])
     * and an optional precomputed segmentation result, useful for batch color comparisons on the
     * same photo without paying repeated decode/segmentation overhead.
     */
    suspend fun executeBitmap(
        source: Bitmap,
        targetColorHex: String,
        stripHeightPx: Int = GarmentRecolorEngine.DEFAULT_STRIP_HEIGHT,
        cachedMask: CachedClothesMask? = null,
        decodeMs: Long = 0L,
        segmentMs: Long = 0L,
        onProgress: (label: String, progress: Float?) -> Unit = { _, _ -> },
    ): SkillExecutionResult<GarmentRecolorResult> = try {
        val totalStartNs = System.nanoTime()
        val targetArgb = GarmentRecolorEngine.parseHexColor(targetColorHex)
        val inputWidth = source.width
        val inputHeight = source.height
        val beforePreview = CanvasTransformTool.createPreviewThumbnail(source)

        val effectiveMask: CachedClothesMask
        val actualSegmentMs: Long
        val maskMs: Long
        if (cachedMask != null) {
            effectiveMask = cachedMask
            actualSegmentMs = segmentMs
            maskMs = 0L
        } else {
            onProgress("Finding clothes", 0.2f)
            val segStartNs = System.nanoTime()
            val segResult = segmenter.segmentForegroundMask(source)
            actualSegmentMs = elapsedMs(segStartNs)
            val maskStartNs = System.nanoTime()
            val clothesMask = if (segResult.classConfidences.isNotEmpty() &&
                segResult.classConfidences.size >= segResult.maskWidth * segResult.maskHeight * segResult.classCount
            ) {
                GarmentRecolorEngine.buildClothesMask(
                    maskWidth = segResult.maskWidth,
                    maskHeight = segResult.maskHeight,
                    classConfidences = segResult.classConfidences,
                    classCount = segResult.classCount
                )
            } else {
                emptyClothesMask(segResult.maskWidth, segResult.maskHeight)
            }
            maskMs = elapsedMs(maskStartNs)
            segResult.maskBitmap.recycle()
            effectiveMask = CachedClothesMask(
                mask = clothesMask,
                modelInitMs = segResult.modelInitMs,
                modelLoadMs = segResult.modelLoadMs,
                modelLoadSource = segResult.modelLoadSource,
                zeroCopyMmap = segResult.zeroCopyMmap
            )
        }

        val warnings = GarmentRecolorEngine.buildWarnings(effectiveMask.mask)
        onProgress("Recoloring garment", 0.55f)
        val recolorStartNs = System.nanoTime()
        val output = if (effectiveMask.mask.hasClothes) {
            renderRecoloredBitmapInStrips(
                source = source,
                mask = effectiveMask.mask,
                targetArgb = targetArgb,
                stripHeightPx = stripHeightPx,
                onProgress = onProgress,
            )
        } else {
            // FR-06: always return a preview-able copy, never overwrite original.
            source.copy(Bitmap.Config.ARGB_8888, false)
        }
        val recolorMs = elapsedMs(recolorStartNs)
        val afterPreview = CanvasTransformTool.createPreviewThumbnail(output)
        val totalMs = decodeMs + actualSegmentMs + maskMs + recolorMs

        val result = GarmentRecolorResult(
            beforePreviewBitmap = beforePreview,
            afterPreviewBitmap = afterPreview,
            afterBitmap = output,
            targetColorHex = targetColorHex.uppercase(Locale.US),
            inputWidth = inputWidth,
            inputHeight = inputHeight,
            clothesCoverage = effectiveMask.mask.coverageFraction,
            meanConfidence = effectiveMask.mask.meanConfidence,
            keptRegionCount = effectiveMask.mask.keptRegionCount,
            removedSpeckPixels = effectiveMask.mask.removedSpeckPixels,
            stripHeightPx = stripHeightPx.coerceAtLeast(1),
            warnings = warnings,
            timings = GarmentRecolorTimings(
                decodeMs = decodeMs,
                segmentMs = actualSegmentMs,
                maskMs = maskMs,
                recolorMs = recolorMs,
                totalMs = if (cachedMask != null) totalMs else elapsedMs(totalStartNs) + decodeMs
            ),
            modelInitMs = effectiveMask.modelInitMs,
            modelLoadMs = effectiveMask.modelLoadMs,
            modelLoadSource = effectiveMask.modelLoadSource,
            zeroCopyMmap = effectiveMask.zeroCopyMmap
        )

        val summary = if (effectiveMask.mask.hasClothes) {
            "Recolor -> ${result.targetColorHex}: ${inputWidth}x$inputHeight " +
                "(clothes=${(result.clothesCoverage * 100f).toInt()}%, conf=${(result.meanConfidence * 100f).toInt()}%, " +
                "regions=${result.keptRegionCount}, warnings=${warnings.size}) in ${result.timings.totalMs}ms"
        } else {
            "Recolor -> ${result.targetColorHex}: no clothes found (original preview preserved) in ${result.timings.totalMs}ms"
        }
        SkillExecutionResult.Success(data = result, summary = summary)
    } catch (e: SegmentationModelUnavailableException) {
        SkillExecutionResult.PartialFailure(
            rollbackState = null,
            reason = e.diagnostic,
            recoveryAction = RecoveryAction.MODEL_PACK_UNAVAILABLE
        )
    } catch (t: Throwable) {
        SkillExecutionResult.Unrecoverable(
            cause = t,
            userMessage = "Garment recolor failed: ${t.message ?: "unexpected error"}"
        )
    }

    private suspend fun executeInternal(
        targetColorHex: String,
        stripHeightPx: Int,
        onProgress: (label: String, progress: Float?) -> Unit,
        decodeSource: () -> Bitmap
    ): SkillExecutionResult<GarmentRecolorResult> {
        var source: Bitmap? = null
        return try {
            onProgress("Reading photo…", null)
            val decodeStartNs = System.nanoTime()
            source = decodeSource()
            val decodeMs = elapsedMs(decodeStartNs)
            executeBitmap(
                source = source,
                targetColorHex = targetColorHex,
                stripHeightPx = stripHeightPx,
                decodeMs = decodeMs,
                onProgress = onProgress,
            )
        } catch (t: Throwable) {
            SkillExecutionResult.Unrecoverable(
                cause = t,
                userMessage = "Garment recolor failed: ${t.message ?: "unexpected error"}"
            )
        } finally {
            source?.let { if (!it.isRecycled) it.recycle() }
        }
    }

    private fun renderRecoloredBitmapInStrips(
        source: Bitmap,
        mask: ClothesMaskResult,
        targetArgb: Int,
        stripHeightPx: Int,
        onProgress: (label: String, progress: Float?) -> Unit,
    ): Bitmap {
        val w = source.width
        val h = source.height
        val stripH = stripHeightPx.coerceIn(1, h)
        val stripBuffer = IntArray(w * stripH)

        // Pass 1: measure mean garment Oklab lightness using a strided strip scan (zero extra full buffer).
        val stride = if (w.toLong() * h.toLong() > 2_000_000L) 4 else 1
        var sumL = 0.0
        var sumW = 0.0
        var y = 0
        while (y < h) {
            val rows = min(stripH, h - y)
            source.getPixels(stripBuffer, 0, w, 0, y, w, rows)
            val (sl, sw) = GarmentRecolorEngine.accumulateGarmentLightnessStrip(
                stripPixels = stripBuffer,
                width = w,
                startY = y,
                stripHeight = rows,
                sourceHeight = h,
                mask = mask.featheredMask,
                maskWidth = mask.width,
                maskHeight = mask.height,
                stride = stride
            )
            sumL += sl
            sumW += sw
            y += rows
        }
        val meanGarmentL = if (sumW > 0.0) (sumL / sumW).toFloat() else 0.5f

        // Pass 2: recolor each strip with mean-anchored lightness shift keeping local fabric contrast.
        val output = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        y = 0
        while (y < h) {
            val rows = min(stripH, h - y)
            source.getPixels(stripBuffer, 0, w, 0, y, w, rows)
            GarmentRecolorEngine.recolorStripInPlace(
                stripPixels = stripBuffer,
                width = w,
                startY = y,
                stripHeight = rows,
                sourceHeight = h,
                mask = mask.featheredMask,
                maskWidth = mask.width,
                maskHeight = mask.height,
                targetColorArgb = targetArgb,
                meanGarmentL = meanGarmentL
            )
            output.setPixels(stripBuffer, 0, w, 0, y, w, rows)
            y += rows
            val frac = 0.55f + 0.4f * (y.toFloat() / h.toFloat()).coerceIn(0f, 1f)
            onProgress("Recoloring garment", frac)
        }
        return output
    }

    private fun emptyClothesMask(w: Int, h: Int) = ClothesMaskResult(
        featheredMask = FloatArray(w * h),
        width = w,
        height = h,
        clothesPixelCount = 0,
        coverageFraction = 0f,
        meanConfidence = 0f,
        keptRegionCount = 0,
        rawRegionCount = 0,
        removedSpeckPixels = 0,
        hasClothes = false
    )

    data class CachedClothesMask(
        val mask: ClothesMaskResult,
        val modelInitMs: Long = 0L,
        val modelLoadMs: Long = 0L,
        val modelLoadSource: String = "",
        val zeroCopyMmap: Boolean = false
    )

    private fun elapsedMs(startNs: Long): Long = (System.nanoTime() - startNs) / 1_000_000L
}
