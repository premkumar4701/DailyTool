package io.github.premkumar4701.dailytool.domain.skills

import io.github.premkumar4701.dailytool.core.modeldelivery.model.ModelState
import io.github.premkumar4701.dailytool.core.storage.search.DocumentPage
import io.github.premkumar4701.dailytool.core.storage.search.OCR_VERIFICATION_NOTICE
import io.github.premkumar4701.dailytool.domain.skills.registry.dispatch.SkillDispatchMetadata
import io.github.premkumar4701.dailytool.domain.skills.registry.dispatch.SkillNotice
import io.github.premkumar4701.dailytool.domain.skills.registry.model.PageRange
import io.github.premkumar4701.dailytool.domain.skills.registry.model.SummaryDepth
import io.github.premkumar4701.dailytool.engine.llm.LlmEngine
import io.github.premkumar4701.dailytool.engine.llm.model.LlmGenerateParams
import io.github.premkumar4701.dailytool.engine.llm.model.LlmState
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import kotlin.math.ceil
import kotlin.math.max
import kotlin.math.roundToInt

/**
 * Configuration for [DocumentSummarySkill] locked to `n_ctx = 2048` headroom.
 * Measured Redmi Q4_K_M repack=OFF defaults: load ~3.8s, prefill ~18 tok/s, decode ~7.8 tok/s.
 */
data class SummaryConfig(
    val maxChunkTokens: Int = DEFAULT_MAX_CHUNK_TOKENS,
    val maxPagesWithoutPrompt: Int = DEFAULT_MAX_PAGES_CAP,
    val briefMaxOutputTokens: Int = 160,
    val detailedMaxOutputTokens: Int = 320,
    val mapChunkMaxOutputTokens: Int = 160,
    val loadEstimateSec: Double = 3.8,
    val prefillTokensPerSec: Double = 18.0,
    val decodeTokensPerSec: Double = 7.8,
    val temperature: Float = 0.2f,
) {
    companion object {
        const val DEFAULT_MAX_CHUNK_TOKENS = 900
        const val DEFAULT_MAX_PAGES_CAP = 10
        const val SYSTEM_PROMPT_DIRECT =
            "You are a concise offline document assistant. Summarize only the facts present in the provided text. Do not invent numbers, dates, or claims."
        const val SYSTEM_PROMPT_MAP =
            "You are a concise offline document assistant. Extract key facts, numbers, and conclusions from this excerpt only. Do not invent anything."
        const val SYSTEM_PROMPT_REDUCE =
            "You are a concise offline document assistant. Combine these section summaries into one clear, coherent summary using only stated facts."
    }
}

/**
 * Conservative token estimator requiring no native tokenizer dependency.
 */
object SummaryTokenEstimator {
    fun estimateTokens(text: String): Int {
        if (text.isBlank()) return 0
        val byChars = ceil(text.length / 3.8).toInt()
        val words = text.split(Regex("""\s+""")).count { it.isNotEmpty() }
        val byWords = ceil(words * 1.35).toInt()
        return max(byChars, byWords)
    }
}

data class SummaryChunk(
    val index: Int,
    val text: String,
    val estimatedTokens: Int,
    val pageNumbers: List<Int>,
    val containsOcr: Boolean,
)

/**
 * Splits pages/sections into token-bounded chunks (`~900` tokens each by default)
 * so every LLM pass stays safely within `n_ctx = 2048`.
 */
