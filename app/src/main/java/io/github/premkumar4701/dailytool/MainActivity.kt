package io.github.premkumar4701.dailytool

import android.content.Context
import android.net.Uri
import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.premkumar4701.dailytool.engine.llm.LlamaCppEngine
import io.github.premkumar4701.dailytool.engine.llm.LlmEngine
import io.github.premkumar4701.dailytool.ui.theme.DailyToolTheme
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream

class MainActivity : ComponentActivity() {

    private lateinit var llmEngine: LlmEngine

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        llmEngine = LlamaCppEngine(applicationContext)

        setContent {
            DailyToolTheme {
                Scaffold(modifier = Modifier.fillMaxSize()) { innerPadding ->
                    Spike1BenchmarkScreen(
                        llmEngine = llmEngine,
                        modifier = Modifier.padding(innerPadding)
                    )
                }
            }
        }
    }

    override fun onDestroy() {
        super.onDestroy()
        llmEngine.unload()
    }
}

@Composable
fun Spike1BenchmarkScreen(
    llmEngine: LlmEngine,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    var statusText by remember { mutableStateOf("Ready to load model (.gguf)") }
    var loadedModelPath by remember { mutableStateOf<String?>(null) }
    var copyProgress by remember { mutableFloatStateOf(0f) }
    var isCopying by remember { mutableStateOf(false) }
    var benchmarkResult by remember { mutableStateOf("") }
    var userPrompt by remember { mutableStateOf("Hello! In one short sentence, what is an on-device AI productivity toolkit?") }
    var generatedText by remember { mutableStateOf("") }
    var isBusy by remember { mutableStateOf(false) }

    // Launcher for SAF model file picking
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
                copyUriToInternalStorageWithProgress(context, uri) { progress ->
                    copyProgress = progress
                }
            }
            isCopying = false

            if (localPath != null) {
                statusText = "Loading model via llama.cpp mmap..."
                val loadStartMs = System.currentTimeMillis()
                val loadResult = withContext(Dispatchers.IO) {
                    llmEngine.loadModel(localPath)
                }
                val loadElapsedMs = System.currentTimeMillis() - loadStartMs
                loadResult.onSuccess {
                    // Set default system prompt to format chat template correctly
                    llmEngine.setSystemPrompt("You are a helpful assistant. Answer concisely.")
                    loadedModelPath = localPath
                    val fileSizeMb = File(localPath).length() / (1024 * 1024)
                    statusText = "Model loaded successfully in ${loadElapsedMs}ms!\nPath: ${File(localPath).name} ($fileSizeMb MB)\nSystem prompt: Initialized"
                }.onFailure { err ->
                    statusText = "Failed to load model: ${err.message ?: err::class.simpleName}"
                }
            } else {
                statusText = "Failed to copy model file."
            }
            isBusy = false
        }
    }

    Column(
        modifier = modifier
            .fillMaxSize()
            .padding(16.dp)
            .verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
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

        // Status Card
        Card(
            colors = CardDefaults.cardColors(
                containerColor = MaterialTheme.colorScheme.surfaceVariant
            ),
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(modifier = Modifier.padding(12.dp)) {
                Text(text = "Engine Status:", fontWeight = FontWeight.SemiBold)
                Spacer(modifier = Modifier.height(4.dp))
                Text(
                    text = statusText,
                    fontSize = 13.sp,
                    fontFamily = FontFamily.Monospace
                )
                if (isCopying) {
                    Spacer(modifier = Modifier.height(8.dp))
                    LinearProgressIndicator(
                        progress = { copyProgress },
                        modifier = Modifier.fillMaxWidth()
                    )
                    Text(
                        text = "Copying: ${(copyProgress * 100).toInt()}%",
                        fontSize = 11.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        }

        // Actions
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Button(
                onClick = { modelPickerLauncher.launch(arrayOf("*/*")) },
                enabled = !isBusy,
                modifier = Modifier.weight(1f)
            ) {
                Text("Pick .gguf Model")
            }

            Button(
                onClick = {
                    if (loadedModelPath == null) {
                        Toast.makeText(context, "Please pick a model first", Toast.LENGTH_SHORT).show()
                        return@Button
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
                        isBusy = false
                    }
                },
                enabled = !isBusy && loadedModelPath != null,
                modifier = Modifier.weight(1f)
            ) {
                Text("Run Benchmark")
            }
        }

        if (benchmarkResult.isNotBlank()) {
            Card(
                colors = CardDefaults.cardColors(
                    containerColor = Color(0xFF1E1E1E)
                ),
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

        HorizontalDivider()

        // Test Prompt Section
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
                    Toast.makeText(context, "Please pick a model first", Toast.LENGTH_SHORT).show()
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
                    isBusy = false
                }
            },
            enabled = !isBusy && loadedModelPath != null,
            modifier = Modifier.fillMaxWidth()
        ) {
            Text(if (isBusy) "Generating..." else "Send Prompt to Model")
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

private fun copyUriToInternalStorageWithProgress(
    context: Context,
    uri: Uri,
    onProgress: (Float) -> Unit
): String? {
    return try {
        val destFile = File(context.filesDir, "imported_model.gguf")
        val fileSize = context.contentResolver.openAssetFileDescriptor(uri, "r")?.use { it.length } ?: -1L
        context.contentResolver.openInputStream(uri)?.use { input ->
            FileOutputStream(destFile).use { output ->
                val buffer = ByteArray(64 * 1024)
                var bytesCopied = 0L
                var bytes = input.read(buffer)
                while (bytes >= 0) {
                    output.write(buffer, 0, bytes)
                    bytesCopied += bytes
                    if (fileSize > 0) {
                        onProgress(bytesCopied.toFloat() / fileSize.toFloat())
                    }
                    bytes = input.read(buffer)
                }
            }
        }
        destFile.absolutePath
    } catch (e: Exception) {
        e.printStackTrace()
        null
    }
}
