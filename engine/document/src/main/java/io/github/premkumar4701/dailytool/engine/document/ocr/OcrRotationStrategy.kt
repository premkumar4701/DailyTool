package io.github.premkumar4701.dailytool.engine.document.ocr

/**
 * Pure-Kotlin orientation scoring and retry strategy (`0 -> 90/180/270`).
 *
 * Keeps the highest-scoring result when initial text yield or confidence is low,
 * and stops early without retrying when the initial orientation is already strong.
 */
object OcrRotationStrategy {
    private val RETRY_DELTAS = intArrayOf(90, 180, 270)
    const val MIN_ALNUM_CHARS_FOR_ACCEPT = 20
    const val MIN_CONFIDENCE_FOR_ACCEPT = 0.60f
    const val MIN_ALNUM_RATIO_FOR_ACCEPT = 0.45

    data class ScoredResult(
        val result: OcrRecognitionResult,
        val layout: OcrLayoutOutput,
        val rotationUsed: Int,
        val score: Double,
        val meanConfidence: Float?,
    )

    fun score(result: OcrRecognitionResult): Double {
        val raw = result.allLines().joinToString(" ") { it.text }.trim()
        if (raw.isEmpty()) return 0.0
        var nonSpace = 0
        var alnum = 0
        for (ch in raw) {
            if (!ch.isWhitespace()) {
                nonSpace++
                if (ch.isLetterOrDigit()) alnum++
            }
        }
        if (nonSpace == 0 || alnum == 0) return 0.0
        val alnumRatio = alnum.toDouble() / nonSpace.toDouble()
        val conf = (result.meanConfidence() ?: 0.75f).toDouble().coerceIn(0.0, 1.0)
        return alnum.toDouble() * (0.5 + 0.5 * alnumRatio) * (0.4 + 0.6 * conf)
    }

    fun shouldRetry(result: OcrRecognitionResult): Boolean {
        val raw = result.allLines().joinToString(" ") { it.text }.trim()
        var nonSpace = 0
        var alnum = 0
        for (ch in raw) {
            if (!ch.isWhitespace()) {
                nonSpace++
                if (ch.isLetterOrDigit()) alnum++
            }
        }
        if (alnum < MIN_ALNUM_CHARS_FOR_ACCEPT) return true
        val ratio = alnum.toDouble() / nonSpace.coerceAtLeast(1).toDouble()
        if (ratio < MIN_ALNUM_RATIO_FOR_ACCEPT) return true
        val conf = result.meanConfidence()
        if (conf != null && conf < MIN_CONFIDENCE_FOR_ACCEPT) return true
        return false
    }

    fun recognizeWithRetry(
        recognizer: OcrRecognizer,
        bitmapHandle: Any,
        baseRotationDegrees: Int = 0,
        pageWidthForLayout: Float = 0f,
        isCancelled: () -> Boolean = { false },
    ): ScoredResult? {
        if (isCancelled()) return null
        val normalizedBase = ((baseRotationDegrees % 360) + 360) % 360
        val firstRaw = recognizer.recognize(bitmapHandle, normalizedBase)
        var bestRaw = firstRaw
        var bestRotation = normalizedBase
        var bestScore = score(firstRaw)

        if (shouldRetry(firstRaw)) {
            for (delta in RETRY_DELTAS) {
                if (isCancelled()) return null
                val rot = (normalizedBase + delta) % 360
                val candidate = recognizer.recognize(bitmapHandle, rot)
                val candidateScore = score(candidate)
                if (candidateScore > bestScore) {
                    bestScore = candidateScore
                    bestRaw = candidate
                    bestRotation = rot
                }
            }
        }

        val layoutWidth = if (bestRotation == 90 || bestRotation == 270) 0f else pageWidthForLayout
        val layout = OcrTextLayout.build(bestRaw, pageWidth = layoutWidth)
        return ScoredResult(
            result = bestRaw,
            layout = layout,
            rotationUsed = bestRotation,
            score = bestScore,
            meanConfidence = bestRaw.meanConfidence(),
        )
    }
}
