package io.github.premkumar4701.dailytool.spike8

import android.content.Context
import android.util.Log
import io.github.premkumar4701.dailytool.engine.llm.LlamaCppEngine
import io.github.premkumar4701.dailytool.engine.llm.model.LlmGenerateParams
import io.github.premkumar4701.dailytool.engine.llm.model.LlmLoadConfig
import io.github.premkumar4701.dailytool.engine.llm.model.LlmState
import java.io.File

object Task8Step6Runner {

    const val TAG = "DAILYTOOL_TASK8_S6"
    const val REPORT_FILENAME = "task8_step6_report.txt"

    private const val SYSTEM_PROMPT = "Summarize the following text in 2 concise bullet points."

    // ~300-word synthetic paragraph for repeatable on-device summarization telemetry.
    private val SAMPLE_PARAGRAPH = """
        Quarterly operations review for Meridian Logistics indicates steady freight growth across regional distribution corridors despite elevated fuel surcharges during the third fiscal period. Average on-time delivery performance improved from 91.4 percent in the prior quarter to 94.8 percent after warehouse dispatch teams adopted automated bay scheduling and revised overnight linehaul cutoffs. Cold-chain shipments accounted for 28 percent of total pallet volume and maintained full temperature compliance across 99.2 percent of monitored routes. However, cross-border customs clearance delays averaged 6.5 hours longer than baseline targets at two northern terminals because of incomplete digital manifests submitted by third-party shippers. To reduce demurrage fees and missed dock appointments, management approved a mandatory pre-arrival document validation checklist effective at the start of the fourth quarter. Finance reported gross margin expansion of 140 basis points, driven primarily by higher trailer utilization and lower empty-backhaul mileage on outbound coastal lanes. Capital expenditures remained within budget at 4.2 million dollars, allocated to battery-electric yard tractors, barcode scanning gates, and redundant cellular telemetry units inside refrigerated trailers. Workforce attrition declined moderately across daytime sorting shifts, though night-shift staffing remains 7 percent below plan at the western hub. Recruiting teams expanded apprenticeship partnerships with local technical colleges and introduced attendance incentives to stabilize peak-season capacity ahead of holiday shipping surges. Customer support logged fewer damaged-cargo claims after packaging engineers reinforced corner-board specifications for fragile electronics. Looking ahead, leadership prioritized reducing customs exceptions, completing the western hub hiring push, and piloting route-level fuel hedging contracts before annual carrier renewals conclude in December. Overall operational resilience improved substantially compared with the previous year, positioning the network to absorb higher fourth-quarter demand without proportional increases in overtime spending or emergency subcontracted capacity.
    """.trimIndent()

