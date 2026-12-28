package io.github.premkumar4701.dailytool.engine.image.model

import android.graphics.Bitmap
import kotlin.math.roundToInt

/**
 * Target head height as a fraction of total output photo height (top of hair to chin).
 * Presets without a directly verified official range fall back to [UNVERIFIED_DEFAULT] (50%–69%).
 */
data class HeadHeightRange(
    val minFraction: Float,
    val maxFraction: Float,
    val isVerified: Boolean
) {
    init {
        require(minFraction > 0f && maxFraction <= 1f && minFraction <= maxFraction) {
            "Invalid HeadHeightRange: [$minFraction, $maxFraction]"
        }
    }

    val targetFraction: Float
        get() = (minFraction + maxFraction) / 2f

    companion object {
        val US_VERIFIED = HeadHeightRange(
            minFraction = 0.50f,
            maxFraction = 0.69f,
            isVerified = true
        )

        val UNVERIFIED_DEFAULT = HeadHeightRange(
            minFraction = 0.50f,
            maxFraction = 0.69f,
            isVerified = false
        )
    }
}

/**
 * Pure Kotlin integer pixel box (`[left, right) x [top, bottom)`).
 */
data class PixelBox(
    val left: Int,
    val top: Int,
    val right: Int,
    val bottom: Int
) {
    val width: Int get() = (right - left).coerceAtLeast(0)
    val height: Int get() = (bottom - top).coerceAtLeast(0)
    val centerX: Float get() = (left + right) / 2f
    val centerY: Float get() = (top + bottom) / 2f
    val isEmpty: Boolean get() = width <= 0 || height <= 0
}

/**
 * Warning codes surfaced alongside a passport crop so the UI can guide the user.
 */
enum class PassportWarningCode {
    NO_FACE_FOUND,
    FACE_TOO_SMALL,
    NOT_FRONTAL,
    MULTIPLE_PEOPLE,
    IMAGE_TOO_BLURRY,
    IMAGE_TOO_DARK,
    UPSCALE_EXCEEDS_LIMIT,
    UNVERIFIED_HEAD_RANGE
}

/**
 * Structured warning returned with a [PassportResult].
 * [isApproximate] marks heuristic checks (pose asymmetry, blur, darkness) that are not biometric guarantees.
 */
data class PassportWarning(
    val code: PassportWarningCode,
    val message: String,
    val isApproximate: Boolean = false
)

/**
 * Head and face geometry derived from `HAIR` and `FACE_SKIN` segmentation probabilities.
 * All pixel coordinates are in segmentation mask space (`maskWidth x maskHeight`).
 */
data class HeadDetectionResult(
    val hasFace: Boolean,
    val faceBox: PixelBox?,
    val headBox: PixelBox?,
    val faceCenterX: Float?,
    val faceCenterY: Float?,
    val faceHeightFraction: Float,
    val headHeightFraction: Float,
    val asymmetryScore: Float,
    val isLikelyNotFrontal: Boolean,
    val hairIncluded: Boolean,
    val facePixelCount: Int = 0
)

/**
 * Lightweight image quality metrics computed on the face region (or full image if no face found).
 * These are approximate heuristics, not formal biometric checks.
 */
data class ImageQualityMetrics(
    val meanLuminance: Double,
    val laplacianVariance: Double,
    val isTooDark: Boolean,
    val isTooBlurry: Boolean
)

/**
 * Target output parameters for a deterministic passport photo pipeline.
 */
data class PassportPhotoPreset(
    val name: String,
    val aspectWidth: Int,
    val aspectHeight: Int,
    val targetWidthPx: Int,
    val targetHeightPx: Int,
    val backgroundColor: Int,
    val maxFileSizeKb: Int,
    val headHeightRange: HeadHeightRange = HeadHeightRange.UNVERIFIED_DEFAULT
) {
    companion object {
        val US_PASSPORT = PassportPhotoPreset(
            name = "US Passport (1:1)",
            aspectWidth = 1,
            aspectHeight = 1,
            targetWidthPx = 600,
            targetHeightPx = 600,
            backgroundColor = 0xFFFFFFFF.toInt(),
            maxFileSizeKb = 240,
            headHeightRange = HeadHeightRange.US_VERIFIED
        )
    }
}

/**
 * Per-stage latency telemetry (in milliseconds) for Spike 3 validation.
 */
data class PassportStageTimings(
    val decodeMs: Long,
    val segmentMs: Long,
    val bgReplaceMs: Long,
    val cropScaleMs: Long,
    val compressMs: Long,
    val totalMs: Long
) {
    val meetsSpikeLatencyBudget: Boolean
        get() = totalMs < SPIKE_3_LATENCY_BUDGET_MS

    companion object {
        const val SPIKE_3_LATENCY_BUDGET_MS = 2_000L
    }
}

/**
 * Output of the bounded binary-search JPEG compression loop.
 */
data class JpegCompressionResult(
    val bytes: ByteArray,
    val quality: Int,
    val iterations: Int,
    val withinTargetBudget: Boolean
) {
    val sizeKb: Double
        get() = bytes.size / 1024.0
}

/**
 * End-to-end result produced by [io.github.premkumar4701.dailytool.domain.skills.PassportPhotoSkill].
 */
data class PassportPhotoResult(
    val beforePreviewBitmap: Bitmap,
    val afterBitmap: Bitmap,
    val inputWidth: Int,
    val inputHeight: Int,
    val outputWidth: Int,
    val outputHeight: Int,
    val foregroundCoverage: Float,
    val runtimeLabel: String,
    val modelInitMs: Long,
    val modelLoadMs: Long = 0L,
    val modelLoadSource: String = "",
    val zeroCopyMmap: Boolean = false,
    val timings: PassportStageTimings,
    val compression: JpegCompressionResult,
    val warnings: List<PassportWarning> = emptyList(),
    val measuredHeadFraction: Float = 0f,
    val wasPadded: Boolean = false,
    val scaleFactor: Float = 1f,
    val headDetection: HeadDetectionResult? = null,
    val qualityMetrics: ImageQualityMetrics? = null,
    val removedSpeckPixels: Int = 0
) {
    /** Alias matching UI consumers expecting `result.image`. */
    val image: Bitmap
        get() = afterBitmap

    val inputMegapixels: Double
        get() = (inputWidth.toLong() * inputHeight.toLong()) / 1_000_000.0

    /** Human-readable head fraction sentence for UI display, e.g. `"head is 58% of the photo"`. */
    val headFractionMessage: String
        get() = formatHeadFractionMessage(measuredHeadFraction)

    companion object {
        fun formatHeadFractionMessage(fraction: Float): String =
            if (fraction > 0f) {
                "head is ${(fraction * 100f).roundToInt()}% of the photo"
            } else {
                "head not detected"
            }
    }
}

typealias PassportResult = PassportPhotoResult
