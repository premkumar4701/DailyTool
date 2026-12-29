package io.github.premkumar4701.dailytool.ui.spikelab

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.net.Uri
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.PrimaryScrollableTabRow
import androidx.compose.material3.Tab
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.arm.aichat.AiChat
import io.github.premkumar4701.dailytool.core.common.SkillExecutionResult
import io.github.premkumar4701.dailytool.core.modeldelivery.DefaultModelRepository
import io.github.premkumar4701.dailytool.core.modeldelivery.ModelDeliveryManager
import io.github.premkumar4701.dailytool.core.modeldelivery.ModelImportResult
import io.github.premkumar4701.dailytool.core.modeldelivery.Sha256Verifier
import io.github.premkumar4701.dailytool.core.modeldelivery.model.ModelState
import io.github.premkumar4701.dailytool.core.modeldelivery.model.PadDeliveryState
import io.github.premkumar4701.dailytool.core.storage.search.SessionSearchStore
import io.github.premkumar4701.dailytool.core.storage.session.SaveResult
import io.github.premkumar4701.dailytool.domain.skills.DocumentExportFormat
import io.github.premkumar4701.dailytool.domain.skills.DocumentExporter
import io.github.premkumar4701.dailytool.domain.skills.DocumentSummarySkill
import io.github.premkumar4701.dailytool.domain.skills.PatchSession
import io.github.premkumar4701.dailytool.domain.skills.SmartPatchOutcome
import io.github.premkumar4701.dailytool.domain.skills.SmartPatchSkill
import io.github.premkumar4701.dailytool.domain.skills.SummaryOutcome
import io.github.premkumar4701.dailytool.domain.skills.pdfexport.PdfLayoutPlanner
import io.github.premkumar4701.dailytool.domain.skills.pdfexport.PlatformPdfExporter
import io.github.premkumar4701.dailytool.task45.Task45PatchRunner
import io.github.premkumar4701.dailytool.task46.Task46PdfExportRunner
import io.github.premkumar4701.dailytool.domain.skills.executors.DocumentSearchSkillOutput
import io.github.premkumar4701.dailytool.engine.document.ingest.DocumentIngestResult
import io.github.premkumar4701.dailytool.engine.document.ingest.DocumentIngestor
import io.github.premkumar4701.dailytool.engine.document.ocr.PdfRendererOcrBridge
import io.github.premkumar4701.dailytool.task41.Task41DocxRunner
import io.github.premkumar4701.dailytool.task42.Task42IngestRunner
import io.github.premkumar4701.dailytool.task43.Task43OcrRunner
import io.github.premkumar4701.dailytool.task44.Task44SummaryRunner
import java.util.concurrent.atomic.AtomicBoolean
import io.github.premkumar4701.dailytool.core.storage.session.SessionCacheManager
import io.github.premkumar4701.dailytool.core.storage.session.SessionFileKind
import io.github.premkumar4701.dailytool.core.storage.session.SessionSnapshot
import io.github.premkumar4701.dailytool.core.storage.session.StageResult
import io.github.premkumar4701.dailytool.domain.skills.PassportPhotoSkill
import io.github.premkumar4701.dailytool.domain.skills.registry.model.FileKind
import io.github.premkumar4701.dailytool.domain.skills.registry.router.RoutingResult
import io.github.premkumar4701.dailytool.domain.skills.registry.router.SkillPreRouter
import io.github.premkumar4701.dailytool.domain.skills.registry.router.SuggestedActions
import io.github.premkumar4701.dailytool.engine.image.CanvasTransformTool
import io.github.premkumar4701.dailytool.engine.image.ImageSegmenterEngine
import io.github.premkumar4701.dailytool.engine.image.SyntheticPortraitGenerator
import io.github.premkumar4701.dailytool.engine.image.model.PassportPhotoPreset
import io.github.premkumar4701.dailytool.engine.image.model.PassportPhotoResult
import io.github.premkumar4701.dailytool.engine.llm.LlmEngine
import io.github.premkumar4701.dailytool.engine.llm.model.LlmGenerateParams
import io.github.premkumar4701.dailytool.engine.llm.model.MmapProbeResult
import io.github.premkumar4701.dailytool.spike4.Spike4Fts5Benchmark
import io.github.premkumar4701.dailytool.spike4.Spike4Report
import io.github.premkumar4701.dailytool.spike5.Spike5BenchmarkRunner
import io.github.premkumar4701.dailytool.spike5.Spike5GrammarAndPrompts
import io.github.premkumar4701.dailytool.spike8.Task8Step4Runner
import io.github.premkumar4701.dailytool.spike8.Task8Step6Runner
import io.github.premkumar4701.dailytool.spikeb.SpikeBInpaintRunner
import io.github.premkumar4701.dailytool.spikec2.SpikeC2PdfiumRunner
import io.github.premkumar4701.dailytool.spikeocr.MlKitOcrSpikeRunner
import io.github.premkumar4701.dailytool.task33.Task33InpaintRunner
import io.github.premkumar4701.dailytool.task35.Task35RecolorRunner
import io.github.premkumar4701.dailytool.telemetry.MemoryTelemetry
import io.github.premkumar4701.dailytool.telemetry.MemoryTelemetryCollector
import io.github.premkumar4701.dailytool.telemetry.model.MemoryTelemetrySnapshot
import io.github.premkumar4701.dailytool.ui.spikelab.components.CommandExecutionPreview
import io.github.premkumar4701.dailytool.ui.spikelab.components.CommandLabSection
import io.github.premkumar4701.dailytool.ui.spikelab.components.Fts5SpikeSection
import io.github.premkumar4701.dailytool.ui.spikelab.components.MemoryTelemetryCard
import io.github.premkumar4701.dailytool.ui.spikelab.components.MlKitOcrSpikeSection
import io.github.premkumar4701.dailytool.ui.spikelab.components.SpikeBInpaintSection
import io.github.premkumar4701.dailytool.ui.spikelab.components.SpikeC2PdfiumSection
import io.github.premkumar4701.dailytool.ui.spikelab.components.PadStatusSection
import io.github.premkumar4701.dailytool.ui.spikelab.components.PassportSpikeSection
import io.github.premkumar4701.dailytool.ui.spikelab.components.StatusCard
import io.github.premkumar4701.dailytool.ui.spikelab.components.ToolCallingSpikeSection
import io.github.premkumar4701.dailytool.ui.spikelab.components.executeDispatchedSkill
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

/**
 * Interactive Phase 0 Spike Lab screen validating llama.cpp NDK inference (Spike 1),
 * Play Asset Delivery POSIX mmap() loading (Spike 2), and Passport Photo pipeline (Spike 3).
 */