    suspend fun runBenchmark(
        context: Context,
        onProgress: (String) -> Unit = {}
    ): String {
        val sb = StringBuilder()
        val extDir = context.getExternalFilesDir(null) ?: context.filesDir
        val modelDir = File(extDir, "spike5_models")
        val modelFile = File(modelDir, "qwen2.5-1.5b-instruct-q4_k_m.gguf")
        val missingPath = File(modelDir, "missing_does_not_exist.gguf").absolutePath

        sb.appendLine("=== TASK 8 STEP 6: PRODUCTION LlmEngine BENCHMARK ===")
        sb.appendLine("Config: Q4_K_M, repack=OFF (useExtraBufts=false), n_ctx=${LlmLoadConfig.LOCKED_N_CTX}, n_batch=${LlmLoadConfig.LOCKED_N_BATCH}")
        sb.appendLine("Paragraph words: ${SAMPLE_PARAGRAPH.split(Regex("\\s+")).size}")

        val engine = LlamaCppEngine(
            context = context,
            config = LlmLoadConfig.LOCKED_DEFAULT,
            idleTimeoutMs = 0L
        )

        // 1. Missing model test
        onProgress("Step 6 (1/3): Testing missing model path...")
        val missingResult = engine.load(missingPath)
        val missingState = engine.state.value
        val missingPass = missingResult.isFailure && missingState is LlmState.Error.ModelMissing
        sb.appendLine("Missing model check: ${if (missingPass) "PASS" else "FAIL"} (state=${describeState(missingState)})")

        if (!modelFile.exists()) {
            val report = sb.appendLine("ERROR: Model file not found at ${modelFile.absolutePath}").toString()
            writeReport(extDir, report)
            return report
        }

        // 2. Load real model via locked production config
        onProgress("Step 6 (2/3): Loading ${modelFile.name} (locked config)...")
        val loadStartNs = System.nanoTime()
        val loadResult = engine.load(modelFile.absolutePath)
        val loadMs = (System.nanoTime() - loadStartNs) / 1_000_000.0
        sb.appendLine("Load success: ${loadResult.isSuccess} (${"%.1f".format(loadMs)} ms)")
        sb.appendLine("State after load: ${describeState(engine.state.value)}")
        if (loadResult.isFailure) {
            sb.appendLine("Load error: ${loadResult.exceptionOrNull()?.message}")
            val report = sb.toString()
            writeReport(extDir, report)
            return report
        }

        // 3. Summarize ~300-word paragraph
        onProgress("Step 6 (3/3): Summarizing ~300-word paragraph...")
        val output = StringBuilder()
        var firstTokenMs = -1.0
        var tokenCount = 0
        val genStartNs = System.nanoTime()
        engine.generate(
            prompt = SAMPLE_PARAGRAPH,
            params = LlmGenerateParams(
                maxTokens = 160,
                temperature = 0.2f,
                systemPrompt = SYSTEM_PROMPT
            )
        ).collect { token ->
            if (firstTokenMs < 0.0) {
                firstTokenMs = (System.nanoTime() - genStartNs) / 1_000_000.0
            }
            tokenCount++
            output.append(token)
        }
        val totalGenMs = (System.nanoTime() - genStartNs) / 1_000_000.0
        val decodeMs = (totalGenMs - firstTokenMs.coerceAtLeast(0.0)).coerceAtLeast(1.0)
        val tokPerSec = if (tokenCount > 1) ((tokenCount - 1) * 1000.0) / decodeMs else 0.0
        val vmHwmKb = readVmHwmKb()

        sb.appendLine("TTFT: ${"%.1f".format(firstTokenMs)} ms")
        sb.appendLine("Total generate: ${"%.1f".format(totalGenMs)} ms")
        sb.appendLine("Tokens emitted: $tokenCount")
        sb.appendLine("Decode tok/s: ${"%.2f".format(tokPerSec)}")
        sb.appendLine("Peak VmHWM: ${vmHwmKb ?: -1L} kB (${"%.1f".format((vmHwmKb ?: 0L) / 1024.0)} MiB)")

        // 4. freeContext() and unload()
        engine.freeContext()
        val afterFree = describeState(engine.state.value)
        engine.unload()
        val afterUnload = describeState(engine.state.value)
        sb.appendLine("After freeContext: $afterFree")
        sb.appendLine("After unload: $afterUnload")
        sb.appendLine("--- SUMMARY OUTPUT ---")
        sb.appendLine(output.toString().trim())

        val report = sb.toString()
        writeReport(extDir, report)
        Log.i(TAG, "REPORT_SAVED=$REPORT_FILENAME")
        report.lines().forEach { Log.i(TAG, it) }
        return report
    }

    private fun describeState(state: LlmState): String = when (state) {
        is LlmState.NotLoaded -> "NotLoaded"
        is LlmState.Loading -> "Loading(${state.modelPath})"
        is LlmState.Ready -> "Ready(contextActive=${state.contextActive})"
        is LlmState.Error.ModelMissing -> "Error.ModelMissing(${state.modelPath})"
        is LlmState.Error.RuntimeFailure -> "Error.RuntimeFailure(${state.message})"
    }

    private fun readVmHwmKb(): Long? = runCatching {
        File("/proc/self/status").useLines { lines ->
            lines.firstOrNull { it.startsWith("VmHWM:") }
                ?.substringAfter(":")
                ?.trim()
                ?.substringBefore(" ")
                ?.toLongOrNull()
        }
    }.getOrNull()

    private fun writeReport(dir: File, content: String) {
        runCatching {
            File(dir, REPORT_FILENAME).writeText(content)
        }
    }
}
