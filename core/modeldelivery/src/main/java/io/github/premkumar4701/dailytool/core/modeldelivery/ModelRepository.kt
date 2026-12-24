package io.github.premkumar4701.dailytool.core.modeldelivery

import android.content.Context
import android.net.Uri
import androidx.activity.result.ActivityResultLauncher
import androidx.activity.result.IntentSenderRequest
import io.github.premkumar4701.dailytool.core.modeldelivery.model.ModelAllowlist
import io.github.premkumar4701.dailytool.core.modeldelivery.model.ModelErrorReason
import io.github.premkumar4701.dailytool.core.modeldelivery.model.ModelState
import io.github.premkumar4701.dailytool.core.modeldelivery.model.ModelVerificationMarker
import io.github.premkumar4701.dailytool.core.modeldelivery.model.ModelVerificationMarkerStore
import io.github.premkumar4701.dailytool.core.modeldelivery.model.PadDeliveryState
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Single source of truth for on-device LLM model availability and acquisition (PAD + SAF).
 * Exposes one [StateFlow] of [ModelState] for the Model-Pending UI (Task 5.2) and `LlmEngine.load(path)`.
 */
interface ModelRepository {
    val state: StateFlow<ModelState>
    val allowlist: ModelAllowlist

    fun start()
    fun stop()
    suspend fun checkStartupState()
    fun startOrRetryDownload()
    fun cancelDownload()
    fun confirmMobileDataDownload(launcher: ActivityResultLauncher<IntentSenderRequest>)
    suspend fun importFromUri(uri: Uri): ModelImportResult
    suspend fun importFromUriString(uriString: String): ModelImportResult
    fun cancelImport()
}

/**
 * Injectable abstraction for SAF import execution so [DefaultModelRepository] is JVM-testable.
 */
fun interface SafImportExecutor {
    fun execute(
        uriString: String,
        allowlist: ModelAllowlist,
        isCancelled: () -> Boolean,
        onEvent: (ModelImportEvent) -> Unit
    ): ModelImportResult
}

/**
 * Default production implementation of [ModelRepository].
 */
