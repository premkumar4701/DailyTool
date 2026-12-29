package io.github.premkumar4701.dailytool.engine.document.ocr

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class OcrRotationAndBitmapTest {

    private class FakeRecognizer(
        private val byRotation: Map<Int, OcrRecognitionResult>,
    ) : OcrRecognizer {
        val calls = mutableListOf<Int>()
        override fun recognize(bitmapHandle: Any, rotationDegrees: Int): OcrRecognitionResult {
            calls.add(rotationDegrees)
            return byRotation[rotationDegrees] ?: OcrRecognitionResult(emptyList(), rotationDegrees)
        }
        override fun close() = Unit
    }

    private fun resultWith(text: String, confidence: Float?): OcrRecognitionResult =
        OcrRecognitionResult(
            blocks = listOf(
                OcrBlock(
                    lines = listOf(OcrLine(text, OcrRect(10f, 10f, 200f, 30f), confidence = confidence)),
                    box = OcrRect(10f, 10f, 200f, 30f),
                )
            )
        )

    @Test
    fun acceptsInitialOrientationWhenYieldAndConfidenceAreStrong() {
        val fake = FakeRecognizer(
            mapOf(0 to resultWith("Invoice total payable is 1,250.00 due in thirty days.", confidence = 0.92f))
        )
        val scored = OcrRotationStrategy.recognizeWithRetry(fake, Any(), baseRotationDegrees = 0)
        assertEquals(listOf(0), fake.calls)
        assertEquals(0, scored?.rotationUsed)
    }

    @Test
    fun retries90180270WhenInitialIsWeakAndKeepsBestOrientation() {
        val fake = FakeRecognizer(
            mapOf(
                0 to resultWith("|||", confidence = 0.25f),
                90 to resultWith("Invoice 2026: Total amount 1,971.50 paid in full today.", confidence = 0.90f),
                180 to resultWith("x y", confidence = 0.30f),
                270 to resultWith("short text", confidence = 0.50f),
            )
        )
        val scored = OcrRotationStrategy.recognizeWithRetry(fake, Any(), baseRotationDegrees = 0)
        assertEquals(listOf(0, 90, 180, 270), fake.calls)
        assertEquals(90, scored?.rotationUsed)
        assertTrue(scored!!.layout.text.contains("1,971.50"))
    }

    @Test
    fun respectsCancellationBetweenRotationAttempts() {
        var count = 0
        val fake = FakeRecognizer(mapOf(0 to resultWith("x", confidence = 0.2f)))
        val scored = OcrRotationStrategy.recognizeWithRetry(
            recognizer = fake,
            bitmapHandle = Any(),
            baseRotationDegrees = 0,
            isCancelled = { ++count > 1 },
        )
        assertNull(scored)
        assertEquals(listOf(0), fake.calls)
    }

    @Test
    fun singleBitmapSlotNeverHoldsMoreThanOneLiveBitmap() {
        var live = 0
        var maxLive = 0
        var allocations = 0

        data class FakeBmp(val w: Int, val h: Int)

        val slot = SingleBitmapSlot(
            widthOf = { it.w },
            heightOf = { it.h },
            create = { w, h ->
                allocations++
                live++
                if (live > maxLive) maxLive = live
                FakeBmp(w, h)
            },
            recycle = {
                live--
            },
        )

        slot.use {
            // Same size reused across 5 pages -> single allocation!
            repeat(5) { itSlot ->
                val b = slot.acquire(1000, 1400)
                assertEquals(1000, b.w)
                assertEquals(1, live)
            }
            assertEquals(1, allocations)

            // Size changes -> old recycled BEFORE new allocated!
            repeat(5) { i ->
                val b = slot.acquire(800 + i * 50, 1200)
                assertEquals(800 + i * 50, b.w)
                assertEquals(1, live)
            }
        }
        assertEquals(0, live)
        assertEquals("Never more than 1 bitmap alive simultaneously", 1, maxLive)
    }

    @Test
    fun computeRenderSizeTargets300DpiAndCapsLongSideAt3000Px() {
        // US Letter (612 x 792 pt) at 300 dpi -> 2550 x 3300 -> capped at 3000 long side!
        val (w, h) = PdfRendererOcrBridge.computeRenderSize(612, 792, targetDpi = 300f, maxLongSidePx = 3000)
        assertEquals(3000, h)
        assertTrue(w in 2300..2330)

        // Small page (300 x 400 pt) at 300 dpi -> 1250 x 1667 (< 3000, uncapped)
        val (sw, sh) = PdfRendererOcrBridge.computeRenderSize(300, 400, targetDpi = 300f, maxLongSidePx = 3000)
        assertEquals(1250, sw)
        assertEquals(1667, sh)
    }
}
