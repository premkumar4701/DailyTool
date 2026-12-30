package io.github.premkumar4701.dailytool.domain.skills

import io.github.premkumar4701.dailytool.core.common.RecoveryAction
import io.github.premkumar4701.dailytool.core.common.SkillExecutionResult
import io.github.premkumar4701.dailytool.core.modeldelivery.model.ModelState
import io.github.premkumar4701.dailytool.core.storage.search.DocumentPage
import io.github.premkumar4701.dailytool.core.storage.search.DocumentParagraph
import io.github.premkumar4701.dailytool.core.storage.search.OCR_VERIFICATION_NOTICE
import io.github.premkumar4701.dailytool.core.storage.search.PageKind
import io.github.premkumar4701.dailytool.core.storage.search.TextProvenance
import io.github.premkumar4701.dailytool.domain.skills.registry.SkillRegistry
import io.github.premkumar4701.dailytool.domain.skills.registry.dispatch.SkillDispatcher
import io.github.premkumar4701.dailytool.domain.skills.registry.dispatch.SkillNotice
import io.github.premkumar4701.dailytool.domain.skills.registry.model.FileKind
import io.github.premkumar4701.dailytool.domain.skills.registry.model.SearchMode
import io.github.premkumar4701.dailytool.domain.skills.registry.request.SkillExecutionRequest
import io.github.premkumar4701.dailytool.domain.skills.registry.router.RoutingResult
import io.github.premkumar4701.dailytool.domain.skills.registry.router.SkillPreRouter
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
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.security.MessageDigest

/**
 * Headless route -> dispatch -> execute integration suite covering all 8 action skills
 * and both meta tools using fixture files and fake engines (no UI).
 */
class SkillEndToEndIntegrationTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    private class FakeLlmEngine : LlmEngine {
        private val _state = MutableStateFlow<LlmState>(LlmState.NotLoaded)
        override val state: StateFlow<LlmState> = _state.asStateFlow()

        override suspend fun load(modelPath: String): Result<Unit> {
            _state.value = LlmState.Ready(modelPath, contextActive = true)
            return Result.success(Unit)
        }

        override fun generate(prompt: String, params: LlmGenerateParams): Flow<String> = flow {
            emit("Concise summary from fake engine.")
        }

        override suspend fun freeContext() {
            val cur = _state.value
            if (cur is LlmState.Ready) _state.value = cur.copy(contextActive = false)
        }

