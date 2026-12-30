package io.github.premkumar4701.dailytool.feature.studio

/**
 * Throttles rapid task progress emissions to roughly `1000 / minIntervalMs` updates/s
 * while always forwarding the first update, stage-label changes, and completion (`>= 1f`).
 */
class ProgressThrottle(
    private val minIntervalMs: Long = DEFAULT_MIN_INTERVAL_MS,
    private val clockMs: () -> Long = { System.currentTimeMillis() },
) {
    private var lastEmittedAtMs: Long? = null
    private var lastLabel: String? = null

    fun shouldEmit(update: StudioProgressUpdate): Boolean {
        val now = clockMs()
        val prevAt = lastEmittedAtMs
        val isFirst = prevAt == null
        val isStageChange = update.statusLabel != lastLabel
        val isComplete = update.progress != null && update.progress >= 1f
        val elapsedOk = prevAt == null || (now - prevAt) >= minIntervalMs

        return if (isFirst || isStageChange || isComplete || elapsedOk) {
            lastEmittedAtMs = now
            lastLabel = update.statusLabel
            true
        } else {
            false
        }
    }

    fun reset() {
        lastEmittedAtMs = null
        lastLabel = null
    }

    companion object {
        const val DEFAULT_MIN_INTERVAL_MS = 100L
    }
}
