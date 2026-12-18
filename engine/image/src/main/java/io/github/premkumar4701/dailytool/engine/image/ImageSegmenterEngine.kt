package io.github.premkumar4701.dailytool.engine.image

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.tensorflow.lite.DataType
import org.tensorflow.lite.Interpreter
import java.io.Closeable
import java.io.FileInputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.FloatBuffer
import java.nio.channels.FileChannel
import kotlin.math.exp
import kotlin.math.max
import kotlin.math.roundToInt

/**
 * Semantic class indices emitted by `selfie_multiclass_256x256.tflite`.
 */
enum class SegmentationClass(val index: Int) {
    BACKGROUND(0),
    HAIR(1),
    BODY_SKIN(2),
    FACE_SKIN(3),
    CLOTHES(4),
    OTHERS(5)
}

/**
 * Layout geometry of the active image content inside the square `256x256` letterboxed model tensor.
 */
data class LetterboxSpec(
    val contentWidth: Int,
    val contentHeight: Int,
    val padX: Int,
    val padY: Int
)

/**
 * Output of person/foreground segmentation: feathered foreground alpha mask plus per-class softmax
 * confidences (`[maskHeight * maskWidth * classCount]`) for downstream tasks such as head-aware crop.
 */
data class SegmentationMaskResult(
    val maskBitmap: Bitmap,
    val foregroundCoverage: Float,
    val modelInitMs: Long,
    val maskWidth: Int = maskBitmap.width,
    val maskHeight: Int = maskBitmap.height,
    val classCount: Int = AlphaMaskBuilder.MODEL_NUM_CLASSES,
    val classConfidences: FloatArray = FloatArray(0)
) {
    /**
     * Returns the softmax probability `[0f..1f]` for [segmentationClass] at `(x, y)` in mask space.
     */
    fun confidenceAt(x: Int, y: Int, segmentationClass: SegmentationClass): Float {
        if (classConfidences.isEmpty() ||
            x !in 0 until maskWidth ||
            y !in 0 until maskHeight ||
            segmentationClass.index !in 0 until classCount
        ) {
            return 0f
        }
        return classConfidences[(y * maskWidth + x) * classCount + segmentationClass.index]
    }

    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is SegmentationMaskResult) return false
        return maskBitmap == other.maskBitmap &&
            foregroundCoverage == other.foregroundCoverage &&
            modelInitMs == other.modelInitMs &&
            maskWidth == other.maskWidth &&
            maskHeight == other.maskHeight &&
            classCount == other.classCount &&
            classConfidences.contentEquals(other.classConfidences)
    }

    override fun hashCode(): Int {
        var result = maskBitmap.hashCode()
        result = 31 * result + foregroundCoverage.hashCode()
        result = 31 * result + modelInitMs.hashCode()
        result = 31 * result + maskWidth
        result = 31 * result + maskHeight
        result = 31 * result + classCount
        result = 31 * result + classConfidences.contentHashCode()
        return result
    }
}

/**
 * Abstraction for loading a `.tflite` segmentation model buffer (e.g., APK asset or PAD pack file).
 */
interface SegmentationModelLoader {
    fun loadModelBuffer(): ByteBuffer
}

/**
 * Loads a `.tflite` model from APK assets using zero-copy `FileChannel.map` (falling back to stream read).
 */
class AssetSegmentationModelLoader(
    context: Context,
    private val assetPath: String = LiteRtImageSegmenter.DEFAULT_MODEL_ASSET_PATH
) : SegmentationModelLoader {

    private val appContext = context.applicationContext

    override fun loadModelBuffer(): ByteBuffer {
        val assetManager = appContext.assets
        return runCatching {
            assetManager.openFd(assetPath).use { afd ->
                FileInputStream(afd.fileDescriptor).channel.map(
                    FileChannel.MapMode.READ_ONLY,
                    afd.startOffset,
                    afd.declaredLength
                )
            }
        }.getOrElse {
            val bytes = assetManager.open(assetPath).use { it.readBytes() }
            ByteBuffer.allocateDirect(bytes.size)
                .order(ByteOrder.nativeOrder())
                .apply {
                    put(bytes)
                    rewind()
                }
        }
    }
}

