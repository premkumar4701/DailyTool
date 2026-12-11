package io.github.premkumar4701.dailytool.engine.image

import android.content.Context
import android.graphics.Bitmap
import com.google.mediapipe.framework.image.BitmapImageBuilder
import com.google.mediapipe.framework.image.ByteBufferExtractor
import com.google.mediapipe.tasks.core.BaseOptions
import com.google.mediapipe.tasks.core.Delegate
import com.google.mediapipe.tasks.vision.core.RunningMode
import com.google.mediapipe.tasks.vision.imagesegmenter.ImageSegmenter
import io.github.premkumar4701.dailytool.engine.image.model.SegmentationDelegate
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.io.Closeable
import java.nio.FloatBuffer
import kotlin.math.max
import kotlin.math.roundToInt

/**
 * Output of person/foreground segmentation as an alpha-mask bitmap.
 */
data class SegmentationMaskResult(
    val maskBitmap: Bitmap,
    val foregroundCoverage: Float,
    val modelInitMs: Long
)

/**
 * Pure JVM-testable alpha mask conversion helpers for MediaPipe multiclass confidence output.
 */
object AlphaMaskBuilder {

    /**
     * Converts MediaPipe class-0 (background) confidence floats `[0f..1f]` into ARGB_8888 pixels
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
    suspend fun segmentForegroundMask(
        source: Bitmap,
        delegate: SegmentationDelegate
    ): SegmentationMaskResult
}

/**
 * MediaPipe Tasks Vision implementation backed by `selfie_multiclass_256x256.tflite`.
 */
class MediaPipeImageSegmenter(
    private val context: Context,
    private val modelAssetPath: String = DEFAULT_MODEL_ASSET_PATH,
    private val proxyMaxDimension: Int = DEFAULT_PROXY_MAX_DIMENSION
) : ImageSegmenterEngine {

    private val mutex = Mutex()
    private var activeDelegate: SegmentationDelegate? = null
    private var segmenter: ImageSegmenter? = null

    override suspend fun segmentForegroundMask(
        source: Bitmap,
        delegate: SegmentationDelegate
    ): SegmentationMaskResult = mutex.withLock {
        var initMs = 0L
        val activeSegmenter = if (segmenter != null && activeDelegate == delegate) {
            segmenter!!
        } else {
            segmenter?.close()
            segmenter = null
            val initStart = System.nanoTime()
            val created = createSegmenter(delegate)
            initMs = (System.nanoTime() - initStart) / 1_000_000L
            segmenter = created
            activeDelegate = delegate
            created
        }

        val proxy = scaleDownForSegmentation(source, proxyMaxDimension)
        val shouldRecycleProxy = proxy !== source
        try {
            val mpImage = BitmapImageBuilder(proxy).build()
            mpImage.use { image ->
                val result = activeSegmenter.segment(image)
                val confidenceMasks = result.confidenceMasks().orElse(emptyList())
                require(confidenceMasks.isNotEmpty()) {
                    "MediaPipe ImageSegmenter returned no confidence masks."
                }
                // Index 0 in selfie_multiclass_256x256.tflite is background probability.
                val backgroundMask = confidenceMasks[0]
                val maskWidth = backgroundMask.width
                val maskHeight = backgroundMask.height
                val floatBuffer = ByteBufferExtractor.extract(backgroundMask).asFloatBuffer()
                val pixelCount = maskWidth * maskHeight
                val (argbPixels, coverage) = AlphaMaskBuilder.buildForegroundAlphaPixels(
                    backgroundConfidence = floatBuffer,
                    pixelCount = pixelCount
                )
                // Confidence masks are backed by native MPImage buffers; close all returned masks.
                confidenceMasks.forEach { it.close() }
                result.categoryMask().ifPresent { it.close() }

                val maskBitmap = Bitmap.createBitmap(
                    argbPixels,
                    maskWidth,
                    maskHeight,
                    Bitmap.Config.ARGB_8888
                )
                return SegmentationMaskResult(
                    maskBitmap = maskBitmap,
                    foregroundCoverage = coverage,
                    modelInitMs = initMs
                )
            }
        } finally {
            if (shouldRecycleProxy && !proxy.isRecycled) {
                proxy.recycle()
            }
        }
    }

    private fun createSegmenter(delegate: SegmentationDelegate): ImageSegmenter {
        val mpDelegate = when (delegate) {
            SegmentationDelegate.CPU -> Delegate.CPU
            SegmentationDelegate.GPU -> Delegate.GPU
        }
        val baseOptions = BaseOptions.builder()
            .setModelAssetPath(modelAssetPath)
            .setDelegate(mpDelegate)
            .build()
        val options = ImageSegmenter.ImageSegmenterOptions.builder()
            .setBaseOptions(baseOptions)
            .setRunningMode(RunningMode.IMAGE)
            .setOutputConfidenceMasks(true)
            .setOutputCategoryMask(false)
            .build()
        return ImageSegmenter.createFromOptions(context.applicationContext, options)
    }

    private fun scaleDownForSegmentation(source: Bitmap, maxDim: Int): Bitmap {
        val largest = max(source.width, source.height)
        if (largest <= maxDim) return source
        val scale = maxDim.toFloat() / largest.toFloat()
        val targetW = (source.width * scale).roundToInt().coerceAtLeast(1)
        val targetH = (source.height * scale).roundToInt().coerceAtLeast(1)
        return Bitmap.createScaledBitmap(source, targetW, targetH, true)
    }

    override fun close() {
        segmenter?.close()
        segmenter = null
        activeDelegate = null
    }

    companion object {
        const val DEFAULT_MODEL_ASSET_PATH = "selfie_multiclass_256x256.tflite"
        const val DEFAULT_PROXY_MAX_DIMENSION = 512
    }
}
