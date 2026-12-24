package io.github.premkumar4701.dailytool.domain.skills.registry.router

import io.github.premkumar4701.dailytool.domain.skills.registry.SkillRegistry
import io.github.premkumar4701.dailytool.domain.skills.registry.model.IntentAlternative
import io.github.premkumar4701.dailytool.domain.skills.registry.model.IntentPrediction
import io.github.premkumar4701.dailytool.domain.skills.registry.table.PassportPresetTable
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

private class FakeIntentClassifier(
    private val prediction: IntentPrediction
) : IntentClassifier {
    var lastNormalizedText: String? = null
    var callCount: Int = 0

    override fun classify(normalizedText: String): IntentPrediction {
        callCount++
        lastNormalizedText = normalizedText
        return prediction
    }
}

class SkillPreRouterTest {

    @Test
    fun `normalizer strips fillers punctuation handles plurals typos and hinglish variants`() {
        assertEquals(
            listOf("remove", "background"),
            TextNormalizer.normalizeToTokens("Please remove the background!!")
        )
        assertEquals(
            listOf("background", "hatao"),
            TextNormalizer.normalizeToTokens("pls background hata do")
        )
        assertEquals(
            listOf("background", "hatao"),
            TextNormalizer.normalizeToTokens("background hatado")
        )
        assertEquals(
            listOf("summary"),
            TextNormalizer.normalizeToTokens("Can you give a summaries?")
                .filter { it == "summary" || it == "summaries" }
                .map { TextNormalizer.stem(it) }
        )
        assertTrue(TextNormalizer.tokenMatches("pasport", "passport"))
        assertTrue(TextNormalizer.tokenMatches("sumary", "summary"))
        assertTrue(TextNormalizer.tokenMatches("baclground", "background"))
        assertTrue(TextNormalizer.tokenMatches("scrach", "scratch"))
        assertFalse(TextNormalizer.tokenMatches("bat", "cat"))
    }

    @Test
    fun `hinglish spelling variants route identically`() {
        val variants = listOf(
            "background hatao white",
            "background hata do white",
            "background hatado white"
        )
        for (prompt in variants) {
            val result = SkillPreRouter.route(prompt)
            assertTrue("Expected Dispatch for '$prompt', got $result", result is RoutingResult.Dispatch)
            assertEquals(SkillRegistry.ID_REMOVE_BACKGROUND, (result as RoutingResult.Dispatch).skillId)
            assertEquals("#FFFFFF", result.slots["replacement_color"])
        }
    }

    @Test
    fun `weak keywords require corroboration`() {
        val topAmbiguous = SkillPreRouter.route("make it look better yaar, especially the top part")
        assertTrue("Expected NeedClarification with chips, got $topAmbiguous", topAmbiguous is RoutingResult.NeedClarification)
        assertTrue((topAmbiguous as RoutingResult.NeedClarification).skillId == null)
        assertTrue(topAmbiguous.suggestedActions.isNotEmpty())

        val topCorroborated = SkillPreRouter.route("make my top maroon instead of grey")
        assertTrue("Expected Dispatch, got $topCorroborated", topCorroborated is RoutingResult.Dispatch)
        assertEquals(SkillRegistry.ID_RECOLOR_GARMENT, (topCorroborated as RoutingResult.Dispatch).skillId)
        assertEquals("#800000", topCorroborated.slots["target_color"])

        val spotUnrelated = SkillPreRouter.route("nice spot near the window")
        assertTrue("Expected NeedClarification with chips, got $spotUnrelated", spotUnrelated is RoutingResult.NeedClarification)
        assertTrue((spotUnrelated as RoutingResult.NeedClarification).skillId == null)
        assertTrue(spotUnrelated.suggestedActions.isNotEmpty())

        val spotCorroborated = SkillPreRouter.route("fix the spot at coords 210 640 255 685")
        assertTrue("Expected Dispatch, got $spotCorroborated", spotCorroborated is RoutingResult.Dispatch)
        assertEquals(SkillRegistry.ID_INPAINT_BLEMISH, (spotCorroborated as RoutingResult.Dispatch).skillId)
    }