/**
 * Pure JVM-testable tensor preprocessing, letterbox geometry, softmax postprocessing,
 * and alpha-mask conversion helpers for `selfie_multiclass_256x256.tflite`.
 */
object AlphaMaskBuilder {

    const val MODEL_INPUT_WIDTH = 256
    const val MODEL_INPUT_HEIGHT = 256
    const val MODEL_PIXEL_COUNT = MODEL_INPUT_WIDTH * MODEL_INPUT_HEIGHT
    const val MODEL_NUM_CLASSES = 6
    private const val NORM_MEAN = 127.5f
    private const val NORM_STD = 127.5f

    /**
     * Computes aspect-preserving target dimensions and centered padding inside `MODEL_INPUT_WIDTH x MODEL_INPUT_HEIGHT`.
     */
    fun computeLetterboxSpec(
        sourceWidth: Int,
        sourceHeight: Int,
        targetWidth: Int = MODEL_INPUT_WIDTH,
        targetHeight: Int = MODEL_INPUT_HEIGHT
    ): LetterboxSpec {
        require(sourceWidth > 0 && sourceHeight > 0) {
            "Source dimensions must be positive: ${sourceWidth}x$sourceHeight"
        }
        val scale = minOf(
            targetWidth.toFloat() / sourceWidth.toFloat(),
            targetHeight.toFloat() / sourceHeight.toFloat()
        )
        val contentW = (sourceWidth * scale).roundToInt().coerceIn(1, targetWidth)
        val contentH = (sourceHeight * scale).roundToInt().coerceIn(1, targetHeight)
        val padX = (targetWidth - contentW) / 2
        val padY = (targetHeight - contentH) / 2
        return LetterboxSpec(
            contentWidth = contentW,
            contentHeight = contentH,
            padX = padX,
            padY = padY
        )
    }

    /**
     * Converts ARGB_8888 pixels into NHWC RGB float32 normalized to `[-1f, 1f]`
     * matching the model metadata (`mean = 127.5`, `std = 127.5`).
     */
    fun argbPixelsToNormalizedRgb(
        argbPixels: IntArray,
        dstRgb: FloatArray
    ) {
        require(dstRgb.size >= argbPixels.size * 3) {
            "dstRgb buffer too small: ${dstRgb.size} < ${argbPixels.size * 3}"
        }
        for (i in argbPixels.indices) {
            val argb = argbPixels[i]
            val base = i * 3
            dstRgb[base] = (((argb ushr 16) and 0xFF) - NORM_MEAN) / NORM_STD
            dstRgb[base + 1] = (((argb ushr 8) and 0xFF) - NORM_MEAN) / NORM_STD
            dstRgb[base + 2] = ((argb and 0xFF) - NORM_MEAN) / NORM_STD
        }
    }

    /**
     * Applies per-pixel softmax over the 6-class raw logit output `[1, 256, 256, 6]`
     * and writes normalized probabilities `[0f..1f]` into [dstProbabilities].
     */
    fun logitsToClassConfidences(
        logits: FloatArray,
        pixelCount: Int,
        classCount: Int = MODEL_NUM_CLASSES,
        dstProbabilities: FloatArray
    ) {
        require(classCount >= 1) { "classCount must be >= 1" }
        val expected = pixelCount * classCount
        require(logits.size >= expected) {
            "logits length ${logits.size} < expected $expected"
        }
        require(dstProbabilities.size >= expected) {
            "dstProbabilities length ${dstProbabilities.size} < expected $expected"
        }

        for (p in 0 until pixelCount) {
            val base = p * classCount
            var maxLogit = logits[base]
            for (c in 1 until classCount) {
                val v = logits[base + c]
                if (v > maxLogit) maxLogit = v
            }
            var sumExp = 0.0
            for (c in 0 until classCount) {
                val e = exp((logits[base + c] - maxLogit).toDouble())
                dstProbabilities[base + c] = e.toFloat()
                sumExp += e
            }
            if (sumExp > 0.0) {
                val invSum = (1.0 / sumExp).toFloat()
                for (c in 0 until classCount) {
                    dstProbabilities[base + c] *= invSum
                }
            } else {
                dstProbabilities[base] = 1f
                for (c in 1 until classCount) {
                    dstProbabilities[base + c] = 0f
                }
            }
        }
    }