object SummaryChunker {
    fun chunkPages(
        pages: List<DocumentPage>,
        maxChunkTokens: Int = SummaryConfig.DEFAULT_MAX_CHUNK_TOKENS,
    ): List<SummaryChunk> {
        val target = maxChunkTokens.coerceAtLeast(100)
        val chunks = ArrayList<SummaryChunk>()
        val buf = StringBuilder()
        val pageNums = LinkedHashSet<Int>()
        var hasOcr = false

        fun flush() {
            if (buf.isBlank()) return
            val text = buf.toString().trim()
            chunks.add(
                SummaryChunk(
                    index = chunks.size + 1,
                    text = text,
                    estimatedTokens = SummaryTokenEstimator.estimateTokens(text),
                    pageNumbers = pageNums.toList(),
                    containsOcr = hasOcr,
                )
            )
            buf.setLength(0)
            pageNums.clear()
            hasOcr = false
        }

        val approxCharsPerChunk = (target * 3.6).toInt().coerceAtLeast(200)
        for (page in pages) {
            val cleaned = page.text.trim()
            if (cleaned.isEmpty()) continue
            val tagged = "[${if (page.kind.name == "SECTION") "Section" else "Page"} ${page.pageNum}]\n$cleaned"
            val pageTokens = SummaryTokenEstimator.estimateTokens(tagged)

            if (buf.isNotEmpty() && SummaryTokenEstimator.estimateTokens(buf.toString()) + pageTokens > target) {
                flush()
            }

            if (pageTokens <= target) {
                if (buf.isNotEmpty()) buf.append("\n\n")
                buf.append(tagged)
                pageNums.add(page.pageNum)
                if (page.isOcrDerived) hasOcr = true
            } else {
                // Split an oversized page/section on word boundaries.
                var start = 0
                while (start < cleaned.length) {
                    val end = (start + approxCharsPerChunk).coerceAtMost(cleaned.length)
                    var splitAt = end
                    if (end < cleaned.length) {
                        val lastSpace = cleaned.lastIndexOf(' ', startIndex = end - 1)
                        if (lastSpace > start + approxCharsPerChunk / 2) splitAt = lastSpace
                    }
                    val part = cleaned.substring(start, splitAt).trim()
                    if (part.isNotEmpty()) {
                        buf.append(part)
                        pageNums.add(page.pageNum)
                        if (page.isOcrDerived) hasOcr = true
                        flush()
                    }
                    start = splitAt
                    while (start < cleaned.length && cleaned[start].isWhitespace()) start++
                }
            }
        }
        flush()
        return chunks
    }

    fun chunkTexts(
        texts: List<String>,
        maxChunkTokens: Int = SummaryConfig.DEFAULT_MAX_CHUNK_TOKENS,
    ): List<String> {
        val fakePages = texts.mapIndexed { i, t ->
            DocumentPage(docId = "reduce", pageNum = i + 1, text = t)
        }
        return chunkPages(fakePages, maxChunkTokens).map { it.text }
    }
}

/**
 * Estimates wall-clock runtime using measured Redmi `Q4_K_M repack=OFF` speeds.
 */
object SummaryTimeEstimator {
    fun estimateSeconds(
        chunks: List<SummaryChunk>,
        depth: SummaryDepth,
        config: SummaryConfig,
        isModelAlreadyLoaded: Boolean,
    ): Int {
        if (chunks.isEmpty()) return 0
        val sysTokens = 45
        val finalOut = if (depth == SummaryDepth.DETAILED) config.detailedMaxOutputTokens else config.briefMaxOutputTokens
        var totalSec = if (isModelAlreadyLoaded) 0.0 else config.loadEstimateSec

        if (chunks.size == 1) {
            val promptTok = sysTokens + chunks[0].estimatedTokens
            totalSec += promptTok / config.prefillTokensPerSec + finalOut / config.decodeTokensPerSec
        } else {
            var reduceInputTok = 0
            for (c in chunks) {
                val promptTok = sysTokens + c.estimatedTokens
                totalSec += promptTok / config.prefillTokensPerSec + config.mapChunkMaxOutputTokens / config.decodeTokensPerSec
                reduceInputTok += config.mapChunkMaxOutputTokens
            }
            val reducePromptTok = sysTokens + reduceInputTok.coerceAtMost(config.maxChunkTokens)
            totalSec += reducePromptTok / config.prefillTokensPerSec + finalOut / config.decodeTokensPerSec
        }
        return totalSec.roundToInt().coerceAtLeast(1)
    }
}

data class SummaryProgress(
    val chunkIndex: Int,
    val totalChunks: Int,
    val phase: String,
    val estimatedRemainingSeconds: Int,
    val progressFraction: Float? = null,
) {
    val label: String
        get() = if (totalChunks > 1) {
            "$phase ($chunkIndex of $totalChunks, ~${estimatedRemainingSeconds}s remaining)"
        } else {
            "$phase (~${estimatedRemainingSeconds}s remaining)"
        }
}

enum class SummaryMode(val label: String) {
    DIRECT("direct"),
    MAP_REDUCE("map-reduce")
}

/**
 * Formats a compact, human-readable range of actually summarized pages or sections
 * (e.g., `"page 2"`, `"pages 2-9"`, `"section 3"`, `"sections 1-4"`, `"pages 2, 4-6"`).
 */
fun formatSourceRangeLabel(pages: List<DocumentPage>): String {
    if (pages.isEmpty()) return "0 pages"
    val allSections = pages.all { it.kind.name == "SECTION" }
    val sorted = pages.map { it.pageNum }.distinct().sorted()
    val ranges = mutableListOf<String>()
    var start = sorted[0]
    var prev = sorted[0]
    for (i in 1 until sorted.size) {
        val cur = sorted[i]
        if (cur == prev + 1) {
            prev = cur
        } else {
            ranges.add(if (start == prev) "$start" else "$start-$prev")
            start = cur
            prev = cur
        }
    }
    ranges.add(if (start == prev) "$start" else "$start-$prev")
    val noun = when {
        allSections && sorted.size == 1 -> "section"
        allSections -> "sections"
        sorted.size == 1 -> "page"
        else -> "pages"
    }
    return "$noun ${ranges.joinToString(", ")}"
}

