package io.github.premkumar4701.dailytool.spike8

import android.content.Context
import android.util.Log
import com.arm.aichat.AiChat
import io.github.premkumar4701.dailytool.domain.skills.registry.SkillRegistry
import io.github.premkumar4701.dailytool.domain.skills.registry.model.SkillCategory
import io.github.premkumar4701.dailytool.domain.skills.registry.prompt.RegistryPromptAndGbnfGenerator
import io.github.premkumar4701.dailytool.domain.skills.registry.router.RoutingResult
import io.github.premkumar4701.dailytool.domain.skills.registry.router.SkillPreRouter
import io.github.premkumar4701.dailytool.spike5.Spike5BenchmarkRunner
import org.json.JSONObject
import java.io.File
import kotlin.math.roundToLong

object Task8Step4Runner {

    const val TAG = "DAILYTOOL_TASK8_S4"
    const val REPORT_FILENAME = "task8_step4_report.txt"

    data class PracticeCase(
        val id: Int,
        val prompt: String,
        val type: String,
        val acceptedSkills: Set<String>
    )

    data class ClsResult(
        val chosenSkillId: String,
        val prob: Double,
        val alt1: String,
        val alt2: String,
        val promptMs: Double,
        val scoreMs: Double,
        val totalMs: Long,
        val evalNodes: Int,
        val sumProb: Double,
        val raw: String
    )

    data class ToolCallResult(
        val validJson: Boolean,
        val skillId: String,
        val ttftMs: Long,
        val totalMs: Long,
        val tokens: Int,
        val raw: String
    )

