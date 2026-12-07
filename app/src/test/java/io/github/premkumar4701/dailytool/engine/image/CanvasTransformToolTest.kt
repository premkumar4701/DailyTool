package io.github.premkumar4701.dailytool.engine.image

import io.github.premkumar4701.dailytool.engine.image.model.PassportStageTimings
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CanvasTransformToolTest {

    @Test
    fun `calculateCenterCropRect crops landscape 12MP to centered square`() {
        val crop = CanvasTransformTool.calculateCenterCropRect(
            srcWidth = 4000,
            srcHeight = 3000,
            aspectWidth = 1,
            aspectHeight = 1
        )
        assertEquals(CropRect(left = 500, top = 0, width = 3000, height = 3000), crop)
    }

    @Test
    fun `calculateCenterCropRect crops portrait to centered square`() {
        val crop = CanvasTransformTool.calculateCenterCropRect(
            srcWidth = 3000,
            srcHeight = 4000,
            aspectWidth = 1,
            aspectHeight = 1
        )
        assertEquals(CropRect(left = 0, top = 500, width = 3000, height = 3000), crop)
    }

    @Test
    fun `calculateCenterCropRect supports 3 to 5 aspect ratio`() {
        val crop = CanvasTransformTool.calculateCenterCropRect(
            srcWidth = 4000,
            srcHeight = 3000,
            aspectWidth = 3,
            aspectHeight = 5
        )
        assertEquals(CropRect(left = 1100, top = 0, width = 1800, height = 3000), crop)
    }

    @Test
    fun `binarySearchJpegQuality returns qMax in 1 iteration when already under target`() {
        val result = CanvasTransformTool.binarySearchJpegQuality(
            targetMaxBytes = 240 * 1024,
            encodeAtQuality = { q -> ByteArray(q * 1024) }
        )
        assertEquals(95, result.quality)
        assertEquals(1, result.iterations)
        assertTrue(result.withinTargetBudget)
    }

    @Test
    fun `binarySearchJpegQuality converges within 7 iterations and stays under target`() {
        // Synthetic payload: 5 KB per quality step -> target 240 KB implies max valid Q = 48.
        val targetBytes = 240 * 1024
        val result = CanvasTransformTool.binarySearchJpegQuality(
            targetMaxBytes = targetBytes,
            maxIterations = 7,
            encodeAtQuality = { q -> ByteArray(q * 5 * 1024) }
        )
        assertTrue(result.iterations <= 7)
        assertTrue(result.withinTargetBudget)
        assertTrue(result.bytes.size <= targetBytes)
        assertTrue(result.quality in 46..48)
    }

    @Test
    fun `binarySearchJpegQuality falls back cleanly when qMin exceeds budget`() {
        val targetBytes = 50 * 1024
        val result = CanvasTransformTool.binarySearchJpegQuality(
            targetMaxBytes = targetBytes,
            maxIterations = 7,
            encodeAtQuality = { q -> ByteArray((q + 100) * 1024) }
        )
        assertEquals(20, result.quality)
        assertFalse(result.withinTargetBudget)
        assertTrue(result.iterations <= 7)
    }

    @Test
    fun `PassportStageTimings enforces strictly under 2000ms budget`() {
        val pass = PassportStageTimings(100, 300, 150, 50, 80, totalMs = 1999L)
        val fail = PassportStageTimings(100, 300, 150, 50, 80, totalMs = 2000L)
        assertTrue(pass.meetsSpikeLatencyBudget)
        assertFalse(fail.meetsSpikeLatencyBudget)
    }
}