    /**
     * Un-letterboxes the `[padX .. padX + contentWidth, padY .. padY + contentHeight]` crop from
     * [fullProbabilities] (`tensorWidth x tensorHeight x classCount`) into a compact per-class
     * array and fills [dstBackgroundProb] with class-0 background probabilities.
     */
    fun extractContentClassConfidences(
        fullProbabilities: FloatArray,
        spec: LetterboxSpec,
        tensorWidth: Int = MODEL_INPUT_WIDTH,
        tensorHeight: Int = MODEL_INPUT_HEIGHT,
        classCount: Int = MODEL_NUM_CLASSES,
        dstBackgroundProb: FloatArray
    ): FloatArray {
        val contentPixels = spec.contentWidth * spec.contentHeight
        require(dstBackgroundProb.size >= contentPixels) {
            "dstBackgroundProb length ${dstBackgroundProb.size} < $contentPixels"
        }
        require(fullProbabilities.size >= tensorWidth * tensorHeight * classCount) {
            "fullProbabilities length ${fullProbabilities.size} too small"
        }
        val contentProbs = FloatArray(contentPixels * classCount)
        var dstIdx = 0
        for (y in 0 until spec.contentHeight) {
            val srcRowBase = ((y + spec.padY) * tensorWidth + spec.padX) * classCount
            val rowLen = spec.contentWidth * classCount
            System.arraycopy(fullProbabilities, srcRowBase, contentProbs, dstIdx * classCount, rowLen)
            for (x in 0 until spec.contentWidth) {
                dstBackgroundProb[dstIdx] = fullProbabilities[srcRowBase + x * classCount]
                dstIdx++
            }
        }
        return contentProbs
    }

    /**
     * Applies per-pixel softmax and returns only class-0 background probabilities `[0f..1f]`.
     */
    fun extractBackgroundConfidenceFromLogits(
        logits: FloatArray,
        pixelCount: Int,
        classCount: Int = MODEL_NUM_CLASSES,
        dstBackgroundProb: FloatArray
    ) {
        require(dstBackgroundProb.size >= pixelCount) {
            "dstBackgroundProb length ${dstBackgroundProb.size} < $pixelCount"
        }
        val allProbs = FloatArray(pixelCount * classCount)
        logitsToClassConfidences(
            logits = logits,
            pixelCount = pixelCount,
            classCount = classCount,
            dstProbabilities = allProbs
        )
        for (p in 0 until pixelCount) {
            dstBackgroundProb[p] = allProbs[p * classCount]
        }
    }

    /**
     * Converts class-0 (background) confidence floats `[0f..1f]` into ARGB_8888 pixels
     * whose alpha channel represents foreground opacity (`0xAA000000`) and reports foreground coverage.
     *
     * Using confidence probabilities instead of hard category indices preserves soft feathering on
     * hair and shoulder edges.
     */
    fun buildForegroundAlphaPixels(
        backgroundConfidence: FloatBuffer,
        pixelCount: Int
    ): Pair<IntArray, Float> {
        val pixels = IntArray(pixelCount)
        var foregroundPixels = 0
        for (i in 0 until pixelCount) {
            val bgProb = backgroundConfidence.get(i).coerceIn(0f, 1f)
            val fgProb = 1f - bgProb
            // Gentle contrast ramp trims low-confidence background halo while keeping edge feathering.
            val feathered = when {
                fgProb <= 0.15f -> 0f
                fgProb >= 0.85f -> 1f
                else -> (fgProb - 0.15f) / 0.70f
            }
            val alpha = (feathered * 255f).roundToInt().coerceIn(0, 255)
            if (alpha >= 128) {
                foregroundPixels++
            }
            pixels[i] = alpha shl 24
        }
        val coverage = if (pixelCount > 0) foregroundPixels.toFloat() / pixelCount else 0f
        return pixels to coverage
    }
}

/**
 * Abstraction for on-device person/foreground segmentation.
 */
interface ImageSegmenterEngine : Closeable {
    suspend fun segmentForegroundMask(source: Bitmap): SegmentationMaskResult
}

