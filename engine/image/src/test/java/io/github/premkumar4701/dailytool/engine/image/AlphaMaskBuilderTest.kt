package io.github.premkumar4701.dailytool.engine.image

import org.junit.Assert.assertEquals
import org.junit.Test
import java.nio.FloatBuffer

class AlphaMaskBuilderTest {

    @Test
    fun `buildForegroundAlphaPixels maps background confidence to feathered alpha and coverage`() {
        // 4 pixels: pure fg (bg=0.0), pure bg (bg=1.0), midpoint (bg=0.5), near-bg (bg=0.90)
        val buffer = FloatBuffer.wrap(floatArrayOf(0.0f, 1.0f, 0.5f, 0.90f))
        val (pixels, coverage) = AlphaMaskBuilder.buildForegroundAlphaPixels(buffer, 4)

        assertEquals(255, (pixels[0] ushr 24) and 0xFF)
        assertEquals(0, (pixels[1] ushr 24) and 0xFF)
        assertEquals(128, (pixels[2] ushr 24) and 0xFF)
        assertEquals(0, (pixels[3] ushr 24) and 0xFF)
        // Pixels 0 (alpha 255) and 2 (alpha 128) meet alpha >= 128 threshold -> 2/4 = 0.5
        assertEquals(0.5f, coverage, 0.001f)
    }

    @Test
    fun `argbPixelsToNormalizedRgb converts ARGB_8888 to float32 in -1 to 1 RGB order`() {
        val pixels = intArrayOf(
            0xFF000000.toInt(), // black -> -1.0, -1.0, -1.0
            0xFFFFFFFF.toInt(), // white -> +1.0, +1.0, +1.0
            0xFFFF8000.toInt()  // orange -> +1.0, ~0.0039, -1.0
        )
        val rgb = FloatArray(pixels.size * 3)
        AlphaMaskBuilder.argbPixelsToNormalizedRgb(pixels, rgb)

        assertEquals(-1.0f, rgb[0], 0.0001f)
        assertEquals(-1.0f, rgb[1], 0.0001f)
        assertEquals(-1.0f, rgb[2], 0.0001f)

        assertEquals(1.0f, rgb[3], 0.0001f)
        assertEquals(1.0f, rgb[4], 0.0001f)
        assertEquals(1.0f, rgb[5], 0.0001f)

        assertEquals(1.0f, rgb[6], 0.0001f)
        assertEquals((128f - 127.5f) / 127.5f, rgb[7], 0.0001f)
        assertEquals(-1.0f, rgb[8], 0.0001f)
    }

    @Test
    fun `extractBackgroundConfidenceFromLogits applies 6-class softmax stably`() {
        // 3 pixels x 6 classes:
        // pixel 0: equal logits -> bg prob = 1/6
        // pixel 1: class 0 strongly dominant -> bg prob ~ 1.0
        // pixel 2: class 3 (face-skin) strongly dominant, large offset -> bg prob ~ 0.0
        val logits = floatArrayOf(
            0f, 0f, 0f, 0f, 0f, 0f,
            10f, 0f, 0f, 0f, 0f, 0f,
            100f, 100f, 100f, 120f, 100f, 100f
        )
        val bgProb = FloatArray(3)
        AlphaMaskBuilder.extractBackgroundConfidenceFromLogits(
            logits = logits,
            pixelCount = 3,
            classCount = 6,
            dstBackgroundProb = bgProb
        )

        assertEquals(1f / 6f, bgProb[0], 0.0001f)
        assertEquals(1.0f, bgProb[1], 0.001f)
        assertEquals(0.0f, bgProb[2], 0.0001f)
    }

    @Test
    fun `computeLetterboxSpec preserves aspect ratio and centers content`() {
        val portrait = AlphaMaskBuilder.computeLetterboxSpec(3000, 4000)
        assertEquals(192, portrait.contentWidth)
        assertEquals(256, portrait.contentHeight)
        assertEquals(32, portrait.padX)
        assertEquals(0, portrait.padY)

        val landscape = AlphaMaskBuilder.computeLetterboxSpec(640, 427)
        assertEquals(256, landscape.contentWidth)
        assertEquals(171, landscape.contentHeight)
        assertEquals(0, landscape.padX)
        assertEquals(42, landscape.padY)
    }

    @Test
    fun `extractContentClassConfidences crops letterbox padding and preserves per-class probabilities`() {
        // 4x4 tensor with 2x2 centered content at padX=1, padY=1, 6 classes per pixel
        val fullProbs = FloatArray(4 * 4 * 6)
        // Content pixel (x=1, y=2) -> bg=0.1, hair=0.7, face=0.2
        val targetBase = (2 * 4 + 1) * 6
        fullProbs[targetBase + SegmentationClass.BACKGROUND.index] = 0.1f
        fullProbs[targetBase + SegmentationClass.HAIR.index] = 0.7f
        fullProbs[targetBase + SegmentationClass.FACE_SKIN.index] = 0.2f

        val spec = LetterboxSpec(contentWidth = 2, contentHeight = 2, padX = 1, padY = 1)
        val bgOut = FloatArray(4)
        val cropped = AlphaMaskBuilder.extractContentClassConfidences(
            fullProbabilities = fullProbs,
            spec = spec,
            tensorWidth = 4,
            tensorHeight = 4,
            classCount = 6,
            dstBackgroundProb = bgOut
        )

        // Content coordinate (0, 1) corresponds to index 2 in 2x2 content grid
        assertEquals(0.1f, bgOut[2], 0.0001f)
        assertEquals(0.7f, cropped[2 * 6 + SegmentationClass.HAIR.index], 0.0001f)
        assertEquals(0.2f, cropped[2 * 6 + SegmentationClass.FACE_SKIN.index], 0.0001f)
    }
}