@Composable
fun SpikeLabScreen(
    llmEngine: LlmEngine,
    modelDeliveryManager: ModelDeliveryManager,
    imageSegmenterEngine: ImageSegmenterEngine,
    modifier: Modifier = Modifier,
    telemetryCollector: MemoryTelemetryCollector = MemoryTelemetry
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val passportSkill = remember(imageSegmenterEngine) { PassportPhotoSkill(imageSegmenterEngine) }
    val modelRepository = remember(context, modelDeliveryManager) {
        DefaultModelRepository(context = context.applicationContext, deliveryManager = modelDeliveryManager)
    }
    val sessionCacheManager = remember(context) {
        SessionCacheManager(context.applicationContext)
    }
    var activeSession by remember { mutableStateOf<SessionSnapshot?>(null) }
    var sessionStatus by remember { mutableStateOf("No active session") }

    var activeTab by remember { mutableStateOf(SpikeTab.COMMAND) }
    var commandText by remember { mutableStateOf("US visa photo white bg under 240kb") }
    var commandFileUri by remember { mutableStateOf<Uri?>(null) }
    var commandFileName by remember { mutableStateOf<String?>(null) }
    var commandFileIsImage by remember { mutableStateOf(false) }
    var commandRoutingResult by remember { mutableStateOf<RoutingResult?>(null) }
    var commandExecutionPreview by remember { mutableStateOf<CommandExecutionPreview?>(null) }
    var commandExecutionWarnings by remember { mutableStateOf<List<String>>(emptyList()) }
    var commandExecutionError by remember { mutableStateOf<String?>(null) }
    var commandDocInfoSummary by remember { mutableStateOf<String?>(null) }
    var commandSearchOutput by remember { mutableStateOf<DocumentSearchSkillOutput?>(null) }
    var commandSummaryOutput by remember { mutableStateOf<SummaryOutcome.Success?>(null) }
    var commandSummaryProgress by remember { mutableStateOf<String?>(null) }
    var isSummarizingDoc by remember { mutableStateOf(false) }
    val summaryCancelFlag = remember { AtomicBoolean(false) }
    var commandPatchProposal by remember { mutableStateOf<SmartPatchOutcome.Proposed?>(null) }
    var commandOcrPatchRefusal by remember { mutableStateOf<SmartPatchOutcome.RefusedOcrOnly?>(null) }
    var acceptedPatchCount by remember { mutableStateOf(0) }
    var canUndoPatch by remember { mutableStateOf(false) }
    var canRedoPatch by remember { mutableStateOf(false) }
    var pendingExportContent by remember { mutableStateOf<String?>(null) }
    var pendingExportNotice by remember { mutableStateOf<String?>(null) }
    val smartPatchSkill = remember { SmartPatchSkill() }
    val patchSession = remember(context) {
        PatchSession(storageFile = File(context.cacheDir, "sessions/command_patches.bin"))
    }
    var commandSearchStore by remember { mutableStateOf<SessionSearchStore?>(null) }
    var commandDocId by remember { mutableStateOf<String?>(null) }
    val summarySkill = remember(llmEngine, context) {
        DocumentSummarySkill(
            llmEngine = llmEngine,
            modelStateProvider = {
                val repoState = modelRepository.state.value
                if (repoState is ModelState.Ready) repoState
                else Task44SummaryRunner.resolveModelPath(context)?.let {
                    ModelState.Ready(it, "qwen2.5-1.5b-instruct-q4_k_m")
                } ?: repoState
            }
        )
    }
    var isIngestingDoc by remember { mutableStateOf(false) }
    val ingestCancelFlag = remember { AtomicBoolean(false) }
    var passwordPromptUri by remember { mutableStateOf<Uri?>(null) }
    var passwordPromptMessage by remember { mutableStateOf<String?>(null) }
    var passwordInput by remember { mutableStateOf("") }
    var task8ReportText by remember { mutableStateOf("") }
    var statusText by remember { mutableStateOf("Ready to load model (.gguf)") }
    var loadedModelPath by remember { mutableStateOf<String?>(null) }
    var copyProgress by remember { mutableFloatStateOf(0f) }
    var isCopying by remember { mutableStateOf(false) }
    var benchmarkResult by remember { mutableStateOf("") }
    var userPrompt by remember { mutableStateOf("Hello! In one short sentence, what is an on-device AI productivity toolkit?") }
    var generatedText by remember { mutableStateOf("") }
    var isBusy by remember { mutableStateOf(false) }
    var mmapProbeSummary by remember { mutableStateOf("") }
    var memorySnapshot by remember { mutableStateOf<MemoryTelemetrySnapshot?>(null) }
    var selectedTargetKb by remember { mutableStateOf(PassportPhotoPreset.US_PASSPORT.maxFileSizeKb) }
    var passportResult by remember { mutableStateOf<PassportPhotoResult?>(null) }
    var passportError by remember { mutableStateOf<String?>(null) }
    var lastPickedUri by remember { mutableStateOf<Uri?>(null) }
    var passportSourceName by remember { mutableStateOf<String?>(null) }
    var passportExportStatus by remember { mutableStateOf<String?>(null) }
    var spike4Report by remember { mutableStateOf<Spike4Report?>(null) }
    var spike4CustomQuery by remember { mutableStateOf("\$10,000") }
    var spike4UseNormalizedAmounts by remember { mutableStateOf(true) }
    var spike4CustomQueryResult by remember { mutableStateOf("") }
    var spike5EvictMode by remember { mutableStateOf("FREE_CTX") }
    var spike5RepackEnabled by remember { mutableStateOf(true) }
    var spike5ReportText by remember { mutableStateOf("") }
    var mlKitOcrReportText by remember { mutableStateOf("") }
    var spikeBReportText by remember { mutableStateOf("") }
    var spikeC2ReportText by remember { mutableStateOf("") }
    val q3File = remember { Spike5BenchmarkRunner.resolveModelFile(context, Spike5BenchmarkRunner.Q3_FILENAME) }
    val q4File = remember { Spike5BenchmarkRunner.resolveModelFile(context, Spike5BenchmarkRunner.Q4_FILENAME) }

    val refreshMemory: () -> Unit = {
        scope.launch {
            memorySnapshot = withContext(Dispatchers.Default) {
                telemetryCollector.capture(context)
            }
        }
    }

    LaunchedEffect(Unit) {
        refreshMemory()
        val cleanup = withContext(Dispatchers.IO) {
            sessionCacheManager.cleanupOnStartup()
        }
        val cacheEmpty = withContext(Dispatchers.IO) { sessionCacheManager.isCacheEmpty() }
        sessionStatus = "Startup sweep: dirs=${cleanup.deletedSessionDirs}, temps=${cleanup.deletedTempFiles}, cacheEmpty=$cacheEmpty"
    }

    DisposableEffect(modelRepository) {
        modelRepository.start()
        onDispose {
            commandSearchStore?.close()
            commandSearchStore = null
            modelRepository.close()
        }
    }

    LaunchedEffect(modelRepository) {
        modelRepository.checkStartupState()
    }

    val padState by modelDeliveryManager.state.collectAsState()
    val repoModelState by modelRepository.state.collectAsState()
    val segmenterModelState by imageSegmenterEngine.modelState.collectAsState()

    val confirmationLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.StartIntentSenderForResult()
    ) {
        modelDeliveryManager.checkPackLocation()
    }

    val loadModelFromPosixPath: (String, String) -> Unit = { modelPath, sourceLabel ->
        scope.launch {
            isBusy = true
            statusText = "Loading model via $sourceLabel mmap...\n$modelPath"
            val loadStartMs = System.currentTimeMillis()
            val loadResult = withContext(Dispatchers.IO) {
                llmEngine.load(modelPath)
            }
            val loadElapsedMs = System.currentTimeMillis() - loadStartMs
            loadResult.onSuccess {
                loadedModelPath = modelPath
                val fileSizeMb = File(modelPath).length() / (1024 * 1024)
                statusText = "Model loaded ($sourceLabel, locked Q4_K_M repack=OFF n_ctx=2048 n_batch=512) in ${loadElapsedMs}ms!\nPath: $modelPath ($fileSizeMb MB)"
            }.onFailure { err ->
                statusText = "Failed to load model: ${err.message ?: err::class.simpleName}"
            }
            refreshMemory()
            isBusy = false
        }
    }

    LaunchedEffect(repoModelState) {
        when (val ms = repoModelState) {
            is ModelState.Importing -> {
                isCopying = true
                copyProgress = ms.progress
            }
            is ModelState.Verifying -> {
                isCopying = false
                statusText = ms.message
            }
            else -> {
                isCopying = false
            }
        }
    }

    val modelPickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri: Uri? ->
        if (uri == null) return@rememberLauncherForActivityResult
        scope.launch {
            isBusy = true
            isCopying = true
            copyProgress = 0f
            statusText = "Importing model via ModelRepository (SAF + SHA-256)..."

            val importResult = modelRepository.importFromUri(uri)
            isCopying = false

            when (importResult) {
                is ModelImportResult.Success -> {
                    val mb = importResult.sizeBytes / (1024 * 1024)
                    val speed = String.format(java.util.Locale.US, "%.1f MB/s", importResult.throughputMbPerSec)
                    statusText = "Imported ${importResult.modelId} ($mb MB) in ${importResult.durationMs}ms ($speed). Loading..."
                    isBusy = false
                    loadModelFromPosixPath(importResult.path, "ModelRepository SAF")
                }

                ModelImportResult.Cancelled -> {
                    statusText = "Model import cancelled (temp files cleaned)."
                    isBusy = false
                }

                is ModelImportResult.Failure -> {
                    statusText = "Import failed: ${importResult.reason.message}"
                    isBusy = false
                }
            }
        }
    }

    val handlePassportOutcome: (SkillExecutionResult<PassportPhotoResult>) -> Unit = { outcome ->
        when (outcome) {
            is SkillExecutionResult.Success -> {
                passportResult = outcome.data
                passportError = null
                statusText = outcome.summary
            }

            is SkillExecutionResult.PartialFailure -> {
                passportResult = null
                passportError = "Partial failure (${outcome.recoveryAction}): ${outcome.reason}"
                statusText = outcome.reason
            }

            is SkillExecutionResult.Unrecoverable -> {
                passportResult = null
                passportError = outcome.userMessage
                statusText = outcome.userMessage
            }
        }
    }

    val runPassportOnUri: (Uri) -> Unit = { uri ->
        scope.launch {
            isBusy = true
            passportError = null
            passportExportStatus = null
            val displayName = withContext(Dispatchers.IO) {
                CanvasTransformTool.resolveDisplayName(context, uri)
            }
            lastPickedUri = uri
            passportSourceName = displayName
            statusText = "Running US Passport pipeline ($displayName, LiteRT CPU, <= ${selectedTargetKb} KB)..."
            val outcome = withContext(Dispatchers.Default) {
                passportSkill.execute(
                    context = context,
                    imageUri = uri,
                    preset = PassportPhotoPreset.US_PASSPORT.copy(maxFileSizeKb = selectedTargetKb),
                    requirePersonDetected = true
                )
            }
            handlePassportOutcome(outcome)
            refreshMemory()
            isBusy = false
        }
    }

    val photoPickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri: Uri? ->
        if (uri == null) return@rememberLauncherForActivityResult
        runPassportOnUri(uri)
    }

    val stageCommandUri: (Uri, SessionFileKind) -> Unit = { uri, kind ->
        scope.launch {
            isBusy = true
            val startNs = System.nanoTime()
            val staged = withContext(Dispatchers.IO) {
                sessionCacheManager.startSessionFromUri(uri.toString(), kind)
            }
            val elapsedMs = (System.nanoTime() - startNs) / 1_000_000L
            when (staged) {
                is StageResult.Success -> {
                    activeSession = staged.snapshot
                    val snap = staged.snapshot
                    val v = snap.activeVersion
                    val thumbFile = v?.let { sessionCacheManager.getThumbnailFile(snap.sessionId, it) }
                    val suggested = sessionCacheManager.getSuggestedSaveName(snap.sessionId)
                    sessionStatus = buildString {
                        append("Staged in ${elapsedMs}ms | ")
                        append("id=${snap.sessionId.take(8)} | ")
                        append("v=${snap.versions.size}/5 | ")
                        append("bytes=${snap.originalSizeBytes} | ")
                        append("thumb=${thumbFile?.length() ?: 0}B | ")
                        append("suggested=$suggested")
                    }
                }

                is StageResult.Failure -> {
                    sessionStatus = "Stage failed (${elapsedMs}ms): ${staged.reason.message}"
                }
            }
            isBusy = false
        }
    }

    val sessionSaveLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("image/jpeg")
    ) { destUri: Uri? ->
        val snap = activeSession ?: return@rememberLauncherForActivityResult
        scope.launch {
            isBusy = true
            val startNs = System.nanoTime()
            val saved = withContext(Dispatchers.IO) {
                sessionCacheManager.saveActiveVersionToUri(snap.sessionId, destUri?.toString())
            }
            val elapsedMs = (System.nanoTime() - startNs) / 1_000_000L
            val stillStaged = withContext(Dispatchers.IO) {
                sessionCacheManager.getActiveVersionFile(snap.sessionId) != null
            }
            sessionStatus = when (saved) {
                is SaveResult.Saved ->
                    "Saved in ${elapsedMs}ms (${saved.bytesWritten} B) | stagedKept=$stillStaged"
                is SaveResult.Error ->
                    "Save error (${elapsedMs}ms): ${saved.reason.message} | stagedKept=$stillStaged"
            }
            isBusy = false
        }
    }

    val ingestCommandDocument: (Uri, String?) -> Unit = { uri, password ->
        scope.launch {
            isBusy = true
            isIngestingDoc = true
            ingestCancelFlag.set(false)
            commandExecutionError = null
            commandSearchOutput = null
            commandDocInfoSummary = "Ingesting document..."
            statusText = "Ingesting ${commandFileName ?: "document"}..."
            val mime = runCatching { context.contentResolver.getType(uri) }.getOrNull()
            val fileName = commandFileName ?: CanvasTransformTool.resolveDisplayName(context, uri)
            val prevStore = commandSearchStore
            commandSearchStore = null
            withContext(Dispatchers.IO) { prevStore?.close() }
            val dbFile = withContext(Dispatchers.IO) {
                val sid = activeSession?.sessionId ?: "cmd_doc_session"
                sessionCacheManager.getSessionSearchDbFile(sid)
            }
            val docId = "cmd-$fileName"
            val (freshStore, res) = withContext(Dispatchers.IO) {
                SessionSearchStore(context.applicationContext, dbFile).use { it.deleteDatabaseFiles() }
                val s = SessionSearchStore(context.applicationContext, dbFile, batchSize = 20)
                val r = PdfRendererOcrBridge().use { bridge ->
                    DocumentIngestor().ingestUri(
                        context = context,
                        uri = uri,
                        mimeType = mime,
                        fileName = fileName,
                        docId = docId,
                        searchStore = s,
                        password = password,
                        ocrBridge = bridge,
                        isCancelled = { ingestCancelFlag.get() },
                        onProgress = { done, total ->
                            val label = if (total > 0) "$done / $total" else "$done"
                            statusText = "Ingesting $fileName ($label)..."
                        },
                        onStatusMessage = { msg -> statusText = msg }
                    )
                }
                s to r
            }
            when (res) {
                is DocumentIngestResult.Success -> {
                    commandSearchStore = freshStore
                    commandDocId = docId
                    val info = res.info
                    val ocrNote = when {
                        info.ocrProcessedPages.isNotEmpty() ->
                            "\nOCR processed: ${info.ocrProcessedPages.joinToString(", ")} (OCR text, verify important numbers)"
                        info.pagesNeedingOcr.isNotEmpty() ->
                            "\nNeeds OCR: ${info.pagesNeedingOcr.joinToString(", ")}"
                        else -> ""
                    }
                    val warnNote = if (info.warnings.isNotEmpty()) {
                        "\nWarnings: ${info.warnings.joinToString("; ") { it.message }}"
                    } else ""
                    val encNote = info.detectedEncoding?.let { " | enc=$it" } ?: ""
                    commandDocInfoSummary = "${info.type.displayName} | ${info.unitCount} ${info.unitLabel} | " +
                        "${info.paragraphCount} paragraphs | ${info.characterCount} chars$encNote | " +
                        "${info.elapsedMs}ms | DB ${info.dbSizeBytes} B$ocrNote$warnNote"
                    statusText = "Ingested ${info.unitCount} ${info.unitLabel} in ${info.elapsedMs}ms"
                }
                is DocumentIngestResult.PasswordRequired -> {
                    freshStore.close()
                    commandDocInfoSummary = null
                    passwordPromptUri = uri
                    passwordPromptMessage = res.message
                    statusText = res.message
                }
                is DocumentIngestResult.WrongPassword -> {
                    freshStore.close()
                    commandDocInfoSummary = null
                    passwordPromptUri = uri
                    passwordPromptMessage = res.message
                    commandExecutionError = res.message
                    statusText = res.message
                }
                DocumentIngestResult.Cancelled -> {
                    freshStore.close()
                    commandDocInfoSummary = "Ingestion cancelled (no partial index left)."
                    statusText = "Ingestion cancelled"
                }
                is DocumentIngestResult.Error -> {
                    freshStore.close()
                    commandDocInfoSummary = null
                    commandExecutionError = res.message
                    statusText = res.message
                }
            }
            isIngestingDoc = false
            refreshMemory()
            isBusy = false
        }
    }

    val commandPhotoPickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri: Uri? ->
        if (uri == null) return@rememberLauncherForActivityResult
        commandFileUri = uri
        commandFileIsImage = true
        commandFileName = CanvasTransformTool.resolveDisplayName(context, uri)
        commandExecutionPreview = null
        commandExecutionError = null
        commandSearchOutput = null
        commandDocInfoSummary = null
        stageCommandUri(uri, SessionFileKind.IMAGE)
    }

    val commandPhotoOfDocLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri: Uri? ->
        if (uri == null) return@rememberLauncherForActivityResult
        commandFileUri = uri
        commandFileIsImage = false
        commandFileName = CanvasTransformTool.resolveDisplayName(context, uri)
        commandExecutionPreview = null
        commandExecutionError = null
        commandSearchOutput = null
        commandPatchProposal = null
        commandOcrPatchRefusal = null
        patchSession.clear()
        acceptedPatchCount = 0
        canUndoPatch = false
        canRedoPatch = false
        ingestCommandDocument(uri, null)
    }

    val commandExportMdLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("text/markdown")
    ) { uri: Uri? ->
        val content = pendingExportContent ?: return@rememberLauncherForActivityResult
        if (uri == null) return@rememberLauncherForActivityResult
        scope.launch {
            val saved = withContext(Dispatchers.IO) {
                runCatching {
                    context.contentResolver.openOutputStream(uri)?.use { os ->
                        os.write(content.toByteArray(Charsets.UTF_8))
                        os.flush()
                    } ?: error("Could not open output stream")
                }
            }
            statusText = if (saved.isSuccess) {
                "Exported edited Markdown copy. ${pendingExportNotice.orEmpty()}"
            } else {
                "Export failed: ${saved.exceptionOrNull()?.message ?: "write error"}"
            }
            pendingExportContent = null
            pendingExportNotice = null
        }
    }

    val commandExportTxtLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("text/plain")
    ) { uri: Uri? ->
        val content = pendingExportContent ?: return@rememberLauncherForActivityResult
        if (uri == null) return@rememberLauncherForActivityResult
        scope.launch {
            val saved = withContext(Dispatchers.IO) {
                runCatching {
                    context.contentResolver.openOutputStream(uri)?.use { os ->
                        os.write(content.toByteArray(Charsets.UTF_8))
                        os.flush()
                    } ?: error("Could not open output stream")
                }
            }
            statusText = if (saved.isSuccess) {
                "Exported edited TXT copy. ${pendingExportNotice.orEmpty()}"
            } else {
                "Export failed: ${saved.exceptionOrNull()?.message ?: "write error"}"
            }
            pendingExportContent = null
            pendingExportNotice = null
        }
    }

    val commandExportPdfLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("application/pdf")
    ) { uri: Uri? ->
        if (uri == null) return@rememberLauncherForActivityResult
        val store = commandSearchStore ?: return@rememberLauncherForActivityResult
        val docId = commandDocId ?: return@rememberLauncherForActivityResult
        val srcName = commandFileName
        scope.launch {
            isBusy = true
            statusText = "Exporting edited PDF copy..."
            val saved = withContext(Dispatchers.IO) {
                runCatching {
                    val paras = patchSession.applyTo(store.getAllParagraphs(docId))
                    val exporter = PlatformPdfExporter()
                    context.contentResolver.openOutputStream(uri)?.use { os ->
                        exporter.exportToStream(paras, os, srcName, patchSession.acceptedPatches.size)
                    } ?: error("Could not open output stream")
                }
            }
            saved.onSuccess { res ->
                val warnSuffix = if (res.warnings.isNotEmpty()) " | Warnings: ${res.warnings.joinToString("; ")}" else ""
                commandExecutionWarnings = res.warnings
                statusText = "Exported ${res.suggestedFileName} (${res.pageCount}p, ${res.bytesWritten} B, ${res.elapsedMs}ms). ${res.firstPageFooterNote}$warnSuffix"
            }.onFailure { err ->
                commandExecutionError = "PDF export failed: ${err.message ?: "write error"}"
                statusText = commandExecutionError.orEmpty()
            }
            refreshMemory()
            isBusy = false
        }
    }

    val commandDocPickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri: Uri? ->
        if (uri == null) return@rememberLauncherForActivityResult
        commandFileUri = uri
        commandFileIsImage = false
        commandFileName = CanvasTransformTool.resolveDisplayName(context, uri)
        commandExecutionPreview = null
        commandExecutionError = null
        commandSearchOutput = null
        commandPatchProposal = null
        commandOcrPatchRefusal = null
        patchSession.clear()
        acceptedPatchCount = 0
        canUndoPatch = false
        canRedoPatch = false
        stageCommandUri(uri, SessionFileKind.DOCUMENT)
        ingestCommandDocument(uri, null)
    }

    val pendingPwUri = passwordPromptUri
    if (pendingPwUri != null) {
        AlertDialog(
            onDismissRequest = {
                passwordPromptUri = null
                passwordPromptMessage = null
                passwordInput = ""
            },
            title = { Text("Password Required") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(passwordPromptMessage ?: "Enter password to unlock this document.")
                    OutlinedTextField(
                        value = passwordInput,
                        onValueChange = { passwordInput = it },
                        label = { Text("Password") },
                        singleLine = true
                    )
                }
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        val pw = passwordInput
                        passwordPromptUri = null
                        passwordPromptMessage = null
                        passwordInput = ""
                        ingestCommandDocument(pendingPwUri, pw)
                    }
                ) {
                    Text("Unlock")
                }
            },
            dismissButton = {
                TextButton(
                    onClick = {
                        passwordPromptUri = null
                        passwordPromptMessage = null
                        passwordInput = ""
                    }
                ) {
                    Text("Cancel")
                }
            }
        )
    }

    Column(modifier = modifier.fillMaxSize()) {
        PrimaryScrollableTabRow(selectedTabIndex = activeTab.ordinal) {
            SpikeTab.entries.forEach { tab ->
                Tab(
                    selected = activeTab == tab,
                    onClick = { activeTab = tab },
                    text = { Text(tab.label) }
                )
            }
        }

        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(16.dp)
                .verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            SpikeHeader(activeTab = activeTab)

            StatusCard(
                statusText = statusText,
                isCopying = isCopying,
                copyProgress = copyProgress
            )

            when (activeTab) {
                SpikeTab.COMMAND -> {
                    CommandLabSection(
                        commandText = commandText,
                        selectedFileName = commandFileName,
                        selectedIsImage = commandFileIsImage,
                        routingResult = commandRoutingResult,
                        executionPreview = commandExecutionPreview,
                        executionWarnings = commandExecutionWarnings,
                        executionError = commandExecutionError,
                        isBusy = isBusy,
                        documentInfoSummary = commandDocInfoSummary,
                        searchOutput = commandSearchOutput,
                        summaryOutput = commandSummaryOutput,
                        summaryProgressText = commandSummaryProgress,
                        isSummarizing = isSummarizingDoc,
                        onCancelSummary = { summaryCancelFlag.set(true) },
                        patchProposal = commandPatchProposal,
                        ocrPatchRefusal = commandOcrPatchRefusal,
                        acceptedPatchCount = acceptedPatchCount,
                        canUndoPatch = canUndoPatch,
                        canRedoPatch = canRedoPatch,
                        onAcceptPatch = {
                            val prop = commandPatchProposal?.proposal ?: return@CommandLabSection
                            if (patchSession.accept(prop)) {
                                acceptedPatchCount = patchSession.acceptedPatches.size
                                canUndoPatch = patchSession.canUndo
                                canRedoPatch = patchSession.canRedo
                                commandPatchProposal = null
                                statusText = "Accepted patch for ${prop.locationLabel}. ${prop.copyNotice}"
                            } else {
                                commandExecutionError = "Patch session limit reached (50 patches)."
                            }
                        },
                        onCopyPatchText = { copyText ->
                            val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                            cm?.setPrimaryClip(ClipData.newPlainText("DailyTool suggested text", copyText))
                            Toast.makeText(context, "Copied text", Toast.LENGTH_SHORT).show()
                            statusText = "Copied suggested text to clipboard."
                        },
                        onUndoPatch = {
                            val undone = patchSession.undo()
                            acceptedPatchCount = patchSession.acceptedPatches.size
                            canUndoPatch = patchSession.canUndo
                            canRedoPatch = patchSession.canRedo
                            statusText = if (undone != null) "Undid patch for paragraph #${undone.paragraphIndex}" else "Nothing to undo"
                        },
                        onRedoPatch = {
                            val redone = patchSession.redo()
                            acceptedPatchCount = patchSession.acceptedPatches.size
                            canUndoPatch = patchSession.canUndo
                            canRedoPatch = patchSession.canRedo
                            statusText = if (redone != null) "Redid patch for paragraph #${redone.paragraphIndex}" else "Nothing to redo"
                        },
                        onExportMarkdown = {
                            val store = commandSearchStore ?: return@CommandLabSection
                            val docId = commandDocId ?: return@CommandLabSection
                            scope.launch {
                                val res = withContext(Dispatchers.IO) {
                                    val paras = patchSession.applyTo(store.getAllParagraphs(docId))
                                    DocumentExporter.export(paras, DocumentExportFormat.MARKDOWN, commandFileName, patchSession.acceptedPatches.size)
                                }
                                pendingExportContent = res.content
                                pendingExportNotice = res.notice
                                commandExportMdLauncher.launch(res.suggestedFileName)
                            }
                        },
                        onExportTxt = {
                            val store = commandSearchStore ?: return@CommandLabSection
                            val docId = commandDocId ?: return@CommandLabSection
                            scope.launch {
                                val res = withContext(Dispatchers.IO) {
                                    val paras = patchSession.applyTo(store.getAllParagraphs(docId))
                                    DocumentExporter.export(paras, DocumentExportFormat.TXT, commandFileName, patchSession.acceptedPatches.size)
                                }
                                pendingExportContent = res.content
                                pendingExportNotice = res.notice
                                commandExportTxtLauncher.launch(res.suggestedFileName)
                            }
                        },
                        onExportPdf = {
                            commandExportPdfLauncher.launch(PdfLayoutPlanner.suggestedFileName(commandFileName))
                        },
                        isIngesting = isIngestingDoc,
                        onCancelIngest = { ingestCancelFlag.set(true) },
                        onCommandChange = {
                            commandText = it
                            commandExecutionWarnings = emptyList()
                            commandExecutionError = null
                        },
                        onRouteCommand = {
                            commandExecutionPreview = null
                            commandExecutionWarnings = emptyList()
                            commandExecutionError = null
                            val fileKind = when {
                                commandFileName == null -> FileKind.UNKNOWN
                                commandFileIsImage -> FileKind.IMAGE
                                else -> FileKind.DOCUMENT
                            }
                            val routed = SkillPreRouter.route(commandText, fileType = fileKind)
                            commandRoutingResult = routed
                            statusText = when (routed) {
                                is RoutingResult.Dispatch -> "Routed -> Dispatch (${routed.skillId})"
                                is RoutingResult.NeedClarification -> "Routed -> NeedClarification"
                                is RoutingResult.Unsupported -> "Routed -> Unsupported (${routed.capability.id})"
                                is RoutingResult.NoConfidentMatch -> "Routed -> NoConfidentMatch"
                            }
                        },
                        onPickPhoto = { commandPhotoPickerLauncher.launch(arrayOf("image/*")) },
                        onPickDocument = {
                            commandDocPickerLauncher.launch(
                                arrayOf(
                                    "application/pdf",
                                    "text/*",
                                    "application/vnd.openxmlformats-officedocument.wordprocessingml.document",
                                    "image/jpeg",
                                    "image/png"
                                )
                            )
                        },
                        onPickPhotoOfDoc = {
                            commandPhotoOfDocLauncher.launch(arrayOf("image/jpeg", "image/png", "image/webp"))
                        },
                        onActionChipClick = { action ->
                            commandExecutionPreview = null
                            commandExecutionWarnings = emptyList()
                            commandExecutionError = null
                            val started = SuggestedActions.startSkill(action.skillId, commandText)
                            commandRoutingResult = started
                            statusText = "Chip -> ${action.label}"
                        },
                        onOptionChipClick = { option ->
                            val updated = if (commandText.isBlank()) option else "$commandText $option"
                            commandText = updated
                            val skillId = (commandRoutingResult as? RoutingResult.NeedClarification)?.skillId
                            val next = if (skillId != null) {
                                SuggestedActions.startSkill(skillId, updated)
                            } else {
                                val fileKind = when {
                                    commandFileName == null -> FileKind.UNKNOWN
                                    commandFileIsImage -> FileKind.IMAGE
                                    else -> FileKind.DOCUMENT
                                }
                                SkillPreRouter.route(updated, fileType = fileKind)
                            }
                            commandRoutingResult = next
                            statusText = "Option -> $option"
                        },
                        onRunExecutor = {
                            val dispatch = commandRoutingResult as? RoutingResult.Dispatch ?: return@CommandLabSection
                            scope.launch {
                                isBusy = true
                                commandExecutionPreview = null
                                commandSearchOutput = null
                                commandSummaryOutput = null
                                commandSummaryProgress = null
                                commandPatchProposal = null
                                commandOcrPatchRefusal = null
                                commandExecutionWarnings = emptyList()
                                commandExecutionError = null
                                val isSum = dispatch.skillId == "skill_summarize_document"
                                if (isSum) {
                                    isSummarizingDoc = true
                                    summaryCancelFlag.set(false)
                                }
                                statusText = "Running ${dispatch.skillId}..."
                                val outcome = withContext(Dispatchers.Default) {
                                    executeDispatchedSkill(
                                        context = context,
                                        imageUri = commandFileUri,
                                        imageSelected = commandFileIsImage && commandFileName != null,
                                        dispatch = dispatch,
                                        passportSkill = passportSkill,
                                        segmenterEngine = imageSegmenterEngine,
                                        searchStore = commandSearchStore,
                                        docId = commandDocId,
                                        summarySkill = summarySkill,
                                        smartPatchSkill = smartPatchSkill,
                                        isSummaryCancelled = { summaryCancelFlag.get() },
                                        onSummaryProgress = { prog ->
                                            commandSummaryProgress = prog.label
                                            statusText = prog.label
                                        }
                                    )
                                }
                                isSummarizingDoc = false
                                commandSummaryProgress = null
                                commandExecutionPreview = outcome.preview
                                commandSearchOutput = outcome.searchOutput
                                commandSummaryOutput = outcome.summaryOutput
                                commandPatchProposal = outcome.patchProposal
                                commandOcrPatchRefusal = outcome.ocrPatchRefusal
                                commandExecutionWarnings = outcome.warnings
                                commandExecutionError = outcome.error
                                statusText = outcome.status
                                refreshMemory()
                                isBusy = false
                            }
                        }
                    )

                    Card(
                        colors = CardDefaults.cardColors(
                            containerColor = MaterialTheme.colorScheme.secondaryContainer
                        ),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(
                            modifier = Modifier.padding(12.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Text(
                                text = "Session Cache Harness (:core:storage)",
                                fontWeight = FontWeight.SemiBold
                            )
                            Text(
                                text = sessionStatus,
                                fontSize = 11.sp,
                                fontFamily = FontFamily.Monospace
                            )
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                OutlinedButton(
                                    onClick = {
                                        scope.launch {
                                            isBusy = true
                                            val fixture = withContext(Dispatchers.IO) {
                                                SyntheticPortraitGenerator.ensure12MpTestJpeg(context)
                                            }
                                            isBusy = false
                                            stageCommandUri(Uri.fromFile(fixture), SessionFileKind.IMAGE)
                                        }
                                    },
                                    enabled = !isBusy,
                                    modifier = Modifier.weight(1f)
                                ) {
                                    Text("Stage 12MP")
                                }
                                Button(
                                    onClick = {
                                        val snap = activeSession ?: return@Button
                                        val suggested = sessionCacheManager.getSuggestedSaveName(snap.sessionId)
                                            ?: "output_edited.jpg"
                                        sessionSaveLauncher.launch(suggested)
                                    },
                                    enabled = !isBusy && activeSession != null,
                                    modifier = Modifier.weight(1f)
                                ) {
                                    Text("Save SAF")
                                }
                                OutlinedButton(
                                    onClick = {
                                        val snap = activeSession ?: return@OutlinedButton
                                        scope.launch {
                                            isBusy = true
                                            val report = withContext(Dispatchers.IO) {
                                                sessionCacheManager.closeSession(snap.sessionId)
                                            }
                                            val empty = withContext(Dispatchers.IO) {
                                                sessionCacheManager.isCacheEmpty()
                                            }
                                            val bytes = withContext(Dispatchers.IO) {
                                                sessionCacheManager.totalCacheBytes()
                                            }
                                            activeSession = null
                                            sessionStatus = "Closed: dirs=${report.deletedSessionDirs}, freed=${report.freedBytes}B, cacheEmpty=$empty, totalBytes=$bytes"
                                            isBusy = false
                                        }
                                    },
                                    enabled = !isBusy && activeSession != null,
                                    modifier = Modifier.weight(1f)
                                ) {
                                    Text("Close")
                                }
                            }
                        }
                    }

                    OutlinedButton(
                        onClick = {
                            scope.launch {
                                isBusy = true
                                statusText = "Running Task 8 Step 6 (LlmEngine benchmark)..."
                                val outcome = withContext(Dispatchers.IO) {
                                    runCatching {
                                        Task8Step6Runner.runBenchmark(context) { msg ->
                                            statusText = msg
                                        }
                                    }
                                }
                                outcome.onSuccess { text ->
                                    task8ReportText = text
                                    statusText = "Task 8 Step 6 complete (saved task8_step6_report.txt)"
                                }.onFailure { err ->
                                    statusText = "Task 8 Step 6 failed: ${err.message ?: "unknown error"}"
                                }
                                refreshMemory()
                                isBusy = false
                            }
                        },
                        enabled = !isBusy,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text("Run Task 8 Step 6 (LlmEngine Benchmark)")
                    }

                    OutlinedButton(
                        onClick = {
                            scope.launch {
                                isBusy = true
                                statusText = "Running Task 8 Step 4 (40 prompts, Q4_K_M repack=OFF)..."
                                val outcome = withContext(Dispatchers.IO) {
                                    runCatching {
                                        Task8Step4Runner.runExperiment(context) { msg ->
                                            statusText = msg
                                        }
                                    }
                                }
                                outcome.onSuccess { text ->
                                    task8ReportText = text
                                    statusText = "Task 8 Step 4 complete (saved task8_step4_report.txt)"
                                }.onFailure { err ->
                                    statusText = "Task 8 Step 4 failed: ${err.message ?: "unknown error"}"
                                }
                                refreshMemory()
                                isBusy = false
                            }
                        },
                        enabled = !isBusy,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text("Run Task 8 Step 4 (40 Prompts)")
                    }

                    OutlinedButton(
                        onClick = {
                            scope.launch {
                                isBusy = true
                                statusText = "Running Task 3.5 garment recolor batch (4 photos x 3 colors)..."
                                val outcome = withContext(Dispatchers.Default) {
                                    runCatching {
                                        Task35RecolorRunner.runBatch(context, imageSegmenterEngine) { msg ->
                                            statusText = msg
                                        }
                                    }
                                }
                                outcome.onSuccess { text ->
                                    task8ReportText = text
                                    statusText = "Task 3.5b batch complete (exported to Pictures/spike3_task35b)"
                                }.onFailure { err ->
                                    statusText = "Task 3.5 batch failed: ${err.message ?: err::class.simpleName}"
                                }
                                refreshMemory()
                                isBusy = false
                            }
                        },
                        enabled = !isBusy,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text("Run Task 3.5 Batch (4x3)")
                    }

                    OutlinedButton(
                        onClick = {
                            scope.launch {
                                isBusy = true
                                statusText = "Running Task 3.3 inpaint batch (2 photos x 3 cases)..."
                                val outcome = withContext(Dispatchers.Default) {
                                    runCatching {
                                        Task33InpaintRunner.runBatch(context) { msg ->
                                            statusText = msg
                                        }
                                    }
                                }
                                outcome.onSuccess { text ->
                                    task8ReportText = text
                                    statusText = "Task 3.3 batch complete (exported to Pictures/spike3_task33)"
                                }.onFailure { err ->
                                    statusText = "Task 3.3 batch failed: ${err.message ?: err::class.simpleName}"
                                }
                                refreshMemory()
                                isBusy = false
                            }
                        },
                        enabled = !isBusy,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text("Run Task 3.3 Batch (2x3)")
                    }

                    if (task8ReportText.isNotBlank()) {
                        Card(
                            colors = CardDefaults.cardColors(containerColor = Color(0xFF1E1E1E)),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Text(
                                text = task8ReportText,
                                color = Color(0xFF81C784),
                                fontSize = 10.sp,
                                fontFamily = FontFamily.Monospace,
                                modifier = Modifier.padding(10.dp)
                            )
                        }
                    }
                }

                SpikeTab.SPIKE_1 -> {
                    Spike1Controls(
                        isBusy = isBusy,
                        isCopying = isCopying,
                        hasLoadedModel = loadedModelPath != null,
                        onPickModel = { modelPickerLauncher.launch(arrayOf("*/*")) },
                        onCancelImport = { modelRepository.cancelImport() },
                        onRunBenchmark = {
                            if (loadedModelPath == null) {
                                Toast.makeText(context, "Please pick a model first", Toast.LENGTH_SHORT).show()
                                return@Spike1Controls
                            }
                            scope.launch {
                                isBusy = true
                                benchmarkResult = "Running benchmark (Prompt=512, Gen=128 tokens)..."
                                val bench = withContext(Dispatchers.IO) {
                                    runCatching {
                                        AiChat.getInferenceEngine(context).bench(pp = 512, tg = 128, pl = 1, nr = 1)
                                    }
                                }
                                bench.onSuccess { res ->
                                    benchmarkResult = res
                                }.onFailure { err ->
                                    benchmarkResult = "Benchmark failed: ${err.message}"
                                }
                                refreshMemory()
                                isBusy = false
                            }
                        }
                    )
                }

                SpikeTab.SPIKE_2 -> {
                    LaunchedEffect(Unit) {
                        if (padState is PadDeliveryState.Idle) {
                            modelDeliveryManager.checkPackLocation()
                        }
                    }

                    val readyState = repoModelState as? ModelState.Ready
                    Text(
                        text = "ModelRepository: ${repoModelState::class.simpleName}" +
                            (readyState?.let { " (${it.modelId})" } ?: ""),
                        fontSize = 12.sp,
                        fontFamily = FontFamily.Monospace
                    )
                    if (readyState != null) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            OutlinedButton(
                                onClick = {
                                    scope.launch {
                                        isBusy = true
                                        statusText = "Measuring full SHA-256 hash on device..."
                                        val res = withContext(Dispatchers.IO) {
                                            runCatching { Sha256Verifier.computeSha256(File(readyState.path)) }
                                        }
                                        res.onSuccess { h ->
                                            val speed = String.format(java.util.Locale.US, "%.1f MB/s", h.throughputMbPerSec)
                                            statusText = "Full SHA-256: ${h.durationMs}ms ($speed)\n${h.sha256}\nPath: ${readyState.path}"
                                        }.onFailure { err ->
                                            statusText = "Hash failed: ${err.message}"
                                        }
                                        isBusy = false
                                    }
                                },
                                enabled = !isBusy,
                                modifier = Modifier.weight(1f)
                            ) {
                                Text("Time Full Hash")
                            }
                            Button(
                                onClick = { loadModelFromPosixPath(readyState.path, "ModelRepository Ready") },
                                enabled = !isBusy,
                                modifier = Modifier.weight(1f)
                            ) {
                                Text("Load Ready")
                            }
                        }
                    }

                    PadStatusSection(
                        packName = modelDeliveryManager.packName,
                        padState = padState,
                        mmapProbeSummary = mmapProbeSummary,
                        isBusy = isBusy,
                        onCheckLocation = { modelDeliveryManager.checkPackLocation() },
                        onFetchPack = { modelDeliveryManager.fetchPack() },
                        onCancelPack = { modelDeliveryManager.cancelPack() },
                        onConfirmDialog = { modelDeliveryManager.launchConfirmationDialog(confirmationLauncher) },
                        onVerifyMmap = { targetPath ->
                            scope.launch {
                                isBusy = true
                                val result = withContext(Dispatchers.IO) {
                                    runCatching {
                                        val raw = AiChat.getInferenceEngine(context).verifyPosixMmap(targetPath)
                                        val parsed = MmapProbeResult.parse(targetPath, raw)
                                        check(parsed.success) { "POSIX mmap verification failed: $raw" }
                                        parsed
                                    }
                                }
                                result.onSuccess { probe ->
                                    mmapProbeSummary = buildString {
                                        appendLine("PASS: Zero-copy POSIX mmap() succeeded")
                                        appendLine("File: ${probe.filePath}")
                                        appendLine("Size: ${probe.sizeBytes} bytes")
                                        appendLine("Map + probe time: ${probe.mapDurationMicros} us")
                                        append("Magic header: ${probe.magicHeader}")
                                    }
                                }.onFailure { err ->
                                    mmapProbeSummary = "FAIL: ${err.message ?: err::class.simpleName}"
                                }
                                refreshMemory()
                                isBusy = false
                            }
                        },
                        onLoadGgufFromPad = { ggufPath ->
                            loadModelFromPosixPath(ggufPath, "PAD zero-copy")
                        }
                    )
                }

                SpikeTab.SPIKE_3 -> {
                    PassportSpikeSection(
                        selectedTargetKb = selectedTargetKb,
                        isBusy = isBusy,
                        modelState = segmenterModelState,
                        result = passportResult,
                        errorSummary = passportError,
                        sourceLabel = passportSourceName,
                        canRerunLast = lastPickedUri != null,
                        exportStatus = passportExportStatus,
                        onSelectTargetKb = { selectedTargetKb = it },
                        onPickPhoto = { photoPickerLauncher.launch(arrayOf("image/*")) },
                        onRerunLast = { lastPickedUri?.let(runPassportOnUri) },
                        onExportResult = {
                            val currentResult = passportResult ?: return@PassportSpikeSection
                            scope.launch {
                                isBusy = true
                                val baseName = (passportSourceName ?: "passport")
                                    .substringBeforeLast('.')
                                    .replace(Regex("[^A-Za-z0-9._-]"), "_")
                                val exportName = "${baseName}_600x600.jpg"
                                val exported = withContext(Dispatchers.IO) {
                                    CanvasTransformTool.exportJpegToPictures(
                                        context = context,
                                        jpegBytes = currentResult.compression.bytes,
                                        fileName = exportName,
                                        subDir = "spike3_task34"
                                    )
                                }
                                exported.onSuccess { path ->
                                    passportExportStatus = "Exported: $path"
                                    statusText = "Exported 600x600 JPEG to $path"
                                }.onFailure { err ->
                                    passportExportStatus = "Export failed: ${err.message}"
                                }
                                isBusy = false
                            }
                        },
                        onRun12MpBenchmark = {
                            scope.launch {
                                isBusy = true
                                passportError = null
                                passportExportStatus = null
                                lastPickedUri = null
                                passportSourceName = "spike3_benchmark_12mp.jpg (synthetic)"
                                statusText = "Generating/running 12 MP (4000x3000) Passport benchmark..."
                                val outcome = withContext(Dispatchers.Default) {
                                    val fixture = SyntheticPortraitGenerator.ensure12MpTestJpeg(context)
                                    passportSkill.executeFile(
                                        imageFile = fixture,
                                        preset = PassportPhotoPreset.US_PASSPORT.copy(maxFileSizeKb = selectedTargetKb),
                                        requirePersonDetected = false
                                    )
                                }
                                handlePassportOutcome(outcome)
                                refreshMemory()
                                isBusy = false
                            }
                        }
                    )
                }

                SpikeTab.SPIKE_4 -> {
                    Fts5SpikeSection(
                        isBusy = isBusy,
                        report = spike4Report,
                        customQuery = spike4CustomQuery,
                        useNormalizedAmounts = spike4UseNormalizedAmounts,
                        customQueryResult = spike4CustomQueryResult,
                        onCustomQueryChange = { spike4CustomQuery = it },
                        onToggleNormalizedAmounts = { spike4UseNormalizedAmounts = it },
                        onRunSuite = {
                            scope.launch {
                                isBusy = true
                                statusText = "Running Spike 4 SQLite FTS5 benchmark & hard-case suite..."
                                val outcome = withContext(Dispatchers.IO) {
                                    runCatching { Spike4Fts5Benchmark.runFullSuite(context) }
                                }
                                outcome.onSuccess { report ->
                                    spike4Report = report
                                    statusText = "Spike 4 complete: SQLite ${report.sqliteVersion}, FTS5=${report.fts5VerifiedActive}, " +
                                        "kw p50=${report.keywordLatency.p50Us}us"
                                }.onFailure { err ->
                                    statusText = "Spike 4 failed: ${err::class.simpleName}: ${err.message}"
                                }
                                refreshMemory()
                                isBusy = false
                            }
                        },
                        onRunCustomQuery = {
                            scope.launch {
                                isBusy = true
                                spike4CustomQueryResult = withContext(Dispatchers.IO) {
                                    Spike4Fts5Benchmark.runInteractiveQuery(
                                        context = context,
                                        userQuery = spike4CustomQuery,
                                        useNormalizedAmounts = spike4UseNormalizedAmounts
                                    )
                                }
                                isBusy = false
                            }
                        }
                    )
                }

                SpikeTab.SPIKE_5 -> {
                    ToolCallingSpikeSection(
                        isBusy = isBusy,
                        selectedEvictMode = spike5EvictMode,
                        repackEnabled = spike5RepackEnabled,
                        q3Available = q3File.exists(),
                        q4Available = q4File.exists(),
                        reportText = spike5ReportText,
                        onSelectEvictMode = { spike5EvictMode = it },
                        onToggleRepack = { spike5RepackEnabled = it },
                        onRunSealed5c = {
                            scope.launch {
                                isBusy = true
                                statusText = "Running Spike 5c (29 Sealed x Q4_K_M & Q3_K_M, repack=OFF)..."
                                val outcome = withContext(Dispatchers.IO) {
                                    runCatching {
                                        val q4Sealed = Spike5BenchmarkRunner.runToolCallingSuiteForModel(
                                            context = context,
                                            suiteName = "SEALED_5C",
                                            prompts = Spike5GrammarAndPrompts.SEALED_PROMPTS,
                                            quantLabel = "Q4_K_M",
                                            modelPath = q4File.absolutePath,
                                            useExtraBufts = false,
                                            onProgress = { msg -> statusText = msg }
                                        )
                                        val q3Sealed = Spike5BenchmarkRunner.runToolCallingSuiteForModel(
                                            context = context,
                                            suiteName = "SEALED_5C",
                                            prompts = Spike5GrammarAndPrompts.SEALED_PROMPTS,
                                            quantLabel = "Q3_K_M",
                                            modelPath = q3File.absolutePath,
                                            useExtraBufts = false,
                                            onProgress = { msg -> statusText = msg }
                                        )
                                        listOf(q4Sealed, q3Sealed).joinToString("\n") { it.formatSummary() }
                                    }
                                }
                                outcome.onSuccess { text ->
                                    spike5ReportText = text
                                    statusText = "Spike 5c complete (see DAILYTOOL_SPIKE5)"
                                }.onFailure { err ->
                                    statusText = "Spike 5c failed: ${err::class.simpleName}: ${err.message}"
                                }
                                refreshMemory()
                                isBusy = false
                            }
                        },
                        onRunHeldOutAndOrig = {
                            scope.launch {
                                isBusy = true
                                statusText = "Running Spike 5b (25 Held-Out + 25 Orig x Q4_K_M & Q3_K_M)..."
                                val outcome = withContext(Dispatchers.IO) {
                                    runCatching {
                                        val q4Held = Spike5BenchmarkRunner.runToolCallingSuiteForModel(
                                            context = context,
                                            suiteName = "HELD_OUT_25",
                                            prompts = Spike5GrammarAndPrompts.HELD_OUT_PROMPTS,
                                            quantLabel = "Q4_K_M",
                                            modelPath = q4File.absolutePath,
                                            onProgress = { msg -> statusText = msg }
                                        )
                                        val q4Orig = Spike5BenchmarkRunner.runToolCallingSuiteForModel(
                                            context = context,
                                            suiteName = "ORIG_25",
                                            prompts = Spike5GrammarAndPrompts.BENCHMARK_PROMPTS,
                                            quantLabel = "Q4_K_M",
                                            modelPath = q4File.absolutePath,
                                            onProgress = { msg -> statusText = msg }
                                        )
                                        val q3Held = Spike5BenchmarkRunner.runToolCallingSuiteForModel(
                                            context = context,
                                            suiteName = "HELD_OUT_25",
                                            prompts = Spike5GrammarAndPrompts.HELD_OUT_PROMPTS,
                                            quantLabel = "Q3_K_M",
                                            modelPath = q3File.absolutePath,
                                            onProgress = { msg -> statusText = msg }
                                        )
                                        val q3Orig = Spike5BenchmarkRunner.runToolCallingSuiteForModel(
                                            context = context,
                                            suiteName = "ORIG_25",
                                            prompts = Spike5GrammarAndPrompts.BENCHMARK_PROMPTS,
                                            quantLabel = "Q3_K_M",
                                            modelPath = q3File.absolutePath,
                                            onProgress = { msg -> statusText = msg }
                                        )
                                        listOf(q4Held, q4Orig, q3Held, q3Orig).joinToString("\n") { it.formatSummary() }
                                    }
                                }
                                outcome.onSuccess { text ->
                                    spike5ReportText = text
                                    statusText = "Spike 5b tool-calling suites complete (see DAILYTOOL_SPIKE5)"
                                }.onFailure { err ->
                                    statusText = "Spike 5b tool-calling failed: ${err::class.simpleName}: ${err.message}"
                                }
                                refreshMemory()
                                isBusy = false
                            }
                        },
                        onRunRepackAndEviction = {
                            scope.launch {
                                isBusy = true
                                statusText = "Running Spike 5b Repack ON/OFF & Eviction/Restore Benchmark..."
                                val outcome = withContext(Dispatchers.IO) {
                                    runCatching {
                                        Spike5BenchmarkRunner.runRepackAndEvictionBenchmark(
                                            context = context,
                                            q4Path = q4File.absolutePath,
                                            onProgress = { msg -> statusText = msg }
                                        )
                                    }
                                }
                                outcome.onSuccess { text ->
                                    spike5ReportText = text
                                    statusText = "Spike 5b Repack & Eviction benchmark complete"
                                }.onFailure { err ->
                                    statusText = "Spike 5b Repack/Eviction failed: ${err::class.simpleName}: ${err.message}"
                                }
                                refreshMemory()
                                isBusy = false
                            }
                        },
                        onRunCombinedQ4 = {
                            scope.launch {
                                isBusy = true
                                statusText = "Running Combined Q4_K_M + 12MP (repack=$spike5RepackEnabled, evict=$spike5EvictMode)..."
                                val outcome = withContext(Dispatchers.IO) {
                                    runCatching {
                                        Spike5BenchmarkRunner.runCombinedLlmAndPassport(
                                            context = context,
                                            quantLabel = "Q4_K_M",
                                            modelPath = q4File.absolutePath,
                                            imageSegmenterEngine = imageSegmenterEngine,
                                            evictMode = spike5EvictMode,
                                            useExtraBufts = spike5RepackEnabled,
                                            onProgress = { msg -> statusText = msg }
                                        )
                                    }
                                }
                                outcome.onSuccess { text ->
                                    spike5ReportText = text
                                    statusText = "Combined Q4_K_M + 12MP complete"
                                }.onFailure { err ->
                                    statusText = "Combined Q4_K_M failed: ${err::class.simpleName}: ${err.message}"
                                }
                                refreshMemory()
                                isBusy = false
                            }
                        },
                        onRunCombinedQ3 = {
                            scope.launch {
                                isBusy = true
                                statusText = "Running Combined Q3_K_M + 12MP (repack=$spike5RepackEnabled, evict=$spike5EvictMode)..."
                                val outcome = withContext(Dispatchers.IO) {
                                    runCatching {
                                        Spike5BenchmarkRunner.runCombinedLlmAndPassport(
                                            context = context,
                                            quantLabel = "Q3_K_M",
                                            modelPath = q3File.absolutePath,
                                            imageSegmenterEngine = imageSegmenterEngine,
                                            evictMode = spike5EvictMode,
                                            useExtraBufts = spike5RepackEnabled,
                                            onProgress = { msg -> statusText = msg }
                                        )
                                    }
                                }
                                outcome.onSuccess { text ->
                                    spike5ReportText = text
                                    statusText = "Combined Q3_K_M + 12MP complete"
                                }.onFailure { err ->
                                    statusText = "Combined Q3_K_M failed: ${err::class.simpleName}: ${err.message}"
                                }
                                refreshMemory()
                                isBusy = false
                            }
                        }
                    )
                }

                SpikeTab.MLKIT_OCR -> {
                    MlKitOcrSpikeSection(
                        isBusy = isBusy,
                        reportText = mlKitOcrReportText,
                        onRunOcrSamples = {
                            scope.launch {
                                isBusy = true
                                statusText = "Running ML Kit Latin OCR on 3 samples..."
                                val report = withContext(Dispatchers.IO) {
                                    MlKitOcrSpikeRunner.runAllSamples(
                                        context = context,
                                        runLabel = "SPIKE_A",
                                        onProgress = { msg -> statusText = msg }
                                    )
                                }
                                mlKitOcrReportText = report
                                statusText = "ML Kit OCR spike complete"
                                refreshMemory()
                                isBusy = false
                            }
                        },
                        onRunTask43OcrBench = {
                            scope.launch {
                                isBusy = true
                                statusText = "Running Task 4.3 OCR Bridge benchmark..."
                                val report = withContext(Dispatchers.IO) {
                                    Task43OcrRunner.runBenchmark(
                                        context = context,
                                        onProgress = { msg -> statusText = msg }
                                    )
                                }
                                mlKitOcrReportText = report
                                statusText = "Task 4.3 OCR Bridge complete"
                                refreshMemory()
                                isBusy = false
                            }
                        }
                    )
                }

                SpikeTab.OPENCV_INPAINT -> {
                    SpikeBInpaintSection(
                        isBusy = isBusy,
                        reportText = spikeBReportText,
                        onRunInpaintBench = {
                            scope.launch {
                                isBusy = true
                                statusText = "Running Spike B OpenCV ROI inpaint benchmark..."
                                val report = withContext(Dispatchers.IO) {
                                    SpikeBInpaintRunner.runBenchmark(
                                        context = context,
                                        onProgress = { msg -> statusText = msg }
                                    )
                                }
                                spikeBReportText = report
                                statusText = "Spike B OpenCV inpaint complete"
                                refreshMemory()
                                isBusy = false
                            }
                        }
                    )
                }

                SpikeTab.PDFIUM -> {
                    SpikeC2PdfiumSection(
                        isBusy = isBusy,
                        reportText = spikeC2ReportText,
                        onRunPdfiumBench = {
                            scope.launch {
                                isBusy = true
                                statusText = "Running Spike C2 PDFium benchmark..."
                                val report = withContext(Dispatchers.IO) {
                                    SpikeC2PdfiumRunner.runBenchmark(
                                        context = context,
                                        onProgress = { msg -> statusText = msg }
                                    )
                                }
                                spikeC2ReportText = report
                                statusText = "Spike C2 PDFium complete"
                                refreshMemory()
                                isBusy = false
                            }
                        },
                        onRunDocxBench = {
                            scope.launch {
                                isBusy = true
                                statusText = "Running Task 4.1 DOCX benchmark..."
                                val report = withContext(Dispatchers.IO) {
                                    Task41DocxRunner.runBenchmark(
                                        context = context,
                                        onProgress = { msg -> statusText = msg }
                                    )
                                }
                                spikeC2ReportText = report
                                statusText = "Task 4.1 DOCX complete"
                                refreshMemory()
                                isBusy = false
                            }
                        },
                        onRunIngestBench = {
                            scope.launch {
                                isBusy = true
                                statusText = "Running Task 4.2 Ingest benchmark..."
                                val report = withContext(Dispatchers.IO) {
                                    Task42IngestRunner.runBenchmark(
                                        context = context,
                                        onProgress = { msg -> statusText = msg }
                                    )
                                }
                                spikeC2ReportText = report
                                statusText = "Task 4.2 Ingest complete"
                                refreshMemory()
                                isBusy = false
                            }
                        },
                        onRunSummaryBench = {
                            scope.launch {
                                isBusy = true
                                statusText = "Running Task 4.4 Summary benchmark (1p + 8p + 30p cap)..."
                                val report = withContext(Dispatchers.IO) {
                                    Task44SummaryRunner.runBenchmark(
                                        context = context,
                                        llmEngine = llmEngine,
                                        onProgress = { msg -> statusText = msg }
                                    )
                                }
                                spikeC2ReportText = report
                                statusText = "Task 4.4 Summary complete"
                                refreshMemory()
                                isBusy = false
                            }
                        },
                        onRunPatchBench = {
                            scope.launch {
                                isBusy = true
                                statusText = "Running Task 4.5 Smart Patch benchmark (DOCX + PDF + OCR)..."
                                val report = withContext(Dispatchers.IO) {
                                    Task45PatchRunner.runBenchmark(
                                        context = context,
                                        onProgress = { msg -> statusText = msg }
                                    )
                                }
                                spikeC2ReportText = report
                                statusText = "Task 4.5 Smart Patch complete"
                                refreshMemory()
                                isBusy = false
                            }
                        },
                        onRunPdfExportBench = {
                            scope.launch {
                                isBusy = true
                                statusText = "Running Task 4.6 PDF Export benchmark..."
                                val report = withContext(Dispatchers.IO) {
                                    Task46PdfExportRunner.runBenchmark(
                                        context = context,
                                        onProgress = { msg -> statusText = msg }
                                    )
                                }
                                spikeC2ReportText = report
                                statusText = "Task 4.6 PDF Export complete"
                                refreshMemory()
                                isBusy = false
                            }
                        }
                    )
                }
            }

            MemoryTelemetryCard(
                snapshot = memorySnapshot,
                onRefresh = refreshMemory
            )

            if (activeTab == SpikeTab.SPIKE_1 || activeTab == SpikeTab.SPIKE_2) {
                if (benchmarkResult.isNotBlank()) {
                    BenchmarkResultCard(benchmarkResult = benchmarkResult)
                }

                HorizontalDivider()

                Text(text = "Test Prompt Inference", fontWeight = FontWeight.Bold)
                OutlinedTextField(
                    value = userPrompt,
                    onValueChange = { userPrompt = it },
                    label = { Text("User Prompt") },
                    modifier = Modifier.fillMaxWidth(),
                    enabled = !isBusy
                )

                Button(
                    onClick = {
                        if (loadedModelPath == null) {
                            Toast.makeText(context, "Please load a model first (SAF or PAD)", Toast.LENGTH_SHORT).show()
                            return@Button
                        }
                        scope.launch {
                            isBusy = true
                            generatedText = ""
                            llmEngine.generate(
                                prompt = userPrompt,
                                params = LlmGenerateParams(
                                    maxTokens = 256,
                                    systemPrompt = "You are a helpful assistant. Answer concisely."
                                )
                            )
                                .catch { err ->
                                    generatedText = "Generation error: ${err.message}"
                                    isBusy = false
                                }
                                .collect { token ->
                                    generatedText += token
                                }
                            refreshMemory()
                            isBusy = false
                        }
                    },
                    enabled = !isBusy && loadedModelPath != null,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(if (isBusy) "Working..." else "Send Prompt to Model")
                }

                if (generatedText.isNotBlank()) {
                    Card(
                        modifier = Modifier.fillMaxWidth(),
                        colors = CardDefaults.cardColors(
                            containerColor = MaterialTheme.colorScheme.primaryContainer
                        )
                    ) {
                        Column(modifier = Modifier.padding(12.dp)) {
                            Text(text = "Model Response:", fontWeight = FontWeight.Bold)
                            Spacer(modifier = Modifier.height(4.dp))
                            Text(text = generatedText)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun SpikeHeader(activeTab: SpikeTab) {
    when (activeTab) {
        SpikeTab.COMMAND -> {
            Text(
                text = "Task 8 - Command Router Lab (Debug Only)",
                style = MaterialTheme.typography.headlineSmall,
                fontWeight = FontWeight.Bold
            )
            Text(
                text = "Tests deterministic SkillPreRouter + SlotExtractor + SlotCompletenessGate (no LLM) and executes supported image skills.",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }

        SpikeTab.MLKIT_OCR -> {
            Text(
                text = "Phase 2 - Spike A: Bundled ML Kit OCR",
                style = MaterialTheme.typography.headlineSmall,
                fontWeight = FontWeight.Bold
            )
            Text(
                text = "Runs bundled Latin text-recognition (16.0.1) on 3 sample images with cold/warm timings and memory telemetry.",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }

        SpikeTab.OPENCV_INPAINT -> {
            Text(
                text = "Phase 2 - Spike B: Minimal OpenCV Inpaint",
                style = MaterialTheme.typography.headlineSmall,
                fontWeight = FontWeight.Bold
            )
            Text(
                text = "Benchmarks static arm64-v8a OpenCV 4.14.0 (core/imgproc/photo) ROI inpainting (TELEA & NS) at 64/256/512.",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }

        SpikeTab.PDFIUM -> {
            Text(
                text = "Phase 2 - Spike C2: PDFium Text Extraction",
                style = MaterialTheme.typography.headlineSmall,
                fontWeight = FontWeight.Bold
            )
            Text(
                text = "Benchmarks prebuilt PDFium (chromium/8230, non-V8) via FD-backed JNI wrapper behind PdfTextExtractor.",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }

        SpikeTab.SPIKE_1 -> {
            Text(
                text = "Phase 0 - Spike 1: llama.cpp NDK",
                style = MaterialTheme.typography.headlineSmall,
                fontWeight = FontWeight.Bold
            )
            Text(
                text = "Testing on-device Qwen 1.5B GGUF loading, ARM NEON inference, and token latency.",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }

        SpikeTab.SPIKE_2 -> {
            Text(
                text = "Phase 0 - Spike 2: Play Asset Delivery mmap",
                style = MaterialTheme.typography.headlineSmall,
                fontWeight = FontWeight.Bold
            )
            Text(
                text = "Verifies AssetPackManager.getPackLocation() returns a POSIX STORAGE_FILES path readable directly via zero-copy mmap().",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }

        SpikeTab.SPIKE_3 -> {
            Text(
                text = "Phase 0 - Spike 3: Passport Pipeline",
                style = MaterialTheme.typography.headlineSmall,
                fontWeight = FontWeight.Bold
            )
            Text(
                text = "Benchmarks LiteRT segmentation -> Canvas BG replace -> 1:1 crop -> bounded JPEG binary search (< 2.0s on 12 MP).",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }

        SpikeTab.SPIKE_4 -> {
            Text(
                text = "Phase 0 - Spike 4: SQLite FTS5",
                style = MaterialTheme.typography.headlineSmall,
                fontWeight = FontWeight.Bold
            )
            Text(
                text = "Verifies requery sqlite-android 3.49.0 (16KB-aligned) FTS5 indexing, p50/p95 query latency, amount/regex/diacritic edge cases, and Room factory compatibility.",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }

        SpikeTab.SPIKE_5 -> {
            Text(
                text = "Phase 0 - Spike 5: SLM Gate",
                style = MaterialTheme.typography.headlineSmall,
                fontWeight = FontWeight.Bold
            )
            Text(
                text = "Benchmarks GBNF tool-calling accuracy (Q3_K_M vs Q4_K_M), anonymous memory/KV-cache breakdown, and combined LLM + 12MP Passport RAM.",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}

@Composable
private fun Spike1Controls(
    isBusy: Boolean,
    isCopying: Boolean,
    hasLoadedModel: Boolean,
    onPickModel: () -> Unit,
    onCancelImport: () -> Unit,
    onRunBenchmark: () -> Unit
) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Button(
                onClick = onPickModel,
                enabled = !isBusy,
                modifier = Modifier.weight(1f)
            ) {
                Text("Import .gguf Model")
            }

            Button(
                onClick = onRunBenchmark,
                enabled = !isBusy && hasLoadedModel,
                modifier = Modifier.weight(1f)
            ) {
                Text("Run Benchmark")
            }
        }
        if (isCopying) {
            OutlinedButton(
                onClick = onCancelImport,
                modifier = Modifier.fillMaxWidth()
            ) {
                Text("Cancel Import")
            }
        }
    }
}

@Composable
private fun BenchmarkResultCard(benchmarkResult: String) {
    Card(
        colors = CardDefaults.cardColors(containerColor = Color(0xFF1E1E1E)),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(modifier = Modifier.padding(12.dp)) {
            Text(
                text = "Benchmark Results:",
                color = Color.Green,
                fontWeight = FontWeight.Bold
            )
            Spacer(modifier = Modifier.height(4.dp))
            Text(
                text = benchmarkResult,
                color = Color.White,
                fontSize = 12.sp,
                fontFamily = FontFamily.Monospace
            )
        }
    }
}
