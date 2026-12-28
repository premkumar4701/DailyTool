package io.github.premkumar4701.dailytool.engine.image

import io.github.premkumar4701.dailytool.engine.image.model.HeadHeightRange
import io.github.premkumar4701.dailytool.engine.image.model.PassportPhotoResult
import io.github.premkumar4701.dailytool.engine.image.model.PassportWarningCode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class HeadAwareCropperTest {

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

        fun addPerson(
            cx: Int,
            hairTop: Int,
            faceTop: Int,
            chinY: Int,
            shoulderBottom: Int,
            halfFaceW: Int,
            halfShoulderW: Int,
            includeLongHairSides: Boolean = false
        ) {
            // Shoulders / clothes
            setRect(cx - halfShoulderW, chinY, cx + halfShoulderW, shoulderBottom, SegmentationClass.CLOTHES)
            // Hair cap above face
            setRect(cx - halfFaceW - 4, hairTop, cx + halfFaceW + 4, faceTop + 4, SegmentationClass.HAIR)
            if (includeLongHairSides) {
                // Shoulder-length hair drapes well below chin; headBottom must stay at chinY.
                setRect(cx - halfFaceW - 6, faceTop, cx - halfFaceW, shoulderBottom - 4, SegmentationClass.HAIR)
                setRect(cx + halfFaceW, faceTop, cx + halfFaceW + 6, shoulderBottom - 4, SegmentationClass.HAIR)
            }
            // Symmetric face-skin region
            setRect(cx - halfFaceW, faceTop, cx + halfFaceW, chinY, SegmentationClass.FACE_SKIN)
        }
    }

    @Test
    fun `centered portrait hits US head height range with headroom and no warnings`() {
        val map = SyntheticClassMap(200, 200)
        // Hair 30..48, face 46..110 => headBox height = 80 (40% of source height)
        map.addPerson(
            cx = 100,
            hairTop = 30,
            faceTop = 46,
            chinY = 110,
            shoulderBottom = 195,
            halfFaceW = 24,
            halfShoulderW = 55
        )

        val analysis = HeadAwareCropper.analyzeAndPlan(
            sourceWidth = 2000,
            sourceHeight = 2000,
            maskWidth = map.width,
            maskHeight = map.height,
            classConfidences = map.data,
            targetWidthPx = 600,
            targetHeightPx = 600,
            headHeightRange = HeadHeightRange.US_VERIFIED
        )

        assertTrue(analysis.headDetection.hasFace)
        assertTrue(analysis.headDetection.hairIncluded)
        assertFalse(analysis.headDetection.isLikelyNotFrontal)
        assertFalse(analysis.components.hasMultiplePeople)
        assertFalse(analysis.cropPlan.usedFallbackCenterCrop)
        assertTrue(analysis.warnings.isEmpty())

        val headBox = analysis.headDetection.headBox!!
        assertEquals(30, headBox.top)
        assertEquals(110, headBox.bottom)

        assertTrue(
            "Head fraction ${analysis.cropPlan.measuredHeadFraction} should be inside 0.50..0.69",
            analysis.cropPlan.measuredHeadFraction in 0.50f..0.69f
        )
        // Face center X = 1000 px in source; crop must be centered on it.
        val cropCenterX = analysis.cropPlan.srcRect.left + analysis.cropPlan.srcRect.width / 2f
        assertEquals(1000f, cropCenterX, 15f)
        // Headroom must sit strictly above hair top (300 px in source).
        assertTrue(analysis.cropPlan.srcRect.top < 300)
        assertEquals(
            "head is 60% of the photo",
            PassportPhotoResult.formatHeadFractionMessage(0.595f)
        )
        assertEquals(
            "head is 58% of the photo",
            PassportPhotoResult.formatHeadFractionMessage(0.58f)
        )
    }

    @Test
    fun `off-center portrait shifts crop horizontally to center face and pads missing side`() {
        val map = SyntheticClassMap(200, 200)
        // Subject standing far right (cx=170)
        map.addPerson(
            cx = 170,
            hairTop = 40,
            faceTop = 55,
            chinY = 115,
            shoulderBottom = 195,
            halfFaceW = 20,
            halfShoulderW = 28
        )

        val analysis = HeadAwareCropper.analyzeAndPlan(
            sourceWidth = 2000,
            sourceHeight = 2000,
            maskWidth = map.width,
            maskHeight = map.height,
            classConfidences = map.data,
            targetWidthPx = 600,
            targetHeightPx = 600,
            headHeightRange = HeadHeightRange.US_VERIFIED
        )

        assertTrue(analysis.headDetection.hasFace)
        assertTrue(analysis.cropPlan.wasPadded)
        // srcRect extends beyond sourceWidth (2000) on the right so face stays centered.
        assertTrue(analysis.cropPlan.srcRect.left + analysis.cropPlan.srcRect.width > 2000)
        val cropCenterX = analysis.cropPlan.srcRect.left + analysis.cropPlan.srcRect.width / 2f
        assertEquals(1700f, cropCenterX, 15f)
        // destRect stops before 600 on the right, leaving background padding.
        assertTrue(analysis.cropPlan.destRect.left + analysis.cropPlan.destRect.width < 600)
    }

    @Test
    fun `small face warns FACE_TOO_SMALL and enforces 2x max upscale limit`() {
        val map = SyntheticClassMap(200, 200)
        // Face height = 20 px (10% of 200 px height -> < 15%), head height = 26 px.
        map.addPerson(
            cx = 100,
            hairTop = 74,
            faceTop = 80,
            chinY = 100,
            shoulderBottom = 160,
            halfFaceW = 8,
            halfShoulderW = 22
        )

        // Small source (400x400): desired cropH = (26*2)/0.595 = 87.4 => 600/87.4 = 6.86x upscale!
        val analysis = HeadAwareCropper.analyzeAndPlan(
            sourceWidth = 400,
            sourceHeight = 400,
            maskWidth = map.width,
            maskHeight = map.height,
            classConfidences = map.data,
            targetWidthPx = 600,
            targetHeightPx = 600,
            headHeightRange = HeadHeightRange.US_VERIFIED
        )

        assertTrue(analysis.headDetection.hasFace)
        assertTrue(analysis.headDetection.faceHeightFraction < 0.15f)
        assertTrue(analysis.cropPlan.upscaleClamped)
        assertTrue(analysis.cropPlan.scaleFactor <= HeadAwareCropper.MAX_UPSCALE_FACTOR + 0.01f)

        val codes = analysis.warnings.map { it.code }
        assertTrue(codes.contains(PassportWarningCode.FACE_TOO_SMALL))
        assertTrue(codes.contains(PassportWarningCode.UPSCALE_EXCEEDS_LIMIT))
    }

    @Test
    fun `no face warns NO_FACE_FOUND and falls back to center crop`() {
        val map = SyntheticClassMap(128, 128)
        // Only clothes/body blob, no FACE_SKIN anywhere.
        map.setRect(30, 50, 98, 120, SegmentationClass.CLOTHES)

        val analysis = HeadAwareCropper.analyzeAndPlan(
            sourceWidth = 1200,
            sourceHeight = 900,
            maskWidth = map.width,
            maskHeight = map.height,
            classConfidences = map.data,
            targetWidthPx = 600,
            targetHeightPx = 600,
            headHeightRange = HeadHeightRange.US_VERIFIED
        )

        assertFalse(analysis.headDetection.hasFace)
        assertNull(analysis.headDetection.faceBox)
        assertNull(analysis.headDetection.headBox)
        assertTrue(analysis.cropPlan.usedFallbackCenterCrop)
        assertEquals(CropRect(150, 0, 900, 900), analysis.cropPlan.srcRect)
        assertTrue(analysis.warnings.any { it.code == PassportWarningCode.NO_FACE_FOUND })
    }

    @Test
    fun `two people keeps only largest region, flags MULTIPLE_PEOPLE, and ignores smaller person face`() {
        val map = SyntheticClassMap(200, 200)
        // Smaller person placed FIRST (tests runner-up swap tracking!)
        map.addPerson(
            cx = 40,
            hairTop = 60,
            faceTop = 72,
            chinY = 110,
            shoulderBottom = 180,
            halfFaceW = 14,
            halfShoulderW = 24
        )
        // Larger main subject placed SECOND
        map.addPerson(
            cx = 145,
            hairTop = 30,
            faceTop = 45,
            chinY = 105,
            shoulderBottom = 195,
            halfFaceW = 22,
            halfShoulderW = 38
        )

        val analysis = HeadAwareCropper.analyzeAndPlan(
            sourceWidth = 2000,
            sourceHeight = 2000,
            maskWidth = map.width,
            maskHeight = map.height,
            classConfidences = map.data,
            targetWidthPx = 600,
            targetHeightPx = 600,
            headHeightRange = HeadHeightRange.US_VERIFIED
        )

        assertTrue(analysis.components.hasMultiplePeople)
        assertEquals(2, analysis.components.regionCount)
        assertTrue(analysis.components.removedSpeckPixels > 0)
        assertTrue(analysis.warnings.any { it.code == PassportWarningCode.MULTIPLE_PEOPLE })

        // Smaller person's pixel (cx=40, y=90) must be dropped; larger person's (cx=145, y=80) kept.
        assertFalse(analysis.components.keepMask[90 * map.width + 40])
        assertTrue(analysis.components.keepMask[80 * map.width + 145])

        // Face box must belong to the larger person around x=145.
        val face = analysis.headDetection.faceBox!!
        assertTrue(face.centerX > 120f)
    }

    @Test
    fun `stray background specks are removed without triggering MULTIPLE_PEOPLE`() {
        val map = SyntheticClassMap(128, 128)
        map.addPerson(
            cx = 64,
            hairTop = 18,
            faceTop = 30,
            chinY = 72,
            shoulderBottom = 124,
            halfFaceW = 16,
            halfShoulderW = 34
        )
        // Tiny disconnected speck in top-left corner (4x4 = 16 px)
        map.setRect(4, 4, 8, 8, SegmentationClass.OTHERS)

        val components = HeadAwareCropper.filterLargestForegroundComponent(
            maskWidth = map.width,
            maskHeight = map.height,
            classConfidences = map.data
        )
        assertEquals(2, components.regionCount)
        assertFalse(components.hasMultiplePeople)
        assertEquals(16, components.removedSpeckPixels)

        val alphaPixels = IntArray(map.width * map.height) { idx ->
            if (map.data[idx * map.classCount + SegmentationClass.BACKGROUND.index] < 0.5f) 0xFF000000.toInt() else 0
        }
        val zeroed = HeadAwareCropper.applyKeepMaskToAlphaPixels(alphaPixels, components.keepMask)
        assertEquals(16, zeroed)
        assertEquals(0, (alphaPixels[5 * map.width + 5] ushr 24) and 0xFF)
        assertEquals(255, (alphaPixels[60 * map.width + 64] ushr 24) and 0xFF)
    }

    @Test
    fun `head near image top pads above hair so full head is kept`() {
        val map = SyntheticClassMap(200, 200)
        // Hair starts right at y=0 (like IMG_20240325_190947461.MP.jpg)
        map.addPerson(
            cx = 100,
            hairTop = 0,
            faceTop = 14,
            chinY = 74,
            shoulderBottom = 190,
            halfFaceW = 22,
            halfShoulderW = 50
        )

        val analysis = HeadAwareCropper.analyzeAndPlan(
            sourceWidth = 3000,
            sourceHeight = 4000,
            maskWidth = map.width,
            maskHeight = map.height,
            classConfidences = map.data,
            targetWidthPx = 600,
            targetHeightPx = 600,
            headHeightRange = HeadHeightRange.US_VERIFIED
        )

        assertTrue(analysis.headDetection.hasFace)
        assertEquals(0, analysis.headDetection.headBox!!.top)
        assertTrue(analysis.cropPlan.wasPadded)
        // Negative srcRect.top means background headroom padding above hair instead of clipping!
        assertTrue("Expected negative top for headroom, got ${analysis.cropPlan.srcRect.top}", analysis.cropPlan.srcRect.top < 0)
        assertEquals(0, analysis.cropPlan.sampleRect.top)
        assertTrue("Expected destRect.top > 0 for headroom padding", analysis.cropPlan.destRect.top > 0)
        assertTrue(analysis.cropPlan.measuredHeadFraction in 0.50f..0.69f)
    }

    @Test
    fun `long hair draping below chin does not stretch headBox below chin`() {
        val map = SyntheticClassMap(200, 200)
        map.addPerson(
            cx = 100,
            hairTop = 20,
            faceTop = 36,
            chinY = 96,
            shoulderBottom = 185,
            halfFaceW = 20,
            halfShoulderW = 48,
            includeLongHairSides = true
        )

        val detection = HeadAwareCropper.detectHead(
            maskWidth = map.width,
            maskHeight = map.height,
            classConfidences = map.data
        )
        assertTrue(detection.hasFace)
        val headBox = detection.headBox!!
        assertEquals(20, headBox.top)
        assertEquals(96, headBox.bottom)
    }

    @Test
    fun `asymmetric face triggers approximate NOT_FRONTAL warning`() {
        val map = SyntheticClassMap(160, 160)
        // Build an L-shaped lopsided face mask where one half has far more mass than the other.
        map.setRect(60, 40, 82, 100, SegmentationClass.FACE_SKIN)
        map.setRect(82, 40, 110, 56, SegmentationClass.FACE_SKIN)
        map.setRect(55, 25, 112, 42, SegmentationClass.HAIR)
        map.setRect(40, 100, 120, 155, SegmentationClass.CLOTHES)

        val analysis = HeadAwareCropper.analyzeAndPlan(
            sourceWidth = 1600,
            sourceHeight = 1600,
            maskWidth = map.width,
            maskHeight = map.height,
            classConfidences = map.data,
            targetWidthPx = 600,
            targetHeightPx = 600,
            headHeightRange = HeadHeightRange.UNVERIFIED_DEFAULT
        )

        val notFrontal = analysis.warnings.firstOrNull { it.code == PassportWarningCode.NOT_FRONTAL }
        assertNotNull("Expected NOT_FRONTAL warning for lopsided face", notFrontal)
        assertTrue(notFrontal!!.isApproximate)
        assertTrue(analysis.warnings.any { it.code == PassportWarningCode.UNVERIFIED_HEAD_RANGE })
    }

    @Test
    fun `quality metrics flag dark and blurry buffers approximately`() {
        val w = 32
        val h = 32
        // Completely uniform dark image (luma=20, Laplacian variance=0)
        val darkBlur = IntArray(w * h) { 0xFF141414.toInt() }
        val bad = HeadAwareCropper.computeImageQualityMetrics(darkBlur, w, h)
        assertTrue(bad.isTooDark)
        assertTrue(bad.isTooBlurry)

        // Bright sharp checkerboard image
        val sharpBright = IntArray(w * h) { idx ->
            val x = idx % w
            val y = idx / w
            if ((x + y) % 2 == 0) 0xFFFFFFFF.toInt() else 0xFF808080.toInt()
        }
        val good = HeadAwareCropper.computeImageQualityMetrics(sharpBright, w, h)
        assertFalse(good.isTooDark)
        assertFalse(good.isTooBlurry)
    }
}
