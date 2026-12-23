package io.github.premkumar4701.dailytool.domain.skills.registry.router

import io.github.premkumar4701.dailytool.domain.skills.registry.SkillRegistry
import io.github.premkumar4701.dailytool.domain.skills.registry.table.PassportPresetTable
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SkillPreRouterTest {

    @Test
    fun `unsupported check runs before resize compress skill`() {
        val zipResult = SkillPreRouter.route("can you compress this word doc into a zip file for me?")
        assertTrue("Expected Unsupported(zip_compress) but got $zipResult", zipResult is RoutingResult.Unsupported)
        assertEquals("zip_compress", (zipResult as RoutingResult.Unsupported).capability.id)

        val rangeResult = SkillPreRouter.route("compress photo between 20 and 50 KB")
        assertTrue("Expected Dispatch but got $rangeResult", rangeResult is RoutingResult.Dispatch)
        val dispatch = rangeResult as RoutingResult.Dispatch
        assertEquals(SkillRegistry.ID_RESIZE_COMPRESS_PHOTO, dispatch.skillId)
        assertEquals(20, dispatch.slots["min_kb"])
        assertEquals(50, dispatch.slots["max_kb"])
    }

    @Test
    fun `resize compress photo dispatches with dimension conversion and rejects empty slots`() {
        val dispatched = SkillPreRouter.route("resize photo to 35x45mm under 50kb pad white") as RoutingResult.Dispatch
        assertEquals(SkillRegistry.ID_RESIZE_COMPRESS_PHOTO, dispatched.skillId)
        assertEquals("413px", dispatched.slots["width"])
        assertEquals("531px", dispatched.slots["height"])
        assertEquals(50, dispatched.slots["max_kb"])
        assertEquals("pad", dispatched.slots["fit_mode"])
        assertEquals("#FFFFFF", dispatched.slots["pad_color"])

        val missing = SkillPreRouter.route("resize photo please")
        assertTrue("Expected NeedClarification but got $missing", missing is RoutingResult.NeedClarification)
        val clarify = missing as RoutingResult.NeedClarification
        assertEquals(SkillRegistry.ID_RESIZE_COMPRESS_PHOTO, clarify.skillId)
        assertTrue(clarify.missingSlots.contains("max_kb"))
    }

    @Test
    fun `passport photo missing preset asks clarification using allowedValues`() {
        val result = SkillPreRouter.route("make this a passport photo")
        assertTrue("Expected NeedClarification but got $result", result is RoutingResult.NeedClarification)
        val clarify = result as RoutingResult.NeedClarification
        assertEquals(SkillRegistry.ID_PASSPORT_PHOTO, clarify.skillId)
        assertEquals(PassportPresetTable.ALL_IDS, clarify.options)
    }

    @Test
    fun `vague commands with no skill match never dispatch`() {
        val vague = listOf(
            "fix the photo",
            "make it presentable",
            "change it to blue",
            "remove that thing",
            "can you sort this out for me",
            "Fix this",
            "Remove everything",
            "Make it better and smaller"
        )
        for (prompt in vague) {
            val result = SkillPreRouter.route(prompt)
            assertFalse(
                "Vague command '$prompt' must NOT dispatch, got $result",
                result is RoutingResult.Dispatch
            )
        }
    }

    @Test
    fun `slot extractor handles coordinates, quotes, ordinals, pages, and color priority`() {
        assertEquals(listOf(120, 300, 190, 340), SlotExtractor.extractBoundingBox("scratch at x1=120 y1=300 x2=190 y2=340"))
        assertEquals(listOf(412, 580, 448, 616), SlotExtractor.extractBoundingBox("pimple on chin box 412, 580, 448, 616"))
        assertEquals(listOf(210, 640, 255, 685), SlotExtractor.extractBoundingBox("spot coords 210 640 255 685"))
        assertEquals(listOf(120, 240, 180, 300), SlotExtractor.extractBoundingBox("inside bounding box [120, 240, 180, 300]"))

        assertEquals(2, SlotExtractor.extractParagraphNumber("""swap the second paragraph of page 2 with: "Effective date is 1 January 2027.""""))
        assertEquals(2, SlotExtractor.extractPageNumber("""swap the second paragraph of page 2 with: "Effective date is 1 January 2027.""""))
        assertEquals("Effective date is 1 January 2027.", SlotExtractor.extractReplacementText("""swap the second paragraph of page 2 with: "Effective date is 1 January 2027.""""))

        assertEquals("#800000", SlotExtractor.extractColor("make my top maroon instead of grey")?.hex)
    }

    @Test
    fun `hinglish commands route cleanly`() {
        val recolor = SkillPreRouter.route("meri shirt ka rang navy blue badlo")
        assertTrue("Expected Dispatch for recolor, got $recolor", recolor is RoutingResult.Dispatch)
        assertEquals(SkillRegistry.ID_RECOLOR_GARMENT, (recolor as RoutingResult.Dispatch).skillId)
        assertEquals("#000080", recolor.slots["target_color"])

        val summarize = SkillPreRouter.route("is document ki summary do detail mein")
        assertTrue("Expected Dispatch for summarize, got $summarize", summarize is RoutingResult.Dispatch)
        assertEquals("detailed", (summarize as RoutingResult.Dispatch).slots["depth"])

        val shrink = SkillPreRouter.route("photo chota karo under 100kb")
        assertTrue("Expected Dispatch for resize/compress, got $shrink", shrink is RoutingResult.Dispatch)
        assertEquals(SkillRegistry.ID_RESIZE_COMPRESS_PHOTO, (shrink as RoutingResult.Dispatch).skillId)
        assertEquals(100, (shrink as RoutingResult.Dispatch).slots["max_kb"])
    }
}
