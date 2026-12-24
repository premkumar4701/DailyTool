package io.github.premkumar4701.dailytool.core.modeldelivery

import io.github.premkumar4701.dailytool.core.modeldelivery.model.AllowlistedModel
import io.github.premkumar4701.dailytool.core.modeldelivery.model.ModelAllowlist
import io.github.premkumar4701.dailytool.core.modeldelivery.model.ModelRequiredConfig
import io.github.premkumar4701.dailytool.core.modeldelivery.model.ModelVerificationMarker
import io.github.premkumar4701.dailytool.core.modeldelivery.model.ModelVerificationMarkerStore
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class ModelVerificationMarkerStoreTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    private fun testAllowlist(sha256: String, sizeBytes: Long) = ModelAllowlist(
        schemaVersion = 1,
        defaultModelId = "m1",
        models = listOf(
            AllowlistedModel(
                id = "m1",
                displayName = "Model 1",
                fileName = "model1.gguf",
                sizeBytes = sizeBytes,
                sha256 = sha256,
                tier = "default",
                requiredConfig = ModelRequiredConfig(2048, 512, false)
            )
        )
    )

    @Test
    fun `cheap startup check succeeds when size and mtime match`() {
        val dir = tempFolder.newFolder("models")
        val file = File(dir, "model1.gguf").apply { writeBytes("hello-model".toByteArray()) }
        val hash = Sha256Verifier.computeSha256(file).sha256
        val store = ModelVerificationMarkerStore(dir)

        val marker = ModelVerificationMarker(
            modelId = "m1",
            fileName = file.name,
            filePath = file.absolutePath,
            sizeBytes = file.length(),
            lastModifiedMs = file.lastModified(),
            sha256 = hash,
            verifiedAtMs = 1_000L
        )
        store.save(marker)

        val result = store.checkCheapStartup(testAllowlist(hash, file.length()))
        assertNotNull(result)
        assertEquals(marker, result)
    }

    @Test
    fun `cheap startup check invalidates marker when size changes`() {
        val dir = tempFolder.newFolder("models_size")
        val file = File(dir, "model1.gguf").apply { writeBytes("hello".toByteArray()) }
        val hash = Sha256Verifier.computeSha256(file).sha256
        val store = ModelVerificationMarkerStore(dir)
        store.save(
            ModelVerificationMarker("m1", file.name, file.absolutePath, file.length(), file.lastModified(), hash, 1L)
        )

        file.writeBytes("hello-modified-size".toByteArray())

        assertNull(store.checkCheapStartup(testAllowlist(hash, 5L)))
        assertNull(store.load())
    }

    @Test
    fun `cheap startup check invalidates marker when mtime changes`() {
        val dir = tempFolder.newFolder("models_mtime")
        val file = File(dir, "model1.gguf").apply { writeBytes("hello".toByteArray()) }
        val hash = Sha256Verifier.computeSha256(file).sha256
        val originalMtime = file.lastModified()
        val store = ModelVerificationMarkerStore(dir)
        store.save(
            ModelVerificationMarker("m1", file.name, file.absolutePath, file.length(), originalMtime, hash, 1L)
        )

        file.setLastModified(originalMtime - 10_000L)

        assertNull(store.checkCheapStartup(testAllowlist(hash, file.length())))
        assertNull(store.load())
    }

    @Test
    fun `cheap startup check invalidates marker when allowlist hash changes`() {
        val dir = tempFolder.newFolder("models_hash")
        val file = File(dir, "model1.gguf").apply { writeBytes("hello".toByteArray()) }
        val hash = Sha256Verifier.computeSha256(file).sha256
        val otherHash = "0".repeat(64)
        val store = ModelVerificationMarkerStore(dir)
        store.save(
            ModelVerificationMarker("m1", file.name, file.absolutePath, file.length(), file.lastModified(), hash, 1L)
        )

        assertNull(store.checkCheapStartup(testAllowlist(otherHash, file.length())))
        assertNull(store.load())
    }

    @Test
    fun `load returns null on corrupt marker JSON`() {
        val dir = tempFolder.newFolder("models_corrupt")
        File(dir, ModelVerificationMarkerStore.DEFAULT_MARKER_FILE_NAME).writeText("{broken")
        assertNull(ModelVerificationMarkerStore(dir).load())
    }
}
