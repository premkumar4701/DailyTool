package io.github.premkumar4701.dailytool.task44

import android.content.Context
import android.os.Build
import android.os.Debug
import android.os.ParcelFileDescriptor
import android.util.Log
import io.github.premkumar4701.dailytool.core.modeldelivery.model.ModelState
import io.github.premkumar4701.dailytool.core.storage.search.SessionSearchStore
import io.github.premkumar4701.dailytool.domain.skills.DocumentSummarySkill
import io.github.premkumar4701.dailytool.domain.skills.SummaryConfig
import io.github.premkumar4701.dailytool.domain.skills.SummaryOutcome
import io.github.premkumar4701.dailytool.engine.document.DocumentMimeTypes
import io.github.premkumar4701.dailytool.engine.document.ingest.DocumentIngestor
import io.github.premkumar4701.dailytool.engine.document.ingest.SessionSearchStoreIndexSink
import io.github.premkumar4701.dailytool.engine.llm.LlmEngine
import io.github.premkumar4701.dailytool.engine.llm.model.LlmState
import kotlinx.coroutines.runBlocking
import java.io.File
import java.util.Locale

internal object Task44SummaryRunner {
    private const val TAG = "DAILYTOOL_TASK44"
    private const val OUTPUT_DIR = "task44_outputs"

    fun resolveModelPath(context: Context): String? {
        val candidates = listOf(
            File(context.filesDir, "models/qwen2.5-1.5b-instruct-q4_k_m.gguf"),
            File("/sdcard/Download/qwen2.5-1.5b-instruct-q4_k_m.gguf"),
            File(context.getExternalFilesDir(null), "spike5_models/qwen2.5-1.5b-instruct-q4_k_m.gguf"),
        )
        return candidates.firstOrNull { it.isFile && it.canRead() }?.absolutePath
    }

