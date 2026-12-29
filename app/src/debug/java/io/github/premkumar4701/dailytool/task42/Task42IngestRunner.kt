package io.github.premkumar4701.dailytool.task42

import android.content.Context
import android.os.Build
import android.os.Debug
import android.os.ParcelFileDescriptor
import android.util.Log
import io.github.premkumar4701.dailytool.core.common.SkillExecutionResult
import io.github.premkumar4701.dailytool.core.storage.search.SessionSearchStore
import io.github.premkumar4701.dailytool.domain.skills.executors.DocumentSearchSkillOutput
import io.github.premkumar4701.dailytool.domain.skills.executors.createDocumentSkillDispatcher
import io.github.premkumar4701.dailytool.domain.skills.registry.SkillRegistry
import io.github.premkumar4701.dailytool.domain.skills.registry.router.RoutingResult
import io.github.premkumar4701.dailytool.engine.document.DocumentMimeTypes
import io.github.premkumar4701.dailytool.engine.document.ingest.DocumentIngestResult
import io.github.premkumar4701.dailytool.engine.document.ingest.DocumentIngestor
import io.github.premkumar4701.dailytool.engine.document.ingest.SessionSearchStoreIndexSink
import kotlinx.coroutines.runBlocking
import java.io.File
import java.util.Locale

internal object Task42IngestRunner {
    private const val TAG = "DAILYTOOL_TASK42"
    private const val OUTPUT_DIR = "task42_outputs"

