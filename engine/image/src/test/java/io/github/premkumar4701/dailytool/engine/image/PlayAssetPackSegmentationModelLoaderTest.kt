package io.github.premkumar4701.dailytool.engine.image

import com.google.android.play.core.assetpacks.model.AssetPackStorageMethod
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.io.FileNotFoundException
import java.nio.ByteBuffer
import java.nio.MappedByteBuffer

class PlayAssetPackSegmentationModelLoaderTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    @Test
    fun `loads model via zero-copy FileChannel mmap when PAD pack uses STORAGE_FILES`() {
        val packDir = tempFolder.newFolder("image_models")
        val payload = byteArrayOf(0x54, 0x46, 0x4C, 0x33, 1, 2, 3, 4)
        File(packDir, "selfie_multiclass_256x256.tflite").writeBytes(payload)

        val loader = PlayAssetPackSegmentationModelLoader(
            packName = "image_models",
            assetPath = "selfie_multiclass_256x256.tflite",
            packLocationProvider = {
                PackLocationInfo(
                    assetsPath = packDir.absolutePath,
                    storageMethod = AssetPackStorageMethod.STORAGE_FILES
                )
            },
            assetAvailabilityChecker = { PlayAssetPackSegmentationModelLoader.AssetProbeResult.MISSING },
            assetFdMapper = { error("Should not fall back to AssetManager") },
            assetStreamReader = { error("Should not fall back to stream") }
        )

        val availability = loader.checkAvailability()
        assertTrue(availability is SegmentationModelState.Ready)
        assertTrue((availability as SegmentationModelState.Ready).zeroCopyMmap)

        val buffer = loader.loadModelBuffer()
        assertTrue("Expected zero-copy MappedByteBuffer", buffer is MappedByteBuffer)
        val readBack = ByteArray(buffer.remaining())
        buffer.get(readBack)
        assertArrayEquals(payload, readBack)

        val info = loader.lastLoadInfo
        assertNotNull(info)
        assertTrue(info!!.zeroCopyMmap)
        assertTrue(info.sourceDescription.contains("STORAGE_FILES"))
    }

    @Test
    fun `loads install-time APK_ASSETS via uncompressed openFd mmap`() {
        val payload = byteArrayOf(9, 8, 7, 6)
        val loader = PlayAssetPackSegmentationModelLoader(
            packName = "image_models",
            assetPath = "selfie_multiclass_256x256.tflite",
            packLocationProvider = {
                PackLocationInfo(
                    assetsPath = null,
                    storageMethod = AssetPackStorageMethod.APK_ASSETS
                )
            },
            assetAvailabilityChecker = { PlayAssetPackSegmentationModelLoader.AssetProbeResult.UNCOMPRESSED_FD },
            assetFdMapper = { ByteBuffer.wrap(payload) },
            assetStreamReader = { error("Should not read stream when openFd succeeds") }
        )

        val availability = loader.checkAvailability()
        assertTrue(availability is SegmentationModelState.Ready)
        val ready = availability as SegmentationModelState.Ready
        assertTrue(ready.zeroCopyMmap)
        assertTrue(ready.sourceDescription.contains("APK_ASSETS"))

        val buffer = loader.loadModelBuffer()
        assertEquals(4, buffer.remaining())
        val info = loader.lastLoadInfo
        assertNotNull(info)
        assertTrue(info!!.zeroCopyMmap)
        assertTrue(info.sourceDescription.contains("openFd mmap"))
    }

    @Test
    fun `falls back to stream read if asset is compressed`() {
        val payload = byteArrayOf(11, 22, 33, 44)
        val loader = PlayAssetPackSegmentationModelLoader(
            packName = "image_models",
            assetPath = "selfie_multiclass_256x256.tflite",
            packLocationProvider = { null },
            assetAvailabilityChecker = { PlayAssetPackSegmentationModelLoader.AssetProbeResult.COMPRESSED_STREAM },
            assetFdMapper = { throw FileNotFoundException("compressed") },
            assetStreamReader = { payload }
        )

        val availability = loader.checkAvailability()
        assertTrue(availability is SegmentationModelState.Ready)
        assertFalse((availability as SegmentationModelState.Ready).zeroCopyMmap)

        val buffer = loader.loadModelBuffer()
        val readBack = ByteArray(buffer.remaining())
        buffer.get(readBack)
        assertArrayEquals(payload, readBack)
        assertFalse(loader.lastLoadInfo!!.zeroCopyMmap)
    }

    @Test
    fun `missing model reports Missing state and throws SegmentationModelUnavailableException`() {
        val loader = PlayAssetPackSegmentationModelLoader(
            packName = "image_models",
            assetPath = "selfie_multiclass_256x256.tflite",
            packLocationProvider = { null },
            assetAvailabilityChecker = { PlayAssetPackSegmentationModelLoader.AssetProbeResult.MISSING },
            assetFdMapper = { throw FileNotFoundException("missing") },
            assetStreamReader = { throw FileNotFoundException("missing") }
        )

        val availability = loader.checkAvailability()
        assertTrue(availability is SegmentationModelState.Missing)
        val missing = availability as SegmentationModelState.Missing
        assertEquals("image_models", missing.packName)
        assertEquals("selfie_multiclass_256x256.tflite", missing.assetPath)

        try {
            loader.loadModelBuffer()
            fail("Expected SegmentationModelUnavailableException")
        } catch (e: SegmentationModelUnavailableException) {
            assertEquals("image_models", e.packName)
            assertEquals("selfie_multiclass_256x256.tflite", e.assetPath)
            assertTrue(e.diagnostic.contains("image_models"))
        }
    }
}
