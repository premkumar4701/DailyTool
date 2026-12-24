package io.github.premkumar4701.dailytool.core.modeldelivery

import io.github.premkumar4701.dailytool.core.modeldelivery.model.AllowlistedModel
import io.github.premkumar4701.dailytool.core.modeldelivery.model.ModelAllowlist
import io.github.premkumar4701.dailytool.core.modeldelivery.model.ModelErrorReason
import io.github.premkumar4701.dailytool.core.modeldelivery.model.ModelRequiredConfig
import io.github.premkumar4701.dailytool.core.modeldelivery.model.ModelVerificationMarkerStore
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.ByteArrayInputStream
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.security.MessageDigest

class SafModelImporterTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    private fun sha256(bytes: ByteArray): String =
        MessageDigest.getInstance("SHA-256").digest(bytes)
            .joinToString("") { "%02x".format(it) }

    private fun allowlistFor(bytes: ByteArray, id: String = "q4", fileName: String = "qwen_q4.gguf") =
        ModelAllowlist(
            schemaVersion = 1,
            defaultModelId = id,
            models = listOf(
                AllowlistedModel(
                    id = id,
                    displayName = "Test Model",
                    fileName = fileName,
                    sizeBytes = bytes.size.toLong(),
                    sha256 = sha256(bytes),
                    tier = "default",
                    requiredConfig = ModelRequiredConfig(2048, 512, false)
                )
            )
        )

    private fun tempFilesIn(dir: File): List<File> =
        dir.listFiles()?.filter {
            it.name.startsWith(SafModelImporter.TEMP_PREFIX) || it.name.endsWith(SafModelImporter.TEMP_SUFFIX)
        }.orEmpty()

    @Test
    fun `valid import copies with progress, verifies SHA-256, renames atomically, and writes marker`() {
        val dir = tempFolder.newFolder("import_ok")
        val payload = ByteArray(1024 * 64) { (it % 251).toByte() }
        val allowlist = allowlistFor(payload)
        val events = mutableListOf<ModelImportEvent>()

        val result = SafModelImporter.importStream(
            modelsDir = dir,
            openInputStream = { ByteArrayInputStream(payload) },
            reportedSizeBytes = payload.size.toLong(),
            availableSpaceBytes = payload.size.toLong() + 10_000L,
            safetyMarginBytes = 1_000L,
            bufferSizeBytes = 4_096,
            allowlist = allowlist,
            nowMs = { 123_456L },
            onEvent = { events.add(it) }
        )

        assertTrue("Expected Success, got $result", result is ModelImportResult.Success)
        val ok = result as ModelImportResult.Success
        assertEquals("q4", ok.modelId)
        assertEquals(sha256(payload), ok.sha256)
        assertEquals(payload.size.toLong(), ok.sizeBytes)
        assertTrue(File(ok.path).exists())
        assertTrue(events.any { it is ModelImportEvent.Importing && it.progress >= 1f })
        assertTrue(events.any { it is ModelImportEvent.Verifying })
        assertTrue("No temp files may remain", tempFilesIn(dir).isEmpty())

        val marker = ModelVerificationMarkerStore(dir).checkCheapStartup(allowlist)
        assertNotNull(marker)
        assertEquals(ok.path, marker!!.filePath)
        assertEquals(ok.sha256, marker.sha256)
    }

    @Test
    fun `storage-full rejects before reading stream or creating temp files`() {
        val dir = tempFolder.newFolder("import_full")
        val payload = ByteArray(1024) { 1 }
        var streamOpened = false

        val result = SafModelImporter.importStream(
            modelsDir = dir,
            openInputStream = {
                streamOpened = true
                ByteArrayInputStream(payload)
            },
            reportedSizeBytes = payload.size.toLong(),
            availableSpaceBytes = payload.size.toLong() + SafModelImporter.SAFETY_MARGIN_BYTES - 1L,
            allowlist = allowlistFor(payload)
        )

        assertFalse("Stream must not be opened when storage is insufficient", streamOpened)
        assertTrue(result is ModelImportResult.Failure)
        val reason = (result as ModelImportResult.Failure).reason
        assertTrue("Expected InsufficientStorage, got $reason", reason is ModelErrorReason.InsufficientStorage)
        assertTrue(tempFilesIn(dir).isEmpty())
    }

    @Test
    fun `cancel mid-copy deletes temp file and preserves existing model`() {
        val dir = tempFolder.newFolder("import_cancel")
        val payload = ByteArray(32 * 1024) { (it % 127).toByte() }
        val existing = File(dir, "qwen_q4.gguf").apply { writeBytes("existing-good".toByteArray()) }
        var cancelled = false
        var chunks = 0

        val stream = object : InputStream() {
            private var pos = 0
            override fun read(): Int = if (pos < payload.size) payload[pos++].toInt() and 0xFF else -1
            override fun read(b: ByteArray, off: Int, len: Int): Int {
                if (pos >= payload.size) return -1
                val take = minOf(len, 4096, payload.size - pos)
                System.arraycopy(payload, pos, b, off, take)
                pos += take
                chunks++
                if (chunks == 2) cancelled = true
                return take
            }
        }

        val result = SafModelImporter.importStream(
            modelsDir = dir,
            openInputStream = { stream },
            reportedSizeBytes = payload.size.toLong(),
            availableSpaceBytes = payload.size.toLong() + 10_000L,
            safetyMarginBytes = 1_000L,
            bufferSizeBytes = 4_096,
            allowlist = allowlistFor(payload),
            isCancelled = { cancelled }
        )

        assertEquals(ModelImportResult.Cancelled, result)
        assertTrue("Temp file must be deleted on cancel", tempFilesIn(dir).isEmpty())
        assertEquals("existing-good", existing.readText())
    }

    @Test
    fun `hash mismatch when size matches allowlisted model returns HashMismatch and deletes temp file`() {
        val dir = tempFolder.newFolder("import_mismatch")
        val expected = ByteArray(8_192) { 7 }
        val corrupted = expected.copyOf().also { it[100] = 8 }

        val result = SafModelImporter.importStream(
            modelsDir = dir,
            openInputStream = { ByteArrayInputStream(corrupted) },
            reportedSizeBytes = corrupted.size.toLong(),
            availableSpaceBytes = corrupted.size.toLong() + 10_000L,
            safetyMarginBytes = 1_000L,
            allowlist = allowlistFor(expected)
        )

        assertTrue(result is ModelImportResult.Failure)
        val reason = (result as ModelImportResult.Failure).reason
        assertTrue("Expected HashMismatch, got $reason", reason is ModelErrorReason.HashMismatch)
        assertEquals(sha256(expected), (reason as ModelErrorReason.HashMismatch).expectedSha256)
        assertEquals(sha256(corrupted), reason.actualSha256)
        assertTrue(tempFilesIn(dir).isEmpty())
        assertFalse(File(dir, "qwen_q4.gguf").exists())
    }

    @Test
    fun `unknown model returns UnsupportedModel with clear message and deletes temp file`() {
        val dir = tempFolder.newFolder("import_unknown")
        val known = ByteArray(8_192) { 1 }
        val unknown = ByteArray(12_345) { 9 }

        val result = SafModelImporter.importStream(
            modelsDir = dir,
            openInputStream = { ByteArrayInputStream(unknown) },
            reportedSizeBytes = unknown.size.toLong(),
            reportedFileName = "some_other_model.gguf",
            availableSpaceBytes = unknown.size.toLong() + 10_000L,
            safetyMarginBytes = 1_000L,
            allowlist = allowlistFor(known)
        )

        assertTrue(result is ModelImportResult.Failure)
        val reason = (result as ModelImportResult.Failure).reason
        assertTrue("Expected UnsupportedModel, got $reason", reason is ModelErrorReason.UnsupportedModel)
        assertTrue(reason.message.contains("Unsupported model", ignoreCase = true))
        assertTrue(tempFilesIn(dir).isEmpty())
    }

    @Test
    fun `IOException ENOSPC maps to InsufficientStorage and cleans up temp file`() {
        val dir = tempFolder.newFolder("import_enospc")
        val payload = ByteArray(4_096) { 3 }
        val failingStream = object : InputStream() {
            override fun read(): Int = throw IOException("write failed: ENOSPC (No space left on device)")
        }

        val result = SafModelImporter.importStream(
            modelsDir = dir,
            openInputStream = { failingStream },
            reportedSizeBytes = payload.size.toLong(),
            availableSpaceBytes = 100_000L,
            safetyMarginBytes = 1_000L,
            allowlist = allowlistFor(payload)
        )

        assertTrue(result is ModelImportResult.Failure)
        assertTrue((result as ModelImportResult.Failure).reason is ModelErrorReason.InsufficientStorage)
        assertTrue(tempFilesIn(dir).isEmpty())
    }

    @Test
    fun `cleanupTempFiles removes stale partial files and preserves verified model and marker`() {
        val dir = tempFolder.newFolder("import_cleanup")
        val stale1 = File(dir, ".import_abc.gguf.tmp").apply { writeBytes(ByteArray(128)) }
        val stale2 = File(dir, "old.tmp").apply { writeBytes(ByteArray(64)) }
        val goodModel = File(dir, "qwen_q4.gguf").apply { writeBytes(ByteArray(256)) }
        val marker = File(dir, ModelVerificationMarkerStore.DEFAULT_MARKER_FILE_NAME).apply { writeText("{}") }

        val deleted = SafModelImporter.cleanupTempFiles(dir)

        assertEquals(2, deleted)
        assertFalse(stale1.exists())
        assertFalse(stale2.exists())
        assertTrue(goodModel.exists())
        assertTrue(marker.exists())
    }
}
