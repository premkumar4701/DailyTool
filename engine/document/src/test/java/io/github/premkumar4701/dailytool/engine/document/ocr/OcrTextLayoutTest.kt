package io.github.premkumar4701.dailytool.engine.document.ocr

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class OcrTextLayoutTest {

    @Test
    fun clustersReceiptRowsByVerticalOverlapAndJoinsColumnsWithPipe() {
        // Deliberately emitted out of order (column-wise, like ML Kit raw output)
        val raw = OcrRecognitionResult(
            blocks = listOf(
                OcrBlock(
                    lines = listOf(
                        OcrLine("Item", OcrRect(40f, 100f, 120f, 124f)),
                        OcrLine("Ghee", OcrRect(40f, 140f, 120f, 164f)),
                        OcrLine("Rice", OcrRect(40f, 180f, 120f, 204f)),
                    ),
                    box = OcrRect(40f, 100f, 120f, 204f),
                ),
                OcrBlock(
                    lines = listOf(
                        OcrLine("Amount", OcrRect(400f, 102f, 520f, 126f)),
                        OcrLine("1,971. 50", OcrRect(400f, 142f, 520f, 166f)),
                        OcrLine("7149.52", OcrRect(400f, 181f, 520f, 205f)),
                    ),
                    box = OcrRect(400f, 102f, 520f, 205f),
                ),
            )
        )

        val layout = OcrTextLayout.build(raw, pageWidth = 600f)
        val lines = layout.text.lines()
        assertEquals(3, lines.size)
        assertEquals("Item | Amount", lines[0])
        assertEquals("Ghee | 1,971.50", lines[1])
        assertEquals("Rice | 7149.52", lines[2])
        assertTrue(layout.hasUncertainAmount)
    }

    @Test
    fun detectsTwoColumnPageWithHeaderAndFooter() {
        val lines = listOf(
            OcrLine("Annual Report Header Spanning Full Page Width", OcrRect(40f, 20f, 560f, 44f)),
            OcrLine("Left col line 1", OcrRect(40f, 80f, 220f, 100f)),
            OcrLine("Left col line 2", OcrRect(40f, 110f, 220f, 130f)),
            OcrLine("Left col line 3", OcrRect(40f, 140f, 220f, 160f)),
            OcrLine("Right col line 1", OcrRect(340f, 80f, 520f, 100f)),
            OcrLine("Right col line 2", OcrRect(340f, 110f, 520f, 130f)),
            OcrLine("Right col line 3", OcrRect(340f, 140f, 520f, 160f)),
            OcrLine("Confidential Footer Spanning Full Page Width", OcrRect(40f, 220f, 560f, 244f)),
        )
        val layout = OcrTextLayout.build(
            OcrRecognitionResult(listOf(OcrBlock(lines, OcrRect(40f, 20f, 560f, 244f)))),
            pageWidth = 600f,
        )
        assertEquals(2, layout.columnCount)
        val out = layout.text.lines()
        assertEquals("Annual Report Header Spanning Full Page Width", out.first())
        assertTrue(out.indexOf("Left col line 3") < out.indexOf("Right col line 1"))
        assertEquals("Confidential Footer Spanning Full Page Width", out.last())
    }
}