class DefaultModelRepository internal constructor(
    private val modelsDir: File,
    override val allowlist: ModelAllowlist,
    private val deliveryManager: ModelDeliveryManager,
    private val markerStore: ModelVerificationMarkerStore = ModelVerificationMarkerStore(modelsDir),
    private val fileHasher: (File) -> FileHashResult = { file -> Sha256Verifier.computeSha256(file) },
    private val safImportExecutor: SafImportExecutor,
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
    private val nowMs: () -> Long = System::currentTimeMillis
) : ModelRepository {

    constructor(
        context: Context,
        deliveryManager: ModelDeliveryManager,
        allowlist: ModelAllowlist = ModelAllowlist.loadFromAssets(context)
    ) : this(
        modelsDir = SafModelImporter.modelsDir(context),
        allowlist = allowlist,
        deliveryManager = deliveryManager,
        safImportExecutor = SafImportExecutor { uriString, list, isCancelled, onEvent ->
            SafModelImporter.importModel(
                context = context,
                uri = Uri.parse(uriString),
                allowlist = list,
                isCancelled = isCancelled,
                onEvent = onEvent
            )
        }
    )

    private val _state = MutableStateFlow<ModelState>(ModelState.NotInstalled)
    override val state: StateFlow<ModelState> = _state.asStateFlow()

    private val scope = CoroutineScope(SupervisorJob() + ioDispatcher)
    private val padStateMutex = Mutex()
    private var padCollectorJob: Job? = null
    private val importCancelFlag = AtomicBoolean(false)
    @Volatile
    private var importInProgress = false
    private var started = false

    override fun start() {
        if (started) return
        started = true
        deliveryManager.registerListener()
        padCollectorJob = scope.launch {
            deliveryManager.state.collect { padState ->
                if (!importInProgress) {
                    onPadStateChanged(padState)
                }
            }
        }
    }

    override fun stop() {
        if (!started) return
        started = false
        padCollectorJob?.cancel()
        padCollectorJob = null
        deliveryManager.unregisterListener()
    }

    fun close() {
        stop()
        scope.cancel()
    }

    override suspend fun checkStartupState() = withContext(ioDispatcher) {
        SafModelImporter.cleanupTempFiles(modelsDir)

        val validMarker = markerStore.checkCheapStartup(allowlist)
        if (validMarker != null) {
            _state.value = ModelState.Ready(
                path = validMarker.filePath,
                modelId = validMarker.modelId
            )
            return@withContext
        }

        deliveryManager.checkPackLocation()
        if (!started) {
            onPadStateChanged(deliveryManager.state.value)
        }
    }

    override fun startOrRetryDownload() {
        if (importInProgress) return
        deliveryManager.fetchPack()
    }

    override fun cancelDownload() {
        deliveryManager.cancelPack()
    }

    override fun confirmMobileDataDownload(launcher: ActivityResultLauncher<IntentSenderRequest>) {
        deliveryManager.launchConfirmationDialog(launcher)
    }

    override suspend fun importFromUri(uri: Uri): ModelImportResult =
        importFromUriString(uri.toString())

    override suspend fun importFromUriString(uriString: String): ModelImportResult = withContext(ioDispatcher) {
        importCancelFlag.set(false)
        importInProgress = true
        _state.value = ModelState.Importing(progress = 0f, bytesCopied = 0L, totalBytes = -1L)

        try {
            val result = safImportExecutor.execute(
                uriString = uriString,
                allowlist = allowlist,
                isCancelled = { importCancelFlag.get() },
                onEvent = { event ->
                    when (event) {
                        is ModelImportEvent.Importing -> {
                            _state.value = ModelState.Importing(
                                progress = event.progress,
                                bytesCopied = event.bytesCopied,
                                totalBytes = event.totalBytes
                            )
                        }

                        is ModelImportEvent.Verifying -> {
                            _state.value = ModelState.Verifying(message = event.message)
                        }
                    }
                }
            )

            when (result) {
                is ModelImportResult.Success -> {
                    _state.value = ModelState.Ready(
                        path = result.path,
                        modelId = result.modelId
                    )
                }

                ModelImportResult.Cancelled -> {
                    _state.value = ModelState.Error(ModelErrorReason.ImportCancelled)
                }

                is ModelImportResult.Failure -> {
                    _state.value = ModelState.Error(result.reason)
                }
            }
            result
        } finally {
            importInProgress = false
        }
    }

    override fun cancelImport() {
        importCancelFlag.set(true)
    }

    private suspend fun onPadStateChanged(padState: PadDeliveryState) = padStateMutex.withLock {
        if (importInProgress) return@withLock
        when (padState) {
            PadDeliveryState.Idle,
            PadDeliveryState.Checking -> {
                // Keep current state (or NotInstalled on cold start) while PAD checks.
            }

            is PadDeliveryState.Downloading -> {
                _state.value = ModelState.Downloading(
                    progress = padState.progress,
                    bytesDownloaded = padState.bytesDownloaded,
                    totalBytes = padState.totalBytes,
                    statusLabel = padState.statusLabel
                )
            }

            is PadDeliveryState.NeedsConfirmation -> {
                _state.value = ModelState.AwaitingUserConfirmation(
                    statusCode = padState.statusCode,
                    statusLabel = padState.statusLabel,
                    message = padState.message
                )
            }

            is PadDeliveryState.Ready -> {
                verifyPadPack(padState)
            }

            is PadDeliveryState.Canceled -> {
                _state.value = ModelState.Error(
                    ModelErrorReason.DownloadCancelled(padState.message)
                )
            }

            is PadDeliveryState.NotAvailable -> {
                val existing = markerStore.checkCheapStartup(allowlist)
                if (existing != null) {
                    _state.value = ModelState.Ready(
                        path = existing.filePath,
                        modelId = existing.modelId
                    )
                } else {
                    _state.value = ModelState.NotInstalled
                }
            }

            is PadDeliveryState.Error -> {
                _state.value = ModelState.Error(
                    ModelErrorReason.DownloadFailed(
                        errorCode = padState.errorCode,
                        detail = padState.message
                    )
                )
            }
        }
    }

    private suspend fun verifyPadPack(padState: PadDeliveryState.Ready) {
        val targetFile = selectPadGgufFile(padState.inspection.ggufFiles)
        if (targetFile == null) {
            _state.value = ModelState.NotInstalled
            return
        }

        // Cheap marker check first — skip full SHA-256 if this exact PAD file was already verified.
        val cached = markerStore.checkCheapStartup(allowlist)
        if (cached != null && cached.filePath == targetFile.absolutePath) {
            _state.value = ModelState.Ready(
                path = cached.filePath,
                modelId = cached.modelId
            )
            return
        }

        _state.value = ModelState.Verifying(message = "Verifying delivered model integrity...")
        val hashResult = withContext(ioDispatcher) {
            runCatching { fileHasher(targetFile) }
        }.getOrElse { err ->
            _state.value = ModelState.Error(
                ModelErrorReason.IoFailure(
                    message = "Failed to verify delivered model: ${err.message ?: err::class.simpleName}",
                    causeMessage = err.message
                )
            )
            return
        }

        val matched = allowlist.matchBySha256(hashResult.sha256)
        if (matched == null) {
            val candidate = allowlist.findMismatchCandidate(
                fileName = targetFile.name,
                sizeBytes = hashResult.sizeBytes
            )
            _state.value = if (candidate != null) {
                ModelState.Error(
                    ModelErrorReason.HashMismatch(
                        expectedSha256 = candidate.sha256.lowercase(),
                        actualSha256 = hashResult.sha256
                    )
                )
            } else {
                ModelState.Error(
                    ModelErrorReason.UnsupportedModel(
                        actualSha256 = hashResult.sha256,
                        fileSizeBytes = hashResult.sizeBytes
                    )
                )
            }
            return
        }

        if (matched.sizeBytes != hashResult.sizeBytes) {
            _state.value = ModelState.Error(
                ModelErrorReason.HashMismatch(
                    expectedSha256 = matched.sha256.lowercase(),
                    actualSha256 = hashResult.sha256
                )
            )
            return
        }

        markerStore.save(
            ModelVerificationMarker(
                modelId = matched.id,
                fileName = targetFile.name,
                filePath = targetFile.absolutePath,
                sizeBytes = targetFile.length(),
                lastModifiedMs = targetFile.lastModified(),
                sha256 = hashResult.sha256,
                verifiedAtMs = nowMs()
            )
        )

        _state.value = ModelState.Ready(
            path = targetFile.absolutePath,
            modelId = matched.id
        )
    }

    private fun selectPadGgufFile(ggufFiles: List<File>): File? {
        if (ggufFiles.isEmpty()) return null
        val defaultModel = allowlist.findById(allowlist.defaultModelId)
        if (defaultModel != null) {
            ggufFiles.firstOrNull { it.name.equals(defaultModel.fileName, ignoreCase = true) }
                ?.let { return it }
        }
        return ggufFiles.firstOrNull { file -> allowlist.findByFileName(file.name) != null }
            ?: ggufFiles.firstOrNull()
    }
}
