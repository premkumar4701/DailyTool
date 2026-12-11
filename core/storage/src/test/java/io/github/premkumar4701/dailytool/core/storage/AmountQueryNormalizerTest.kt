package io.github.premkumar4701.dailytool.core.storage

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class AmountQueryNormalizerTest {

    @Test
    fun extractsNormalizedAmountTokens() {
        val text = "Retainer \$10,000, fee 10,000.50, and deposit \$5,000."
        val tokens = AmountQueryNormalizer.extractNormalizedTokens(text)

        assertTrue(tokens.contains("amt_usd_10000"))
        assertTrue(tokens.contains("amt_num_10000_50"))
        assertTrue(tokens.contains("amt_usd_5000"))
    }

    @Test
    fun normalizesAmountQueries() {
        assertEquals("amt_usd_10000", AmountQueryNormalizer.normalizeAmountQuery("\$10,000"))
        assertEquals("amt_num_10000_50", AmountQueryNormalizer.normalizeAmountQuery("10,000.50"))
        assertEquals("amt_usd_5000", AmountQueryNormalizer.normalizeAmountQuery("\$5,000"))
        assertEquals(null, AmountQueryNormalizer.normalizeAmountQuery("indemnification"))
    }
}
