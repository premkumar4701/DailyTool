package io.github.premkumar4701.dailytool.engine.image.model

import android.graphics.Bitmap

/**
 * Warning codes surfaced alongside a garment recolor preview so the UI stays honest about
 * model limitations and mask quality.
 */
enum class GarmentWarningCode {
    NO_CLOTHES_FOUND,
    TINY_CLOTHES_AREA,
    LOW_MASK_CONFIDENCE,
    ALL_VISIBLE_CLOTHING_RECOLORED
}

/**
 * Structured warning returned with a [GarmentRecolorResult].
 */
data class GarmentWarning(
    val code: GarmentWarningCode,
    val message: String
)

/**
 * Per-stage latency telemetry (in milliseconds) for garment recoloring.
 */
data class GarmentRecolorTimings(
    val decodeMs: Long,
    val segmentMs: Long,
    val maskMs: Long,
    val recolorMs: Long,
    val totalMs: Long
)

/**
 * Non-destructive preview-able result produced by garment recoloring (FR-06).
 * Original input files are never modified.
 */
data class GarmentRecolorResult(
    val beforePreviewBitmap: Bitmap,
    val afterPreviewBitmap: Bitmap,
    val afterBitmap: Bitmap,
    val targetColorHex: String,
    val inputWidth: Int,
    val inputHeight: Int,
    val clothesCoverage: Float,
    val meanConfidence: Float,
    val keptRegionCount: Int,
    val removedSpeckPixels: Int,
    val stripHeightPx: Int,
    val warnings: List<GarmentWarning>,
    val timings: GarmentRecolorTimings,
    val modelInitMs: Long = 0L,
    val modelLoadMs: Long = 0L,
    val modelLoadSource: String = "",
    val zeroCopyMmap: Boolean = false
) {
    val inputMegapixels: Double
        get() = (inputWidth.toLong() * inputHeight.toLong()) / 1_000_000.0
}