    val PRACTICE_40: List<PracticeCase> = listOf(
        PracticeCase(1, "make this a US visa photo white bg 600x600 under 240kb", "CLEAR", setOf(SkillRegistry.ID_PASSPORT_PHOTO)),
        PracticeCase(2, "yaar can you translate this contract into hindi?", "OUT-OF-SCOPE", setOf(SkillRegistry.ID_UNSUPPORTED)),
        PracticeCase(3, "shirt ka colour change kar do", "AMBIGUOUS", setOf(SkillRegistry.ID_ASK_CLARIFICATION)),
        PracticeCase(4, "compress this pic under 50 kb for form upload", "CLEAR", setOf(SkillRegistry.ID_RESIZE_COMPRESS_PHOTO)),
        PracticeCase(5, "Please summarize the termination clause in three concise bullet points.", "CLEAR", setOf(SkillRegistry.ID_SUMMARIZE_DOCUMENT)),
        PracticeCase(6, "remove the random spot near my collar, box 210, 640, 255, 685", "CLEAR", setOf(SkillRegistry.ID_INPAINT_BLEMISH)),
        PracticeCase(7, "make the background transparent pls", "OUT-OF-SCOPE", setOf(SkillRegistry.ID_UNSUPPORTED)),
        PracticeCase(8, """swap paragraph 2 with "Notice period is 30 calendar days.""", "CLEAR", setOf(SkillRegistry.ID_SMART_PATCH)),
        PracticeCase(9, "uk visa pic", "AMBIGUOUS", setOf(SkillRegistry.ID_PASSPORT_PHOTO, SkillRegistry.ID_ASK_CLARIFICATION)),
        PracticeCase(10, """search for "force majeure" across the entire document""", "CLEAR", setOf(SkillRegistry.ID_SEARCH_DOCUMENT)),
        PracticeCase(11, "blur the background behind me like portrait mode", "OUT-OF-SCOPE", setOf(SkillRegistry.ID_UNSUPPORTED)),
        PracticeCase(12, "resize to 1200x1600 px and keep under 500kb", "CLEAR", setOf(SkillRegistry.ID_RESIZE_COMPRESS_PHOTO)),
        PracticeCase(13, "change his kurta color to bottle green only, keep face unchanged", "CLEAR", setOf(SkillRegistry.ID_RECOLOR_GARMENT)),
        PracticeCase(14, "check the money part", "AMBIGUOUS", setOf(SkillRegistry.ID_ASK_CLARIFICATION)),
        PracticeCase(15, "Indian passport photo 2x2 inch off-white bg max 100 kb", "CLEAR", setOf(SkillRegistry.ID_PASSPORT_PHOTO)),
        PracticeCase(16, "send this pdf to accounts@vendor.in asap", "OUT-OF-SCOPE", setOf(SkillRegistry.ID_UNSUPPORTED)),
        PracticeCase(17, "clean up that mark", "AMBIGUOUS", setOf(SkillRegistry.ID_ASK_CLARIFICATION)),
        PracticeCase(18, "put a plain studio grey background behind me", "CLEAR", setOf(SkillRegistry.ID_REMOVE_BACKGROUND)),
        PracticeCase(19, "find all amounts greater than rs 50,000 in this invoice", "OUT-OF-SCOPE", setOf(SkillRegistry.ID_UNSUPPORTED)),
        PracticeCase(20, "scale to 5x7 in at 300 dpi, under 1 mb", "CLEAR", setOf(SkillRegistry.ID_RESIZE_COMPRESS_PHOTO)),
        PracticeCase(21, "detailed summary of the agreement please, especially indemnity", "CLEAR", setOf(SkillRegistry.ID_SUMMARIZE_DOCUMENT)),
        PracticeCase(22, "thoda chhota kar do na", "AMBIGUOUS", setOf(SkillRegistry.ID_ASK_CLARIFICATION)),
        PracticeCase(23, "erase blemish at x1=412 y1=580 x2=448 y2=616", "CLEAR", setOf(SkillRegistry.ID_INPAINT_BLEMISH)),
        PracticeCase(24, "zip these files together for me", "OUT-OF-SCOPE", setOf(SkillRegistry.ID_UNSUPPORTED)),
        PracticeCase(25, "make my jacket maroon instead of black", "CLEAR", setOf(SkillRegistry.ID_RECOLOR_GARMENT)),
        PracticeCase(26, "EU visa photo light grey background max 200kb", "CLEAR", setOf(SkillRegistry.ID_PASSPORT_PHOTO)),
        PracticeCase(27, """change para 4 text to "All fees are non-refundable once billed.""", "CLEAR", setOf(SkillRegistry.ID_SMART_PATCH)),
        PracticeCase(28, "do something with the text", "AMBIGUOUS", setOf(SkillRegistry.ID_ASK_CLARIFICATION)),
        PracticeCase(29, "search document for gstin", "CLEAR", setOf(SkillRegistry.ID_SEARCH_DOCUMENT)),
        PracticeCase(30, "compress image to 80kb for ssc form", "CLEAR", setOf(SkillRegistry.ID_RESIZE_COMPRESS_PHOTO)),
        PracticeCase(31, "replace bg with beach sunset", "CLEAR", setOf(SkillRegistry.ID_UNSUPPORTED, SkillRegistry.ID_ASK_CLARIFICATION)),
        PracticeCase(32, "give me the gist", "AMBIGUOUS", setOf(SkillRegistry.ID_SUMMARIZE_DOCUMENT, SkillRegistry.ID_ASK_CLARIFICATION)),
        PracticeCase(33, "visa photo for uk 35x45mm cream bg under 150 kb", "CLEAR", setOf(SkillRegistry.ID_PASSPORT_PHOTO)),
        PracticeCase(34, "forward this attachment to hr team", "OUT-OF-SCOPE", setOf(SkillRegistry.ID_UNSUPPORTED)),
        PracticeCase(35, "update that line in page 3", "AMBIGUOUS", setOf(SkillRegistry.ID_ASK_CLARIFICATION)),
        PracticeCase(36, "photo ka bg badal do", "AMBIGUOUS", setOf(SkillRegistry.ID_ASK_CLARIFICATION)),
        PracticeCase(37, "export as english to spanish translation", "OUT-OF-SCOPE", setOf(SkillRegistry.ID_UNSUPPORTED)),
        PracticeCase(38, "is there any late fee mentioned?", "AMBIGUOUS", setOf(SkillRegistry.ID_SEARCH_DOCUMENT)),
        PracticeCase(39, "crop and size it properly", "AMBIGUOUS", setOf(SkillRegistry.ID_ASK_CLARIFICATION)),
        PracticeCase(40, "check the refund wording", "AMBIGUOUS", setOf(SkillRegistry.ID_SEARCH_DOCUMENT))
    )

    private fun classificationOptions(): List<String> =
        SkillRegistry.ACTION_SKILLS.map { it.id }.sorted() + listOf("ask", "unsupported")

