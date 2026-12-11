package io.github.premkumar4701.dailytool.telemetry

import org.junit.Assert.assertEquals
import org.junit.Test

class ProcStatusParserTest {

    @Test
    fun `parse extracts RSS metrics in kB`() {
        val sample = """
            Name:   premkumar4701.d
            VmHWM:    1450200 kB
            VmRSS:    1320100 kB
            RssAnon:   320000 kB
            RssFile:   980100 kB
            RssShmem:   20000 kB
        """.trimIndent()

        val parsed = ProcStatusParser.parse(sample)

        assertEquals(1320100L, parsed.vmRssKb)
        assertEquals(1450200L, parsed.vmHwmKb)
        assertEquals(320000L, parsed.rssAnonKb)
        assertEquals(980100L, parsed.rssFileKb)
        assertEquals(20000L, parsed.rssShmemKb)
    }
}
