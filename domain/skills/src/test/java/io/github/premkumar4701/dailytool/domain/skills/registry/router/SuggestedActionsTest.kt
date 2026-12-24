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
}
