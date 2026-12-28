package io.github.premkumar4701.dailytool.engine.image.inpaint

import android.graphics.Bitmap
import io.github.premkumar4701.dailytool.engine.image.CanvasTransformTool
import io.github.premkumar4701.dailytool.engine.image.model.InpaintResult
import io.github.premkumar4701.dailytool.engine.image.model.InpaintTimings

/**
 * ROI-only OpenCV TELEA inpainting tool operating on upright (post-EXIF) ARGB_8888 bitmaps.
 *
 * Never mutates [source]; returns a fresh non-destructive output copy where every pixel outside
 * the tight elliptical mask stays bit-identical to [source].
 */
object OpenCvInpaintingTool {

    fun inpaintBitmap(
        source: Bitmap,
        boxInDisplayedSpace: InpaintBox,
        decodeMs: Long = 0L,
        nativeInpaintFn: (IntArray, Int, Int, ByteArray, Int, Double) -> Boolean = OpenCvInpaintNative::inpaint
    ): InpaintResult {
        val totalStartNs = System.nanoTime()
        val w = source.width
        val h = source.height
        val plan = InpaintGeometry.plan(boxInDisplayedSpace, w, h)
        val beforePreview = CanvasTransformTool.createPreviewThumbnail(source)

        if (plan.clamped.isCompletelyOutside || plan.roiRect.width <= 0 || plan.roiRect.height <= 0) {
            val unchanged = source.copy(Bitmap.Config.ARGB_8888, false)
            val afterPreview = CanvasTransformTool.createPreviewThumbnail(unchanged)
            return InpaintResult(
                beforePreviewBitmap = beforePreview,
                afterPreviewBitmap = afterPreview,
                afterBitmap = unchanged,
                inputWidth = w,
                inputHeight = h,
                rawBox = plan.clamped.rawBox,
                clampedBox = plan.clamped.clampedBox,
                roiRect = plan.roiRect,
                radiusUsed = plan.radius,
                maskedPixelCount = 0,
                warnings = plan.warnings,
                timings = InpaintTimings(
                    decodeMs = decodeMs,
                    maskMs = 0L,
                    inpaintMs = 0L,
                    blendMs = 0L,
                    totalMs = decodeMs + elapsedMs(totalStartNs)
                )
            )
        }

        val roi = plan.roiRect
        val maskStartNs = System.nanoTime()
        val mask = InpaintGeometry.buildEllipticalFeatheredMask(roi.width, roi.height, plan.localBox)
        val maskMs = elapsedMs(maskStartNs)

        val origRoi = IntArray(roi.width * roi.height)
        source.getPixels(origRoi, 0, roi.width, roi.left, roi.top, roi.width, roi.height)
        val workRoi = origRoi.copyOf()

        val inpaintStartNs = System.nanoTime()
        val ok = nativeInpaintFn(
            workRoi,
            roi.width,
            roi.height,
            mask.nativeMask,
            OpenCvInpaintNative.METHOD_TELEA,
            plan.radius
        )
        check(ok) { "OpenCV native TELEA inpaint returned false for ROI ${roi.width}x${roi.height}" }
        val inpaintMs = elapsedMs(inpaintStartNs)

        val blendStartNs = System.nanoTime()
        val blended = InpaintGeometry.blendInpaintedRoi(origRoi, workRoi, mask.featherAlpha)
        val output = source.copy(Bitmap.Config.ARGB_8888, true)
        output.setPixels(blended, 0, roi.width, roi.left, roi.top, roi.width, roi.height)
        val blendMs = elapsedMs(blendStartNs)
        val afterPreview = CanvasTransformTool.createPreviewThumbnail(output)

        return InpaintResult(
            beforePreviewBitmap = beforePreview,
            afterPreviewBitmap = afterPreview,
            afterBitmap = output,
            inputWidth = w,
            inputHeight = h,
            rawBox = plan.clamped.rawBox,
            clampedBox = plan.clamped.clampedBox,
            roiRect = roi,
            radiusUsed = plan.radius,
            maskedPixelCount = mask.maskedPixelCount,
            warnings = plan.warnings,
            timings = InpaintTimings(
                decodeMs = decodeMs,
                maskMs = maskMs,
                inpaintMs = inpaintMs,
                blendMs = blendMs,
                totalMs = decodeMs + elapsedMs(totalStartNs)
            )
        )
    }

    private fun elapsedMs(startNs: Long): Long = (System.nanoTime() - startNs) / 1_000_000L
}
