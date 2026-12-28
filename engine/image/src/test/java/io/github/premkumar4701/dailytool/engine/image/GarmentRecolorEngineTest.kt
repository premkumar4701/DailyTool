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

    private fun meanAndStd(values: List<Float>): Pair<Float, Float> {
        val mean = values.average().toFloat()
        val variance = values.map { (it - mean) * (it - mean) }.average()
        return mean to kotlin.math.sqrt(variance).toFloat()
    }

    @Test
    fun `white shirt to maroon produces dark red, not salmon, and preserves local contrast`() {
        val srcs = listOf(0xFFC8C8C8.toInt(), 0xFFECECEC.toInt(), 0xFFFAFAFA.toInt())
        val srcLs = srcs.map { GarmentRecolorEngine.rgbToOklab(it).l }
        val (meanL, srcStd) = meanAndStd(srcLs)
        val maroon = GarmentRecolorEngine.rgbToOklab(0xFF800000.toInt())

        val outs = srcs.map { GarmentRecolorEngine.recolorPixel(it, maroon, 1f, meanGarmentL = meanL) }
        val outLs = outs.map { GarmentRecolorEngine.rgbToOklab(it).l }
        val (outMeanL, outStd) = meanAndStd(outLs)

        val (mr, mg, mb) = rgb(outs[1])
        assertTrue("Expected dark maroon red (not salmon), got ($mr,$mg,$mb)", mr in 120..200 && mr > mg + 70 && mr > mb + 70)
        assertTrue("Expected target lightness within 0.12 of maroon (${maroon.l}), got $outMeanL", kotlin.math.abs(outMeanL - maroon.l) <= 0.12f)
        assertTrue("Expected local contrast >= 80% of source ($srcStd), got $outStd", outStd >= srcStd * 0.80f)
        assertTrue("Shading must stay monotonic: $outLs", outLs[0] < outLs[1] && outLs[1] < outLs[2])
    }

    @Test
    fun `black blazer to red reads clearly red and preserves local contrast`() {
        val srcs = listOf(0xFF0C0C0C.toInt(), 0xFF1A1A1A.toInt(), 0xFF373737.toInt())
        val srcLs = srcs.map { GarmentRecolorEngine.rgbToOklab(it).l }
        val (meanL, srcStd) = meanAndStd(srcLs)
        val red = GarmentRecolorEngine.rgbToOklab(0xFFFF0000.toInt())

        val outs = srcs.map { GarmentRecolorEngine.recolorPixel(it, red, 1f, meanGarmentL = meanL) }
        val outLs = outs.map { GarmentRecolorEngine.rgbToOklab(it).l }
        val (outMeanL, outStd) = meanAndStd(outLs)

        val (mr, mg, mb) = rgb(outs[1])
        assertTrue("Expected clearly red blazer, got ($mr,$mg,$mb)", mr >= 170 && mr > mg + 130 && mr > mb + 130)
        assertTrue("Expected target lightness within 0.12 of red (${red.l}), got $outMeanL", kotlin.math.abs(outMeanL - red.l) <= 0.12f)
        assertTrue("Expected local contrast >= 80% of source ($srcStd), got $outStd", outStd >= srcStd * 0.80f)
        assertTrue("Shading must stay monotonic: $outLs", outLs[0] < outLs[1] && outLs[1] < outLs[2])
    }

    @Test
    fun `navy and blue clothes to navy stay dark navy, not royal blue`() {
        val srcs = listOf(0xFF0D1633.toInt(), 0xFF1A2A5E.toInt(), 0xFF2C4388.toInt())
        val srcLs = srcs.map { GarmentRecolorEngine.rgbToOklab(it).l }
        val (meanL, srcStd) = meanAndStd(srcLs)
        val navy = GarmentRecolorEngine.rgbToOklab(0xFF000080.toInt())

        val outs = srcs.map { GarmentRecolorEngine.recolorPixel(it, navy, 1f, meanGarmentL = meanL) }
        val outLs = outs.map { GarmentRecolorEngine.rgbToOklab(it).l }
        val (outMeanL, outStd) = meanAndStd(outLs)

        val (mr, mg, mb) = rgb(outs[1])
        assertTrue("Expected dark navy (not royal blue), got ($mr,$mg,$mb)", mb in 60..145 && mb > mg + 40 && mb > mr + 40)
        assertTrue("Expected target lightness within 0.10 of navy (${navy.l}), got $outMeanL", kotlin.math.abs(outMeanL - navy.l) <= 0.10f)
        assertTrue("Expected local contrast >= 80% of source ($srcStd), got $outStd", outStd >= srcStd * 0.80f)
        assertTrue("Shading must stay monotonic: $outLs", outLs[0] < outLs[1] && outLs[1] < outLs[2])
    }

    @Test
    fun `maroon on a light blazer is deep red, not orange, and preserves texture`() {
        val srcs = listOf(0xFFB4B4B9.toInt(), 0xFFD7D7DC.toInt(), 0xFFF2F2F5.toInt())
        val srcLs = srcs.map { GarmentRecolorEngine.rgbToOklab(it).l }
        val (meanL, srcStd) = meanAndStd(srcLs)
        val maroon = GarmentRecolorEngine.rgbToOklab(0xFF800000.toInt())

        val outs = srcs.map { GarmentRecolorEngine.recolorPixel(it, maroon, 1f, meanGarmentL = meanL) }
        val outLs = outs.map { GarmentRecolorEngine.rgbToOklab(it).l }
        val (outMeanL, outStd) = meanAndStd(outLs)

        val (mr, mg, mb) = rgb(outs[1])
        assertTrue("Expected maroon (not orange: g-b must stay small), got ($mr,$mg,$mb)", mr > mg * 2 && (mg - mb) <= 20)
        assertTrue("Expected target lightness within 0.12 of maroon (${maroon.l}), got $outMeanL", kotlin.math.abs(outMeanL - maroon.l) <= 0.12f)
        assertTrue("Expected local contrast >= 80% of source ($srcStd), got $outStd", outStd >= srcStd * 0.80f)
        assertTrue("Shading must stay monotonic: $outLs", outLs[0] < outLs[1] && outLs[1] < outLs[2])
    }

    @Test
    fun `black blazer to navy shifts toward true blue navy without crushing shadows`() {
        val srcs = listOf(0xFF0C0C0C.toInt(), 0xFF1A1A1A.toInt(), 0xFF373737.toInt())
        val meanL = srcs.map { GarmentRecolorEngine.rgbToOklab(it).l }.average().toFloat()
        val navy = GarmentRecolorEngine.rgbToOklab(0xFF000080.toInt())
        val shadow = GarmentRecolorEngine.recolorPixel(srcs[0], navy, 1f, meanGarmentL = meanL)
        val mid = GarmentRecolorEngine.recolorPixel(srcs[1], navy, 1f, meanGarmentL = meanL)
        val highlight = GarmentRecolorEngine.recolorPixel(srcs[2], navy, 1f, meanGarmentL = meanL)

        val (mr, mg, mb) = rgb(mid)
        assertTrue("Expected navy blue dominance (no purple shift), got ($mr,$mg,$mb)", mb > mg + 40 && mb > mr + 40 && mg >= mr)

        val ls = GarmentRecolorEngine.rgbToOklab(shadow).l
        val lm = GarmentRecolorEngine.rgbToOklab(mid).l
        val lh = GarmentRecolorEngine.rgbToOklab(highlight).l
        assertTrue("Shading must stay monotonic: shadow=$ls mid=$lm hi=$lh", ls < lm && lm < lh)
    }

    @Test
    fun `navy to maroon shifts chromatic hue cleanly and preserves shading`() {
        val srcs = listOf(0xFF0D1633.toInt(), 0xFF1A2A5E.toInt(), 0xFF2C4388.toInt())
        val meanL = srcs.map { GarmentRecolorEngine.rgbToOklab(it).l }.average().toFloat()
        val maroon = GarmentRecolorEngine.rgbToOklab(0xFF800000.toInt())
        val shadow = GarmentRecolorEngine.recolorPixel(srcs[0], maroon, 1f, meanGarmentL = meanL)
        val mid = GarmentRecolorEngine.recolorPixel(srcs[1], maroon, 1f, meanGarmentL = meanL)
        val highlight = GarmentRecolorEngine.recolorPixel(srcs[2], maroon, 1f, meanGarmentL = meanL)

        val (mr, mg, mb) = rgb(mid)
        assertTrue("Expected deep maroon, got ($mr,$mg,$mb)", mr > mb + 60 && mr > mg + 60)

        val ls = GarmentRecolorEngine.rgbToOklab(shadow).l
        val lm = GarmentRecolorEngine.rgbToOklab(mid).l
        val lh = GarmentRecolorEngine.rgbToOklab(highlight).l
        assertTrue("Shading must stay monotonic: shadow=$ls mid=$lm hi=$lh", ls < lm && lm < lh)
    }

    @Test
    fun `grey to red colorizes neutral fabric richly and keeps shading monotonic`() {
        val srcs = listOf(0xFF606060.toInt(), 0xFF808080.toInt(), 0xFFA0A0A0.toInt())
        val meanL = srcs.map { GarmentRecolorEngine.rgbToOklab(it).l }.average().toFloat()
        val red = GarmentRecolorEngine.rgbToOklab(0xFFFF0000.toInt())
        val shadow = GarmentRecolorEngine.recolorPixel(srcs[0], red, 1f, meanGarmentL = meanL)
        val mid = GarmentRecolorEngine.recolorPixel(srcs[1], red, 1f, meanGarmentL = meanL)
        val highlight = GarmentRecolorEngine.recolorPixel(srcs[2], red, 1f, meanGarmentL = meanL)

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

        val meanGarmentL = GarmentRecolorEngine.computeMeanGarmentLightness(source, w, h, mask, maskW, maskH)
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
            targetColorArgb = target,
            meanGarmentL = meanGarmentL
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
                    targetColorArgb = target,
                    meanGarmentL = meanGarmentL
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
