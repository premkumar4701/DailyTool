package io.github.premkumar4701.dailytool.domain.skills.registry.request

import io.github.premkumar4701.dailytool.domain.skills.registry.SkillRegistry
import io.github.premkumar4701.dailytool.domain.skills.registry.model.AspectRatio
import io.github.premkumar4701.dailytool.domain.skills.registry.model.FitMode
import io.github.premkumar4701.dailytool.domain.skills.registry.model.PageRange
import io.github.premkumar4701.dailytool.domain.skills.registry.model.ResolvedBox
import io.github.premkumar4701.dailytool.domain.skills.registry.model.SearchMode
import io.github.premkumar4701.dailytool.domain.skills.registry.model.SummaryDepth
import io.github.premkumar4701.dailytool.domain.skills.registry.router.RoutingResult
import io.github.premkumar4701.dailytool.domain.skills.registry.table.PassportPresetTable
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SkillRequestBuilderTest {

    @Test
    fun `builds resize compress request with unit conversion and defaults`() {
        val dispatch = RoutingResult.Dispatch(
            skillId = SkillRegistry.ID_RESIZE_COMPRESS_PHOTO,
            slots = mapOf(
                "width" to "35mm",
                "height" to "45mm",
                "max_kb" to 50,
                "background_color" to "white"
            ),
            matchedKeyword = "resize"
        )
        val result = SkillRequestBuilder.build(dispatch)
        assertTrue("Expected Valid, got $result", result is RequestBuildResult.Valid)
        val req = (result as RequestBuildResult.Valid).request as SkillExecutionRequest.ResizeCompressPhoto
        assertEquals(413, req.widthPx)
        assertEquals(531, req.heightPx)
        assertEquals(50, req.maxKb)
        assertNull(req.minKb)
        assertEquals(FitMode.CROP_TO_FILL, req.fitMode)
        assertEquals("#FFFFFF", req.padColorHex)
        assertEquals("#FFFFFF", req.backgroundColorHex)
    }

    @Test
    fun `builds passport request deriving preset defaults and applying overrides`() {
        val defaultDispatch = RoutingResult.Dispatch(
            skillId = SkillRegistry.ID_PASSPORT_PHOTO,
            slots = mapOf("preset_id" to "us"),
            matchedKeyword = "visa photo"
        )
        val defaultReq = (SkillRequestBuilder.build(defaultDispatch) as RequestBuildResult.Valid).request as SkillExecutionRequest.PassportPhoto
        assertEquals(PassportPresetTable.US, defaultReq.preset)
        assertEquals(600, defaultReq.widthPx)
        assertEquals(600, defaultReq.heightPx)
        assertEquals(AspectRatio(1, 1), defaultReq.aspectRatio)
        assertEquals("#FFFFFF", defaultReq.backgroundColorHex)
        assertEquals(240, defaultReq.maxKb)

        val overrideDispatch = RoutingResult.Dispatch(
            skillId = SkillRegistry.ID_PASSPORT_PHOTO,
            slots = mapOf("preset_id" to "uk", "background_color" to "light grey", "max_kb" to 150, "width" to "2in", "height" to "2in"),
            matchedKeyword = "visa photo"
        )
        val overrideReq = (SkillRequestBuilder.build(overrideDispatch) as RequestBuildResult.Valid).request as SkillExecutionRequest.PassportPhoto
        assertEquals(600, overrideReq.widthPx)
        assertEquals(600, overrideReq.heightPx)
        assertEquals("#D3D3D3", overrideReq.backgroundColorHex)
        assertEquals(150, overrideReq.maxKb)
    }

    @Test
    fun `builds remaining six typed execution requests cleanly`() {
        val recolor = (SkillRequestBuilder.build(
            RoutingResult.Dispatch(SkillRegistry.ID_RECOLOR_GARMENT, mapOf("target_color" to "navy blue"), "shirt")
        ) as RequestBuildResult.Valid).request as SkillExecutionRequest.RecolorGarment
        assertEquals("#000080", recolor.targetColorHex)

        val removeBg = (SkillRequestBuilder.build(
            RoutingResult.Dispatch(SkillRegistry.ID_REMOVE_BACKGROUND, mapOf("replacement_color" to "light blue"), "remove background")
        ) as RequestBuildResult.Valid).request as SkillExecutionRequest.RemoveBackground
        assertEquals("#ADD8E6", removeBg.replacementColorHex)
        assertNull(removeBg.replacementImageId)

        val inpaint = (SkillRequestBuilder.build(
            RoutingResult.Dispatch(SkillRegistry.ID_INPAINT_BLEMISH, mapOf("bounding_box" to listOf(10, 20, 100, 120)), "pimple")
        ) as RequestBuildResult.Valid).request as SkillExecutionRequest.InpaintBlemish
        assertEquals(ResolvedBox(10, 20, 100, 120), inpaint.boundingBox)

        val summarize = (SkillRequestBuilder.build(
            RoutingResult.Dispatch(SkillRegistry.ID_SUMMARIZE_DOCUMENT, emptyMap(), "summary")
        ) as RequestBuildResult.Valid).request as SkillExecutionRequest.SummarizeDocument
        assertEquals(SummaryDepth.BRIEF, summarize.depth)
        assertNull(summarize.focusSection)
        assertNull(summarize.pageRange)

        val search = (SkillRequestBuilder.build(
            RoutingResult.Dispatch(SkillRegistry.ID_SEARCH_DOCUMENT, mapOf("query" to "INV-\\d+", "search_type" to "regex"), "regex")
        ) as RequestBuildResult.Valid).request as SkillExecutionRequest.SearchDocument
        assertEquals(SearchMode.REGEX, search.mode)
        assertEquals("INV-\\d+", search.query)

        val patch = (SkillRequestBuilder.build(
            RoutingResult.Dispatch(SkillRegistry.ID_SMART_PATCH, mapOf("target_paragraph" to 2, "replacement_text" to "Done.", "page" to 3), "replace para")
        ) as RequestBuildResult.Valid).request as SkillExecutionRequest.SmartPatch
        assertEquals(2, patch.targetParagraph)
        assertEquals("Done.", patch.replacementText)
        assertEquals(3, patch.page)
    }

    @Test
    fun `rejects invalid values with clear errors`() {
        val negSize = SkillRequestBuilder.build(
            RoutingResult.Dispatch(SkillRegistry.ID_RESIZE_COMPRESS_PHOTO, mapOf("width" to "-10px", "height" to "100px"), "resize")
        )
        assertTrue(negSize is RequestBuildResult.Invalid)
        assertTrue((negSize as RequestBuildResult.Invalid).errors.any { it.field == "width" && it.message.contains("positive") })

        val minGtMax = SkillRequestBuilder.build(
            RoutingResult.Dispatch(SkillRegistry.ID_RESIZE_COMPRESS_PHOTO, mapOf("min_kb" to 100, "max_kb" to 50), "compress")
        )
        assertTrue(minGtMax is RequestBuildResult.Invalid)
        assertTrue((minGtMax as RequestBuildResult.Invalid).errors.any { it.field == "min_kb" && it.message.contains("greater than") })

        val unknownColor = SkillRequestBuilder.build(
            RoutingResult.Dispatch(SkillRegistry.ID_RECOLOR_GARMENT, mapOf("target_color" to "blurry sparkle"), "shirt")
        )
        assertTrue(unknownColor is RequestBuildResult.Invalid)
        assertTrue((unknownColor as RequestBuildResult.Invalid).errors.any { it.field == "target_color" && it.message.contains("Unknown color") })

        val badBox = SkillRequestBuilder.build(
            RoutingResult.Dispatch(SkillRegistry.ID_INPAINT_BLEMISH, mapOf("bounding_box" to listOf(100, 100, 50, 120)), "pimple")
        )
        assertTrue(badBox is RequestBuildResult.Invalid)
        assertTrue((badBox as RequestBuildResult.Invalid).errors.any { it.field == "bounding_box" })

        val badRegex = SkillRequestBuilder.build(
            RoutingResult.Dispatch(SkillRegistry.ID_SEARCH_DOCUMENT, mapOf("query" to "[unclosed", "search_type" to "regex"), "regex")
        )
        assertTrue(badRegex is RequestBuildResult.Invalid)
        assertTrue((badRegex as RequestBuildResult.Invalid).errors.any { it.field == "query" && it.message.contains("regex") })

        val badPatch = SkillRequestBuilder.build(
            RoutingResult.Dispatch(SkillRegistry.ID_SMART_PATCH, mapOf("target_paragraph" to 0, "replacement_text" to " ", "page" to -1), "para")
        )
        assertTrue(badPatch is RequestBuildResult.Invalid)
        assertEquals(3, (badPatch as RequestBuildResult.Invalid).errors.size)

        val unknownSkill = SkillRequestBuilder.build(
            RoutingResult.Dispatch("tool_unsupported", emptyMap(), "")
        )
        assertTrue(unknownSkill is RequestBuildResult.Invalid)
    }

    @Test
    fun `parses and validates summarize page_range`() {
        val valid = SkillRequestBuilder.build(
            RoutingResult.Dispatch(
                SkillRegistry.ID_SUMMARIZE_DOCUMENT,
                mapOf("depth" to "brief", "page_range" to "1-3"),
                "tldr"
            )
        ) as RequestBuildResult.Valid
        val req = valid.request as SkillExecutionRequest.SummarizeDocument
        assertEquals(PageRange(1, 3), req.pageRange)
        assertTrue(valid.warnings.isEmpty())

        val reversed = SkillRequestBuilder.build(
            RoutingResult.Dispatch(
                SkillRegistry.ID_SUMMARIZE_DOCUMENT,
                mapOf("page_range" to "5-2"),
                "tldr"
            )
        ) as RequestBuildResult.Invalid
        assertTrue(reversed.errors.any { it.field == "page_range" && it.message.contains("<=") })

        val zeroStart = SkillRequestBuilder.build(
            RoutingResult.Dispatch(
                SkillRegistry.ID_SUMMARIZE_DOCUMENT,
                mapOf("page_range" to "0-3"),
                "tldr"
            )
        ) as RequestBuildResult.Invalid
        assertTrue(zeroStart.errors.any { it.field == "page_range" && it.message.contains(">= 1") })

        val negative = SkillRequestBuilder.build(
            RoutingResult.Dispatch(
                SkillRegistry.ID_SUMMARIZE_DOCUMENT,
                mapOf("page_range" to "-1-2"),
                "tldr"
            )
        ) as RequestBuildResult.Invalid
        assertTrue(negative.errors.any { it.field == "page_range" && it.message.contains(">= 1") })

        val malformed = SkillRequestBuilder.build(
            RoutingResult.Dispatch(
                SkillRegistry.ID_SUMMARIZE_DOCUMENT,
                mapOf("page_range" to "pages"),
                "tldr"
            )
        ) as RequestBuildResult.Invalid
        assertTrue(malformed.errors.any { it.field == "page_range" })
    }

    @Test
    fun `emits visible warnings for unhandled non-null slots instead of dropping them`() {
        val result = SkillRequestBuilder.build(
            RoutingResult.Dispatch(
                SkillRegistry.ID_SUMMARIZE_DOCUMENT,
                mapOf("depth" to "brief", "page_range" to "2-4", "unknown_extra" to "abc", "null_extra" to null),
                "summary"
            )
        ) as RequestBuildResult.Valid
        assertEquals(1, result.warnings.size)
        assertTrue(result.warnings.first().contains("unknown_extra"))
        assertTrue(result.warnings.first().contains("abc"))

        val passportExtra = SkillRequestBuilder.build(
            RoutingResult.Dispatch(
                SkillRegistry.ID_PASSPORT_PHOTO,
                mapOf("preset_id" to "us", "fit_mode" to "pad"),
                "passport photo"
            )
        ) as RequestBuildResult.Valid
        assertEquals(1, passportExtra.warnings.size)
        assertTrue(passportExtra.warnings.first().contains("fit_mode"))
    }
}
