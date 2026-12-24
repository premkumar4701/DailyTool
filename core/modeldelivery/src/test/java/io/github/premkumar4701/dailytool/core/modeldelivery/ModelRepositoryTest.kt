package io.github.premkumar4701.dailytool.core.modeldelivery

import androidx.activity.result.ActivityResultLauncher
import androidx.activity.result.IntentSenderRequest
import com.google.android.play.core.assetpacks.model.AssetPackStatus
import com.google.android.play.core.assetpacks.model.AssetPackStorageMethod
import io.github.premkumar4701.dailytool.core.modeldelivery.model.AllowlistedModel
import io.github.premkumar4701.dailytool.core.modeldelivery.model.ModelAllowlist
import io.github.premkumar4701.dailytool.core.modeldelivery.model.ModelErrorReason
import io.github.premkumar4701.dailytool.core.modeldelivery.model.ModelRequiredConfig
import io.github.premkumar4701.dailytool.core.modeldelivery.model.ModelState
import io.github.premkumar4701.dailytool.core.modeldelivery.model.ModelVerificationMarker
import io.github.premkumar4701.dailytool.core.modeldelivery.model.ModelVerificationMarkerStore
import io.github.premkumar4701.dailytool.core.modeldelivery.model.PadDeliveryState
import io.github.premkumar4701.dailytool.core.modeldelivery.model.PadPackInspection
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.ByteArrayInputStream
import java.io.File
import java.security.MessageDigest

private class FakeDeliveryManager : ModelDeliveryManager {
    override val packName: String = "ai_models"
    private val _state = MutableStateFlow<PadDeliveryState>(PadDeliveryState.Idle)
    override val state: StateFlow<PadDeliveryState> = _state.asStateFlow()

    var fetchCalls = 0
    var cancelCalls = 0
    var checkCalls = 0
    var nextCheckState: PadDeliveryState = PadDeliveryState.NotAvailable("not installed", isNotInstalled = true)

    fun emit(newState: PadDeliveryState) {
        _state.value = newState
    }

    override fun registerListener() = Unit
    override fun unregisterListener() = Unit
    override fun checkPackLocation() {
        checkCalls++
        _state.value = nextCheckState
    }
    override fun fetchPack() {
        fetchCalls++
        _state.value = PadDeliveryState.Downloading(AssetPackStatus.DOWNLOADING, "DOWNLOADING", 100, 1000)
    }
    override fun cancelPack() {
        cancelCalls++
        _state.value = PadDeliveryState.Canceled()
    }
    override fun launchConfirmationDialog(launcher: ActivityResultLauncher<IntentSenderRequest>) = Unit
}

class ModelRepositoryTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    private val testUri = "content://com.android.providers.downloads/document/qwen.gguf"

    private fun sha256(bytes: ByteArray): String =
        MessageDigest.getInstance("SHA-256").digest(bytes)
            .joinToString("") { "%02x".format(it) }

    private fun allowlist(bytes: ByteArray, id: String = "q4", fileName: String = "qwen_q4.gguf") =
        ModelAllowlist(
            schemaVersion = 1,
            defaultModelId = id,
            models = listOf(
                AllowlistedModel(
                    id = id,
                    displayName = "Qwen Q4",
                    fileName = fileName,
                    sizeBytes = bytes.size.toLong(),
                    sha256 = sha256(bytes),
                    tier = "default",
                    requiredConfig = ModelRequiredConfig(2048, 512, false)
                )
            )
        )

    @Test
    fun `cold start cleans temp files and enters NotInstalled when no marker or pack`() = runBlocking {
        val dir = tempFolder.newFolder("repo_cold")
        val stale = File(dir, ".import_leftover.tmp").apply { writeBytes(ByteArray(32)) }
        val delivery = FakeDeliveryManager()
        val repo = DefaultModelRepository(
            modelsDir = dir,
            allowlist = allowlist(ByteArray(64) { 1 }),
            deliveryManager = delivery,
            safImportExecutor = SafImportExecutor { _, _, _, _ -> ModelImportResult.Cancelled },
            ioDispatcher = Dispatchers.Unconfined
        )

        repo.checkStartupState()

        assertFalse("Stale temp file must be removed on startup", stale.exists())
        assertEquals(ModelState.NotInstalled, repo.state.value)
        assertEquals(1, delivery.checkCalls)
        repo.close()
    }

    @Test
    fun `cheap startup check reuses marker without re-hashing`() = runBlocking {
        val dir = tempFolder.newFolder("repo_marker")
        val payload = ByteArray(1024) { 5 }
        val modelFile = File(dir, "qwen_q4.gguf").apply { writeBytes(payload) }
        val list = allowlist(payload)
        val store = ModelVerificationMarkerStore(dir)
        store.save(
            ModelVerificationMarker(
                modelId = "q4",
                fileName = modelFile.name,
                filePath = modelFile.absolutePath,
                sizeBytes = modelFile.length(),
                lastModifiedMs = modelFile.lastModified(),
                sha256 = sha256(payload),
                verifiedAtMs = 1L
            )
        )

        var hashCalls = 0
        val delivery = FakeDeliveryManager()
        val repo = DefaultModelRepository(
            modelsDir = dir,
            allowlist = list,
            deliveryManager = delivery,
            markerStore = store,
            fileHasher = {
                hashCalls++
                Sha256Verifier.computeSha256(it)
            },
            safImportExecutor = SafImportExecutor { _, _, _, _ -> ModelImportResult.Cancelled },
            ioDispatcher = Dispatchers.Unconfined
        )

        repo.checkStartupState()

        assertEquals(0, hashCalls)
        assertEquals(0, delivery.checkCalls)
        assertEquals(ModelState.Ready(modelFile.absolutePath, "q4"), repo.state.value)
        repo.close()
    }

    @Test
    fun `PAD state transitions cover Downloading, AwaitingUserConfirmation, Cancel, Failed, Retry, and Ready`() = runBlocking {
        val dir = tempFolder.newFolder("repo_pad")
        val padDir = tempFolder.newFolder("repo_pad_pack")
        val payload = ByteArray(2048) { 9 }
        val gguf = File(padDir, "qwen_q4.gguf").apply { writeBytes(payload) }
        val delivery = FakeDeliveryManager()
        val repo = DefaultModelRepository(
            modelsDir = dir,
            allowlist = allowlist(payload),
            deliveryManager = delivery,
            safImportExecutor = SafImportExecutor { _, _, _, _ -> ModelImportResult.Cancelled },
            ioDispatcher = Dispatchers.Unconfined
        )

        repo.start()
        delivery.emit(PadDeliveryState.Downloading(AssetPackStatus.DOWNLOADING, "DOWNLOADING", 500, 1000))
        val dl = repo.state.value as ModelState.Downloading
        assertEquals(0.5f, dl.progress, 0.001f)
        assertEquals(500L, dl.bytesDownloaded)

        delivery.emit(
            PadDeliveryState.NeedsConfirmation(
                AssetPackStatus.REQUIRES_USER_CONFIRMATION,
                "REQUIRES_USER_CONFIRMATION",
                "Confirm mobile data"
            )
        )
        assertTrue(repo.state.value is ModelState.AwaitingUserConfirmation)

        repo.cancelDownload()
        assertEquals(1, delivery.cancelCalls)
        assertTrue((repo.state.value as ModelState.Error).reason is ModelErrorReason.DownloadCancelled)

        delivery.emit(PadDeliveryState.Error("boom", errorCode = -7))
        val err = (repo.state.value as ModelState.Error).reason as ModelErrorReason.DownloadFailed
        assertEquals(-7, err.errorCode)

        repo.startOrRetryDownload()
        assertEquals(1, delivery.fetchCalls)
        assertTrue(repo.state.value is ModelState.Downloading)

        delivery.emit(
            PadDeliveryState.Ready(
                PadPackInspection(
                    isMmapReady = true,
                    assetsPath = padDir.absolutePath,
                    storageMethod = AssetPackStorageMethod.STORAGE_FILES,
                    ggufFiles = listOf(gguf),
                    probeFile = null,
                    diagnosticMessage = "ready"
                )
            )
        )
        assertEquals(ModelState.Ready(gguf.absolutePath, "q4"), repo.state.value)
        repo.close()
    }

    @Test
    fun `SAF import transitions through Importing, Verifying, Ready and caches marker`() = runBlocking {
        val dir = tempFolder.newFolder("repo_saf_ok")
        val payload = ByteArray(16_384) { (it % 233).toByte() }
        val list = allowlist(payload)
        var hashCalls = 0
        val delivery = FakeDeliveryManager()

        val observedStates = mutableListOf<ModelState>()
        lateinit var repo: DefaultModelRepository
        repo = DefaultModelRepository(
            modelsDir = dir,
            allowlist = list,
            deliveryManager = delivery,
            fileHasher = {
                hashCalls++
                Sha256Verifier.computeSha256(it)
            },
            safImportExecutor = SafImportExecutor { _, al, isCancelled, onEvent ->
                SafModelImporter.importStream(
                    modelsDir = dir,
                    openInputStream = { ByteArrayInputStream(payload) },
                    reportedSizeBytes = payload.size.toLong(),
                    availableSpaceBytes = payload.size.toLong() + 10_000L,
                    safetyMarginBytes = 1_000L,
                    bufferSizeBytes = 4_096,
                    allowlist = al,
                    isCancelled = isCancelled,
                    onEvent = { event ->
                        onEvent(event)
                        observedStates.add(repo.state.value)
                    }
                )
            },
            ioDispatcher = Dispatchers.Unconfined
        )

        val result = repo.importFromUriString(testUri)
        observedStates.add(repo.state.value)
        assertTrue(result is ModelImportResult.Success)
        val ready = repo.state.value as ModelState.Ready
        assertEquals("q4", ready.modelId)
        assertTrue(File(ready.path).exists())
        assertTrue("Expected Importing state", observedStates.any { it is ModelState.Importing })
        assertTrue("Expected Verifying state", observedStates.any { it is ModelState.Verifying })
        assertTrue("Expected Ready state", observedStates.last() is ModelState.Ready)
        assertTrue(
            "Expected Importing before Verifying",
            observedStates.indexOfFirst { it is ModelState.Importing } <
                observedStates.indexOfFirst { it is ModelState.Verifying }
        )
        assertTrue(
            "Expected Verifying before Ready",
            observedStates.indexOfFirst { it is ModelState.Verifying } <
                observedStates.indexOfLast { it is ModelState.Ready }
        )

        // Subsequent startup check hits marker without re-hashing
        repo.checkStartupState()
        assertEquals(0, hashCalls)
        assertEquals(ready, repo.state.value)
        repo.close()
    }

    @Test
    fun `SAF import surfaces InsufficientStorage, HashMismatch, UnsupportedModel, and ImportCancelled`() = runBlocking {
        val dir = tempFolder.newFolder("repo_saf_err")
        val payload = ByteArray(4_096) { 2 }
        val delivery = FakeDeliveryManager()

        fun makeRepo(executor: SafImportExecutor) = DefaultModelRepository(
            modelsDir = dir,
            allowlist = allowlist(payload),
            deliveryManager = delivery,
            safImportExecutor = executor,
            ioDispatcher = Dispatchers.Unconfined
        )

        val storageRepo = makeRepo { _, _, _, _ ->
            ModelImportResult.Failure(ModelErrorReason.InsufficientStorage(1000, 100))
        }
        storageRepo.importFromUriString(testUri)
        assertTrue((storageRepo.state.value as ModelState.Error).reason is ModelErrorReason.InsufficientStorage)
        storageRepo.close()

        val mismatchRepo = makeRepo { _, _, _, _ ->
            ModelImportResult.Failure(ModelErrorReason.HashMismatch("a".repeat(64), "b".repeat(64)))
        }
        mismatchRepo.importFromUriString(testUri)
        assertTrue((mismatchRepo.state.value as ModelState.Error).reason is ModelErrorReason.HashMismatch)
        mismatchRepo.close()

        val unknownRepo = makeRepo { _, _, _, _ ->
            ModelImportResult.Failure(ModelErrorReason.UnsupportedModel("c".repeat(64), 999))
        }
        unknownRepo.importFromUriString(testUri)
        assertTrue((unknownRepo.state.value as ModelState.Error).reason is ModelErrorReason.UnsupportedModel)
        unknownRepo.close()

        val cancelRepo = makeRepo { _, _, isCancelled, _ ->
            assertFalse(isCancelled())
            ModelImportResult.Cancelled
        }
        cancelRepo.importFromUriString(testUri)
        assertEquals(ModelErrorReason.ImportCancelled, (cancelRepo.state.value as ModelState.Error).reason)
        cancelRepo.close()
    }

    @Test
    fun `PAD COMPLETED with unknown file emits UnsupportedModel`() = runBlocking {
        val dir = tempFolder.newFolder("repo_pad_unknown")
        val padDir = tempFolder.newFolder("repo_pad_unknown_pack")
        val known = ByteArray(1024) { 1 }
        val unknown = File(padDir, "other.gguf").apply { writeBytes(ByteArray(2048) { 9 }) }
        val delivery = FakeDeliveryManager()
        val repo = DefaultModelRepository(
            modelsDir = dir,
            allowlist = allowlist(known),
            deliveryManager = delivery,
            safImportExecutor = SafImportExecutor { _, _, _, _ -> ModelImportResult.Cancelled },
            ioDispatcher = Dispatchers.Unconfined
        )

        repo.start()
        delivery.emit(
            PadDeliveryState.Ready(
                PadPackInspection(
                    isMmapReady = true,
                    assetsPath = padDir.absolutePath,
                    storageMethod = AssetPackStorageMethod.STORAGE_FILES,
                    ggufFiles = listOf(unknown),
                    probeFile = null,
                    diagnosticMessage = "ready"
                )
            )
        )

        assertTrue((repo.state.value as ModelState.Error).reason is ModelErrorReason.UnsupportedModel)
        repo.close()
    }
}
