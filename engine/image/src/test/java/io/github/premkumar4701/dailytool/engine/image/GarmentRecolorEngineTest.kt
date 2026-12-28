package io.github.premkumar4701.dailytool.engine.image

import io.github.premkumar4701.dailytool.engine.image.model.GarmentWarningCode
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class GarmentRecolorEngineTest {

    private class SyntheticClassMap(val width: Int, val height: Int) {
        val classCount = AlphaMaskBuilder.MODEL_NUM_CLASSES
        val data = FloatArray(width * height * classCount)

        init {
            for (i in 0 until width * height) {
                data[i * classCount + SegmentationClass.BACKGROUND.index] = 1f
            }
        }

        fun setRect(
            left: Int,
            top: Int,
            right: Int,
            bottom: Int,
            cls: SegmentationClass,
            confidence: Float = 0.95f
        ) {
            for (y in top.coerceAtLeast(0) until bottom.coerceAtMost(height)) {
                for (x in left.coerceAtLeast(0) until right.coerceAtMost(width)) {
                    val base = (y * width + x) * classCount
                    for (c in 0 until classCount) data[base + c] = 0f
                    data[base + cls.index] = confidence
                    data[base + SegmentationClass.BACKGROUND.index] = (1f - confidence).coerceAtLeast(0f)
                }
            }
        }
    }

    private fun rgb(argb: Int): Triple<Int, Int, Int> = Triple(
        (argb ushr 16) and 0xFF,
        (argb ushr 8) and 0xFF,
        argb and 0xFF
    )

    @Test
    fun `white shirt to maroon produces rich maroon and keeps fold shading monotonic`() {
        val maroon = GarmentRecolorEngine.rgbToOklab(0xFF800000.toInt())
        val shadow = GarmentRecolorEngine.recolorPixel(0xFFC8C8C8.toInt(), maroon, 1f)
        val mid = GarmentRecolorEngine.recolorPixel(0xFFECECEC.toInt(), maroon, 1f)
        val highlight = GarmentRecolorEngine.recolorPixel(0xFFFAFAFA.toInt(), maroon, 1f)

        val (mr, mg, mb) = rgb(mid)
        assertTrue("Expected maroon red dominance, got ($mr,$mg,$mb)", mr > mg + 40 && mr > mb + 40)

        val ls = GarmentRecolorEngine.rgbToOklab(shadow).l
        val lm = GarmentRecolorEngine.rgbToOklab(mid).l
        val lh = GarmentRecolorEngine.rgbToOklab(highlight).l
        assertTrue("Shading must stay monotonic: shadow=$ls mid=$lm hi=$lh", ls < lm && lm < lh)
    }

    @Test
    fun `black blazer to navy shifts toward true blue navy without crushing shadows`() {
        val navy = GarmentRecolorEngine.rgbToOklab(0xFF000080.toInt())
        val shadow = GarmentRecolorEngine.recolorPixel(0xFF0C0C0C.toInt(), navy, 1f)
        val mid = GarmentRecolorEngine.recolorPixel(0xFF1A1A1A.toInt(), navy, 1f)
        val highlight = GarmentRecolorEngine.recolorPixel(0xFF373737.toInt(), navy, 1f)

        val (mr, mg, mb) = rgb(mid)
        assertTrue("Expected navy blue dominance (no purple shift), got ($mr,$mg,$mb)", mb > mg + 40 && mb > mr + 40 && mg >= mr)

        val ls = GarmentRecolorEngine.rgbToOklab(shadow).l
        val lm = GarmentRecolorEngine.rgbToOklab(mid).l
        val lh = GarmentRecolorEngine.rgbToOklab(highlight).l
        assertTrue("Shading must stay monotonic: shadow=$ls mid=$lm hi=$lh", ls < lm && lm < lh)
    }

    @Test
    fun `navy to maroon shifts chromatic hue cleanly and preserves shading`() {
        val maroon = GarmentRecolorEngine.rgbToOklab(0xFF800000.toInt())
        val shadow = GarmentRecolorEngine.recolorPixel(0xFF0D1633.toInt(), maroon, 1f)
        val mid = GarmentRecolorEngine.recolorPixel(0xFF1A2A5E.toInt(), maroon, 1f)
        val highlight = GarmentRecolorEngine.recolorPixel(0xFF2C4388.toInt(), maroon, 1f)

        val (mr, mg, mb) = rgb(mid)
        assertTrue("Expected deep maroon, got ($mr,$mg,$mb)", mr > mb + 60 && mr > mg + 60)

        val ls = GarmentRecolorEngine.rgbToOklab(shadow).l
        val lm = GarmentRecolorEngine.rgbToOklab(mid).l
        val lh = GarmentRecolorEngine.rgbToOklab(highlight).l
        assertTrue("Shading must stay monotonic: shadow=$ls mid=$lm hi=$lh", ls < lm && lm < lh)
    }

    @Test
    fun `grey to red colorizes neutral fabric richly and keeps shading monotonic`() {
        val red = GarmentRecolorEngine.rgbToOklab(0xFFFF0000.toInt())
        val shadow = GarmentRecolorEngine.recolorPixel(0xFF606060.toInt(), red, 1f)
        val mid = GarmentRecolorEngine.recolorPixel(0xFF808080.toInt(), red, 1f)
        val highlight = GarmentRecolorEngine.recolorPixel(0xFFA0A0A0.toInt(), red, 1f)

        val (mr, mg, mb) = rgb(mid)
        assertTrue("Expected strong red dominance, got ($mr,$mg,$mb)", mr > 180 && mr > mg + 100 && mr > mb + 100)

        val ls = GarmentRecolorEngine.rgbToOklab(shadow).l
        val lm = GarmentRecolorEngine.rgbToOklab(mid).l
        val lh = GarmentRecolorEngine.rgbToOklab(highlight).l
        assertTrue("Shading must stay monotonic: shadow=$ls mid=$lm hi=$lh", ls < lm && lm < lh)
    }

    @Test
    fun `clothes mask excludes skin, hair, background, keeps person clothes, and feathers edges safely`() {
        val map = SyntheticClassMap(64, 64)
        // Main person
        map.setRect(24, 6, 40, 16, SegmentationClass.HAIR)
        map.setRect(26, 14, 38, 26, SegmentationClass.FACE_SKIN)
        map.setRect(28, 26, 36, 30, SegmentationClass.BODY_SKIN) // neck
        map.setRect(18, 30, 46, 56, SegmentationClass.CLOTHES)
        // Stray clothes speck detached in top-left corner
        map.setRect(2, 2, 5, 5, SegmentationClass.CLOTHES)
        // Tiny clothes speck attached inside person area? Place 2x2 detached near bottom-left
        map.setRect(10, 52, 12, 54, SegmentationClass.CLOTHES)

        val result = GarmentRecolorEngine.buildClothesMask(map.width, map.height, map.data)
        assertTrue(result.hasClothes)
        assertEquals(1, result.keptRegionCount)

        // Face, neck, hair, and background must remain strictly 0f even directly adjacent to clothes.
        assertEquals(0f, result.featheredMask[10 * 64 + 32], 0f) // hair
        assertEquals(0f, result.featheredMask[20 * 64 + 32], 0f) // face
        assertEquals(0f, result.featheredMask[29 * 64 + 32], 0f) // neck directly touching clothes at y=30
        assertEquals(0f, result.featheredMask[3 * 64 + 3], 0f)   // stray speck removed
        assertEquals(0f, result.featheredMask[53 * 64 + 11], 0f) // detached tiny speck removed

        // Interior of shirt is solidly weighted; outer border pixel is feathered in (0, 1).
        assertEquals(1f, result.featheredMask[42 * 64 + 32], 0.001f)
        val borderWeight = result.featheredMask[42 * 64 + 18]
        assertTrue("Expected feathered edge in (0,1), got $borderWeight", borderWeight > 0f && borderWeight < 1f)

        val warnings = GarmentRecolorEngine.buildWarnings(result)
        assertTrue(warnings.any { it.code == GarmentWarningCode.ALL_VISIBLE_CLOTHING_RECOLORED })
    }

    @Test
    fun `keeps substantial secondary clothes region attached to same person`() {
        val map = SyntheticClassMap(64, 64)
        // Body connected via body skin between two large clothes halves (e.g. open vest/shirt split)
        map.setRect(18, 16, 46, 56, SegmentationClass.BODY_SKIN)
        map.setRect(18, 18, 29, 54, SegmentationClass.CLOTHES) // 11*36 = 396
        map.setRect(35, 18, 46, 54, SegmentationClass.CLOTHES) // 11*36 = 396 (100% of largest!)
        // Tiny disconnected cloth speck on left arm
        map.setRect(14, 40, 16, 42, SegmentationClass.CLOTHES) // 4 px (< 15%)

        val result = GarmentRecolorEngine.buildClothesMask(map.width, map.height, map.data)
        assertTrue(result.hasClothes)
        assertEquals(2, result.keptRegionCount)
        assertTrue(result.featheredMask[36 * 64 + 23] > 0.9f)
        assertTrue(result.featheredMask[36 * 64 + 40] > 0.9f)
        assertEquals(0f, result.featheredMask[41 * 64 + 15], 0f)
    }

    @Test
    fun `strip processing is bit-for-bit identical to whole-image processing`() {
        val w = 73
        val h = 59
        val maskW = 24
        val maskH = 20
        val mask = FloatArray(maskW * maskH) { idx ->
            val x = idx % maskW
            val y = idx / maskW
            when {
                x in 6..17 && y in 5..15 -> 1f
                x in 5..18 && y in 4..16 -> 0.45f
                else -> 0f
            }
        }
        val source = IntArray(w * h) { idx ->
            val r = (idx * 37) and 0xFF
            val g = (idx * 73) and 0xFF
            val b = (idx * 19) and 0xFF
            (0xFF shl 24) or (r shl 16) or (g shl 8) or b
        }
        val target = 0xFF800000.toInt()

        val whole = source.copyOf()
        GarmentRecolorEngine.recolorStripInPlace(
            stripPixels = whole,
            width = w,
            startY = 0,
            stripHeight = h,
            sourceHeight = h,
            mask = mask,
            maskWidth = maskW,
            maskHeight = maskH,
            targetColorArgb = target
        )

        for (stripH in listOf(1, 7, 16, 32)) {
            val stripped = source.copyOf()
            val buf = IntArray(w * stripH)
            var y = 0
            while (y < h) {
                val rows = minOf(stripH, h - y)
                System.arraycopy(stripped, y * w, buf, 0, rows * w)
                GarmentRecolorEngine.recolorStripInPlace(
                    stripPixels = buf,
                    width = w,
                    startY = y,
                    stripHeight = rows,
                    sourceHeight = h,
                    mask = mask,
                    maskWidth = maskW,
                    maskHeight = maskH,
                    targetColorArgb = target
                )
                System.arraycopy(buf, 0, stripped, y * w, rows * w)
                y += rows
            }
            assertArrayEquals("Mismatch for stripHeight=$stripH", whole, stripped)
        }
    }

    @Test
    fun `warnings cover no clothes, tiny clothes area, and low mask confidence`() {
        val emptyMap = SyntheticClassMap(64, 64)
        val emptyMask = GarmentRecolorEngine.buildClothesMask(64, 64, emptyMap.data)
        assertFalse(emptyMask.hasClothes)
        val emptyWarnings = GarmentRecolorEngine.buildWarnings(emptyMask).map { it.code }
        assertEquals(listOf(GarmentWarningCode.NO_CLOTHES_FOUND), emptyWarnings)

        val tinyMap = SyntheticClassMap(64, 64)
        // 8x8 = 64 px / 4096 = 1.56% (< 4%) with low confidence 0.50 (< 0.65)
        tinyMap.setRect(28, 28, 36, 36, SegmentationClass.CLOTHES, confidence = 0.50f)
        val tinyMask = GarmentRecolorEngine.buildClothesMask(64, 64, tinyMap.data)
        assertTrue(tinyMask.hasClothes)
        val codes = GarmentRecolorEngine.buildWarnings(tinyMask).map { it.code }
        assertTrue(codes.contains(GarmentWarningCode.ALL_VISIBLE_CLOTHING_RECOLORED))
        assertTrue(codes.contains(GarmentWarningCode.TINY_CLOTHES_AREA))
        assertTrue(codes.contains(GarmentWarningCode.LOW_MASK_CONFIDENCE))
    }
}
