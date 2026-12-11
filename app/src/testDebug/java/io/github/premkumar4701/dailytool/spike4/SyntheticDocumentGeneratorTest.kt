package io.github.premkumar4701.dailytool.spike4

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SyntheticDocumentGeneratorTest {

    @Test
    fun generatesHundredPagesDeterministically() {
        val pages = SyntheticDocumentGenerator.generate(100)
        assertEquals(100, pages.size)
        assertTrue(pages[9].content.contains("\$10,000"))
        assertTrue(pages[21].content.contains("10,000.50"))
        assertTrue(pages[30].content.contains("\$5,000"))
    }
}
