package io.github.premkumar4701.dailytool.domain.skills.registry.router

import io.github.premkumar4701.dailytool.domain.skills.registry.SkillRegistry
import io.github.premkumar4701.dailytool.domain.skills.registry.model.FileKind
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SuggestedActionsTest {

    @Test
    fun `returns expected action chips per file type`() {
        val imageIds = SuggestedActions.forFileType(FileKind.IMAGE).map { it.skillId }
        assertEquals(
            listOf(
                SkillRegistry.ID_PASSPORT_PHOTO,
                SkillRegistry.ID_RESIZE_COMPRESS_PHOTO,
                SkillRegistry.ID_REMOVE_BACKGROUND,
                SkillRegistry.ID_RECOLOR_GARMENT,
                SkillRegistry.ID_INPAINT_BLEMISH
            ),
            imageIds
        )

        val docIds = SuggestedActions.forFileType(FileKind.DOCUMENT).map { it.skillId }
        assertEquals(
            listOf(
                SkillRegistry.ID_SUMMARIZE_DOCUMENT,
                SkillRegistry.ID_SEARCH_DOCUMENT,
                SkillRegistry.ID_SMART_PATCH
            ),
            docIds
        )

        assertEquals(8, SuggestedActions.forFileType(FileKind.UNKNOWN).size)
    }

    @Test
    fun `NoConfidentMatch returns NeedClarification with file-type chips without calling a model`() {
        val imageResult = SkillPreRouter.route("make it look nice", fileType = FileKind.IMAGE)
        assertTrue(imageResult is RoutingResult.NeedClarification)
        val imgClarify = imageResult as RoutingResult.NeedClarification
        assertEquals(SuggestedActions.IMAGE_ACTIONS, imgClarify.suggestedActions)
        assertEquals(SuggestedActions.IMAGE_ACTIONS.map { it.label }, imgClarify.options)

        val docResult = SkillPreRouter.route("do something with it", fileType = FileKind.DOCUMENT)
        assertTrue(docResult is RoutingResult.NeedClarification)
        val docClarify = docResult as RoutingResult.NeedClarification
        assertEquals(SuggestedActions.DOCUMENT_ACTIONS, docClarify.suggestedActions)
    }

    @Test
    fun `tapping a chip starts the skill with slot gate asking only what is missing`() {
        val passportEmpty = SuggestedActions.startSkill(SkillRegistry.ID_PASSPORT_PHOTO)
        assertTrue(passportEmpty is RoutingResult.NeedClarification)
        assertEquals(listOf("preset_id"), (passportEmpty as RoutingResult.NeedClarification).missingSlots)

        val passportWithCountry = SuggestedActions.startSkill(SkillRegistry.ID_PASSPORT_PHOTO, "for US")
        assertTrue(passportWithCountry is RoutingResult.Dispatch)
        assertEquals("us", (passportWithCountry as RoutingResult.Dispatch).slots["preset_id"])

        val recolorWithColor = SuggestedActions.startSkill(SkillRegistry.ID_RECOLOR_GARMENT, "navy blue")
        assertTrue(recolorWithColor is RoutingResult.Dispatch)
        assertEquals("#000080", (recolorWithColor as RoutingResult.Dispatch).slots["target_color"])

        val recolorEmpty = SuggestedActions.startSkill(SkillRegistry.ID_RECOLOR_GARMENT)
        assertTrue(recolorEmpty is RoutingResult.NeedClarification)
        assertEquals(listOf("target_color"), (recolorEmpty as RoutingResult.NeedClarification).missingSlots)
    }

    @Test
    fun `general synonym additions route indirect phrases`() {
        val gist = SkillPreRouter.route("give me the gist", fileType = FileKind.DOCUMENT)
        assertTrue("Expected Dispatch(summarize), got $gist", gist is RoutingResult.Dispatch)
        assertEquals(SkillRegistry.ID_SUMMARIZE_DOCUMENT, (gist as RoutingResult.Dispatch).skillId)

        val shrink = SkillPreRouter.route("shrink it to 80kb", fileType = FileKind.IMAGE)
        assertTrue("Expected Dispatch(resize_compress), got $shrink", shrink is RoutingResult.Dispatch)
        assertEquals(SkillRegistry.ID_RESIZE_COMPRESS_PHOTO, (shrink as RoutingResult.Dispatch).skillId)
        assertEquals(80, shrink.slots["max_kb"])

        val paint = SkillPreRouter.route("paint my shirt forest green", fileType = FileKind.IMAGE)
        assertTrue("Expected Dispatch(recolor), got $paint", paint is RoutingResult.Dispatch)
        assertEquals(SkillRegistry.ID_RECOLOR_GARMENT, (paint as RoutingResult.Dispatch).skillId)
        assertEquals("#228B22", paint.slots["target_color"])

        val mention = SkillPreRouter.route("is there any penalty mentioned?", fileType = FileKind.DOCUMENT)
        assertTrue("Expected Dispatch(search), got $mention", mention is RoutingResult.Dispatch)
        assertEquals(SkillRegistry.ID_SEARCH_DOCUMENT, (mention as RoutingResult.Dispatch).skillId)
        assertEquals("penalty", mention.slots["query"])
    }

    @Test
    fun `generic weak synonyms must not false-dispatch on vague sentences`() {
        val cases = listOf(
            "is there any way to fix this" to FileKind.DOCUMENT,
            "is there any way to fix this" to FileKind.IMAGE,
            "paint a picture of it" to FileKind.IMAGE,
            "scale it up somehow" to FileKind.IMAGE,
            "what is the wording of this?" to FileKind.IMAGE,
            "nice studio background" to FileKind.IMAGE
        )
        for ((prompt, kind) in cases) {
            val result = SkillPreRouter.route(prompt, fileType = kind)
            assertTrue(
                "Prompt '$prompt' ($kind) must NOT dispatch, got $result",
                result is RoutingResult.NeedClarification && result.skillId == null
            )
        }
    }

    @Test
    fun `file kind guards prevent cross-type dispatch and return attached file chips`() {
        val docSkillOnImage = SkillPreRouter.route("summarize this contract", fileType = FileKind.IMAGE)
        assertTrue(docSkillOnImage is RoutingResult.NeedClarification)
        val imgClarify = docSkillOnImage as RoutingResult.NeedClarification
        assertEquals(SuggestedActions.IMAGE_ACTIONS, imgClarify.suggestedActions)
        assertTrue(imgClarify.question.contains("document", ignoreCase = true))
        assertTrue(imgClarify.question.contains("image", ignoreCase = true))

        val imgSkillOnDoc = SkillPreRouter.route("resize to 120x120 under 50kb", fileType = FileKind.DOCUMENT)
        assertTrue(imgSkillOnDoc is RoutingResult.NeedClarification)
        val docClarify = imgSkillOnDoc as RoutingResult.NeedClarification
        assertEquals(SuggestedActions.DOCUMENT_ACTIONS, docClarify.suggestedActions)
        assertTrue(docClarify.question.contains("image", ignoreCase = true))
        assertTrue(docClarify.question.contains("document", ignoreCase = true))

        val explicitSpecOnDoc = SkillPreRouter.route("120x120", fileType = FileKind.DOCUMENT)
        assertTrue(explicitSpecOnDoc is RoutingResult.NeedClarification)
        assertEquals(SuggestedActions.DOCUMENT_ACTIONS, (explicitSpecOnDoc as RoutingResult.NeedClarification).suggestedActions)

        val wrongChip = SuggestedActions.startSkill(SkillRegistry.ID_SUMMARIZE_DOCUMENT, "", FileKind.IMAGE)
        assertTrue(wrongChip is RoutingResult.NeedClarification)
        assertEquals(SuggestedActions.IMAGE_ACTIONS, (wrongChip as RoutingResult.NeedClarification).suggestedActions)
    }

    @Test
    fun `unclosed trailing quote in smart patch still extracts replacement text`() {
        val extracted = SlotExtractor.extractReplacementText("swap paragraph 2 with \"Notice period is 30 calendar days.")
        assertEquals("Notice period is 30 calendar days.", extracted)
    }
}
