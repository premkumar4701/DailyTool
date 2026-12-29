package io.github.premkumar4701.dailytool.engine.document.ocr

import android.graphics.Bitmap
import android.graphics.Rect
import com.google.android.gms.tasks.Tasks
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.TextRecognizer
import com.google.mlkit.vision.text.latin.TextRecognizerOptions

/**
 * Bundled ML Kit Latin [OcrRecognizer].
 *
 * Uses `InputImage.fromBitmap(bitmap, rotationDegrees)` so 90/180/270 retries
 * rotate virtually inside ML Kit without allocating a second rotated Bitmap.
 */
class MlKitOcrRecognizer(
    private val recognizer: TextRecognizer = TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS),
) : OcrRecognizer {

    override fun recognize(bitmapHandle: Any, rotationDegrees: Int): OcrRecognitionResult {
        val bitmap = bitmapHandle as Bitmap
        val image = InputImage.fromBitmap(bitmap, ((rotationDegrees % 360) + 360) % 360)
        val visionText = Tasks.await(recognizer.process(image))

        val blocks = visionText.textBlocks.map { block ->
            val lines = block.lines.map { line ->
                val elements = line.elements.map { el ->
                    OcrElement(
                        text = el.text,
                        box = el.boundingBox.toOcrRect(),
                        confidence = el.confidence.takeIf { it >= 0f },
                    )
                }
                OcrLine(
                    text = line.text,
                    box = line.boundingBox.toOcrRect(),
                    elements = elements,
                    confidence = line.confidence.takeIf { it >= 0f },
                )
            }
            OcrBlock(
                lines = lines,
                box = block.boundingBox.toOcrRect(),
            )
        }
        return OcrRecognitionResult(blocks = blocks, rotationDegrees = rotationDegrees)
    }

    override fun close() {
        try {
            recognizer.close()
        } catch (_: Throwable) {
            // Best effort.
        }
    }

    private fun Rect?.toOcrRect(): OcrRect =
        if (this == null) OcrRect(0f, 0f, 0f, 0f)
        else OcrRect(left.toFloat(), top.toFloat(), right.toFloat(), bottom.toFloat())
}
