package io.github.premkumar4701.dailytool.core.modeldelivery

import com.google.android.play.core.assetpacks.model.AssetPackStorageMethod
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class PadPackInspectorTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    @Test
    fun `inspectAssetsDir rejects APK_ASSETS storage method`() {
        val dir = tempFolder.newFolder("apk_assets")
        File(dir, PadPackInspector.PROBE_FILE_NAME).writeBytes(ByteArray(64))

        val inspection = PadPackInspector.inspectAssetsDir(
            assetsPath = dir.absolutePath,
            storageMethod = AssetPackStorageMethod.APK_ASSETS
        )

        assertFalse(inspection.isMmapReady)
        assertNull(inspection.preferredMmapTarget)
    }

    @Test
    fun `inspectAssetsDir discovers gguf and probe files in STORAGE_FILES`() {
        val dir = tempFolder.newFolder("pad_files")
        val probe = File(dir, PadPackInspector.PROBE_FILE_NAME).apply { writeBytes(ByteArray(4096)) }
        val smallGguf = File(dir, "tiny.gguf").apply { writeBytes(ByteArray(128)) }
        val mainGguf = File(dir, "qwen2.5-1.5b.gguf").apply { writeBytes(ByteArray(1024)) }

        val inspection = PadPackInspector.inspectAssetsDir(
            assetsPath = dir.absolutePath,
            storageMethod = AssetPackStorageMethod.STORAGE_FILES
        )

        assertTrue(inspection.isMmapReady)
        assertEquals(2, inspection.ggufFiles.size)
        assertEquals(mainGguf.absolutePath, inspection.ggufFiles.first().absolutePath)
        assertEquals(smallGguf.absolutePath, inspection.ggufFiles.last().absolutePath)
        assertEquals(probe.absolutePath, inspection.probeFile?.absolutePath)
        assertEquals(mainGguf.absolutePath, inspection.preferredMmapTarget?.absolutePath)
    }

    @Test
    fun `inspectAssetsDir falls back to probe file when no gguf is present`() {
        val dir = tempFolder.newFolder("pad_probe_only")
        val probe = File(dir, PadPackInspector.PROBE_FILE_NAME).apply { writeBytes(ByteArray(4096)) }

        val inspection = PadPackInspector.inspectAssetsDir(
            assetsPath = dir.absolutePath,
            storageMethod = AssetPackStorageMethod.STORAGE_FILES
        )

        assertTrue(inspection.isMmapReady)
        assertTrue(inspection.ggufFiles.isEmpty())
        assertEquals(probe.absolutePath, inspection.preferredMmapTarget?.absolutePath)
    }
}
