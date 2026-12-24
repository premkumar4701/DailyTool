package io.github.premkumar4701.dailytool.core.modeldelivery

import io.github.premkumar4701.dailytool.core.modeldelivery.model.ModelAllowlist
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class ModelAllowlistTest {

    private fun readAssetManifest(): String {
        val candidates = listOf(
            File("src/main/assets/model_allowlist.json"),
            File("core/modeldelivery/src/main/assets/model_allowlist.json")
        )
        val file = candidates.firstOrNull { it.exists() }
            ?: error("Could not locate model_allowlist.json from ${File(".").absolutePath}")
        return file.readText()
    }

    @Test
    fun `asset manifest parses Q4_K_M default and Q3_K_M low-RAM with real Q3 hash`() {
        val allowlist = ModelAllowlist.parse(readAssetManifest())

        assertEquals(1, allowlist.schemaVersion)
        assertEquals("qwen2.5-1.5b-instruct-q4_k_m", allowlist.defaultModelId)
        assertEquals(2, allowlist.models.size)

        val q4 = allowlist.findById("qwen2.5-1.5b-instruct-q4_k_m")
        assertNotNull(q4)
        assertEquals("qwen2.5-1.5b-instruct-q4_k_m.gguf", q4!!.fileName)
        assertEquals(1_117_320_736L, q4.sizeBytes)
        assertTrue(q4.hasValidSha256)
        assertEquals(
            "6a1a2eb6d15622bf3c96857206351ba97e1af16c30d7a74ee38970e434e9407e",
            q4.sha256
        )
        assertEquals(2048, q4.requiredConfig.nCtx)
        assertEquals(512, q4.requiredConfig.nBatch)
        assertFalse(q4.requiredConfig.useExtraBufts)

        val q3 = allowlist.findById("qwen2.5-1.5b-instruct-q3_k_m")
        assertNotNull(q3)
        assertEquals("qwen2.5-1.5b-instruct-q3_k_m.gguf", q3!!.fileName)
        assertEquals(924_455_968L, q3.sizeBytes)
        assertTrue(q3.hasValidSha256)
        assertEquals(
            "58cb5c05ecef48e82961f1a2be6544145ea26136f69dddda4bbbd092f0e4b993",
            q3.sha256
        )
        assertEquals(2048, q3.requiredConfig.nCtx)
        assertEquals(512, q3.requiredConfig.nBatch)
        assertFalse(q3.requiredConfig.useExtraBufts)
    }

    @Test
    fun `matchBySha256 is case-insensitive and fails closed for placeholders`() {
        val allowlist = ModelAllowlist.parse(
            """
            {
              "schemaVersion": 1,
              "defaultModelId": "m1",
              "models": [
                {
                  "id": "placeholder",
                  "displayName": "Placeholder",
                  "fileName": "placeholder.gguf",
                  "sizeBytes": 100,
                  "sha256": "PENDING_REAL_HASH_FROM_DEVICE",
                  "tier": "default",
                  "requiredConfig": { "nCtx": 2048, "nBatch": 512, "useExtraBufts": false }
                },
                {
                  "id": "real",
                  "displayName": "Real",
                  "fileName": "real.gguf",
                  "sizeBytes": 100,
                  "sha256": "abcdef0123456789abcdef0123456789abcdef0123456789abcdef0123456789",
                  "tier": "low_ram",
                  "requiredConfig": { "nCtx": 2048, "nBatch": 512, "useExtraBufts": false }
                }
              ]
            }
            """.trimIndent()
        )

        assertFalse(allowlist.findById("placeholder")!!.hasValidSha256)
        assertNull(allowlist.matchBySha256("PENDING_REAL_HASH_FROM_DEVICE"))
        assertEquals(
            "real",
            allowlist.matchBySha256("ABCDEF0123456789ABCDEF0123456789ABCDEF0123456789ABCDEF0123456789")?.id
        )
        assertNull(allowlist.matchBySha256("0000000000000000000000000000000000000000000000000000000000000000"))
    }

    @Test(expected = IllegalArgumentException::class)
    fun `parse rejects empty models list`() {
        ModelAllowlist.parse("""{"schemaVersion":1,"defaultModelId":"x","models":[]}""")
    }

    @Test(expected = IllegalArgumentException::class)
    fun `parse rejects malformed JSON`() {
        ModelAllowlist.parse("""{"schemaVersion":1""")
    }
}