    fun runBenchmark(
        context: Context,
        llmEngine: LlmEngine,
        onProgress: (String) -> Unit = {},
    ): String {
        val baseDir = context.getExternalFilesDir(null)
            ?: return "ERROR: getExternalFilesDir(null) returned null"
        val outDir = File(baseDir, OUTPUT_DIR).apply { mkdirs() }
        val pdfFile = File(baseDir, "spikec_inputs/pdf_test.pdf")
        val tempDir = File(context.cacheDir, "task44_bench_${System.nanoTime()}").apply { mkdirs() }
        val dbFile = File(tempDir, SessionSearchStore.DEFAULT_DB_NAME)

        val sb = StringBuilder()
        sb.appendLine("=== Task 4.4: DocumentSummarySkill Benchmark ===")
        sb.appendLine("Device: ${Build.MANUFACTURER} ${Build.MODEL} (SDK ${Build.VERSION.SDK_INT})")

        val modelPath = resolveModelPath(context)
        sb.appendLine("ModelPath: ${modelPath ?: "MISSING"}")
        sb.appendLine()

        if (!pdfFile.exists()) {
            sb.appendLine("ERROR: ${pdfFile.absolutePath} missing")
            return sb.toString()
        }

        val store = SessionSearchStore(context, dbFile, batchSize = 20)
        try {
            onProgress("Ingesting pdf_test.pdf...")
            ParcelFileDescriptor.open(pdfFile, ParcelFileDescriptor.MODE_READ_ONLY).use { pfd ->
                DocumentIngestor().ingest(
                    docId = "pdf-100",
                    mimeType = DocumentMimeTypes.PDF,
                    fileName = pdfFile.name,
                    sink = SessionSearchStoreIndexSink(store),
                    openExtractor = { it.open(pfd, null) },
                )
            }

            // 0. Check ModelState.NotInstalled behavior
            val missingSkill = DocumentSummarySkill(llmEngine, { ModelState.NotInstalled })
            runBlocking {
                val r = missingSkill.summarize(store.getDocumentPages("pdf-100", 1, 1))
                sb.appendLine("0. modelMissing -> ${r::class.simpleName}: ${(r as? SummaryOutcome.ModelUnavailable)?.message}")
            }

            // 1. Check 30-page cap (before loading model!)
            val modelState: ModelState = if (modelPath != null) {
                ModelState.Ready(modelPath, "qwen2.5-1.5b-instruct-q4_k_m")
            } else {
                ModelState.NotInstalled
            }
            val skill = DocumentSummarySkill(
                llmEngine = llmEngine,
                modelStateProvider = { modelState },
                config = SummaryConfig(maxPagesWithoutPrompt = 10),
            )

            runBlocking {
                val p30 = store.getDocumentPages("pdf-100", 1, 30)
                val capRes = skill.summarize(p30)
                sb.appendLine("1. 30-page cap -> ${capRes::class.simpleName}: ${(capRes as? SummaryOutcome.ExceedsCap)?.message}")
                sb.appendLine()

                if (modelPath == null) {
                    sb.appendLine("Skipping live LLM runs (model file missing).")
                    return@runBlocking
                }

                // 2. 1-page direct summary (page 2 has rich digital text)
                val hwmBefore1 = readVmHwmMiB()
                val pssBefore1 = readPssMiB()
                onProgress("Task 4.4: summarizing 1 page (page 2)...")
                val p1 = store.getDocumentPages("pdf-100", 2, 2)
                val r1 = skill.summarize(p1) { prog -> onProgress("1p: ${prog.label}") }
                val hwmAfter1 = readVmHwmMiB()
                val pssAfter1 = readPssMiB()
                sb.appendLine("--- 2. 1-Page Direct Summary (page 2, includes lazy model load) ---")
                when (r1) {
                    is SummaryOutcome.Success -> {
                        sb.appendLine(
                            String.format(
                                Locale.US,
                                "time=%dms (est=%ds) | chunks=%d | mapReduce=%s | ocr=%s | PSS=%.1f->%.1f MiB | VmHWM=%.1f->%.1f MiB",
                                r1.elapsedMs, r1.estimatedSeconds, r1.chunkCount, r1.usedMapReduce,
                                r1.containsOcrText, pssBefore1, pssAfter1, hwmBefore1, hwmAfter1
                            )
                        )
                        sb.appendLine("OUTPUT:")
                        sb.appendLine(r1.summaryText)
                    }
                    else -> sb.appendLine("RESULT: $r1")
                }
                sb.appendLine()

                // 3. 8-page map-reduce summary (pages 2..9)
                val hwmBefore8 = readVmHwmMiB()
                val pssBefore8 = readPssMiB()
                onProgress("Task 4.4: summarizing 8 pages (pages 2..9)...")
                val p8 = store.getDocumentPages("pdf-100", 2, 9)
                val r8 = skill.summarize(p8) { prog -> onProgress("8p: ${prog.label}") }
                val hwmAfter8 = readVmHwmMiB()
                val pssAfter8 = readPssMiB()
                sb.appendLine("--- 3. 8-Page Map-Reduce Summary (pages 2..9) ---")
                when (r8) {
                    is SummaryOutcome.Success -> {
                        sb.appendLine(
                            String.format(
                                Locale.US,
                                "time=%dms (est=%ds) | chunks=%d | mapReduce=%s | ocr=%s | PSS=%.1f->%.1f MiB | VmHWM=%.1f->%.1f MiB",
                                r8.elapsedMs, r8.estimatedSeconds, r8.chunkCount, r8.usedMapReduce,
                                r8.containsOcrText, pssBefore8, pssAfter8, hwmBefore8, hwmAfter8
                            )
                        )
                        sb.appendLine("OUTPUT:")
                        sb.appendLine(r8.summaryText)
                    }
                    else -> sb.appendLine("RESULT: $r8")
                }
                sb.appendLine()

                // Free context and report state
                llmEngine.freeContext()
                val st = llmEngine.state.value
                sb.appendLine("After freeContext(): state=$st (contextActive=${(st as? LlmState.Ready)?.contextActive})")
            }
        } catch (e: Exception) {
            sb.appendLine("ERROR: ${e::class.simpleName}: ${e.message}")
            Log.e(TAG, "Task 4.4 bench failed", e)
        } finally {
            store.close()
            tempDir.deleteRecursively()
        }

        val report = sb.toString()
        File(outDir, "task44_summary_report.txt").writeText(report)
        Log.i(TAG, "\n$report")
        return report
    }

    private fun readPssMiB(): Double {
        val memInfo = Debug.MemoryInfo()
        Debug.getMemoryInfo(memInfo)
        return memInfo.totalPss / 1024.0
    }

    private fun readVmHwmMiB(): Double {
        return runCatching {
            val status = File("/proc/self/status").readText()
            val match = Regex("""VmHWM:\s+(\d+)\s+kB""").find(status)
            (match?.groupValues?.get(1)?.toDouble() ?: 0.0) / 1024.0
        }.getOrDefault(0.0)
    }
}
