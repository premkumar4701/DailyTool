package io.github.premkumar4701.dailytool.engine.image.model

import android.graphics.Bitmap
import io.github.premkumar4701.dailytool.engine.image.CropRect
import io.github.premkumar4701.dailytool.engine.image.inpaint.InpaintBox

/**
 * Warning codes surfaced alongside an inpainting result.
 */
enum class InpaintWarningCode {
    LARGE_AREA,
    TINY_BOX,
    BOX_MOSTLY_OUTSIDE,
    ROI_TRUNCATED
}

/**
 * Structured warning returned with an [InpaintResult].
 */
data class InpaintWarning(
    val code: InpaintWarningCode,
    val message: String
)

/**
 * Per-stage latency telemetry (in milliseconds) for ROI inpainting.
 */
data class InpaintTimings(
    val decodeMs: Long,
    val maskMs: Long,
    val inpaintMs: Long,
    val blendMs: Long,
    val totalMs: Long
)

/**
 * Non-destructive preview-able result produced by inpainting (FR-06).
 */
data class InpaintResult(
    val beforePreviewBitmap: Bitmap,
    val afterPreviewBitmap: Bitmap,
    val afterBitmap: Bitmap,
    val inputWidth: Int,
    val inputHeight: Int,
    val rawBox: InpaintBox,
    val clampedBox: InpaintBox,
    val roiRect: CropRect,
    val radiusUsed: Double,
    val maskedPixelCount: Int,
    val warnings: List<InpaintWarning>,
    val timings: InpaintTimings
)
