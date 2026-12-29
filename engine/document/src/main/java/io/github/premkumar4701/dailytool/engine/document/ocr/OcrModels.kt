package io.github.premkumar4701.dailytool.engine.document.ocr

import java.io.Closeable
import kotlin.math.max

/**
 * Per-line flags attached to OCR output.
 */
enum class OcrLineFlag {
    /** Line came from OCR rather than digital text; verify important details. */
    OCR_APPROXIMATE,

    /** Line starts with a likely misread rupee marker (`7`, `R`, `F`, `3`) before an amount. */
    AMOUNT_UNCERTAIN,
}

data class OcrRect(
    val left: Float,
    val top: Float,
    val right: Float,
    val bottom: Float,
) {
    val width: Float get() = max(0f, right - left)
    val height: Float get() = max(0f, bottom - top)
    val centerX: Float get() = (left + right) * 0.5f
    val centerY: Float get() = (top + bottom) * 0.5f
}

data class OcrElement(
    val text: String,
    val box: OcrRect,
    val confidence: Float? = null,
)

data class OcrLine(
    val text: String,
    val box: OcrRect,
    val elements: List<OcrElement> = emptyList(),
    val confidence: Float? = null,
)

data class OcrBlock(
    val lines: List<OcrLine>,
    val box: OcrRect,
)

data class OcrRecognitionResult(
    val blocks: List<OcrBlock>,
    val rotationDegrees: Int = 0,
) {
    fun allLines(): List<OcrLine> = blocks.flatMap { it.lines }

    fun meanConfidence(): Float? {
        val vals = ArrayList<Float>()
        for (block in blocks) {
            for (line in block.lines) {
                line.confidence?.let { if (it >= 0f) vals.add(it) }
                for (el in line.elements) {
                    el.confidence?.let { if (it >= 0f) vals.add(it) }
                }
            }
        }
        return if (vals.isEmpty()) null else vals.average().toFloat()
    }
}

data class OcrCleanedLine(
    val text: String,
    val flags: Set<OcrLineFlag>,
) {
    val hasUncertainAmount: Boolean
        get() = OcrLineFlag.AMOUNT_UNCERTAIN in flags
}

data class OcrPageResult(
    val pageNum: Int,
    val text: String,
    val lines: List<OcrCleanedLine>,
    val rotationUsed: Int,
    val score: Double,
    val columnCount: Int,
    val hasUncertainAmount: Boolean,
    val confidence: Float?,
    val elapsedMs: Long = 0L,
)

/**
 * Abstraction over ML Kit OCR so layout, cleanup, rotation retry, and
 * single-bitmap pooling can be unit-tested on the JVM with fakes.
 */
interface OcrRecognizer : Closeable {
    fun recognize(bitmapHandle: Any, rotationDegrees: Int): OcrRecognitionResult
    override fun close()
}

/**
 * Abstraction over PDF page / image OCR consumed by `DocumentIngestor`.
 */
interface PageOcrBridge : Closeable {
    fun ocrPdfPage(
        pageIndex: Int,
        pageNum: Int,
        totalPages: Int,
        isCancelled: () -> Boolean = { false },
    ): OcrPageResult?

    fun ocrImage(
        isCancelled: () -> Boolean = { false },
    ): OcrPageResult?

    override fun close()
}