    @Test
    fun `change the background clarifies for remove_background instead of NoConfidentMatch`() {
        val result = SkillPreRouter.route("change the background")
        assertTrue("Expected NeedClarification, got $result", result is RoutingResult.NeedClarification)
        val clarify = result as RoutingResult.NeedClarification
        assertEquals(SkillRegistry.ID_REMOVE_BACKGROUND, clarify.skillId)
        assertTrue(clarify.question.contains("color", ignoreCase = true))
        assertTrue(clarify.question.contains("image", ignoreCase = true))
        assertEquals(listOf("replacement_color"), clarify.missingSlots)
    }

    @Test
    fun `passport-like commands without country ask for country instead of generic resize`() {
        val withSizeAndKb = SkillPreRouter.route("Format my headshot as a 600x600 square ID photo with a white background under 240 KB")
        assertTrue("Expected NeedClarification(passport), got $withSizeAndKb", withSizeAndKb is RoutingResult.NeedClarification)
        val c1 = withSizeAndKb as RoutingResult.NeedClarification
        assertEquals(SkillRegistry.ID_PASSPORT_PHOTO, c1.skillId)
        assertEquals(PassportPresetTable.ALL_IDS, c1.options)
        assertEquals("#FFFFFF", c1.partialSlots["background_color"])
        assertEquals(240, c1.partialSlots["max_kb"])

        val withRatioAndKb = SkillPreRouter.route("Convert this portrait into a 1:1 visa picture, max 200 KB, white background")
        assertTrue("Expected NeedClarification(passport), got $withRatioAndKb", withRatioAndKb is RoutingResult.NeedClarification)
        val c2 = withRatioAndKb as RoutingResult.NeedClarification
        assertEquals(SkillRegistry.ID_PASSPORT_PHOTO, c2.skillId)
        assertEquals(PassportPresetTable.ALL_IDS, c2.options)
        assertEquals("#FFFFFF", c2.partialSlots["background_color"])
        assertEquals(200, c2.partialSlots["max_kb"])

        val neitherSpecNorCountry = SkillPreRouter.route("make this a passport photo")
        assertTrue("Expected NeedClarification, got $neitherSpecNorCountry", neitherSpecNorCountry is RoutingResult.NeedClarification)
        val clarify = neitherSpecNorCountry as RoutingResult.NeedClarification
        assertEquals(SkillRegistry.ID_PASSPORT_PHOTO, clarify.skillId)
        assertEquals(PassportPresetTable.ALL_IDS, clarify.options)
    }

    @Test
    fun `typo tolerance matches misspelled skill keywords`() {
        val summary = SkillPreRouter.route("pls sumary this doc")
        assertTrue("Expected Dispatch(summarize), got $summary", summary is RoutingResult.Dispatch)
        assertEquals(SkillRegistry.ID_SUMMARIZE_DOCUMENT, (summary as RoutingResult.Dispatch).skillId)

        val passport = SkillPreRouter.route("US pasport photo under 240kb")
        assertTrue("Expected Dispatch(passport), got $passport", passport is RoutingResult.Dispatch)
        assertEquals(SkillRegistry.ID_PASSPORT_PHOTO, (passport as RoutingResult.Dispatch).skillId)
    }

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