/**
 * Plain LiteRT CPU implementation backed by `selfie_multiclass_256x256.tflite`.
 *
 * Uses iterative 2x mipmap downscaling + aspect-preserving letterboxing into `256x256` to avoid
 * high-ratio moiré aliasing and aspect distortion, then un-letterboxes both the foreground alpha
 * mask and the 6-class softmax confidence tensor back to the input aspect ratio.
 */
class LiteRtImageSegmenter(
    private val modelLoader: SegmentationModelLoader,
    private val numThreads: Int = DEFAULT_NUM_THREADS
) : ImageSegmenterEngine {

    constructor(
        context: Context,
        modelAssetPath: String = DEFAULT_MODEL_ASSET_PATH,
        numThreads: Int = DEFAULT_NUM_THREADS
    ) : this(
        modelLoader = AssetSegmentationModelLoader(context, modelAssetPath),
        numThreads = numThreads
    )

    private val mutex = Mutex()
    private var interpreter: Interpreter? = null

    private val argbPixels = IntArray(AlphaMaskBuilder.MODEL_PIXEL_COUNT)
    private val inputRgb = FloatArray(AlphaMaskBuilder.MODEL_PIXEL_COUNT * 3)
    private val outputLogits = FloatArray(AlphaMaskBuilder.MODEL_PIXEL_COUNT * AlphaMaskBuilder.MODEL_NUM_CLASSES)
    private val fullClassProbs = FloatArray(AlphaMaskBuilder.MODEL_PIXEL_COUNT * AlphaMaskBuilder.MODEL_NUM_CLASSES)
    private val bgConfidenceScratch = FloatArray(AlphaMaskBuilder.MODEL_PIXEL_COUNT)

    private val letterboxBitmap: Bitmap = Bitmap.createBitmap(
        AlphaMaskBuilder.MODEL_INPUT_WIDTH,
        AlphaMaskBuilder.MODEL_INPUT_HEIGHT,
        Bitmap.Config.ARGB_8888
    )
    private val letterboxCanvas = Canvas(letterboxBitmap)
    private val letterboxPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)

    private val inputBuffer: ByteBuffer = ByteBuffer
        .allocateDirect(AlphaMaskBuilder.MODEL_PIXEL_COUNT * 3 * Float.SIZE_BYTES)
        .order(ByteOrder.nativeOrder())
    private val outputBuffer: ByteBuffer = ByteBuffer
        .allocateDirect(AlphaMaskBuilder.MODEL_PIXEL_COUNT * AlphaMaskBuilder.MODEL_NUM_CLASSES * Float.SIZE_BYTES)
        .order(ByteOrder.nativeOrder())

    override suspend fun segmentForegroundMask(source: Bitmap): SegmentationMaskResult = mutex.withLock {
        var initMs = 0L
        val activeInterpreter = interpreter ?: run {
            val initStart = System.nanoTime()
            val modelBuffer = modelLoader.loadModelBuffer()
            val options = Interpreter.Options().apply {
                setNumThreads(numThreads)
                setUseXNNPACK(true)
            }
            val created = Interpreter(modelBuffer, options)
            validateModelTensors(created)
            initMs = (System.nanoTime() - initStart) / 1_000_000L
            interpreter = created
            created
        }

        val spec = AlphaMaskBuilder.computeLetterboxSpec(source.width, source.height)
        prepareLetterboxedInput(source, spec)
        letterboxBitmap.getPixels(
            argbPixels,
            0,
            AlphaMaskBuilder.MODEL_INPUT_WIDTH,
            0,
            0,
            AlphaMaskBuilder.MODEL_INPUT_WIDTH,
            AlphaMaskBuilder.MODEL_INPUT_HEIGHT
        )

        AlphaMaskBuilder.argbPixelsToNormalizedRgb(argbPixels, inputRgb)
        inputBuffer.rewind()
        inputBuffer.asFloatBuffer().put(inputRgb)

        outputBuffer.rewind()
        activeInterpreter.run(inputBuffer, outputBuffer)

        outputBuffer.rewind()
        outputBuffer.asFloatBuffer().get(outputLogits)

        AlphaMaskBuilder.logitsToClassConfidences(
            logits = outputLogits,
            pixelCount = AlphaMaskBuilder.MODEL_PIXEL_COUNT,
            classCount = AlphaMaskBuilder.MODEL_NUM_CLASSES,
            dstProbabilities = fullClassProbs
        )
        val contentClassProbs = AlphaMaskBuilder.extractContentClassConfidences(
            fullProbabilities = fullClassProbs,
            spec = spec,
            dstBackgroundProb = bgConfidenceScratch
        )

        val contentPixelCount = spec.contentWidth * spec.contentHeight
        val (maskPixels, coverage) = AlphaMaskBuilder.buildForegroundAlphaPixels(
            backgroundConfidence = FloatBuffer.wrap(bgConfidenceScratch, 0, contentPixelCount),
            pixelCount = contentPixelCount
        )
        val maskBitmap = Bitmap.createBitmap(
            maskPixels,
            spec.contentWidth,
            spec.contentHeight,
            Bitmap.Config.ARGB_8888
        )
        return SegmentationMaskResult(
            maskBitmap = maskBitmap,
            foregroundCoverage = coverage,
            modelInitMs = initMs,
            maskWidth = spec.contentWidth,
            maskHeight = spec.contentHeight,
            classCount = AlphaMaskBuilder.MODEL_NUM_CLASSES,
            classConfidences = contentClassProbs
        )
    }

    private fun validateModelTensors(interpreter: Interpreter) {
        val inTensor = interpreter.getInputTensor(0)
        val inShape = inTensor.shape()
        require(
            inTensor.dataType() == DataType.FLOAT32 &&
                inShape.contentEquals(
                    intArrayOf(
                        1,
                        AlphaMaskBuilder.MODEL_INPUT_HEIGHT,
                        AlphaMaskBuilder.MODEL_INPUT_WIDTH,
                        3
                    )
                )
        ) {
            "Unexpected input tensor: type=${inTensor.dataType()} shape=${inShape.contentToString()}"
        }

        val outTensor = interpreter.getOutputTensor(0)
        val outShape = outTensor.shape()
        require(
            outTensor.dataType() == DataType.FLOAT32 &&
                outShape.contentEquals(
                    intArrayOf(
                        1,
                        AlphaMaskBuilder.MODEL_INPUT_HEIGHT,
                        AlphaMaskBuilder.MODEL_INPUT_WIDTH,
                        AlphaMaskBuilder.MODEL_NUM_CLASSES
                    )
                )
        ) {
            "Unexpected output tensor: type=${outTensor.dataType()} shape=${outShape.contentToString()}"
        }
    }

    /**
     * Progressively halves large images (`> 2x` target) before scaling to `spec.contentWidth x spec.contentHeight`
     * and centering on a black `256x256` canvas, preventing high-ratio bilinear moiré aliasing and aspect squish.
     */
    private fun prepareLetterboxedInput(source: Bitmap, spec: LetterboxSpec) {
        var current = source
        while (current.width / 2 >= spec.contentWidth && current.height / 2 >= spec.contentHeight) {
            val next = Bitmap.createScaledBitmap(
                current,
                max(1, current.width / 2),
                max(1, current.height / 2),
                true
            )
            if (current !== source) {
                current.recycle()
            }
            current = next
        }

        val contentScaled = if (current.width == spec.contentWidth &&
            current.height == spec.contentHeight &&
            current.config == Bitmap.Config.ARGB_8888
        ) {
            current
        } else {
            Bitmap.createScaledBitmap(current, spec.contentWidth, spec.contentHeight, true).also {
                if (current !== source && current !== it) {
                    current.recycle()
                }
            }
        }

        try {
            letterboxCanvas.drawColor(Color.BLACK)
            letterboxCanvas.drawBitmap(
                contentScaled,
                spec.padX.toFloat(),
                spec.padY.toFloat(),
                letterboxPaint
            )
        } finally {
            if (contentScaled !== source && !contentScaled.isRecycled) {
                contentScaled.recycle()
            }
        }
    }

    override fun close() {
        interpreter?.let { runCatching { it.close() } }
        interpreter = null
        if (!letterboxBitmap.isRecycled) {
            letterboxBitmap.recycle()
        }
    }

    companion object {
        const val DEFAULT_MODEL_ASSET_PATH = "selfie_multiclass_256x256.tflite"
        const val DEFAULT_NUM_THREADS = 4
        const val RUNTIME_LABEL = "LiteRT CPU"
    }
}
