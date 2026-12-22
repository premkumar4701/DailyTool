package io.github.premkumar4701.dailytool.spike5

import android.content.Context
import android.content.pm.ApplicationInfo
import android.os.Build
import android.util.Log
import com.arm.aichat.AiChat
import io.github.premkumar4701.dailytool.domain.skills.PassportPhotoSkill
import io.github.premkumar4701.dailytool.engine.image.ImageSegmenterEngine
import io.github.premkumar4701.dailytool.engine.image.SyntheticPortraitGenerator
import io.github.premkumar4701.dailytool.engine.image.model.PassportPhotoPreset
import io.github.premkumar4701.dailytool.telemetry.MemoryTelemetry
import io.github.premkumar4701.dailytool.telemetry.model.MemoryTelemetrySnapshot
import java.io.File
import kotlin.math.roundToLong

data class QuantToolBenchSummary(
    val suiteName: String,
    val quantLabel: String,
    val modelPath: String,
    val modelFileBytes: Long,
    val buildType: String,
    val nativeSysInfo: String,
    val totalPrompts: Int,
    val validJsonCount: Int,
    val correctSkillCount: Int,
    val correctParamsCount: Int,
    val avgTtftMs: Double,
    val p50TtftMs: Long,
    val avgTokensPerSec: Double,
    val outcomes: List<PromptEvalOutcome>
) {
    fun formatSummary(): String = buildString {
        appendLine("--- [$suiteName] Quant: $quantLabel (${"%.1f".format(modelFileBytes / (1024.0 * 1024.0))} MiB) | build=$buildType ---")
        appendLine("Valid JSON: $validJsonCount/$totalPrompts (${pct(validJsonCount, totalPrompts)})")
        appendLine("Correct Skill: $correctSkillCount/$totalPrompts (${pct(correctSkillCount, totalPrompts)})")
        appendLine("Correct Params: $correctParamsCount/$totalPrompts (${pct(correctParamsCount, totalPrompts)})")
        appendLine("TTFT: avg=${"%.1f".format(avgTtftMs)}ms | p50=${p50TtftMs}ms | Speed: avg=${"%.2f".format(avgTokensPerSec)} tok/s")
        val failures = outcomes.filter { !it.validJson || !it.correctSkill || !it.correctParams }
        appendLine("Failures (${failures.size}):")
        if (failures.isEmpty()) {
            appendLine("  (none)")
        } else {
            failures.forEach { f ->
                appendLine("  #${f.caseId} [${f.category}] '${f.userPrompt}' -> reason=${f.failureReason} | raw=${f.rawOutput}")
            }
        }
    }

    private fun pct(n: Int, d: Int): String = if (d == 0) "0.0%" else "${"%.1f".format(n * 100.0 / d)}%"
}

data class MemoryProbePoint(
    val label: String,
    val snapshot: MemoryTelemetrySnapshot
) {
    fun formatLine(): String =
        "$label: PSS=${"%.1f".format(snapshot.totalPssKb / 1024.0)}MiB " +
            "(Nat=${"%.1f".format(snapshot.nativePssKb / 1024.0)}, Dal=${"%.1f".format(snapshot.dalvikPssKb / 1024.0)}, Oth=${"%.1f".format(snapshot.otherPssKb / 1024.0)}) | " +
            "VmRSS=${"%.1f".format(snapshot.procStatus.vmRssKb / 1024.0)}MiB | " +
            "VmHWM=${"%.1f".format(snapshot.procStatus.vmHwmKb / 1024.0)}MiB | " +
            "RssAnon=${"%.1f".format(snapshot.procStatus.rssAnonKb / 1024.0)}MiB | " +
            "RssFile=${"%.1f".format(snapshot.procStatus.rssFileKb / 1024.0)}MiB | " +
            "NatHeap=${"%.1f".format(snapshot.nativeHeapAllocatedKb / 1024.0)}MiB"
}