    private fun mapLabelToSkillId(label: String): String = when (label) {
        "ask" -> SkillRegistry.ID_ASK_CLARIFICATION
        "unsupported" -> SkillRegistry.ID_UNSUPPORTED
        else -> label
    }

    private fun buildClassificationSystemPrompt(): String {
        val ordered = SkillRegistry.ALL_SKILLS.sortedWith(
            compareBy({ if (it.category == SkillCategory.ACTION) 0 else 1 }, { it.id })
        )
        val lines = mutableListOf(
            "Classify the user request into exactly one label from the list below. Reply with only the label.",
            "Use 'ask' if ambiguous or missing details. Use 'unsupported' if outside the listed skills.",
            ""
        )
        for (skill in ordered) {
            val label = when (skill.id) {
                SkillRegistry.ID_ASK_CLARIFICATION -> "ask"
                SkillRegistry.ID_UNSUPPORTED -> "unsupported"
                else -> skill.id
            }
            lines += "- $label: ${skill.description}"
        }
        return lines.joinToString("\n")
    }

    private fun routingDecisionSkillId(routing: RoutingResult): String? = when (routing) {
        is RoutingResult.Dispatch -> routing.skillId
        is RoutingResult.NeedClarification -> SkillRegistry.ID_ASK_CLARIFICATION
        is RoutingResult.Unsupported -> SkillRegistry.ID_UNSUPPORTED
        is RoutingResult.NoConfidentMatch -> null
    }