sealed interface SummaryOutcome {
    data class Success(
        val summaryText: String,
        val depth: SummaryDepth,
        val pageCount: Int,
        val chunkCount: Int,
        val elapsedMs: Long,
        val estimatedSeconds: Int,
        val usedMapReduce: Boolean,
        val containsOcrText: Boolean,
        val ocrNotice: String?,
        val focusSection: String?,
        val pageRange: PageRange?,
        val aiGenerated: Boolean = true,
        val sourceRangeLabel: String = "",
        val mode: SummaryMode = if (usedMapReduce) SummaryMode.MAP_REDUCE else SummaryMode.DIRECT,
    ) : SummaryOutcome, SkillDispatchMetadata {
        val disclosureLabel: String
            get() = "AI-generated summary of $sourceRangeLabel, verify important facts"

        override val warnings: List<String>
            get() = emptyList()

        override val notices: List<SkillNotice>
            get() = buildList {
                add(SkillNotice.AiGeneratedSummary(sourceRangeLabel))
                if (containsOcrText) {
                    add(SkillNotice.OcrVerify)
                }
            }
    }

    data class ExceedsCap(
        val pageCount: Int,
        val maxPages: Int,
        val estimatedSeconds: Int,
        val message: String,
    ) : SummaryOutcome

    data class ModelUnavailable(
        val modelState: ModelState,
        val message: String,
    ) : SummaryOutcome

    data class Cancelled(
        val message: String = "Summarization cancelled.",
    ) : SummaryOutcome

    data class EmptyContent(
        val message: String,
    ) : SummaryOutcome

    data class Failed(
        val message: String,
        val cause: Throwable? = null,
    ) : SummaryOutcome
}

/**
 * Offline document summarization skill using production [LlmEngine] (`n_ctx = 2048`),
 * token-based chunking (`~900` tok/chunk), map-reduce for multi-chunk docs,
 * page cap with time estimate, cooperative cancel with `freeContext()`,
 * typed [ModelState] handling, and OCR verification notice propagation.
 */
