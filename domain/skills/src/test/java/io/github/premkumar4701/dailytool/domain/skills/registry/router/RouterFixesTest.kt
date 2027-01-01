package io.github.premkumar4701.dailytool.domain.skills.registry.router

import io.github.premkumar4701.dailytool.domain.skills.registry.SkillRegistry
import io.github.premkumar4701.dailytool.domain.skills.registry.model.FileKind
import io.github.premkumar4701.dailytool.domain.skills.registry.table.ColorTable
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class RouterFixesTest {

    @Test
    fun `explicit specs without skill keyword ask confirmation instead of dispatching silently`() {
        val result = SkillPreRouter.route("600x600 under 200kb", fileType = FileKind.IMAGE)
        assertTrue("Expected NeedClarification, got $result", result is RoutingResult.NeedClarification)
        val clarify = result as RoutingResult.NeedClarification
        assertEquals(
            listOf(SkillRegistry.ID_RESIZE_COMPRESS_PHOTO, SkillRegistry.ID_PASSPORT_PHOTO),
            clarify.suggestedActions.map { it.skillId }
        )
        assertTrue(clarify.options.first().contains("600x600"))
        assertTrue(clarify.options.first().contains("200 KB"))
        assertEquals("Make a passport photo", clarify.options[1])
    }

    @Test
    fun `passport-like cues route to passport or ask for country, never generic resize`() {
        val portalNoCountry = SkillPreRouter.route("prepare for govt portal under 150kb", fileType = FileKind.IMAGE)
        assertTrue(portalNoCountry is RoutingResult.NeedClarification)
        assertEquals(SkillRegistry.ID_PASSPORT_PHOTO, (portalNoCountry as RoutingResult.NeedClarification).skillId)

        val embassyWithCountry = SkillPreRouter.route("indian embassy pic offwhite max 100kb", fileType = FileKind.IMAGE)
        assertTrue(embassyWithCountry is RoutingResult.Dispatch)
        val d = embassyWithCountry as RoutingResult.Dispatch
        assertEquals(SkillRegistry.ID_PASSPORT_PHOTO, d.skillId)
        assertEquals("india", d.slots["preset_id"])
        assertEquals("#FAF9F6", d.slots["background_color"])
        assertEquals(100, d.slots["max_kb"])

        assertTrue(ColorTable.isKnown("offwhite"))
    }

    @Test
    fun `unsupported table requires amount markers and does not block file size caps`() {
        val kbCapHinglish = SkillPreRouter.route("resize to 800x1000 px and 300 kb se kam", fileType = FileKind.IMAGE)
        assertTrue("File-size cap must NOT be treated as amount range, got $kbCapHinglish", kbCapHinglish is RoutingResult.Dispatch)
        val d = kbCapHinglish as RoutingResult.Dispatch
        assertEquals(SkillRegistry.ID_RESIZE_COMPRESS_PHOTO, d.skillId)
        assertEquals(300, d.slots["max_kb"])

        val amountRangeRs = SkillPreRouter.route("find amounts greater than rs 50,000", fileType = FileKind.DOCUMENT)
        assertTrue(amountRangeRs is RoutingResult.Unsupported)
        assertEquals("amount_range_search", (amountRangeRs as RoutingResult.Unsupported).capability.id)

        val amountRangeDollar = SkillPreRouter.route("entries over $1000", fileType = FileKind.DOCUMENT)
        assertTrue(amountRangeDollar is RoutingResult.Unsupported)
        assertEquals("amount_range_search", (amountRangeDollar as RoutingResult.Unsupported).capability.id)
    }

    @Test
    fun `parsers handle ordinals, opening-last para, sheet-slide-page, page ranges, focus sections, and query cleaning`() {
        assertEquals(1, SlotExtractor.extractParagraphNumber("edit 1st para"))
        assertEquals(2, SlotExtractor.extractParagraphNumber("update 2nd paragraph"))
        assertEquals(3, SlotExtractor.extractParagraphNumber("replace 3rd para"))
        assertEquals(2, SlotExtractor.extractParagraphNumber("swap second paragraph"))
        assertEquals(1, SlotExtractor.extractParagraphNumber("change opening para"))
        assertEquals(1, SlotExtractor.extractParagraphNumber("replace first para"))
        assertTrue(SlotExtractor.isLastParagraphReference("update the last paragraph"))
        assertFalse(SlotExtractor.isLastParagraphReference("update the 2nd paragraph"))

        assertEquals(1, SlotExtractor.extractPageNumber("on sheet 1"))
        assertEquals(3, SlotExtractor.extractPageNumber("on slide 3"))
        assertEquals(2, SlotExtractor.extractPageNumber("on page 2"))
        assertEquals(4, SlotExtractor.extractPageNumber("pg 4"))

        assertEquals("1-3", SlotExtractor.extractPageRange("tldr of page 1 to 3"))
        assertEquals("2-4", SlotExtractor.extractPageRange("summarize pages 2-4"))
        assertEquals("1-1", SlotExtractor.extractPageRange("summarize page 1"))
        assertEquals("5-5", SlotExtractor.extractPageRange("tldr of pg #5"))

        assertTrue(ReplyLanguageDetector.isBareLanguageDirective("answer in Tamil"))
        assertTrue(ReplyLanguageDetector.isBareLanguageDirective("reply in Tanglish please"))
        assertTrue(ReplyLanguageDetector.isBareLanguageDirective("tamil la sollu"))
        assertFalse(ReplyLanguageDetector.isBareLanguageDirective("explain RAM in Tamil"))
        assertFalse(ReplyLanguageDetector.isBareLanguageDirective("answer in Tamil: what is RAM?"))

        assertEquals("indemnity", SlotExtractor.extractFocusSection("recap of the indemnity part"))
        assertEquals("liability", SlotExtractor.extractFocusSection("summary of the liability clause"))
        assertEquals("payment terms", SlotExtractor.extractFocusSection("gist dedo payment terms ka"))

        assertEquals("lock-in", SlotExtractor.extractSearchQuery("""locate any mention of "lock-in""""))
        assertEquals("gstin", SlotExtractor.extractSearchQuery("""show every line with "gstin""""))
        assertEquals("force majeure", SlotExtractor.extractSearchQuery("""count how many times "force majeure" shows up"""))
        assertEquals("arbitration", SlotExtractor.extractSearchQuery("""ctrl f for "arbitration" in this file"""))
    }

    @Test
    fun `vocabulary families and box-plus-verb rule dispatch accurately`() {
        val boxHinglish = SkillPreRouter.route("120, 300, 180, 360 pe hata do", fileType = FileKind.IMAGE)
        assertTrue("Expected Dispatch(inpaint), got $boxHinglish", boxHinglish is RoutingResult.Dispatch)
        assertEquals(listOf(120, 300, 180, 360), (boxHinglish as RoutingResult.Dispatch).slots["bounding_box"])

        val boxEq = SkillPreRouter.route("clear speck at x1=90 y1=210 x2=135 y2=255", fileType = FileKind.IMAGE)
        assertTrue(boxEq is RoutingResult.Dispatch)
        assertEquals(listOf(90, 210, 135, 255), (boxEq as RoutingResult.Dispatch).slots["bounding_box"])

        val hoodie = SkillPreRouter.route("change my hoodie shade to maroon", fileType = FileKind.IMAGE)
        assertTrue(hoodie is RoutingResult.Dispatch)
        assertEquals(SkillRegistry.ID_RECOLOR_GARMENT, (hoodie as RoutingResult.Dispatch).skillId)
        assertEquals("#800000", hoodie.slots["target_color"])

        val breakdown = SkillPreRouter.route("break down this agreement in detail", fileType = FileKind.DOCUMENT)
        assertTrue(breakdown is RoutingResult.Dispatch)
        assertEquals("detailed", (breakdown as RoutingResult.Dispatch).slots["depth"])

        val ctrlF = SkillPreRouter.route("""ctrl f for "termination"""", fileType = FileKind.DOCUMENT)
        assertTrue(ctrlF is RoutingResult.Dispatch)
        assertEquals("termination", (ctrlF as RoutingResult.Dispatch).slots["query"])
    }

    @Test
    fun `vague sentences and uncorroborated numbers do not false-dispatch`() {
        val vague = listOf(
            "portal status looks weird" to FileKind.IMAGE,
            "clean application looks fine" to FileKind.IMAGE,
            "nice shade of daylight" to FileKind.IMAGE,
            "leave a mark on history" to FileKind.IMAGE,
            "values 10, 20, 30, 40 listed" to FileKind.IMAGE,
            "check dot pattern" to FileKind.IMAGE
        )
        for ((prompt, kind) in vague) {
            val result = SkillPreRouter.route(prompt, fileType = kind)
            assertFalse(
                "Prompt '$prompt' ($kind) must NOT dispatch, got $result",
                result is RoutingResult.Dispatch
            )
        }
    }

    @Test
    fun `explicit resize verbs outrank weak passport cues unless preset or strong passport cue is present`() {
        val collegeApp = SkillPreRouter.route(
            "compress it for the college application portal under 100kb",
            fileType = FileKind.IMAGE
        )
        assertTrue("Expected Dispatch(resize), got $collegeApp", collegeApp is RoutingResult.Dispatch)
        assertEquals(SkillRegistry.ID_RESIZE_COMPRESS_PHOTO, (collegeApp as RoutingResult.Dispatch).skillId)
        assertEquals(100, collegeApp.slots["max_kb"])

        val govtJob = SkillPreRouter.route(
            "shrink for the govt job portal 50kb",
            fileType = FileKind.IMAGE
        )
        assertTrue("Expected Dispatch(resize), got $govtJob", govtJob is RoutingResult.Dispatch)
        assertEquals(SkillRegistry.ID_RESIZE_COMPRESS_PHOTO, (govtJob as RoutingResult.Dispatch).skillId)
        assertEquals(50, govtJob.slots["max_kb"])

        val govtPassport = SkillPreRouter.route(
            "govt portal passport photo",
            fileType = FileKind.IMAGE
        )
        assertTrue("Expected passport skill routing, got $govtPassport", govtPassport is RoutingResult.NeedClarification)
        assertEquals(SkillRegistry.ID_PASSPORT_PHOTO, (govtPassport as RoutingResult.NeedClarification).skillId)
    }
}