    @Test
    fun `intent classifier is invoked only on NoConfidentMatch`() {
        val highConfidence = FakeIntentClassifier(
            IntentPrediction(
                skillId = SkillRegistry.ID_SUMMARIZE_DOCUMENT,
                confidence = 0.88f,
                alternatives = listOf(
                    IntentAlternative(SkillRegistry.ID_SEARCH_DOCUMENT, 0.08f),
                    IntentAlternative(SkillRegistry.ID_SMART_PATCH, 0.04f)
                )
            )
        )
        val routed = SkillPreRouter.route("pls give me the main takeaway here", intentClassifier = highConfidence)
        assertEquals(1, highConfidence.callCount)
        assertEquals("give me main takeaway here", highConfidence.lastNormalizedText)
        assertTrue("Expected Dispatch via classifier, got $routed", routed is RoutingResult.Dispatch)
        assertEquals(SkillRegistry.ID_SUMMARIZE_DOCUMENT, (routed as RoutingResult.Dispatch).skillId)

        val lowConfidence = FakeIntentClassifier(
            IntentPrediction(
                skillId = SkillRegistry.ID_RECOLOR_GARMENT,
                confidence = 0.35f,
                alternatives = listOf(
                    IntentAlternative(SkillRegistry.ID_REMOVE_BACKGROUND, 0.30f),
                    IntentAlternative(SkillRegistry.ID_ASK_CLARIFICATION, 0.20f)
                )
            )
        )
        val lowResult = SkillPreRouter.route("make it presentable", intentClassifier = lowConfidence)
        assertEquals(1, lowConfidence.callCount)
        assertTrue("Expected NoConfidentMatch, got $lowResult", lowResult is RoutingResult.NoConfidentMatch)
        assertEquals(0.35f, (lowResult as RoutingResult.NoConfidentMatch).fallbackPrediction?.confidence)

        val deterministicHit = FakeIntentClassifier(
            IntentPrediction(skillId = SkillRegistry.ID_SUMMARIZE_DOCUMENT, confidence = 0.99f)
        )
        SkillPreRouter.route("US visa photo under 240kb", intentClassifier = deterministicHit)
        assertEquals(0, deterministicHit.callCount)
    }

    @Test
    fun `resize background_color triggers segmentation only when requested`() {
        val noSeg = SkillPreRouter.route("resize to 120x120 for school ID")
        assertTrue("Expected Dispatch, got $noSeg", noSeg is RoutingResult.Dispatch)
        val dNoSeg = noSeg as RoutingResult.Dispatch
        assertEquals(SkillRegistry.ID_RESIZE_COMPRESS_PHOTO, dNoSeg.skillId)
        assertEquals("120px", dNoSeg.slots["width"])
        assertEquals("120px", dNoSeg.slots["height"])
        assertFalse("background_color must be absent when not requested", dNoSeg.slots.containsKey("background_color"))

        val withSeg = SkillPreRouter.route("120x120 with white background")
        assertTrue("Expected NeedClarification with confirmation chips, got $withSeg", withSeg is RoutingResult.NeedClarification)
        val cWithSeg = withSeg as RoutingResult.NeedClarification
        assertEquals("120px", cWithSeg.partialSlots["width"])
        assertEquals("120px", cWithSeg.partialSlots["height"])
        assertEquals("#FFFFFF", cWithSeg.partialSlots["background_color"])
        assertEquals(
            listOf(SkillRegistry.ID_RESIZE_COMPRESS_PHOTO, SkillRegistry.ID_PASSPORT_PHOTO),
            cWithSeg.suggestedActions.map { it.skillId }
        )
    }

    @Test
    fun `unused extracted signals never drop silently`() {
        val recolorWithSize = SkillPreRouter.route("recolor my shirt to navy blue 120x120")
        assertTrue("Expected NeedClarification, got $recolorWithSize", recolorWithSize is RoutingResult.NeedClarification)
        assertTrue((recolorWithSize as RoutingResult.NeedClarification).missingSlots.contains("size"))

        val summarizeWithKb = SkillPreRouter.route("summarize this doc under 50kb")
        assertTrue("Expected NeedClarification, got $summarizeWithKb", summarizeWithKb is RoutingResult.NeedClarification)
        assertTrue((summarizeWithKb as RoutingResult.NeedClarification).missingSlots.contains("max_kb"))

        val removeBgWithRatio = SkillPreRouter.route("remove background light blue 3:5")
        assertTrue("Expected NeedClarification, got $removeBgWithRatio", removeBgWithRatio is RoutingResult.NeedClarification)
        assertTrue((removeBgWithRatio as RoutingResult.NeedClarification).missingSlots.contains("aspect_ratio"))

        val recolorWithBg = SkillPreRouter.route("recolor my shirt to navy blue with white background")
        assertTrue("Expected NeedClarification, got $recolorWithBg", recolorWithBg is RoutingResult.NeedClarification)
        assertTrue((recolorWithBg as RoutingResult.NeedClarification).missingSlots.contains("background_color"))
    }
}
