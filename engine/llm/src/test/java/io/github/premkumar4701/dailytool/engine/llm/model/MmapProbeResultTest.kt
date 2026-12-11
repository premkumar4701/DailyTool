package io.github.premkumar4701.dailytool.engine.llm.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class MmapProbeResultTest {

    @Test
    fun `parse extracts fields for success response`() {
        val ok = MmapProbeResult.parse(
            "/data/local/tmp/pad_mmap_probe.bin",
            "OK|sizeBytes=4096|mapUs=42|magic=PADMMAP1|path=/data/local/tmp/pad_mmap_probe.bin"
        )

        assertTrue(ok.success)
        assertEquals(4096L, ok.sizeBytes)
        assertEquals(42L, ok.mapDurationMicros)
        assertEquals("PADMMAP1", ok.magicHeader)
    }

    @Test
    fun `parse marks error response as failed`() {
        val err = MmapProbeResult.parse(
            "/missing.gguf",
            "ERR|open|errno=2 (No such file or directory)"
        )

        assertFalse(err.success)
        assertNotNull(err.rawReport)
    }
}
