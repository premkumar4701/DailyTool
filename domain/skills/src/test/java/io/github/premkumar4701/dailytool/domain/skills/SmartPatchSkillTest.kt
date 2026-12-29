package io.github.premkumar4701.dailytool.domain.skills

import io.github.premkumar4701.dailytool.core.storage.search.DocumentParagraph
import io.github.premkumar4701.dailytool.core.storage.search.PageKind
import io.github.premkumar4701.dailytool.core.storage.search.TextProvenance
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class SmartPatchSkillTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    private fun para(
        index: Int,
        page: Int,
        text: String,
        kind: PageKind = PageKind.SECTION,
        provenance: TextProvenance = TextProvenance.DIGITAL,
    ) = DocumentParagraph(index = index, pageNum = page, kind = kind, text = text, provenance = provenance)

    @Test
    fun resolvesGlobalAndPageLocalParagraphIndexesAndBuildsDiff() {
        val paras = listOf(
            para(1, 1, "Intro paragraph one."),
            para(2, 1, "Second paragraph on section one."),
            para(3, 2, "The quick brown fox jumps."),
            para(4, 2, "Closing sentence."),
        )
        val skill = SmartPatchSkill()

        // Global lookup
        val globalRes = skill.propose(paras, targetParagraph = 3, replacementText = "The slow brown fox leaps.", page = null)
        assertTrue(globalRes is SmartPatchOutcome.Proposed)
        val gp = (globalRes as SmartPatchOutcome.Proposed).proposal
        assertEquals(3, gp.paragraphIndex)
        assertFalse(gp.resolvedFromPageLocal)
        assertEquals("The [-quick-] [+slow+] brown fox [-jumps.-] [+leaps.+]", gp.diffText)
        assertEquals(SMART_PATCH_EDITED_COPY_NOTICE, gp.copyNotice)

        // Page-local lookup: section 2, paragraph 1 -> global #3
        val localRes = skill.propose(paras, targetParagraph = 1, replacementText = "Updated section two opening.", page = 2)
        assertTrue(localRes is SmartPatchOutcome.Proposed)
        val lp = (localRes as SmartPatchOutcome.Proposed).proposal
        assertEquals(3, lp.paragraphIndex)
        assertTrue(lp.resolvedFromPageLocal)
        assertTrue(lp.warnings.any { it.contains("local") || it.contains("global paragraph #3") })
        assertTrue(lp.locationLabel.contains("local #1"))
    }

    @Test
    fun refusesMissingEmptyTooLongAndOcrParagraphsAndWarnsOnTableRow() {
        val paras = listOf(
            para(1, 1, "Normal digital paragraph."),
            para(2, 1, "Item | Qty | Price"),
            para(3, 2, "OCR scanned total 290.00", provenance = TextProvenance.OCR),
        )
        val skill = SmartPatchSkill()

        // Not found (reports count)
        val missing = skill.propose(paras, targetParagraph = 99, replacementText = "Hi")
        assertTrue(missing is SmartPatchOutcome.Refused)
        assertEquals(SmartPatchRefusalCode.PARAGRAPH_NOT_FOUND, (missing as SmartPatchOutcome.Refused).code)
        assertTrue(missing.message.contains("3 paragraphs"))

        // Page-local not found (reports count on page)
        val missingLocal = skill.propose(paras, targetParagraph = 5, replacementText = "Hi", page = 1)
        assertTrue(missingLocal is SmartPatchOutcome.Refused)
        assertTrue((missingLocal as SmartPatchOutcome.Refused).message.contains("2 paragraph(s)"))

        // Empty replacement
        val empty = skill.propose(paras, targetParagraph = 1, replacementText = "   ")
        assertTrue(empty is SmartPatchOutcome.Refused)
        assertEquals(SmartPatchRefusalCode.EMPTY_REPLACEMENT, (empty as SmartPatchOutcome.Refused).code)

        // Over 5,000 chars
        val tooLong = skill.propose(paras, targetParagraph = 1, replacementText = "a".repeat(5_001))
        assertTrue(tooLong is SmartPatchOutcome.Refused)
        assertEquals(SmartPatchRefusalCode.REPLACEMENT_TOO_LONG, (tooLong as SmartPatchOutcome.Refused).code)

        // OCR-only refusal offers copy-only
        val ocr = skill.propose(paras, targetParagraph = 3, replacementText = "Corrected total 290.00")
        assertTrue(ocr is SmartPatchOutcome.RefusedOcrOnly)
        val ocrRefusal = ocr as SmartPatchOutcome.RefusedOcrOnly
        assertTrue(ocrRefusal.copyOnly)
        assertEquals("Corrected total 290.00", ocrRefusal.suggestedText)

        // Table row warning
        val tableRes = skill.propose(paras, targetParagraph = 2, replacementText = "Widget | 2 | 50.00")
        assertTrue(tableRes is SmartPatchOutcome.Proposed)
        assertTrue((tableRes as SmartPatchOutcome.Proposed).proposal.warnings.any { it.contains("table row", ignoreCase = true) })
    }

    @Test
    fun patchSessionSupportsApplyOrderUndoRedoCapAndPersistence() {
        val paras = listOf(
            para(1, 1, "Alpha"),
            para(2, 1, "Beta"),
        )
        val skill = SmartPatchSkill()
        val storeFile = tempFolder.newFile("patches.bin").apply { delete() }
        val session = PatchSession(maxPatches = 3, storageFile = storeFile)

        val p1 = (skill.propose(paras, 1, "Alpha v1") as SmartPatchOutcome.Proposed).proposal
        val p2 = (skill.propose(paras, 1, "Alpha v2") as SmartPatchOutcome.Proposed).proposal
        val p3 = (skill.propose(paras, 2, "Beta v1") as SmartPatchOutcome.Proposed).proposal
        val p4 = (skill.propose(paras, 2, "Beta v2") as SmartPatchOutcome.Proposed).proposal

        assertTrue(session.accept(p1))
        assertTrue(session.accept(p2))
        assertTrue(session.accept(p3))
        assertFalse(session.accept(p4)) // capped at maxPatches = 3

        val applied = session.applyTo(paras)
        assertEquals("Alpha v2", applied[0].text)
        assertEquals("Beta v1", applied[1].text)

        // Reload from session cache file
        val reloaded = PatchSession(maxPatches = 3, storageFile = storeFile)
        assertEquals(3, reloaded.acceptedPatches.size)
        assertEquals("Alpha v2", reloaded.applyTo(paras)[0].text)

        // Undo & redo
        assertNotNull(reloaded.undo()) // removes Beta v1
        assertEquals("Beta", reloaded.applyTo(paras)[1].text)
        assertTrue(reloaded.canRedo)
        assertNotNull(reloaded.redo())
        assertEquals("Beta v1", reloaded.applyTo(paras)[1].text)

        assertNotNull(reloaded.undo())
        assertNotNull(reloaded.undo())
        assertNotNull(reloaded.undo())
        assertNull(reloaded.undo())
        assertEquals("Alpha", reloaded.applyTo(paras)[0].text)
    }

    @Test
    fun exportsHeadingsListsAndTablesToMarkdownAndNormalizedTxt() {
        val paras = listOf(
            para(1, 1, "# Annual Report"),
            para(2, 1, "## Highlights"),
            para(3, 1, "- Revenue increased"),
            para(4, 1, "- Costs decreased"),
            para(5, 1, "Item | Qty | Price"),
            para(6, 1, "Widget | 2 | 100"),
            para(7, 1, "Closing remarks."),
        )

        val md = DocumentExporter.export(paras, DocumentExportFormat.MARKDOWN, sourceFileName = "sample-long.docx", appliedPatchCount = 1)
        assertEquals("sample-long_edited.md", md.suggestedFileName)
        assertEquals(SMART_PATCH_EDITED_COPY_NOTICE, md.notice)
        assertTrue(md.content.contains("# Annual Report"))
        assertTrue(md.content.contains("## Highlights"))
        assertTrue(md.content.contains("- Revenue increased\n- Costs decreased"))
        assertTrue(md.content.contains("| Item | Qty | Price |\n| --- | --- | --- |\n| Widget | 2 | 100 |"))
        assertTrue(md.content.contains("Closing remarks."))

        val txt = DocumentExporter.export(paras, DocumentExportFormat.TXT, sourceFileName = "report.pdf")
        assertEquals("report_edited.txt", txt.suggestedFileName)
        assertFalse(txt.content.contains("# Annual Report"))
        assertTrue(txt.content.contains("Annual Report"))
        assertTrue(txt.content.contains("Highlights"))
        assertTrue(txt.content.contains("- Revenue increased"))
        assertTrue(txt.content.contains("Item | Qty | Price"))
    }
}
