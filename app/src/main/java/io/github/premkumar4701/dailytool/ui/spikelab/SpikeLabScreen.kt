package io.github.premkumar4701.dailytool.ui.spikelab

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
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.PrimaryTabRow
import androidx.compose.material3.Tab
import androidx.compose.material3.Text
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
import io.github.premkumar4701.dailytool.delivery.ModelDeliveryManager
import io.github.premkumar4701.dailytool.delivery.SafModelImporter
import io.github.premkumar4701.dailytool.delivery.model.PadDeliveryState
import io.github.premkumar4701.dailytool.domain.skills.PassportPhotoSkill
import io.github.premkumar4701.dailytool.domain.skills.SkillExecutionResult
import io.github.premkumar4701.dailytool.engine.image.CanvasTransformTool
import io.github.premkumar4701.dailytool.engine.image.ImageSegmenterEngine
import io.github.premkumar4701.dailytool.engine.image.SyntheticPortraitGenerator
import io.github.premkumar4701.dailytool.engine.image.model.PassportPhotoPreset
import io.github.premkumar4701.dailytool.engine.image.model.PassportPhotoResult
import io.github.premkumar4701.dailytool.engine.image.model.SegmentationDelegate
import io.github.premkumar4701.dailytool.engine.llm.LlmEngine
import io.github.premkumar4701.dailytool.telemetry.MemoryTelemetry
import io.github.premkumar4701.dailytool.telemetry.MemoryTelemetryCollector
import io.github.premkumar4701.dailytool.telemetry.model.MemoryTelemetrySnapshot
import io.github.premkumar4701.dailytool.ui.spikelab.components.MemoryTelemetryCard
import io.github.premkumar4701.dailytool.ui.spikelab.components.PadStatusSection
import io.github.premkumar4701.dailytool.ui.spikelab.components.PassportSpikeSection
import io.github.premkumar4701.dailytool.ui.spikelab.components.StatusCard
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

    var activeTab by remember { mutableStateOf(SpikeTab.SPIKE_1) }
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
    var selectedDelegate by remember { mutableStateOf(SegmentationDelegate.CPU) }
    var selectedTargetKb by remember { mutableStateOf(PassportPhotoPreset.US_PASSPORT.maxFileSizeKb) }
    var passportResult by remember { mutableStateOf<PassportPhotoResult?>(null) }
    var passportError by remember { mutableStateOf<String?>(null) }
    var lastPickedUri by remember { mutableStateOf<Uri?>(null) }
    var passportSourceName by remember { mutableStateOf<String?>(null) }
    var passportExportStatus by remember { mutableStateOf<String?>(null) }

    val refreshMemory: () -> Unit = {
        scope.launch {
            memorySnapshot = withContext(Dispatchers.Default) {
                telemetryCollector.capture(context)
            }
        }
    }

    LaunchedEffect(Unit) {
        refreshMemory()
    }

    DisposableEffect(modelDeliveryManager) {
        modelDeliveryManager.registerListener()
        onDispose { modelDeliveryManager.unregisterListener() }
    }

    val padState by modelDeliveryManager.state.collectAsState()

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
                llmEngine.loadModel(modelPath)
            }
            val loadElapsedMs = System.currentTimeMillis() - loadStartMs
            loadResult.onSuccess {
                llmEngine.setSystemPrompt("You are a helpful assistant. Answer concisely.")
                loadedModelPath = modelPath
                val fileSizeMb = File(modelPath).length() / (1024 * 1024)
                statusText = "Model loaded ($sourceLabel) in ${loadElapsedMs}ms!\nPath: $modelPath ($fileSizeMb MB)\nSystem prompt: Initialized"
            }.onFailure { err ->
                statusText = "Failed to load model: ${err.message ?: err::class.simpleName}"
            }
            refreshMemory()
            isBusy = false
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
            statusText = "Importing model file to local storage..."

            val localPath = withContext(Dispatchers.IO) {
                SafModelImporter.importToInternalStorage(context, uri) { progress ->
                    copyProgress = progress
                }
            }
            isCopying = false

            if (localPath != null) {
                isBusy = false
                loadModelFromPosixPath(localPath, "SAF internal")
            } else {
                statusText = "Failed to copy model file."
                isBusy = false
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
            statusText = "Running US Passport pipeline ($displayName, ${selectedDelegate.label}, <= ${selectedTargetKb} KB)..."
            val outcome = withContext(Dispatchers.Default) {
                passportSkill.execute(
                    context = context,
                    imageUri = uri,
                    preset = PassportPhotoPreset.US_PASSPORT.copy(maxFileSizeKb = selectedTargetKb),
                    delegate = selectedDelegate,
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

    Column(modifier = modifier.fillMaxSize()) {
        PrimaryTabRow(selectedTabIndex = activeTab.ordinal) {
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
                SpikeTab.SPIKE_1 -> {
                    Spike1Controls(
                        isBusy = isBusy,
                        hasLoadedModel = loadedModelPath != null,
                        onPickModel = { modelPickerLauncher.launch(arrayOf("*/*")) },
                        onRunBenchmark = {
                            if (loadedModelPath == null) {
                                Toast.makeText(context, "Please pick a model first", Toast.LENGTH_SHORT).show()
                                return@Spike1Controls
                            }
                            scope.launch {
                                isBusy = true
                                benchmarkResult = "Running benchmark (Prompt=512, Gen=128 tokens)..."
                                val bench = withContext(Dispatchers.IO) {
                                    llmEngine.runBenchmark(pp = 512, tg = 128)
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

                    PadStatusSection(
                        packName = modelDeliveryManager.packName,
                        padState = padState,
                        mmapProbeSummary = mmapProbeSummary,
                        isBusy = isBusy,
                        onCheckLocation = { modelDeliveryManager.checkPackLocation() },
                        onFetchPack = { modelDeliveryManager.fetchPack() },
                        onConfirmDialog = { modelDeliveryManager.launchConfirmationDialog(confirmationLauncher) },
                        onVerifyMmap = { targetPath ->
                            scope.launch {
                                isBusy = true
                                val result = withContext(Dispatchers.IO) {
                                    llmEngine.verifyPosixMmap(targetPath)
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
                        selectedDelegate = selectedDelegate,
                        selectedTargetKb = selectedTargetKb,
                        isBusy = isBusy,
                        result = passportResult,
                        errorSummary = passportError,
                        sourceLabel = passportSourceName,
                        canRerunLast = lastPickedUri != null,
                        exportStatus = passportExportStatus,
                        onSelectDelegate = { selectedDelegate = it },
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
                                        fileName = exportName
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
                                        delegate = selectedDelegate,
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
            }

            MemoryTelemetryCard(
                snapshot = memorySnapshot,
                onRefresh = refreshMemory
            )

            if (activeTab != SpikeTab.SPIKE_3) {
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
                            llmEngine.generate(userPrompt, maxTokens = 256)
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
                text = "Benchmarks MediaPipe segmentation -> Canvas BG replace -> 1:1 crop -> bounded JPEG binary search (< 2.0s on 12 MP).",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}

@Composable
private fun Spike1Controls(
    isBusy: Boolean,
    hasLoadedModel: Boolean,
    onPickModel: () -> Unit,
    onRunBenchmark: () -> Unit
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Button(
            onClick = onPickModel,
            enabled = !isBusy,
            modifier = Modifier.weight(1f)
        ) {
            Text("Pick .gguf Model")
        }

        Button(
            onClick = onRunBenchmark,
            enabled = !isBusy && hasLoadedModel,
            modifier = Modifier.weight(1f)
        ) {
            Text("Run Benchmark")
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
