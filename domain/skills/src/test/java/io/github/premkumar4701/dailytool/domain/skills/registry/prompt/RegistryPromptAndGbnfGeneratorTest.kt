package io.github.premkumar4701.dailytool.domain.skills.registry.prompt

import io.github.premkumar4701.dailytool.domain.skills.registry.SkillRegistry
import io.github.premkumar4701.dailytool.domain.skills.registry.model.SkillCategory
import io.github.premkumar4701.dailytool.domain.skills.registry.model.SlotType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class RegistryPromptAndGbnfGeneratorTest {

    @Test
    fun `every registry skill appears in prompt, tool-call grammar, and classification grammar`() {
        val bundle = RegistryPromptAndGbnfGenerator.generate()

        for (skill in SkillRegistry.ALL_SKILLS) {
            assertTrue("Missing ${skill.id} in prompt", bundle.systemPrompt.contains(skill.id))
            assertTrue("Missing ${skill.id} in tool-call GBNF", bundle.grammarGbnf.contains("\\\"${skill.id}\\\""))
        }

        for (action in SkillRegistry.ACTION_SKILLS) {
            assertTrue(
                "Missing ${action.id} in classification GBNF",
                bundle.classificationGbnf.contains("\"${action.id}\"")
            )
        }
        assertTrue(bundle.classificationGbnf.contains("\"ask\""))
        assertTrue(bundle.classificationGbnf.contains("\"unsupported\""))
    }

    @Test
    fun `no pixel, number, color, or hex slot is llm-visible`() {
        val allowedActionSlots = mapOf(
            SkillRegistry.ID_RESIZE_COMPRESS_PHOTO to emptySet(),
            SkillRegistry.ID_PASSPORT_PHOTO to setOf("preset_id"),
            SkillRegistry.ID_RECOLOR_GARMENT to emptySet(),
            SkillRegistry.ID_REMOVE_BACKGROUND to emptySet(),
            SkillRegistry.ID_INPAINT_BLEMISH to emptySet(),
            SkillRegistry.ID_SUMMARIZE_DOCUMENT to setOf("focus_section"),
            SkillRegistry.ID_SEARCH_DOCUMENT to setOf("query"),
            SkillRegistry.ID_SMART_PATCH to setOf("replacement_text")
        )

        val forbiddenTypes = setOf(SlotType.COLOR, SlotType.INT, SlotType.INT_BOX_4)
        for (skill in SkillRegistry.ALL_SKILLS) {
            val visible = skill.slots.filter { it.llmVisible }
            for (slot in visible) {
                assertFalse(
                    "Forbidden slot type ${slot.type} is llmVisible on ${skill.id}.${slot.name}",
                    slot.type in forbiddenTypes
                )
            }
            if (skill.category == SkillCategory.ACTION) {
                assertEquals(
                    "Unexpected llmVisible slots on ${skill.id}",
                    allowedActionSlots[skill.id],
                    visible.map { it.name }.toSet()
                )
            }
        }

        val bundle = RegistryPromptAndGbnfGenerator.generate()
        val forbiddenTokens = listOf("target_width_px", "target_height_px", "max_kb", "min_kb", "bounding_box", "target_color", "replacement_color", "pad_color", "background_color", "target_paragraph")
        for (token in forbiddenTokens) {
            assertFalse("Forbidden slot '$token' leaked into tool-call GBNF", bundle.grammarGbnf.contains(token))
        }
    }

    @Test
    fun `clarification grammar rejects empty and single-element options arrays`() {
        val bundle = RegistryPromptAndGbnfGenerator.generate()
        val clarifyLine = bundle.grammarGbnf.lines().first { it.startsWith("tool-ask-clarification ::=") }
        assertTrue(
            "question must appear before options in tool_ask_clarification",
            clarifyLine.indexOf("question") < clarifyLine.indexOf("options")
        )
        val optionsRule = bundle.grammarGbnf.lines().first { it.startsWith("tool-ask-clarification-options-array ::=") }
        assertEquals(
            """tool-ask-clarification-options-array ::= "[" ws string "," ws string ("," ws string){0,2} "]" ws""",
            optionsRule
        )

        val alternativesRule = bundle.grammarGbnf.lines().first { it.startsWith("tool-unsupported-supported-alternatives-array ::=") }
        assertEquals(
            """tool-unsupported-supported-alternatives-array ::= "[" ws string ("," ws string)* "]" ws""",
            alternativesRule
        )

        val stringToken = """"(?:[^"\\]|\\["\\/bfnrt])*""""
        val optionsRegex = Regex("""^\[\s*$stringToken\s*,\s*$stringToken(?:\s*,\s*$stringToken){0,2}\s*\]$""")
        assertFalse("Empty options array must be rejected", optionsRegex.matches("[]"))
        assertFalse("Single option must be rejected", optionsRegex.matches("""["Only one"]"""))
        assertTrue("Two options must be accepted", optionsRegex.matches("""["A", "B"]"""))
        assertTrue("Four options must be accepted", optionsRegex.matches("""["A", "B", "C", "D"]"""))
        assertFalse("Five options must be rejected", optionsRegex.matches("""["A", "B", "C", "D", "E"]"""))

        val altsRegex = Regex("""^\[\s*$stringToken(?:\s*,\s*$stringToken)*\s*\]$""")
        assertFalse("Empty alternatives array must be rejected", altsRegex.matches("[]"))
        assertTrue("Single alternative must be accepted", altsRegex.matches("""["Summarize document"]"""))
    }

    @Test
    fun `generation is deterministic across repeated calls and reordered inputs`() {
        val first = RegistryPromptAndGbnfGenerator.generate()
        val second = RegistryPromptAndGbnfGenerator.generate()
        val reordered = RegistryPromptAndGbnfGenerator.generate(SkillRegistry.ALL_SKILLS.reversed())

        assertEquals(first, second)
        assertEquals(first, reordered)
        assertEquals(first.promptSha256, reordered.promptSha256)
    }

    @Test
    fun `report prompt and grammar sizes against Spike 5 baseline`() {
        val bundle = RegistryPromptAndGbnfGenerator.generate()
        val baselineTokens = 830
        val tokenDelta = bundle.estimatedTokens - baselineTokens
        val estimatedPrefillSec = 42.0 * (bundle.estimatedTokens.toDouble() / baselineTokens.toDouble())

        println("=== Registry-Generated Prompt & GBNF Metrics ===")
        println("Prompt chars: ${bundle.promptCharCount}")
        println("Estimated tokens (chars/4): ${bundle.estimatedTokens} (delta vs 830 baseline: $tokenDelta)")
        println("Projected prefill @ repack=OFF (scaled from 42s/830tok): ~${String.format("%.1f", estimatedPrefillSec)} s")
        println("Prompt SHA-256: ${bundle.promptSha256}")
        println("Tool-call GBNF bytes: ${bundle.grammarBytes} (vs 2165 B Spike 5 baseline)")
        println("Classification GBNF bytes: ${bundle.classificationGrammarBytes}")
        println("--- SYSTEM PROMPT ---")
        println(bundle.systemPrompt)
        println("--- TOOL-CALL GBNF ---")
        println(bundle.grammarGbnf)
        println("--- CLASSIFICATION GBNF ---")
        println(bundle.classificationGbnf)

        assertTrue(bundle.estimatedTokens < baselineTokens)
    }
}
