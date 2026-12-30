package io.github.premkumar4701.dailytool.domain.skills.registry.dispatch

import io.github.premkumar4701.dailytool.core.common.RecoveryAction
import io.github.premkumar4701.dailytool.core.common.SkillExecutionResult
import io.github.premkumar4701.dailytool.core.storage.search.PageKind
import io.github.premkumar4701.dailytool.domain.skills.DiffOp
import io.github.premkumar4701.dailytool.domain.skills.PatchProposal
import io.github.premkumar4701.dailytool.domain.skills.SmartPatchOutcome
import io.github.premkumar4701.dailytool.domain.skills.SummaryOutcome
import io.github.premkumar4701.dailytool.domain.skills.executors.DocumentSearchSkillOutput
import io.github.premkumar4701.dailytool.domain.skills.executors.IMAGE_BACKGROUND_UNSUPPORTED_WARNING
import io.github.premkumar4701.dailytool.domain.skills.executors.createSkillDispatcher
import io.github.premkumar4701.dailytool.domain.skills.executors.inpaintNotices
import io.github.premkumar4701.dailytool.domain.skills.executors.kbBudgetMissWarning
import io.github.premkumar4701.dailytool.domain.skills.executors.removeBackgroundWarnings
import io.github.premkumar4701.dailytool.domain.skills.registry.SkillRegistry
import io.github.premkumar4701.dailytool.domain.skills.registry.model.SearchMode
import io.github.premkumar4701.dailytool.domain.skills.registry.model.SummaryDepth
import io.github.premkumar4701.dailytool.domain.skills.registry.request.SkillExecutionRequest
import io.github.premkumar4701.dailytool.domain.skills.registry.router.RoutingResult
import kotlin.coroutines.Continuation
import kotlin.coroutines.EmptyCoroutineContext
import kotlin.coroutines.startCoroutine
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SkillDispatcherTest {

    private fun <T> runSuspend(block: suspend () -> T): T {
        var result: Result<T>? = null
        block.startCoroutine(object : Continuation<T> {
            override val context = EmptyCoroutineContext
            override fun resumeWith(outcome: Result<T>) {
                result = outcome
            }
        })
        return checkNotNull(result) { "Suspend block did not complete synchronously" }.getOrThrow()
    }

    @Test
    fun `dispatches bound image skills with typed validated requests`() = runSuspend {
        var capturedResize: SkillExecutionRequest.ResizeCompressPhoto? = null
        var capturedPassport: SkillExecutionRequest.PassportPhoto? = null
        var capturedRemoveBg: SkillExecutionRequest.RemoveBackground? = null

        val dispatcher = SkillDispatcher.Builder()
            .bindResizeCompress { req ->
                capturedResize = req
                SkillExecutionResult.Success("resize-ok", "Resized")
            }
            .bindPassportPhoto { req ->
                capturedPassport = req
                SkillExecutionResult.Success("passport-ok", "Passport ready")
            }
            .bindRemoveBackground { req ->
                capturedRemoveBg = req
                SkillExecutionResult.Success("bg-ok", "BG replaced")
            }
            .build()

        assertTrue(dispatcher.hasExecutor(SkillRegistry.ID_RESIZE_COMPRESS_PHOTO))
        assertTrue(dispatcher.hasExecutor(SkillRegistry.ID_PASSPORT_PHOTO))
        assertTrue(dispatcher.hasExecutor(SkillRegistry.ID_REMOVE_BACKGROUND))
        assertFalse(dispatcher.hasExecutor(SkillRegistry.ID_RECOLOR_GARMENT))

        val resizeOut = dispatcher.dispatch(
            RoutingResult.Dispatch(
                skillId = SkillRegistry.ID_RESIZE_COMPRESS_PHOTO,
                slots = mapOf("width" to "35mm", "height" to "45mm", "max_kb" to 50, "background_color" to "white"),
                matchedKeyword = "resize"
            )
        )
        assertTrue(resizeOut.result is SkillExecutionResult.Success)
        assertEquals(413, capturedResize?.widthPx)
        assertEquals(531, capturedResize?.heightPx)
        assertEquals("#FFFFFF", capturedResize?.backgroundColorHex)
        assertTrue(resizeOut.warnings.isEmpty())

        val passportOut = dispatcher.dispatch(
            RoutingResult.Dispatch(
                skillId = SkillRegistry.ID_PASSPORT_PHOTO,
                slots = mapOf("preset_id" to "us", "fit_mode" to "pad"),
                matchedKeyword = "visa photo"
            )
        )
        assertTrue(passportOut.result is SkillExecutionResult.Success)
        assertEquals(600, capturedPassport?.widthPx)
        assertEquals(1, passportOut.warnings.size)
        assertTrue(passportOut.warnings.first().contains("fit_mode"))

        val bgOut = dispatcher.dispatch(
            RoutingResult.Dispatch(
                skillId = SkillRegistry.ID_REMOVE_BACKGROUND,
                slots = mapOf("replacement_color" to "light blue"),
                matchedKeyword = "remove background"
            )
        )
        assertTrue(bgOut.result is SkillExecutionResult.Success)
        assertEquals("#ADD8E6", capturedRemoveBg?.replacementColorHex)
    }

    @Test
    fun `unbound skills return clear not available yet result and preserve warnings`() = runSuspend {
        val dispatcher = SkillDispatcher.Builder().build()
        val unbound = listOf(
            RoutingResult.Dispatch(SkillRegistry.ID_RECOLOR_GARMENT, mapOf("target_color" to "maroon"), "shirt"),
            RoutingResult.Dispatch(SkillRegistry.ID_INPAINT_BLEMISH, mapOf("bounding_box" to listOf(1, 2, 10, 20)), "pimple"),
            RoutingResult.Dispatch(SkillRegistry.ID_SUMMARIZE_DOCUMENT, mapOf("depth" to "brief", "extra_hint" to "abc"), "summary"),
            RoutingResult.Dispatch(SkillRegistry.ID_SEARCH_DOCUMENT, mapOf("query" to "gstin"), "search"),
            RoutingResult.Dispatch(SkillRegistry.ID_SMART_PATCH, mapOf("target_paragraph" to 1, "replacement_text" to "ok"), "para")
        )
        for (dispatch in unbound) {
            val out = dispatcher.dispatch(dispatch)
            assertTrue("Expected PartialFailure for ${dispatch.skillId}", out.result is SkillExecutionResult.PartialFailure)
            val fail = out.result as SkillExecutionResult.PartialFailure
            assertTrue("Expected 'not available yet' in '${fail.reason}'", fail.reason.contains("not available yet"))
            assertEquals(RecoveryAction.PROMPT_USER_FOR_PARAMS, fail.recoveryAction)
            if (dispatch.skillId == SkillRegistry.ID_SUMMARIZE_DOCUMENT) {
                assertEquals(1, out.warnings.size)
                assertTrue(out.warnings.first().contains("extra_hint"))
            }
        }
    }

    @Test
    fun `invalid request returns validation failure without calling executor`() = runSuspend {
        var called = false
        val dispatcher = SkillDispatcher.Builder()
            .bindResizeCompress {
                called = true
                SkillExecutionResult.Success("ok", "ok")
            }
            .build()

        val out = dispatcher.dispatch(
            RoutingResult.Dispatch(
                skillId = SkillRegistry.ID_RESIZE_COMPRESS_PHOTO,
                slots = mapOf("min_kb" to 100, "max_kb" to 50),
                matchedKeyword = "compress"
            )
        )
        assertFalse(called)
        assertTrue(out.result is SkillExecutionResult.PartialFailure)
        val fail = out.result as SkillExecutionResult.PartialFailure
        assertTrue(fail.reason.contains("min_kb"))
        assertEquals(RecoveryAction.PROMPT_USER_FOR_PARAMS, fail.recoveryAction)
    }

    @Test
    fun `executor exception maps to Unrecoverable`() = runSuspend {
        val dispatcher = SkillDispatcher.Builder()
            .bindRemoveBackground {
                error("boom")
            }
            .build()

        val out = dispatcher.dispatch(
            RoutingResult.Dispatch(
                skillId = SkillRegistry.ID_REMOVE_BACKGROUND,
                slots = mapOf("replacement_color" to "white"),
                matchedKeyword = "remove background"
            )
        )
        assertTrue(out.result is SkillExecutionResult.Unrecoverable)
        assertTrue((out.result as SkillExecutionResult.Unrecoverable).userMessage.contains("boom"))
    }

    @Test
    fun `dispatcher lifts typed notices and warnings from success and partial failure metadata`() = runSuspend {
        val fakeSummary = SummaryOutcome.Success(
            summaryText = "Short summary.",
            depth = SummaryDepth.BRIEF,
            pageCount = 2,
            chunkCount = 1,
            elapsedMs = 100L,
            estimatedSeconds = 5,
            usedMapReduce = false,
            containsOcrText = true,
            ocrNotice = "OCR verify",
            focusSection = null,
            pageRange = null,
            sourceRangeLabel = "pages 1-2",
        )
        val fakeSearch = DocumentSearchSkillOutput(
            query = "total",
            mode = SearchMode.EXACT,
            hits = emptyList(),
            truncated = true,
            elapsedMs = 2L,
            summary = "ok",
            containsOcrText = true,
            ocrNotice = "OCR verify",
            warnings = listOf("Search results were truncated to the maximum limit."),
        )
        val fakePatch = SmartPatchOutcome.Proposed(
            PatchProposal(
                paragraphIndex = 2,
                requestedParagraph = 2,
                requestedPage = 1,
                resolvedFromPageLocal = true,
                pageNum = 1,
                pageKind = PageKind.PAGE,
                beforeText = "old",
                afterText = "new",
                diffTokens = listOf(io.github.premkumar4701.dailytool.domain.skills.DiffToken(DiffOp.INSERT, "new")),
                diffText = "[+new+]",
                warnings = listOf("Resolved Page 1 paragraph #2 to global paragraph #2."),
                locationLabel = "Page 1, paragraph #2",
            )
        )
        val fakeOcrRefusal = SmartPatchOutcome.RefusedOcrOnly(
            paragraphIndex = 1,
            pageNum = 1,
            pageKind = PageKind.PAGE,
            suggestedText = "replacement",
            reason = "OCR-only paragraph",
        )
        val fakeLargeInpaintMeta = object : SkillDispatchMetadata {
            override val warnings: List<String> = listOf("Large fill area", "duplicate")
            override val notices: List<SkillNotice> = listOf(SkillNotice.LargeArea)
        }

        val dispatcher = SkillDispatcher.Builder()
            .bindSummarizeDocument { SkillExecutionResult.Success(fakeSummary, "done") }
            .bindSearchDocument { SkillExecutionResult.Success(fakeSearch, "done") }
            .bindSmartPatch { req ->
                if (req.targetParagraph == 1) {
                    SkillExecutionResult.PartialFailure(fakeOcrRefusal, fakeOcrRefusal.reason, RecoveryAction.PROMPT_USER_FOR_PARAMS)
                } else {
                    SkillExecutionResult.Success(fakePatch, "proposed")
                }
            }
            .bindInpaintBlemish {
                SkillExecutionResult.Success(fakeLargeInpaintMeta, "inpainted")
            }
            .build()

        val sumOut = dispatcher.dispatch(RoutingResult.Dispatch(SkillRegistry.ID_SUMMARIZE_DOCUMENT, emptyMap(), "summary"))
        assertEquals(
            listOf(SkillNotice.AiGeneratedSummary("pages 1-2"), SkillNotice.OcrVerify),
            sumOut.notices
        )

        val searchOut = dispatcher.dispatch(RoutingResult.Dispatch(SkillRegistry.ID_SEARCH_DOCUMENT, mapOf("query" to "total"), "search"))
        assertEquals(listOf(SkillNotice.OcrVerify), searchOut.notices)
        assertTrue(searchOut.warnings.any { it.contains("truncated") })

        val patchOut = dispatcher.dispatch(
            RoutingResult.Dispatch(SkillRegistry.ID_SMART_PATCH, mapOf("target_paragraph" to 2, "replacement_text" to "new"), "patch")
        )
        assertEquals(listOf(SkillNotice.EditedCopy), patchOut.notices)
        assertTrue(patchOut.warnings.any { it.contains("Resolved Page 1") })

        val refuseOut = dispatcher.dispatch(
            RoutingResult.Dispatch(SkillRegistry.ID_SMART_PATCH, mapOf("target_paragraph" to 1, "replacement_text" to "x"), "patch")
        )
        assertEquals(listOf(SkillNotice.OcrCopyOnly), refuseOut.notices)

        val inpaintOut = dispatcher.dispatch(
            RoutingResult.Dispatch(SkillRegistry.ID_INPAINT_BLEMISH, mapOf("bounding_box" to listOf(1, 2, 100, 120)), "remove")
        )
        assertEquals(listOf(SkillNotice.LargeArea), inpaintOut.notices)
        assertTrue(inpaintOut.warnings.contains("Large fill area"))
    }

    @Test
    fun `gap fix helpers emit KB miss warning, unsupported image bg warning, and large area notice`() {
        assertEquals(null, kbBudgetMissWarning(sizeKb = 48.0, quality = 85, maxKb = 50, withinTargetBudget = true))
        val miss = kbBudgetMissWarning(sizeKb = 63.4, quality = 15, maxKb = 50, withinTargetBudget = false)
        assertTrue(miss != null && miss.contains("63.4") && miss.contains("50 KB"))

        assertTrue(removeBackgroundWarnings(null).isEmpty())
        assertTrue(removeBackgroundWarnings("   ").isEmpty())
        assertEquals(
            listOf(IMAGE_BACKGROUND_UNSUPPORTED_WARNING),
            removeBackgroundWarnings("beach.jpg")
        )

        assertTrue(inpaintNotices(hasLargeArea = false).isEmpty())
        assertEquals(listOf(SkillNotice.LargeArea), inpaintNotices(hasLargeArea = true))
    }

    @Test
    fun `createSkillDispatcher leaves skills unbound when dependencies are omitted`() = runSuspend {
        val empty = createSkillDispatcher()
        for (skill in SkillRegistry.ACTION_SKILLS) {
            assertFalse("Expected ${skill.id} unbound when no deps given", empty.hasExecutor(skill.id))
        }
    }
}
