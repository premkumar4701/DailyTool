package io.github.premkumar4701.dailytool.engine.document.ocr

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class OcrNumberCleanupTest {

    @Test
    fun removesOnlyWhitespaceInsideNumbersDatesTimesAndPhones() {
        val num = OcrNumberCleanup.cleanLine("Subtotal 1,971. 50 and Grand 1 , 234 , 567 . 89")
        assertEquals("Subtotal 1,971.50 and Grand 1,234,567.89", num.text)
        assertTrue(OcrLineFlag.OCR_APPROXIMATE in num.flags)

        val date = OcrNumberCleanup.cleanLine("Date: 19/ 12/2026 and Alt: 19 - 12 - 2026")
        assertEquals("Date: 19/12/2026 and Alt: 19-12-2026", date.text)

        val time = OcrNumberCleanup.cleanLine("Time: 18 : 42:15 (09 : 30)")
        assertEquals("Time: 18:42:15 (09:30)", time.text)

        val phone = OcrNumberCleanup.cleanLine("Tel: 080-4123- 7890")
        assertEquals("Tel: 080-4123-7890", phone.text)
    }

    @Test
    fun flagsLikelyMisreadRupeeMarkersWithoutModifyingDigits() {
        val cases = listOf(
            "Total 7149.52",
            "Grand Total 31144",
            "Paid R120.00",
            "Net F450",
            "Amount due 3116",
        )
        for (raw in cases) {
            val cleaned = OcrNumberCleanup.cleanLine(raw)
            assertEquals("Digits must NEVER be altered for '$raw'", raw, cleaned.text)
            assertTrue("Expected AMOUNT_UNCERTAIN for '$raw'", cleaned.hasUncertainAmount)
            assertTrue(OcrLineFlag.OCR_APPROXIMATE in cleaned.flags)
        }

        val normal = OcrNumberCleanup.cleanLine("Invoice year 2026 ref AB-12")
        assertEquals("Invoice year 2026 ref AB-12", normal.text)
        assertTrue(OcrLineFlag.OCR_APPROXIMATE in normal.flags)
        assertFalse(normal.hasUncertainAmount)

        val explicitInr = OcrNumberCleanup.cleanLine("2 | INR 300.00 | 0.0% | 600.00")
        assertFalse("Explicit INR 300.00 should not trigger AMOUNT_UNCERTAIN", explicitInr.hasUncertainAmount)
    }
}