    fun runBenchmark(
        context: Context,
        onProgress: (String) -> Unit = {},
    ): String {
        val baseDir = context.getExternalFilesDir(null)
            ?: return "ERROR: getExternalFilesDir(null) returned null"
        val pdfDir = File(baseDir, "spikec_inputs")
        val docxDir = File(baseDir, "task41_inputs")
        val outDir = File(baseDir, OUTPUT_DIR).apply { mkdirs() }
        val tempDbDir = File(context.cacheDir, "task42_bench_${System.nanoTime()}").apply { mkdirs() }
        val dbFile = File(tempDbDir, SessionSearchStore.DEFAULT_DB_NAME)

        val sb = StringBuilder()
        sb.appendLine("=== Task 4.2: DocumentIngestor Benchmark ===")
        sb.appendLine("Device: ${Build.MANUFACTURER} ${Build.MODEL} (SDK ${Build.VERSION.SDK_INT})")
        sb.appendLine()

        val store = SessionSearchStore(context, dbFile, batchSize = 20)
        val ingestor = DocumentIngestor(ocrCharThreshold = 30)
        val dispatcher = createDocumentSkillDispatcher(store)

        try {
            val targets = listOf(
                Triple(File(pdfDir, "pdf_test.pdf"), DocumentMimeTypes.PDF, "pdf-100"),
                Triple(File(docxDir, "sample-simple.docx"), DocumentMimeTypes.DOCX, "docx-simple"),
                Triple(File(docxDir, "sample-long.docx"), DocumentMimeTypes.DOCX, "docx-long"),
            )

            for ((file, mime, docId) in targets) {
                if (!file.exists()) {
                    sb.appendLine("${file.name}: MISSING (${file.absolutePath})")
                    continue
                }
                onProgress("Ingesting ${file.name}...")
                val pssBefore = readPssMiB()
                val hwmBefore = readVmHwmMiB()
                val t0 = System.nanoTime()
                val result = ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY).use { pfd ->
                    ingestor.ingest(
                        docId = docId,
                        mimeType = mime,
                        fileName = file.name,
                        sink = SessionSearchStoreIndexSink(store),
                        openExtractor = { it.open(pfd, null) },
                    )
                }
                val elapsedMs = (System.nanoTime() - t0) / 1_000_000L
                val pssAfter = readPssMiB()
                val hwmAfter = readVmHwmMiB()

                when (result) {
                    is DocumentIngestResult.Success -> {
                        val info = result.info
                        val ocrStr = if (info.pagesNeedingOcr.isEmpty()) "none" else info.pagesNeedingOcr.take(15).toString()
                        val warnStr = info.warnings.joinToString("; ") { it.code.name }
                        sb.appendLine(
                            String.format(
                                Locale.US,
                                "%s: %d %s | paras=%d | chars=%d | ingest=%dms | db=%d B | needsOcr=%s | warnings=[%s]",
                                file.name, info.unitCount, info.unitLabel, info.paragraphCount,
                                info.characterCount, elapsedMs, info.dbSizeBytes, ocrStr, warnStr
                            )
                        )
                        sb.appendLine(
                            String.format(
                                Locale.US,
                                "  mem: pss=%.1f->%.1f MiB | hwm=%.1f->%.1f MiB",
                                pssBefore, pssAfter, hwmBefore, hwmAfter
                            )
                        )
                    }
                    else -> sb.appendLine("${file.name}: $result")
                }
            }

            sb.appendLine()
            sb.appendLine("--- Search Latency via SkillDispatcher ---")
            val queries = listOf(
                Triple("the", "exact", "exact 'the'"),
                Triple("Notebook", "exact", "exact 'Notebook'"),
                Triple("Chapter 10", "exact", "exact 'Chapter 10'"),
                Triple("""Chapter\s+1\d""", "regex", "regex 'Chapter\\s+1\\d'"),
            )
            runBlocking {
                for ((q, mode, label) in queries) {
                    val out = dispatcher.dispatch(
                        RoutingResult.Dispatch(
                            skillId = SkillRegistry.ID_SEARCH_DOCUMENT,
                            slots = mapOf("query" to q, "search_type" to mode),
                            matchedKeyword = "search",
                        )
                    )
                    val sRes = out.result
                    if (sRes is SkillExecutionResult.Success) {
                        val data = sRes.data as DocumentSearchSkillOutput
                        val firstHit = data.hits.firstOrNull()?.let { "${it.label}: ${it.snippet.take(60)}" } ?: "none"
                        sb.appendLine("$label -> ${data.hits.size} hit(s) in ${data.elapsedMs}ms | first=[$firstHit]")
                    } else {
                        sb.appendLine("$label -> $sRes")
                    }
                }
                // Verify summarize & patch remain "not available yet"
                val sumOut = dispatcher.dispatch(
                    RoutingResult.Dispatch(SkillRegistry.ID_SUMMARIZE_DOCUMENT, emptyMap(), "summarize")
                )
                sb.appendLine("summarize -> ${(sumOut.result as? SkillExecutionResult.PartialFailure)?.reason}")
                val patchOut = dispatcher.dispatch(
                    RoutingResult.Dispatch(
                        SkillRegistry.ID_SMART_PATCH,
                        mapOf("target_paragraph" to 1, "replacement_text" to "x"),
                        "replace"
                    )
                )
                sb.appendLine("smart_patch -> ${(patchOut.result as? SkillExecutionResult.PartialFailure)?.reason}")
            }

            sb.appendLine()
            sb.appendLine("--- Cancel Cleanliness Check (pdf_test.pdf) ---")
            val pdfFile = File(pdfDir, "pdf_test.pdf")
            if (pdfFile.exists()) {
                val pagesBefore = store.getPageCount()
                var seen = 0
                val cancelRes = ParcelFileDescriptor.open(pdfFile, ParcelFileDescriptor.MODE_READ_ONLY).use { pfd ->
                    ingestor.ingest(
                        docId = "pdf-cancel-check",
                        mimeType = DocumentMimeTypes.PDF,
                        fileName = pdfFile.name,
                        sink = SessionSearchStoreIndexSink(store),
                        openExtractor = { it.open(pfd, null) },
                        isCancelled = { ++seen > 35 },
                    )
                }
                val pagesAfter = store.getPageCount()
                val leftover1 = store.getPageText("pdf-cancel-check", 1)
                val leftover20 = store.getPageText("pdf-cancel-check", 20)
                val leftoverPara = store.getParagraph("pdf-cancel-check", 1)
                sb.appendLine(
                    "cancelRes=$cancelRes | pagesBefore=$pagesBefore pagesAfter=$pagesAfter | " +
                        "leftoverP1=${leftover1 != null} leftoverP20=${leftover20 != null} leftoverPara=${leftoverPara != null}"
                )
            } else {
                sb.appendLine("pdf_test.pdf MISSING for cancel check")
            }
        } catch (e: Exception) {
            sb.appendLine("ERROR: ${e::class.simpleName}: ${e.message}")
            Log.e(TAG, "Task 4.2 bench failed", e)
        } finally {
            store.close()
            tempDbDir.deleteRecursively()
        }

        val report = sb.toString()
        File(outDir, "task42_ingest_report.txt").writeText(report)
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
