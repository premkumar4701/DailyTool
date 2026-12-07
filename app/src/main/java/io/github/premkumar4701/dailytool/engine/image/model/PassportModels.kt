package io.github.premkumar4701.dailytool.engine.image.model

import android.graphics.Bitmap

/**
 * Hardware delegate options for MediaPipe image segmentation.
 */
enum class SegmentationDelegate(val label: String) {
    CPU("CPU (Baseline)"),
    GPU("GPU Delegate")
}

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
    val maxFileSizeKb: Int
) {
    companion object {
        val US_PASSPORT = PassportPhotoPreset(
            name = "US Passport (1:1)",
            aspectWidth = 1,
            aspectHeight = 1,
            targetWidthPx = 600,
            targetHeightPx = 600,
            backgroundColor = 0xFFFFFFFF.toInt(),
            maxFileSizeKb = 240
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
    val delegateUsed: SegmentationDelegate,
    val modelInitMs: Long,
    val timings: PassportStageTimings,
    val compression: JpegCompressionResult
) {
    val inputMegapixels: Double
        get() = (inputWidth.toLong() * inputHeight.toLong()) / 1_000_000.0
}
