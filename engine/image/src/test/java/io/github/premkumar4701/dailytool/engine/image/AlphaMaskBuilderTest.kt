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
}
