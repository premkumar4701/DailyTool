package io.github.premkumar4701.dailytool.domain.skills

import io.github.premkumar4701.dailytool.core.modeldelivery.model.ModelState
import io.github.premkumar4701.dailytool.core.storage.search.DocumentPage
import io.github.premkumar4701.dailytool.core.storage.search.OCR_VERIFICATION_NOTICE
import io.github.premkumar4701.dailytool.core.storage.search.PageKind
import io.github.premkumar4701.dailytool.core.storage.search.TextProvenance
import io.github.premkumar4701.dailytool.domain.skills.registry.model.PageRange
import io.github.premkumar4701.dailytool.domain.skills.registry.model.SummaryDepth
import io.github.premkumar4701.dailytool.engine.llm.LlmEngine
import io.github.premkumar4701.dailytool.engine.llm.model.LlmGenerateParams
import io.github.premkumar4701.dailytool.engine.llm.model.LlmState
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DocumentSummarySkillTest {

    private class FakeLlmEngine(
        private val responseProvider: (index: Int, prompt: String, params: LlmGenerateParams) -> List<String> =
            { i, _, _ -> listOf("Summary #$i.", " Key point.") },
    ) : LlmEngine {
        private val _state = MutableStateFlow<LlmState>(LlmState.NotLoaded)
        override val state: StateFlow<LlmState> = _state.asStateFlow()

        var loadCalls = 0
        var freeContextCalls = 0
        var unloadCalls = 0
        val prompts = mutableListOf<Pair<String, LlmGenerateParams>>()

        override suspend fun load(modelPath: String): Result<Unit> {
            loadCalls++
            _state.value = LlmState.Ready(modelPath, contextActive = true)
            return Result.success(Unit)
        }

        override fun generate(prompt: String, params: LlmGenerateParams): Flow<String> = flow {
            val idx = prompts.size + 1
            prompts.add(prompt to params)
            for (tok in responseProvider(idx, prompt, params)) {
                emit(tok)
            }
        }

        override suspend fun freeContext() {
            freeContextCalls++
            val cur = _state.value
            if (cur is LlmState.Ready) _state.value = cur.copy(contextActive = false)
        }

        override suspend fun unload() {
            unloadCalls++
            _state.value = LlmState.NotLoaded
        }
    }

    private fun page(num: Int, words: Int, prefix: String = "Page $num content", ocr: Boolean = false): DocumentPage {
        val body = "$prefix " + "alpha beta gamma delta epsilon zeta ".repeat((words / 6).coerceAtLeast(1))
        return DocumentPage(
            docId = "doc",
            pageNum = num,
            text = body.trim(),
            kind = PageKind.PAGE,
            provenance = if (ocr) TextProvenance.OCR else TextProvenance.DIGITAL,
        )
    }

    @Test
    fun chunksPagesAround900TokensAndSplitsOversizedPages() {
        val pages = (1..4).map { page(it, words = 450) } // ~600 tok each -> should split into multiple <= ~900-tok chunks
        val chunks = SummaryChunker.chunkPages(pages, maxChunkTokens = 900)
        assertTrue("Expected >= 3 chunks, got ${chunks.size}", chunks.size >= 3)
        assertTrue(chunks.all { it.estimatedTokens <= 950 })

        // Single huge page (2,400 words ~ 3,200 tokens)
        val huge = listOf(page(1, words = 2400))
        val hugeChunks = SummaryChunker.chunkPages(huge, maxChunkTokens = 900)
        assertTrue("Expected >= 3 chunks for huge page, got ${hugeChunks.size}", hugeChunks.size >= 3)
    }

    @Test
    fun singleChunkUsesDirectSummaryAndLazyLoadsModel() = runBlocking {
        val engine = FakeLlmEngine()
        val skill = DocumentSummarySkill(
            llmEngine = engine,
            modelStateProvider = { ModelState.Ready("/fake/model.gguf", "q4") },
        )
        val res = skill.summarize(listOf(page(1, words = 200)), depth = SummaryDepth.BRIEF)
        assertTrue(res is SummaryOutcome.Success)
        val s = res as SummaryOutcome.Success
        assertFalse(s.usedMapReduce)
        assertEquals(SummaryMode.DIRECT, s.mode)
        assertTrue(s.aiGenerated)
        assertEquals("page 1", s.sourceRangeLabel)
        assertEquals("AI-generated summary of page 1, verify important facts", s.disclosureLabel)
        assertEquals(1, s.chunkCount)
        assertEquals(1, engine.loadCalls)
        assertEquals(1, engine.prompts.size)
        assertTrue(engine.prompts[0].second.systemPrompt!!.length < 600) // well under ~150 tokens
    }

    @Test
    fun multiChunkUsesMapReduceAndReportsProgress() = runBlocking {
        val engine = FakeLlmEngine { i, _, _ -> listOf("Part$i summary") }
        val skill = DocumentSummarySkill(
            llmEngine = engine,
            modelStateProvider = { ModelState.Ready("/fake/model.gguf", "q4") },
        )
        val pages = (1..5).map { page(it, words = 450) }
        val progress = mutableListOf<SummaryProgress>()
        val res = skill.summarize(pages, depth = SummaryDepth.DETAILED, onProgress = { progress.add(it) })
        assertTrue(res is SummaryOutcome.Success)
        val s = res as SummaryOutcome.Success
        assertTrue(s.usedMapReduce)
        assertEquals(SummaryMode.MAP_REDUCE, s.mode)
        assertTrue(s.aiGenerated)
        assertEquals("pages 1-5", s.sourceRangeLabel)
        assertEquals("AI-generated summary of pages 1-5, verify important facts", s.disclosureLabel)
        assertTrue(s.chunkCount >= 3)
        assertEquals(s.chunkCount + 1, engine.prompts.size) // N map + 1 reduce
        assertTrue(progress.isNotEmpty())
        assertEquals(s.chunkCount + 1, progress.last().chunkIndex)
        assertTrue(progress.last().phase.contains("Combining", ignoreCase = true))
    }

    @Test
    fun enforcesPageCapWithTimeEstimateWithoutLoadingModel() = runBlocking {
        val engine = FakeLlmEngine()
        val skill = DocumentSummarySkill(
            llmEngine = engine,
            modelStateProvider = { ModelState.Ready("/fake/model.gguf", "q4") },
            config = SummaryConfig(maxPagesWithoutPrompt = 10),
        )
        val pages = (1..30).map { page(it, words = 200) }
        val res = skill.summarize(pages)
        assertTrue(res is SummaryOutcome.ExceedsCap)
        val cap = res as SummaryOutcome.ExceedsCap
        assertEquals(30, cap.pageCount)
        assertEquals(10, cap.maxPages)
        assertTrue(cap.estimatedSeconds > 0)
        assertEquals(0, engine.loadCalls)
    }

    @Test
    fun respectsPageRangeFocusSectionAndOcrNotice() = runBlocking {
        val engine = FakeLlmEngine()
        val skill = DocumentSummarySkill(
            llmEngine = engine,
            modelStateProvider = { ModelState.Ready("/fake/model.gguf", "q4") },
        )
        val pages = listOf(
            page(1, 50, prefix = "Intro section"),
            page(2, 50, prefix = "Refund Policy terms", ocr = true),
            page(3, 50, prefix = "Appendix notes"),
        )
        val res = skill.summarize(
            pages = pages,
            pageRange = PageRange(1, 2),
            focusSection = "Refund Policy",
        )
        assertTrue(res is SummaryOutcome.Success)
        val s = res as SummaryOutcome.Success
        assertEquals(1, s.pageCount)
        assertEquals("page 2", s.sourceRangeLabel)
        assertTrue(s.containsOcrText)
        assertEquals(OCR_VERIFICATION_NOTICE, s.ocrNotice)

        // Check section label formatting for DOCX/TXT
        val secPages = listOf(
            DocumentPage("d", 2, "a", kind = PageKind.SECTION),
            DocumentPage("d", 3, "b", kind = PageKind.SECTION),
            DocumentPage("d", 5, "c", kind = PageKind.SECTION),
        )
        assertEquals("sections 2-3, 5", formatSourceRangeLabel(secPages))
    }

    @Test
    fun cancelStopsMidStreamAndFreesContext() = runBlocking {
        var tokens = 0
        val engine = FakeLlmEngine { _, _, _ -> listOf("t1 ", "t2 ", "t3 ", "t4 ", "t5 ") }
        val skill = DocumentSummarySkill(
            llmEngine = engine,
            modelStateProvider = { ModelState.Ready("/fake/model.gguf", "q4") },
        )
        val res = skill.summarize(
            pages = listOf(page(1, 100)),
            isCancelled = { ++tokens >= 2 },
        )
        assertTrue(res is SummaryOutcome.Cancelled)
        assertEquals(1, engine.freeContextCalls)
    }

    @Test
    fun returnsTypedModelUnavailableWhenMissingOrDownloading() = runBlocking {
        val engine = FakeLlmEngine()
        val missing = DocumentSummarySkill(engine, { ModelState.NotInstalled }).summarize(listOf(page(1, 50)))
        assertTrue(missing is SummaryOutcome.ModelUnavailable)
        assertEquals(ModelState.NotInstalled, (missing as SummaryOutcome.ModelUnavailable).modelState)
        assertEquals(0, engine.loadCalls)

        val dl = DocumentSummarySkill(
            engine,
            { ModelState.Downloading(0.45f, 450, 1000) }
        ).summarize(listOf(page(1, 50)))
        assertTrue(dl is SummaryOutcome.ModelUnavailable)
        assertTrue((dl as SummaryOutcome.ModelUnavailable).message.contains("45%"))
        assertEquals(0, engine.loadCalls)
    }
}