/**
 * Spike 5 / 5b execution runner for GBNF tool-calling (held-out + original),
 * repack ON vs OFF, eviction / KV-state restore cost, and combined LLM + 12 MP Passport.
 */
object Spike5BenchmarkRunner {

    private const val TAG = "DAILYTOOL_SPIKE5"
    private const val MODELS_SUBDIR = "spike5_models"
    const val Q3_FILENAME = "qwen2.5-1.5b-instruct-q3_k_m.gguf"
    const val Q4_FILENAME = "qwen2.5-1.5b-instruct-q4_k_m.gguf"

    fun resolveModelFile(context: Context, fileName: String): File {
        val internal = File(File(context.filesDir, MODELS_SUBDIR), fileName)
        if (internal.exists() && internal.canRead()) {
            return internal
        }
        val external = context.getExternalFilesDir(null)
            ?.let { File(File(it, MODELS_SUBDIR), fileName) }
        if (external != null && external.exists() && external.canRead()) {
            return external
        }
        return internal
    }

    fun buildTypeLabel(context: Context): String {
        val isDebug = (context.applicationInfo.flags and ApplicationInfo.FLAG_DEBUGGABLE) != 0
        val soc = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) Build.SOC_MODEL else Build.HARDWARE
        return "${if (isDebug) "debug" else "release"} | SoC=$soc | Model=${Build.MODEL}"
    }

    suspend fun runToolCallingSuiteForModel(
        context: Context,
        suiteName: String,
        prompts: List<Spike5GrammarAndPrompts.BenchmarkPromptCase>,
        quantLabel: String,
        modelPath: String,
        useExtraBufts: Boolean = true,
        onProgress: (String) -> Unit = {}
    ): QuantToolBenchSummary {
        val file = File(modelPath)
        require(file.exists() && file.canRead()) { "Model not found: $modelPath" }

        val engine = AiChat.getInferenceEngine(context.applicationContext)
        val buildLabel = buildTypeLabel(context)
        onProgress("Loading $quantLabel for $suiteName ($buildLabel)...")
        engine.loadModelWithConfig(
            pathToModel = modelPath,
            nCtx = 2048,
            nBatch = 512,
            temp = 0.0f,
            grammar = Spike5GrammarAndPrompts.SKILL_TOOL_CALL_GBNF,
            useExtraBufts = useExtraBufts
        )
        val sysInfo = engine.getNativeSystemInfo()
        Log.i(TAG, "Build=$buildLabel | repack=$useExtraBufts | SysInfo=$sysInfo")
        engine.setSystemPrompt(Spike5GrammarAndPrompts.SYSTEM_PROMPT)

        val outcomes = ArrayList<PromptEvalOutcome>(prompts.size)
        for ((idx, case) in prompts.withIndex()) {
            onProgress("[$suiteName/$quantLabel] Prompt ${idx + 1}/${prompts.size}...")
            engine.resetToSystemPrompt()

            val tStartNs = System.nanoTime()
            var firstTokenNs = 0L
            var tokenCount = 0
            val sb = StringBuilder()

            engine.sendUserPrompt(case.userPrompt, predictLength = 192).collect { chunk ->
                if (firstTokenNs == 0L) {
                    firstTokenNs = System.nanoTime()
                }
                tokenCount++
                sb.append(chunk)
            }
            val tEndNs = System.nanoTime()
            val ttftMs = if (firstTokenNs > 0L) ((firstTokenNs - tStartNs) / 1_000_000.0).roundToLong() else ((tEndNs - tStartNs) / 1_000_000.0).roundToLong()
            val totalMs = ((tEndNs - tStartNs) / 1_000_000.0).roundToLong()

            val outcome = Spike5Evaluator.evaluate(
                case = case,
                rawOutput = sb.toString(),
                ttftMs = ttftMs,
                totalMs = totalMs,
                tokenCount = tokenCount
            )
            outcomes += outcome
            Log.i(
                TAG,
                "[$suiteName/$quantLabel] #${case.id} (${case.category}) json=${outcome.validJson} skill=${outcome.correctSkill} " +
                    "params=${outcome.correctParams} ttft=${outcome.ttftMs}ms tok/s=${"%.2f".format(outcome.tokensPerSec)} " +
                    "raw=${outcome.rawOutput}"
            )
        }

        engine.cleanUp()

        val sortedTtft = outcomes.map { it.ttftMs }.sorted()
        val summary = QuantToolBenchSummary(
            suiteName = suiteName,
            quantLabel = quantLabel,
            modelPath = modelPath,
            modelFileBytes = file.length(),
            buildType = buildLabel,
            nativeSysInfo = sysInfo,
            totalPrompts = outcomes.size,
            validJsonCount = outcomes.count { it.validJson },
            correctSkillCount = outcomes.count { it.correctSkill },
            correctParamsCount = outcomes.count { it.correctParams },
            avgTtftMs = outcomes.map { it.ttftMs }.average(),
            p50TtftMs = sortedTtft[sortedTtft.size / 2],
            avgTokensPerSec = outcomes.map { it.tokensPerSec }.average(),
            outcomes = outcomes
        )
        summary.formatSummary().lineSequence().forEach { Log.i(TAG, it) }
        return summary
    }

    /**
     * Spike 5b tests 4 & 5:
     * - Repack ON vs OFF (`use_extra_bufts = true` vs `false`) for Q4_K_M: RssAnon, RssFile, PSS, load time, TTFT, tok/s.
     * - Context eviction cost: freeContext + recreateContext + re-evaluate system prompt vs save/restore KV state.
     */
    suspend fun runRepackAndEvictionBenchmark(
        context: Context,
        q4Path: String,
        onProgress: (String) -> Unit = {}
    ): String {
        val engine = AiChat.getInferenceEngine(context.applicationContext)
        val buildLabel = buildTypeLabel(context)
        val lines = mutableListOf<String>()
        lines += "=== SPIKE 5b REPACK & EVICTION REPORT ($buildLabel) ==="
        lines += "SysInfo: ${engine.getNativeSystemInfo()}"

        val testPrompt = "Make this photo passport size for a US visa"

        suspend fun runOneRepackConfig(repackOn: Boolean) {
            onProgress("Loading Q4_K_M (repack=$repackOn)...")
            val tLoad0 = System.nanoTime()
            engine.loadModelWithConfig(
                pathToModel = q4Path,
                nCtx = 2048,
                nBatch = 512,
                temp = 0.0f,
                grammar = Spike5GrammarAndPrompts.SKILL_TOOL_CALL_GBNF,
                useExtraBufts = repackOn
            )
            val loadMs = (System.nanoTime() - tLoad0) / 1_000_000.0
            val afterLoadSnap = MemoryTelemetry.capture(context.applicationContext)

            val tSys0 = System.nanoTime()
            engine.setSystemPrompt(Spike5GrammarAndPrompts.SYSTEM_PROMPT)
            val sysEvalMs = (System.nanoTime() - tSys0) / 1_000_000.0

            var savedBytes = 0L
            var saveMs = 0.0
            val tSave0 = System.nanoTime()
            savedBytes = engine.saveSystemPromptState()
            saveMs = (System.nanoTime() - tSave0) / 1_000_000.0

            val tGen0 = System.nanoTime()
            var firstNs = 0L
            var tokens = 0
            val out = StringBuilder()
            engine.sendUserPrompt(testPrompt, predictLength = 128).collect { chunk ->
                if (firstNs == 0L) firstNs = System.nanoTime()
                tokens++
                out.append(chunk)
            }
            val tGen1 = System.nanoTime()
            val ttftMs = if (firstNs > 0L) (firstNs - tGen0) / 1_000_000.0 else (tGen1 - tGen0) / 1_000_000.0
            val decodeMs = ((tGen1 - firstNs).coerceAtLeast(1L)) / 1_000_000.0
            val tokPerSec = if (tokens > 1) ((tokens - 1) * 1000.0) / decodeMs else 0.0
            val afterGenSnap = MemoryTelemetry.capture(context.applicationContext)

            lines += "[REPACK=$repackOn] load=${"%.1f".format(loadMs)}ms | sysEval=${"%.1f".format(sysEvalMs)}ms | TTFT=${"%.1f".format(ttftMs)}ms | tok/s=${"%.2f".format(tokPerSec)} ($tokens tok) | out=$out"
            lines += MemoryProbePoint("[REPACK=$repackOn] AfterLoad", afterLoadSnap).formatLine()
            lines += MemoryProbePoint("[REPACK=$repackOn] AfterGen", afterGenSnap).formatLine()

            // Measure context eviction cost (re-eval vs state restore) using the system-prompt-only state saved above
            onProgress("Measuring eviction + state save/restore cost (repack=$repackOn)...")
            lines += "[REPACK=$repackOn EVICT] saveSystemPromptState: bytes=$savedBytes (${"%.2f".format(savedBytes / (1024.0 * 1024.0))} MiB) in ${"%.2f".format(saveMs)}ms"

            val tFree0 = System.nanoTime()
            engine.freeContextOnly()
            val freeMs = (System.nanoTime() - tFree0) / 1_000_000.0

            val tRec0 = System.nanoTime()
            engine.recreateContext(2048, 512, 0.0f, Spike5GrammarAndPrompts.SKILL_TOOL_CALL_GBNF)
            val recreateMs = (System.nanoTime() - tRec0) / 1_000_000.0

            val tRestore0 = System.nanoTime()
            engine.restoreSystemPromptState()
            val restoreMs = (System.nanoTime() - tRestore0) / 1_000_000.0

            val tPostRestore0 = System.nanoTime()
            var firstRestoreNs = 0L
            var restoreTokens = 0
            val restoreOut = StringBuilder()
            engine.sendUserPrompt("Change my shirt color to navy blue", predictLength = 96).collect { chunk ->
                if (firstRestoreNs == 0L) firstRestoreNs = System.nanoTime()
                restoreTokens++
                restoreOut.append(chunk)
            }
            val tPostRestore1 = System.nanoTime()
            val postRestoreTtft = if (firstRestoreNs > 0L) (firstRestoreNs - tPostRestore0) / 1_000_000.0 else 0.0
            val postRestoreDecodeMs = ((tPostRestore1 - firstRestoreNs).coerceAtLeast(1L)) / 1_000_000.0
            val postRestoreTokSec = if (restoreTokens > 1) ((restoreTokens - 1) * 1000.0) / postRestoreDecodeMs else 0.0

            lines += "[REPACK=$repackOn EVICT] free=${"%.2f".format(freeMs)}ms | recreate=${"%.2f".format(recreateMs)}ms | restoreState=${"%.2f".format(restoreMs)}ms | total(free+rec+restore)=${"%.2f".format(freeMs + recreateMs + restoreMs)}ms | followUpTTFT=${"%.1f".format(postRestoreTtft)}ms | tok/s=${"%.2f".format(postRestoreTokSec)} ($restoreTokens tok) | out=$restoreOut"

            if (repackOn) {
                // Compare with full re-evaluation (repack=ON only to keep benchmark runtime bounded)
                engine.freeContextOnly()
                val tRec2_0 = System.nanoTime()
                engine.recreateContext(2048, 512, 0.0f, Spike5GrammarAndPrompts.SKILL_TOOL_CALL_GBNF)
                val recreate2Ms = (System.nanoTime() - tRec2_0) / 1_000_000.0

                val tReEval0 = System.nanoTime()
                engine.setSystemPrompt(Spike5GrammarAndPrompts.SYSTEM_PROMPT)
                val reEvalMs = (System.nanoTime() - tReEval0) / 1_000_000.0

                val tPostReEval0 = System.nanoTime()
                var firstReEvalNs = 0L
                engine.sendUserPrompt("Change my shirt color to navy blue", predictLength = 96).collect {
                    if (firstReEvalNs == 0L) firstReEvalNs = System.nanoTime()
                }
                val postReEvalTtft = if (firstReEvalNs > 0L) (firstReEvalNs - tPostReEval0) / 1_000_000.0 else 0.0

                lines += "[REPACK=$repackOn EVICT] free+recreate+reEval=${"%.2f".format(freeMs + recreate2Ms + reEvalMs)}ms (reEval=${"%.1f".format(reEvalMs)}ms) | followUpTTFT=${"%.1f".format(postReEvalTtft)}ms"
            }

            engine.cleanUp()
        }

        // Run repack=OFF first so its AfterLoad/AfterGen VmHWM is uncontaminated by repack=ON.
        runOneRepackConfig(repackOn = false)
        runOneRepackConfig(repackOn = true)

        return lines.joinToString("\n").also { text ->
            text.lineSequence().forEach { Log.i(TAG, it) }
        }
    }

    suspend fun runMemoryBreakdown(
        context: Context,
        quantLabel: String,
        modelPath: String,
        onProgress: (String) -> Unit = {}
    ): String {
        val engine = AiChat.getInferenceEngine(context.applicationContext)
        val points = ArrayList<MemoryProbePoint>()

        fun capture(label: String) {
            val snap = MemoryTelemetry.capture(context.applicationContext)
            val pt = MemoryProbePoint(label, snap)
            points += pt
            Log.i(TAG, "[MEM] ${pt.formatLine()}")
        }

        capture("0_Baseline_Unloaded")
        onProgress("Loading weights only ($quantLabel)...")
        engine.loadWeightsOnly(modelPath, useExtraBufts = true)
        capture("1_WeightsOnly_NoContext")

        for (nCtx in listOf(2048, 1024, 512)) {
            onProgress("Creating context n_ctx=$nCtx, n_batch=512...")
            engine.recreateContext(nCtx = nCtx, nBatch = 512, temp = 0.0f, grammar = Spike5GrammarAndPrompts.SKILL_TOOL_CALL_GBNF)
            capture("2_Ctx_${nCtx}_Batch_512")
            engine.freeContextOnly()
        }

        onProgress("Creating context n_ctx=2048, n_batch=128...")
        engine.recreateContext(nCtx = 2048, nBatch = 128, temp = 0.0f, grammar = Spike5GrammarAndPrompts.SKILL_TOOL_CALL_GBNF)
        capture("3_Ctx_2048_Batch_128")
        engine.freeContextOnly()

        onProgress("Testing KV clear vs free+recreate (n_ctx=2048, n_batch=512)...")
        engine.recreateContext(nCtx = 2048, nBatch = 512, temp = 0.0f, grammar = Spike5GrammarAndPrompts.SKILL_TOOL_CALL_GBNF)
        capture("4a_Ctx2048_BeforePrompt")
        engine.setSystemPrompt(Spike5GrammarAndPrompts.SYSTEM_PROMPT)
        engine.sendUserPrompt("Make this photo passport size for a US visa", predictLength = 96).collect {}
        capture("4b_Ctx2048_AfterPrompt")

        engine.clearKvCache(clearData = true)
        capture("4c_After_ClearKvCache")

        engine.freeContextOnly()
        capture("4d_After_FreeContextOnly")

        engine.recreateContext(nCtx = 2048, nBatch = 512, temp = 0.0f, grammar = Spike5GrammarAndPrompts.SKILL_TOOL_CALL_GBNF)
        capture("4e_After_RecreateContext")

        engine.cleanUp()
        capture("5_After_FullUnload")

        return buildString {
            appendLine("=== SPIKE 5 PART B: MEMORY BREAKDOWN ($quantLabel) ===")
            points.forEach { appendLine(it.formatLine()) }
        }.also { text ->
            text.lineSequence().forEach { Log.i(TAG, it) }
        }
    }

    suspend fun runCombinedLlmAndPassport(
        context: Context,
        quantLabel: String,
        modelPath: String,
        imageSegmenterEngine: ImageSegmenterEngine,
        evictMode: String,
        useExtraBufts: Boolean = true,
        onProgress: (String) -> Unit = {}
    ): String {
        val engine = AiChat.getInferenceEngine(context.applicationContext)
        val passportSkill = PassportPhotoSkill(imageSegmenterEngine)
        val points = ArrayList<MemoryProbePoint>()
        val buildLabel = buildTypeLabel(context)

        fun capture(label: String) {
            val pt = MemoryProbePoint(label, MemoryTelemetry.capture(context.applicationContext))
            points += pt
            Log.i(TAG, "[COMBINED] ${pt.formatLine()}")
        }

        capture("0_Baseline")
        onProgress("Loading $quantLabel (repack=$useExtraBufts, n_ctx=2048, n_batch=512)...")
        engine.loadModelWithConfig(
            pathToModel = modelPath,
            nCtx = 2048,
            nBatch = 512,
            temp = 0.0f,
            grammar = Spike5GrammarAndPrompts.SKILL_TOOL_CALL_GBNF,
            useExtraBufts = useExtraBufts
        )
        engine.setSystemPrompt(Spike5GrammarAndPrompts.SYSTEM_PROMPT)
        var toolOutput = ""
        engine.sendUserPrompt("Make this photo passport size for a US visa", predictLength = 128).collect {
            toolOutput += it
        }
        capture("1_After_SLM_ToolCall")

        when (evictMode) {
            "FREE_CTX" -> {
                onProgress("Freeing llama_context (keeping mmap weights)...")
                engine.freeContextOnly()
                capture("2_After_FreeContext")
            }
            "CLEAR_KV" -> {
                onProgress("Clearing KV cache...")
                engine.clearKvCache(clearData = true)
                capture("2_After_ClearKV")
            }
            else -> {
                capture("2_NoEviction_ResidentKV")
            }
        }

        onProgress("Running 12 MP Passport Pipeline in same process...")
        val fixture = SyntheticPortraitGenerator.ensure12MpTestJpeg(context.applicationContext)
        val passportOutcome = passportSkill.executeFile(
            imageFile = fixture,
            preset = PassportPhotoPreset.US_PASSPORT,
            requirePersonDetected = false
        )
        capture("3_After_12MP_Passport")

        if (evictMode == "FREE_CTX") {
            onProgress("Recreating context and running follow-up SLM prompt...")
            engine.recreateContext(2048, 512, 0.0f, Spike5GrammarAndPrompts.SKILL_TOOL_CALL_GBNF)
            engine.setSystemPrompt(Spike5GrammarAndPrompts.SYSTEM_PROMPT)
            engine.sendUserPrompt("Give me a brief summary of this document", predictLength = 96).collect {}
            capture("4_After_Recreate_FollowUpTurn")
        }

        engine.cleanUp()
        val maxPssMiB = points.maxOf { it.snapshot.totalPssKb / 1024.0 }
        val maxAnonMiB = points.maxOf { it.snapshot.procStatus.rssAnonKb / 1024.0 }
        val maxHwmMiB = points.maxOf { it.snapshot.procStatus.vmHwmKb / 1024.0 }
        return buildString {
            appendLine("=== SPIKE 5 COMBINED ($quantLabel | repack=$useExtraBufts | evict=$evictMode | $buildLabel) ===")
            appendLine("Tool output: $toolOutput")
            appendLine("Passport outcome: ${passportOutcome::class.simpleName}")
            points.forEach { appendLine(it.formatLine()) }
            appendLine("Peak Total PSS: ${"%.1f".format(maxPssMiB)} MiB (<=1741 MiB: ${maxPssMiB <= 1741.0})")
            appendLine("Peak RssAnon: ${"%.1f".format(maxAnonMiB)} MiB")
            appendLine("Peak VmHWM: ${"%.1f".format(maxHwmMiB)} MiB (<=1741 MiB: ${maxHwmMiB <= 1741.0})")
        }.also { text ->
            text.lineSequence().forEach { Log.i(TAG, it) }
        }
    }
}