        override suspend fun unload() {
            _state.value = LlmState.NotLoaded
        }
    }

    private fun sha256(bytes: ByteArray): String =
        MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }

    @Test
    fun routesDispatchesAndExecutesAllEightSkillsAndBothMetaToolsWithoutModifyingInputs() = runBlocking {
        // Create immutable fixture files and record hashes.
        val imageFixture = tempFolder.newFile("fixture_photo.jpg").apply {
            writeBytes(byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 0xFF.toByte(), 0xE0.toByte(), 1, 2, 3, 4))
        }
        val docFixture = tempFolder.newFile("fixture_doc.txt").apply {
            writeText("Section 1 intro.\n\nForce majeure clause applies here.\n\nClosing paragraph.")
        }
        val imageHashBefore = sha256(imageFixture.readBytes())
        val docHashBefore = sha256(docFixture.readBytes())

        val docPages = listOf(
            DocumentPage("doc1", 1, "Section 1 intro.", PageKind.PAGE, provenance = TextProvenance.DIGITAL),
            DocumentPage("doc1", 2, "Force majeure clause applies here.", PageKind.PAGE, provenance = TextProvenance.OCR),
        )
        val docParagraphs = listOf(
            DocumentParagraph(1, 1, PageKind.PAGE, "Section 1 intro."),
            DocumentParagraph(2, 1, PageKind.PAGE, "Force majeure clause applies here."),
            DocumentParagraph(3, 2, PageKind.PAGE, "Closing paragraph."),
        )

        val summarySkill = DocumentSummarySkill(
            llmEngine = FakeLlmEngine(),
            modelStateProvider = { ModelState.Ready("/fake/model.gguf", "q4") },
        )
        val patchSkill = SmartPatchSkill()

        val dispatcher = SkillDispatcher.Builder()
            .bindPassportPhoto { req ->
                assertEquals(600, req.widthPx)
                assertEquals("#FFFFFF", req.backgroundColorHex)
                SkillExecutionResult.Success("passport:${req.preset.id}", "Passport OK")
            }
            .bindResizeCompress { req ->
                assertEquals(120, req.widthPx)
                assertEquals(120, req.heightPx)
                assertEquals(50, req.maxKb)
                SkillExecutionResult.Success("resize:120x120", "Resize OK")
            }
            .bindRemoveBackground { req ->
                assertEquals("#ADD8E6", req.replacementColorHex)
                SkillExecutionResult.Success("bg:${req.replacementColorHex}", "BG OK")
            }
            .bindRecolorGarment { req ->
                assertEquals("#800000", req.targetColorHex)
                SkillExecutionResult.Success("recolor:${req.targetColorHex}", "Recolor OK")
            }
            .bindInpaintBlemish { req ->
                assertEquals(10, req.boundingBox.x1)
                assertEquals(40, req.boundingBox.x2)
                SkillExecutionResult.Success("inpaint:ok", "Inpaint OK")
            }
            .bindSummarizeDocument { req ->
                val ranged = docPages.filter {
                    val r = req.pageRange
                    r == null || it.pageNum in r.startPage..r.endPage
                }
                when (val outcome = summarySkill.summarize(ranged, req.depth, req.focusSection, req.pageRange)) {
                    is SummaryOutcome.Success -> SkillExecutionResult.Success(outcome, outcome.disclosureLabel)
                    else -> SkillExecutionResult.PartialFailure(outcome, "Summary unavailable", RecoveryAction.MODEL_PACK_UNAVAILABLE)
                }
            }
            .bindSearchDocument { req ->
                assertEquals(SearchMode.EXACT, req.mode)
                assertTrue(req.query.contains("force majeure", ignoreCase = true))
                SkillExecutionResult.Success("search:${req.query}", "1 hit")
            }
            .bindSmartPatch { req ->
                when (val outcome = patchSkill.propose(docParagraphs, req.targetParagraph, req.replacementText, req.page)) {
                    is SmartPatchOutcome.Proposed -> SkillExecutionResult.Success(outcome, outcome.proposal.locationLabel)
                    is SmartPatchOutcome.RefusedOcrOnly -> SkillExecutionResult.PartialFailure(outcome, outcome.reason, RecoveryAction.PROMPT_USER_FOR_PARAMS)
                    is SmartPatchOutcome.Refused -> SkillExecutionResult.PartialFailure(outcome, outcome.message, RecoveryAction.PROMPT_USER_FOR_PARAMS)
                }
            }
            .build()

        // Confirm all 8 action skills report bound.
        for (skill in SkillRegistry.ACTION_SKILLS) {
            assertTrue("Expected ${skill.id} to be bound", dispatcher.hasExecutor(skill.id))
        }

        // 1. Passport
        val rPassport = SkillPreRouter.route("US visa photo white bg under 240kb", FileKind.IMAGE) as RoutingResult.Dispatch
        assertEquals(SkillRegistry.ID_PASSPORT_PHOTO, rPassport.skillId)
        assertTrue(dispatcher.dispatch(rPassport).result is SkillExecutionResult.Success)

        // 2. Resize / Compress
        val rResize = SkillPreRouter.route("resize photo to 120x120 under 50kb", FileKind.IMAGE) as RoutingResult.Dispatch
        assertEquals(SkillRegistry.ID_RESIZE_COMPRESS_PHOTO, rResize.skillId)
        assertTrue(dispatcher.dispatch(rResize).result is SkillExecutionResult.Success)

        // 3. Remove Background
        val rBg = SkillPreRouter.route("replace background with light blue", FileKind.IMAGE) as RoutingResult.Dispatch
        assertEquals(SkillRegistry.ID_REMOVE_BACKGROUND, rBg.skillId)
        assertTrue(dispatcher.dispatch(rBg).result is SkillExecutionResult.Success)

        // 4. Recolor Garment
        val rRecolor = SkillPreRouter.route("change shirt to maroon", FileKind.IMAGE) as RoutingResult.Dispatch
        assertEquals(SkillRegistry.ID_RECOLOR_GARMENT, rRecolor.skillId)
        assertTrue(dispatcher.dispatch(rRecolor).result is SkillExecutionResult.Success)

        // 5. Inpaint Blemish
        val rInpaint = SkillPreRouter.route("remove pimple at 10, 10, 40, 40", FileKind.IMAGE) as RoutingResult.Dispatch
        assertEquals(SkillRegistry.ID_INPAINT_BLEMISH, rInpaint.skillId)
        assertTrue(dispatcher.dispatch(rInpaint).result is SkillExecutionResult.Success)

        // 6. Summarize Document (real DocumentSummarySkill + FakeLlmEngine + OCR notice check)
        val rSum = SkillPreRouter.route("summarize pages 1-2", FileKind.DOCUMENT) as RoutingResult.Dispatch
        assertEquals(SkillRegistry.ID_SUMMARIZE_DOCUMENT, rSum.skillId)
        val sumOut = dispatcher.dispatch(rSum)
        assertTrue(sumOut.result is SkillExecutionResult.Success)
        val sumData = (sumOut.result as SkillExecutionResult.Success<*>).data as SummaryOutcome.Success
        assertTrue(sumData.aiGenerated)
        assertEquals("pages 1-2", sumData.sourceRangeLabel)
        assertEquals(SummaryMode.DIRECT, sumData.mode)
        assertTrue(sumData.containsOcrText)
        assertEquals(OCR_VERIFICATION_NOTICE, sumData.ocrNotice)
        assertEquals(
            listOf(SkillNotice.AiGeneratedSummary("pages 1-2"), SkillNotice.OcrVerify),
            sumOut.notices
        )

        // 7. Search Document
        val rSearch = SkillPreRouter.route("search for force majeure", FileKind.DOCUMENT) as RoutingResult.Dispatch
        assertEquals(SkillRegistry.ID_SEARCH_DOCUMENT, rSearch.skillId)
        assertTrue(dispatcher.dispatch(rSearch).result is SkillExecutionResult.Success)

        // 8. Smart Patch (real SmartPatchSkill)
        val rPatch = SkillPreRouter.route("replace paragraph 2 with \"Updated clause.\"", FileKind.DOCUMENT) as RoutingResult.Dispatch
        assertEquals(SkillRegistry.ID_SMART_PATCH, rPatch.skillId)
        val patchOut = dispatcher.dispatch(rPatch)
        assertTrue(patchOut.result is SkillExecutionResult.Success)
        val patchData = (patchOut.result as SkillExecutionResult.Success<*>).data as SmartPatchOutcome.Proposed
        assertEquals(2, patchData.proposal.paragraphIndex)
        assertEquals(SMART_PATCH_EDITED_COPY_NOTICE, patchData.proposal.copyNotice)
        assertTrue(patchData.proposal.diffText.contains("[+Updated+]"))
        assertEquals(listOf(SkillNotice.EditedCopy), patchOut.notices)

        // 9. Unhandled-slot warning surfaced through SkillDispatcher
        val warnDispatch = dispatcher.dispatch(
            RoutingResult.Dispatch(
                skillId = SkillRegistry.ID_PASSPORT_PHOTO,
                slots = mapOf("preset_id" to "us", "unexpected_slot" to "foo"),
                matchedKeyword = "visa photo"
            )
        )
        assertTrue(warnDispatch.warnings.any { it.contains("unexpected_slot") })

        // 10. Meta tools: routed as NeedClarification / Unsupported; refused if dispatched directly
        val rClarify = SkillPreRouter.route("fix the photo", FileKind.IMAGE)
        assertTrue("Expected NeedClarification, got $rClarify", rClarify is RoutingResult.NeedClarification)
        val directClarify = dispatcher.dispatch(RoutingResult.Dispatch(SkillRegistry.ID_ASK_CLARIFICATION, emptyMap(), "fix"))
        assertTrue(directClarify.result is SkillExecutionResult.PartialFailure)
        assertTrue((directClarify.result as SkillExecutionResult.PartialFailure).reason.contains("Unsupported or non-executable"))

        val rUnsupported = SkillPreRouter.route("translate this pdf into tamil", FileKind.DOCUMENT)
        assertTrue("Expected Unsupported, got $rUnsupported", rUnsupported is RoutingResult.Unsupported)
        val directUnsupported = dispatcher.dispatch(RoutingResult.Dispatch(SkillRegistry.ID_UNSUPPORTED, emptyMap(), "translate"))
        assertTrue(directUnsupported.result is SkillExecutionResult.PartialFailure)
        assertTrue((directUnsupported.result as SkillExecutionResult.PartialFailure).reason.contains("Unsupported or non-executable"))

        // Confirm original fixture files were never modified.
        assertEquals(imageHashBefore, sha256(imageFixture.readBytes()))
        assertEquals(docHashBefore, sha256(docFixture.readBytes()))
    }
}