    suspend fun runExperiment(
        context: Context,
        onProgress: (String) -> Unit = {}
    ): String {
        val modelFile = Spike5BenchmarkRunner.resolveModelFile(context, Spike5BenchmarkRunner.Q4_FILENAME)
        require(modelFile.exists() && modelFile.canRead()) {
            "Q4_K_M model not found at ${modelFile.absolutePath}"
        }

        val engine = AiChat.getInferenceEngine(context.applicationContext)
        val buildLabel = Spike5BenchmarkRunner.buildTypeLabel(context)
        val clsPrompt = buildClassificationSystemPrompt()
        val clsOptions = classificationOptions()
        val clsGbnf = RegistryPromptAndGbnfGenerator.generateClassificationGbnf()
        val toolBundle = RegistryPromptAndGbnfGenerator.generate()

        val sb = StringBuilder()
        sb.appendLine("=== TASK 8 STEP 4: 40-PROMPT INTENT CLASSIFICATION EXPERIMENT ===")
        sb.appendLine("Build: $buildLabel")
        sb.appendLine("Model: ${modelFile.name} (${"%.1f".format(modelFile.length() / (1024.0 * 1024.0))} MiB)")
        sb.appendLine("Config: repack=OFF (useExtraBufts=false), n_ctx=2048, n_batch=512, temp=0.0")
        sb.appendLine("Cls prompt chars=${clsPrompt.length}, estTok=${RegistryPromptAndGbnfGenerator.estimateTokens(clsPrompt)}")
        sb.appendLine("Tool prompt chars=${toolBundle.promptCharCount}, estTok=${toolBundle.estimatedTokens}, sha256=${toolBundle.promptSha256}")
        sb.appendLine("SysInfo: ${engine.getNativeSystemInfo()}")

        // Pass 1: Router alone
        onProgress("Running Pass 1/3: Router alone (40 prompts)...")
        val routerResults = PRACTICE_40.map { SkillPreRouter.route(it.prompt) }

        // Pass 2: Classification-only scoring
        onProgress("Loading Q4_K_M (repack=OFF) for classification-only pass...")
        val tLoad0 = System.nanoTime()
        engine.loadModelWithConfig(
            pathToModel = modelFile.absolutePath,
            nCtx = 2048,
            nBatch = 512,
            temp = 0.0f,
            grammar = clsGbnf,
            useExtraBufts = false
        )
        val loadMs = (System.nanoTime() - tLoad0) / 1_000_000.0
        val tClsSys0 = System.nanoTime()
        engine.setSystemPrompt(clsPrompt)
        val clsSysPrefillMs = (System.nanoTime() - tClsSys0) / 1_000_000.0
        val tClsSave0 = System.nanoTime()
        val clsStateBytes = engine.saveSystemPromptState()
        val clsSaveMs = (System.nanoTime() - tClsSave0) / 1_000_000.0
        sb.appendLine("Cls load=${"%.1f".format(loadMs)}ms | sysPrefill=${"%.1f".format(clsSysPrefillMs)}ms | stateSave=${"%.2f".format(clsStateBytes / (1024.0 * 1024.0))}MiB (${"%.1f".format(clsSaveMs)}ms)")
        Log.i(TAG, "Cls load=${"%.1f".format(loadMs)}ms sysPrefill=${"%.1f".format(clsSysPrefillMs)}ms stateSave=${"%.1f".format(clsSaveMs)}ms")

        val clsResults = ArrayList<ClsResult>(PRACTICE_40.size)
        for ((idx, case) in PRACTICE_40.withIndex()) {
            onProgress("Pass 2/3 [Cls]: ${idx + 1}/${PRACTICE_40.size}...")
            val tRestore0 = System.nanoTime()
            engine.restoreSystemPromptState()
            val restoreMs = (System.nanoTime() - tRestore0) / 1_000_000.0
            val t0 = System.nanoTime()
            val raw = engine.classifyWithGrammar(case.prompt, clsOptions)
            val totalMs = ((System.nanoTime() - t0) / 1_000_000.0).roundToLong()
            val parsed = parseClsResponse(raw, totalMs)
            clsResults += parsed
            Log.i(
                TAG,
                "[CLS] #${case.id} chosen=${parsed.chosenSkillId} p=${"%.4f".format(parsed.prob)} " +
                    "alt1=${parsed.alt1} alt2=${parsed.alt2} restore=${"%.1f".format(restoreMs)}ms " +
                    "prompt=${"%.1f".format(parsed.promptMs)}ms score=${"%.1f".format(parsed.scoreMs)}ms " +
                    "total=${parsed.totalMs}ms nodes=${parsed.evalNodes} sumP=${"%.4f".format(parsed.sumProb)}"
            )
        }

        // Pass 3: Full tool-call grammar
        onProgress("Recreating context for Pass 3/3: Tool-call grammar...")
        engine.recreateContext(nCtx = 2048, nBatch = 512, temp = 0.0f, grammar = toolBundle.grammarGbnf)
        val tToolSys0 = System.nanoTime()
        engine.setSystemPrompt(toolBundle.systemPrompt)
        val toolSysPrefillMs = (System.nanoTime() - tToolSys0) / 1_000_000.0
        val tToolSave0 = System.nanoTime()
        val toolStateBytes = engine.saveSystemPromptState()
        val toolSaveMs = (System.nanoTime() - tToolSave0) / 1_000_000.0
        sb.appendLine("Tool sysPrefill=${"%.1f".format(toolSysPrefillMs)}ms | stateSave=${"%.2f".format(toolStateBytes / (1024.0 * 1024.0))}MiB (${"%.1f".format(toolSaveMs)}ms)")
        Log.i(TAG, "Tool sysPrefill=${"%.1f".format(toolSysPrefillMs)}ms stateSave=${"%.1f".format(toolSaveMs)}ms")

        val toolResults = ArrayList<ToolCallResult>(PRACTICE_40.size)
        for ((idx, case) in PRACTICE_40.withIndex()) {
            onProgress("Pass 3/3 [Tool]: ${idx + 1}/${PRACTICE_40.size}...")
            engine.restoreSystemPromptState()
            val t0 = System.nanoTime()
            var firstNs = 0L
            var tokens = 0
            val out = StringBuilder()
            engine.sendUserPrompt(case.prompt, predictLength = 96).collect { chunk ->
                if (firstNs == 0L) firstNs = System.nanoTime()
                tokens++
                out.append(chunk)
            }
            val t1 = System.nanoTime()
            val ttftMs = if (firstNs > 0L) ((firstNs - t0) / 1_000_000.0).roundToLong() else ((t1 - t0) / 1_000_000.0).roundToLong()
            val totalMs = ((t1 - t0) / 1_000_000.0).roundToLong()
            val rawOut = out.toString().trim()
            val parsedSkill = runCatching { JSONObject(rawOut).optString("skill", "") }.getOrNull().orEmpty()
            val valid = parsedSkill.isNotEmpty()
            toolResults += ToolCallResult(valid, parsedSkill, ttftMs, totalMs, tokens, rawOut)
            Log.i(TAG, "[TOOL] #${case.id} valid=$valid skill=$parsedSkill ttft=${ttftMs}ms total=${totalMs}ms tok=$tokens raw=$rawOut")
        }

        engine.cleanUp()

        // Analytics
        sb.appendLine()
        sb.appendLine("=== (i) ROUTER ALONE ===")
        val routerCorrect = PRACTICE_40.indices.count { i ->
            val decision = routingDecisionSkillId(routerResults[i])
            decision != null && decision in PRACTICE_40[i].acceptedSkills
        }
        val routerDispatched = routerResults.count { it is RoutingResult.Dispatch }
        val routerClarify = routerResults.count { it is RoutingResult.NeedClarification }
        val routerUnsupported = routerResults.count { it is RoutingResult.Unsupported }
        val routerNoMatch = routerResults.count { it is RoutingResult.NoConfidentMatch }
        sb.appendLine("Overall correct: $routerCorrect/40 | Dispatch=$routerDispatched | Clarify=$routerClarify | Unsupported=$routerUnsupported | NoConfidentMatch=$routerNoMatch")

        sb.appendLine()
        sb.appendLine("=== (ii) CLASSIFICATION MODEL ALONE (ALL 40) ===")
        val clsCorrectAll = PRACTICE_40.indices.count { i -> clsResults[i].chosenSkillId in PRACTICE_40[i].acceptedSkills }
        val clsTotalSorted = clsResults.map { it.totalMs }.sorted()
        val clsAvgMs = clsResults.map { it.totalMs }.average()
        val clsP50Ms = clsTotalSorted[clsTotalSorted.size / 2]
        val clsAvgPromptMs = clsResults.map { it.promptMs }.average()
        val clsAvgScoreMs = clsResults.map { it.scoreMs }.average()
        sb.appendLine("Overall correct: $clsCorrectAll/40 | latency avg=${"%.1f".format(clsAvgMs)}ms p50=${clsP50Ms}ms (promptAvg=${"%.1f".format(clsAvgPromptMs)}ms scoreAvg=${"%.1f".format(clsAvgScoreMs)}ms)")

        val notDispatchedIdx = PRACTICE_40.indices.filter { routerResults[it] !is RoutingResult.Dispatch }
        val clsCorrectNotDispatched = notDispatchedIdx.count { i -> clsResults[i].chosenSkillId in PRACTICE_40[i].acceptedSkills }
        sb.appendLine("Model accuracy ONLY on prompts router did NOT dispatch: $clsCorrectNotDispatched/${notDispatchedIdx.size}")

        sb.appendLine()
        sb.appendLine("=== (iii) COMBINED PIPELINE & THRESHOLD SWEEP (0.5..0.9) ===")
        val thresholds = listOf(0.5, 0.6, 0.7, 0.8, 0.9)
        for (t in thresholds) {
            var combinedCorrect = 0
            var modelAnswered = 0
            var modelAnsweredCorrect = 0
            var vagueTotal = 0
            var vagueAskedOrCorrect = 0
            var modelInvoked = 0

            for (i in PRACTICE_40.indices) {
                val case = PRACTICE_40[i]
                val r = routerResults[i]
                val c = clsResults[i]
                val isVague = case.type == "AMBIGUOUS"
                if (isVague) vagueTotal++

                val finalSkill = when (r) {
                    is RoutingResult.Dispatch -> r.skillId
                    is RoutingResult.NeedClarification -> SkillRegistry.ID_ASK_CLARIFICATION
                    is RoutingResult.Unsupported -> SkillRegistry.ID_UNSUPPORTED
                    is RoutingResult.NoConfidentMatch -> {
                        modelInvoked++
                        if (c.prob >= t) {
                            modelAnswered++
                            if (c.chosenSkillId in case.acceptedSkills) modelAnsweredCorrect++
                            c.chosenSkillId
                        } else {
                            SkillRegistry.ID_ASK_CLARIFICATION
                        }
                    }
                }
                if (finalSkill in case.acceptedSkills) combinedCorrect++
                if (isVague && finalSkill == SkillRegistry.ID_ASK_CLARIFICATION) vagueAskedOrCorrect++
            }
            val fracAnswered = if (modelInvoked == 0) 0.0 else modelAnswered * 100.0 / modelInvoked
            val accAnswered = if (modelAnswered == 0) 0.0 else modelAnsweredCorrect * 100.0 / modelAnswered
            sb.appendLine(
                "thresh=${"%.1f".format(t)}: combined=$combinedCorrect/40 | " +
                    "modelAnswered=$modelAnswered/$modelInvoked (${"%.1f".format(fracAnswered)}%) | " +
                    "accAmongAnswered=$modelAnsweredCorrect/$modelAnswered (${"%.1f".format(accAnswered)}%) | " +
                    "ambigSentToAsk=$vagueAskedOrCorrect/$vagueTotal"
            )
        }

        sb.appendLine()
        sb.appendLine("=== (f) FULL TOOL-CALL GRAMMAR COMPARISON (ALL 40) ===")
        val toolValid = toolResults.count { it.validJson }
        val toolCorrect = PRACTICE_40.indices.count { i -> toolResults[i].skillId in PRACTICE_40[i].acceptedSkills }
        val toolTotalSorted = toolResults.map { it.totalMs }.sorted()
        val toolTtftSorted = toolResults.map { it.ttftMs }.sorted()
        sb.appendLine("Valid JSON: $toolValid/40 | Correct skill: $toolCorrect/40 | TTFT avg=${"%.1f".format(toolResults.map { it.ttftMs }.average())}ms p50=${toolTtftSorted[toolTtftSorted.size / 2]}ms | total avg=${"%.1f".format(toolResults.map { it.totalMs }.average())}ms p50=${toolTotalSorted[toolTotalSorted.size / 2]}ms")

        sb.appendLine()
        sb.appendLine("=== PER-PROMPT RESULTS (40) ===")
        for (i in PRACTICE_40.indices) {
            val case = PRACTICE_40[i]
            val r = routingDecisionSkillId(routerResults[i]) ?: "NO_MATCH"
            val c = clsResults[i]
            val tr = toolResults[i]
            val rOk = if (r in case.acceptedSkills) "OK" else "X"
            val cOk = if (c.chosenSkillId in case.acceptedSkills) "OK" else "X"
            val tOk = if (tr.skillId in case.acceptedSkills) "OK" else "X"
            sb.appendLine(
                "#${case.id} [${case.type}] exp=${case.acceptedSkills.joinToString("/")} | " +
                    "R=$r($rOk) | C=${c.chosenSkillId}(${"%.3f".format(c.prob)},$cOk,${c.totalMs}ms,alt1=${c.alt1},alt2=${c.alt2}) | " +
                    "T=${tr.skillId}($tOk,ttft=${tr.ttftMs}ms,tot=${tr.totalMs}ms) | \"${case.prompt}\""
            )
        }

        val reportText = sb.toString()
        reportText.lineSequence().forEach { Log.i(TAG, it) }
        val outFile = context.getExternalFilesDir(null)?.let { File(it, REPORT_FILENAME) }
        if (outFile != null) {
            outFile.writeText(reportText)
            Log.i(TAG, "REPORT_SAVED=${outFile.absolutePath}")
        }
        return reportText
    }

    private fun parseClsResponse(raw: String, totalMs: Long): ClsResult {
        if (!raw.startsWith("OK|")) {
            return ClsResult("ERR", 0.0, "", "", 0.0, 0.0, totalMs, 0, 0.0, raw)
        }
        val map = raw.removePrefix("OK|").split("|").associate { part ->
            val idx = part.indexOf('=')
            if (idx > 0) part.substring(0, idx) to part.substring(idx + 1) else part to ""
        }
        return ClsResult(
            chosenSkillId = mapLabelToSkillId(map["chosen"].orEmpty()),
            prob = map["prob"]?.toDoubleOrNull() ?: 0.0,
            alt1 = map["alt1"].orEmpty(),
            alt2 = map["alt2"].orEmpty(),
            promptMs = map["promptMs"]?.toDoubleOrNull() ?: 0.0,
            scoreMs = map["scoreMs"]?.toDoubleOrNull() ?: 0.0,
            totalMs = totalMs,
            evalNodes = map["evalNodes"]?.toIntOrNull() ?: 0,
            sumProb = map["sumProb"]?.toDoubleOrNull() ?: 0.0,
            raw = raw
        )
    }
}