class DocumentSummarySkill(
    private val llmEngine: LlmEngine,
    private val modelStateProvider: () -> ModelState,
    private val config: SummaryConfig = SummaryConfig(),
    private val clockNanos: () -> Long = { System.nanoTime() },
) {
    suspend fun summarize(
        pages: List<DocumentPage>,
        depth: SummaryDepth = SummaryDepth.BRIEF,
        focusSection: String? = null,
        pageRange: PageRange? = null,
        isCancelled: () -> Boolean = { false },
        onProgress: (SummaryProgress) -> Unit = {},
    ): SummaryOutcome {
        // 1. Validate model availability FIRST (never crash if missing/downloading)
        val modelState = modelStateProvider()
        val modelPath = when (modelState) {
            is ModelState.Ready -> modelState.path
            ModelState.NotInstalled -> return SummaryOutcome.ModelUnavailable(
                modelState,
                "AI model is not installed yet. Download or import Qwen 2.5 1.5B to summarize documents."
            )
            is ModelState.Downloading -> return SummaryOutcome.ModelUnavailable(
                modelState,
                "AI model is still downloading (${(modelState.progress * 100).roundToInt()}%). Try again when complete."
            )
            is ModelState.AwaitingUserConfirmation -> return SummaryOutcome.ModelUnavailable(
                modelState,
                "AI model download is waiting for your confirmation."
            )
            is ModelState.Importing -> return SummaryOutcome.ModelUnavailable(
                modelState,
                "AI model import is in progress (${(modelState.progress * 100).roundToInt()}%)."
            )
            is ModelState.Verifying -> return SummaryOutcome.ModelUnavailable(
                modelState,
                "AI model integrity verification is in progress."
            )
            is ModelState.Error -> return SummaryOutcome.ModelUnavailable(
                modelState,
                "AI model unavailable: ${modelState.message}"
            )
        }

        // 2. Apply page_range and focus_section filters
        val rangedPages = if (pageRange != null) {
            pages.filter { it.pageNum in pageRange.startPage..pageRange.endPage }
        } else {
            pages
        }
        val selectedPages = if (!focusSection.isNullOrBlank()) {
            val needle = focusSection.trim().lowercase()
            rangedPages.filter { it.text.lowercase().contains(needle) }
        } else {
            rangedPages
        }

        if (selectedPages.isEmpty()) {
            val detail = when {
                !focusSection.isNullOrBlank() -> "No content matched focus section \"$focusSection\"."
                pageRange != null -> "No pages found in range ${pageRange.startPage}-${pageRange.endPage}."
                else -> "Document has no extractable text to summarize."
            }
            return SummaryOutcome.EmptyContent(detail)
        }

        val chunks = SummaryChunker.chunkPages(selectedPages, config.maxChunkTokens)
        if (chunks.isEmpty()) {
            return SummaryOutcome.EmptyContent("Document has no extractable text to summarize.")
        }

        val isAlreadyLoaded = llmEngine.state.value is LlmState.Ready
        val estimatedSeconds = SummaryTimeEstimator.estimateSeconds(chunks, depth, config, isAlreadyLoaded)

        // 3. Enforce cap with time estimate (never run silently on huge docs)
        if (selectedPages.size > config.maxPagesWithoutPrompt) {
            val estMin = if (estimatedSeconds >= 60) {
                "~${(estimatedSeconds + 59) / 60} min"
            } else {
                "~${estimatedSeconds}s"
            }
            return SummaryOutcome.ExceedsCap(
                pageCount = selectedPages.size,
                maxPages = config.maxPagesWithoutPrompt,
                estimatedSeconds = estimatedSeconds,
                message = "Document has ${selectedPages.size} pages/sections (cap is ${config.maxPagesWithoutPrompt}; " +
                    "estimated time $estMin). Please specify a page range (e.g. pages 1-5) or focus section."
            )
        }

        val anyOcr = selectedPages.any { it.isOcrDerived }
        val startNs = clockNanos()
        var cancelled = false

        try {
            if (isCancelled()) {
                cancelled = true
                return SummaryOutcome.Cancelled()
            }

            // Lazy-load model only when actually summarizing
            if (llmEngine.state.value !is LlmState.Ready) {
                val loadRes = llmEngine.load(modelPath)
                if (loadRes.isFailure) {
                    val err = loadRes.exceptionOrNull()
                    return SummaryOutcome.Failed("Failed to load AI model: ${err?.message ?: "unknown error"}", err)
                }
            }

            val finalMaxTokens = if (depth == SummaryDepth.DETAILED) {
                config.detailedMaxOutputTokens
            } else {
                config.briefMaxOutputTokens
            }
            val depthHint = if (depth == SummaryDepth.DETAILED) {
                "Provide a detailed summary covering key facts, figures, and decisions."
            } else {
                "Provide a brief summary of the main points."
            }
            val focusHint = if (!focusSection.isNullOrBlank()) " Focus specifically on: \"$focusSection\"." else ""

            val summaryText: String
            val usedMapReduce: Boolean
            if (chunks.size == 1) {
                usedMapReduce = false
                onProgress(
                    SummaryProgress(
                        chunkIndex = 1,
                        totalChunks = 1,
                        phase = "Summarizing",
                        estimatedRemainingSeconds = estimatedSeconds,
                        progressFraction = null,
                    )
                )
                summaryText = runPrompt(
                    systemPrompt = SummaryConfig.SYSTEM_PROMPT_DIRECT,
                    userPrompt = "$depthHint$focusHint\n\nText:\n${chunks[0].text}",
                    maxTokens = finalMaxTokens,
                    isCancelled = isCancelled,
                )
            } else {
                usedMapReduce = true
                val totalSteps = chunks.size + 1
                val partials = ArrayList<String>(chunks.size)
                for ((idx, chunk) in chunks.withIndex()) {
                    currentCoroutineContext().ensureActive()
                    if (isCancelled()) {
                        cancelled = true
                        return SummaryOutcome.Cancelled()
                    }
                    val elapsedSec = ((clockNanos() - startNs) / 1_000_000_000.0)
                    val remaining = if (idx == 0) {
                        estimatedSeconds
                    } else {
                        val perStep = elapsedSec / idx
                        (perStep * (totalSteps - idx)).roundToInt().coerceAtLeast(1)
                    }
                    val fraction = if (idx == 0) null else idx.toFloat() / totalSteps.toFloat()
                    onProgress(
                        SummaryProgress(
                            chunkIndex = idx + 1,
                            totalChunks = totalSteps,
                            phase = "Summarizing part ${idx + 1} of ${chunks.size}",
                            estimatedRemainingSeconds = remaining,
                            progressFraction = fraction,
                        )
                    )
                    val sourceLabel = formatSourceRangeLabel(selectedPages)
                    val part = runPrompt(
                        systemPrompt = SummaryConfig.SYSTEM_PROMPT_MAP,
                        userPrompt = "Summarize the key points from part ${idx + 1} of ${chunks.size} of $sourceLabel. Do not invent other page numbers.$focusHint\n\nExcerpt:\n${chunk.text}",
                        maxTokens = config.mapChunkMaxOutputTokens,
                        isCancelled = isCancelled,
                    )
                    if (part.isNotBlank()) {
                        partials.add(part.trim())
                    }
                }

                // Reduce phase (repeat if combined summaries exceed one chunk)
                var currentInputs: List<String> = partials
                var reduceRound = 0
                while (currentInputs.size > 1 && reduceRound < 2) {
                    currentCoroutineContext().ensureActive()
                    if (isCancelled()) {
                        cancelled = true
                        return SummaryOutcome.Cancelled()
                    }
                    val grouped = SummaryChunker.chunkTexts(currentInputs, config.maxChunkTokens)
                    if (grouped.size == 1) {
                        val elapsedSec = ((clockNanos() - startNs) / 1_000_000_000.0)
                        val remaining = (elapsedSec / chunks.size).roundToInt().coerceAtLeast(1)
                        onProgress(
                            SummaryProgress(
                                chunkIndex = totalSteps,
                                totalChunks = totalSteps,
                                phase = "Combining summaries",
                                estimatedRemainingSeconds = remaining,
                                progressFraction = chunks.size.toFloat() / totalSteps.toFloat(),
                            )
                        )
                        currentInputs = listOf(
                            runPrompt(
                                systemPrompt = SummaryConfig.SYSTEM_PROMPT_REDUCE,
                                userPrompt = "$depthHint$focusHint\n\nSection summaries:\n${grouped[0]}",
                                maxTokens = finalMaxTokens,
                                isCancelled = isCancelled,
                            )
                        )
                    } else {
                        val next = ArrayList<String>(grouped.size)
                        for (g in grouped) {
                            currentCoroutineContext().ensureActive()
                            if (isCancelled()) {
                                cancelled = true
                                return SummaryOutcome.Cancelled()
                            }
                            next.add(
                                runPrompt(
                                    systemPrompt = SummaryConfig.SYSTEM_PROMPT_REDUCE,
                                    userPrompt = "Combine these partial notes from ${formatSourceRangeLabel(selectedPages)} into key points. Do not invent other page numbers.\n\nSummaries:\n$g",
                                    maxTokens = config.mapChunkMaxOutputTokens,
                                    isCancelled = isCancelled,
                                )
                            )
                        }
                        currentInputs = next
                    }
                    reduceRound++
                }
                summaryText = currentInputs.joinToString("\n\n").trim()
            }

            val finalElapsedMs = ((clockNanos() - startNs) / 1_000_000L).coerceAtLeast(0L)
            return SummaryOutcome.Success(
                summaryText = summaryText,
                depth = depth,
                pageCount = selectedPages.size,
                chunkCount = chunks.size,
                elapsedMs = finalElapsedMs,
                estimatedSeconds = estimatedSeconds,
                usedMapReduce = usedMapReduce,
                containsOcrText = anyOcr,
                ocrNotice = if (anyOcr) OCR_VERIFICATION_NOTICE else null,
                focusSection = focusSection,
                pageRange = pageRange,
                aiGenerated = true,
                sourceRangeLabel = formatSourceRangeLabel(selectedPages),
                mode = if (usedMapReduce) SummaryMode.MAP_REDUCE else SummaryMode.DIRECT,
            )
        } catch (_: CancellationException) {
            cancelled = true
            return SummaryOutcome.Cancelled()
        } catch (t: Throwable) {
            return SummaryOutcome.Failed("Summarization failed: ${t.message ?: "unexpected error"}", t)
        } finally {
            if (cancelled) {
                withContext(NonCancellable) {
                    try {
                        llmEngine.freeContext()
                    } catch (_: Throwable) {
                        // Best effort cleanup on cancellation.
                    }
                }
            }
        }
    }

    private suspend fun runPrompt(
        systemPrompt: String,
        userPrompt: String,
        maxTokens: Int,
        isCancelled: () -> Boolean,
    ): String {
        val sb = StringBuilder()
        val params = LlmGenerateParams(
            maxTokens = maxTokens,
            temperature = config.temperature,
            systemPrompt = systemPrompt,
        )
        llmEngine.generate(userPrompt, params).collect { token ->
            currentCoroutineContext().ensureActive()
            if (isCancelled()) {
                throw CancellationException("Summary cancelled by user")
            }
            sb.append(token)
        }
        return sb.toString().trim()
    }
}
