package io.github.premkumar4701.dailytool.engine.image.inpaint

import io.github.premkumar4701.dailytool.engine.image.model.InpaintWarningCode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class InpaintGeometryTest {

    @Test
    fun `elliptical mask excludes rectangle corners and feathers edges cleanly`() {
        val roiW = 64
        val roiH = 64
        val box = InpaintBox(x1 = 16, y1 = 16, x2 = 48, y2 = 48)
        val mask = InpaintGeometry.buildEllipticalFeatheredMask(roiW, roiH, box)

        // Center of ellipse is fully masked.
        val centerIdx = 32 * roiW + 32
        assertEquals(255.toByte(), mask.nativeMask[centerIdx])
        assertEquals(1f, mask.featherAlpha[centerIdx], 0.001f)

        // Rectangle corners must be strictly excluded (ellipse, not rectangle!).
        val corners = listOf(
            16 * roiW + 16,
            16 * roiW + 47,
            47 * roiW + 16,
            47 * roiW + 47
        )
        for (idx in corners) {
            assertEquals("Corner should be 0 in native mask", 0.toByte(), mask.nativeMask[idx])
            assertEquals("Corner should be 0f in feather alpha", 0f, mask.featherAlpha[idx], 0f)
        }

        // Every pixel with nativeMask == 0 must have featherAlpha == 0f.
        var hasSoftEdge = false
        for (i in 0 until roiW * roiH) {
            if (mask.nativeMask[i] == 0.toByte()) {
                assertEquals(0f, mask.featherAlpha[i], 0f)
            } else if (mask.featherAlpha[i] in 0.05f..0.95f) {
                hasSoftEdge = true
            }
        }
        assertTrue("Expected feathered transition pixels near ellipse boundary", hasSoftEdge)
        assertTrue(mask.maskedPixelCount < box.area.toInt())
    }

    @Test
    fun `ROI computation pads 1x per side, enforces 64 to 512 bounds, and clamps inside image`() {
        // Normal 36x36 box -> 108x108 ROI centered on box.
        val normal = InpaintGeometry.plan(InpaintBox(412, 580, 448, 616), 3000, 4000)
        assertEquals(108, normal.roiRect.width)
        assertEquals(108, normal.roiRect.height)
        assertFalse(normal.roiTruncated)
        assertTrue(normal.warnings.isEmpty())

        // Tiny 4x4 box -> ROI raised to 64x64 min, emits TINY_BOX warning.
        val tiny = InpaintGeometry.plan(InpaintBox(100, 100, 104, 104), 1000, 1000)
        assertEquals(64, tiny.roiRect.width)
        assertEquals(64, tiny.roiRect.height)
        assertTrue(tiny.warnings.any { it.code == InpaintWarningCode.TINY_BOX })

        // Edge box at (0, 0, 20, 20) -> ROI clamped cleanly inside image with top/left = 0.
        val edge = InpaintGeometry.plan(InpaintBox(0, 0, 20, 20), 1000, 1000)
        assertEquals(0, edge.roiRect.left)
        assertEquals(0, edge.roiRect.top)
        assertEquals(64, edge.roiRect.width)
        assertEquals(64, edge.roiRect.height)

        // Large box (> 15% side, > 512 px wide) -> capped at 512 px ROI, warns LARGE_AREA + ROI_TRUNCATED.
        val large = InpaintGeometry.plan(InpaintBox(100, 100, 700, 260), 2000, 2000)
        assertEquals(512, large.roiRect.width)
        assertEquals(480, large.roiRect.height)
        assertTrue(large.roiTruncated)
        val codes = large.warnings.map { it.code }
        assertTrue(codes.contains(InpaintWarningCode.LARGE_AREA))
        assertTrue(codes.contains(InpaintWarningCode.ROI_TRUNCATED))
    }

    @Test
    fun `clamping warns when box is mostly or completely outside image`() {
        val partial = InpaintGeometry.plan(InpaintBox(-80, 100, 20, 200), 1000, 1000)
        assertEquals(0.2f, partial.clamped.overlapFraction, 0.01f)
        assertTrue(partial.clamped.isMostlyOutside)
        assertFalse(partial.clamped.isCompletelyOutside)
        assertTrue(partial.warnings.any { it.code == InpaintWarningCode.BOX_MOSTLY_OUTSIDE })

        val outside = InpaintGeometry.plan(InpaintBox(1200, 1200, 1300, 1300), 1000, 1000)
        assertTrue(outside.clamped.isCompletelyOutside)
        assertEquals(0, outside.roiRect.width)
        assertTrue(outside.warnings.any { it.code == InpaintWarningCode.BOX_MOSTLY_OUTSIDE })
    }

    @Test
    fun `blendInpaintedRoi keeps every pixel outside the mask bit-identical`() {
        val w = 64
        val h = 64
        val box = InpaintBox(16, 16, 48, 48)
        val mask = InpaintGeometry.buildEllipticalFeatheredMask(w, h, box)

        val original = IntArray(w * h) { idx ->
            (0xFF shl 24) or ((idx * 31 and 0xFF) shl 16) or ((idx * 17 and 0xFF) shl 8) or (idx * 53 and 0xFF)
        }
        // Synthetic native output fills everything with bright magenta to prove non-masked pixels never change!
        val syntheticInpainted = IntArray(w * h) { 0xFFFF00FF.toInt() }
        val blended = InpaintGeometry.blendInpaintedRoi(original, syntheticInpainted, mask.featherAlpha)

        for (i in 0 until w * h) {
            if (mask.nativeMask[i] == 0.toByte()) {
                assertEquals("Pixel $i outside mask must stay bit-identical", original[i], blended[i])
            }
        }
        // Center pixel inside mask must match the inpainted color exactly.
        assertEquals(0xFFFF00FF.toInt(), blended[32 * w + 32])
    }

    @Test
    fun `radius scales smoothly with box size within 3 to 12`() {
        assertEquals(3.0, InpaintGeometry.computeInpaintRadius(InpaintBox(0, 0, 10, 10)), 0.01)
        assertEquals(6.0, InpaintGeometry.computeInpaintRadius(InpaintBox(0, 0, 50, 80)), 0.01)
        assertEquals(12.0, InpaintGeometry.computeInpaintRadius(InpaintBox(0, 0, 300, 400)), 0.01)
    }

    @Test
    fun `EXIF coordinate mapping round-trips accurately across all 8 orientations`() {
        val orientations = listOf(
            InpaintGeometry.EXIF_NORMAL,
            InpaintGeometry.EXIF_FLIP_HORIZONTAL,
            InpaintGeometry.EXIF_ROTATE_180,
            InpaintGeometry.EXIF_FLIP_VERTICAL,
            InpaintGeometry.EXIF_TRANSPOSE,
            InpaintGeometry.EXIF_ROTATE_90,
            InpaintGeometry.EXIF_TRANSVERSE,
            InpaintGeometry.EXIF_ROTATE_270
        )
        val dispW = 300
        val dispH = 400
        val box = InpaintBox(x1 = 40, y1 = 80, x2 = 100, y2 = 150)

        for (orientation in orientations) {
            val swaps = orientation in setOf(
                InpaintGeometry.EXIF_TRANSPOSE,
                InpaintGeometry.EXIF_ROTATE_90,
                InpaintGeometry.EXIF_TRANSVERSE,
                InpaintGeometry.EXIF_ROTATE_270
            )
            val rawW = if (swaps) dispH else dispW
            val rawH = if (swaps) dispW else dispH

            val rawBox = InpaintGeometry.mapDisplayedBoxToRaw(box, dispW, dispH, orientation)
            assertTrue("rawBox out of bounds for orientation $orientation: $rawBox", rawBox.x1 >= 0 && rawBox.y1 >= 0 && rawBox.x2 <= rawW && rawBox.y2 <= rawH)

            val roundTrip = InpaintGeometry.mapRawBoxToDisplayed(rawBox, rawW, rawH, orientation)
            assertEquals("Round-trip mismatch for orientation $orientation", box, roundTrip)
        }
    }
}
