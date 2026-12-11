package io.github.premkumar4701.dailytool.spike5

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class Spike5EvaluatorTest {

    @Test
    fun benchmarkSuiteHasTwentyFivePromptsAndAllEightSkills() {
        assertEquals(25, Spike5GrammarAndPrompts.BENCHMARK_PROMPTS.size)
        assertEquals(
            4,
            Spike5GrammarAndPrompts.BENCHMARK_PROMPTS.count {
                it.category == Spike5GrammarAndPrompts.PromptCategory.AMBIGUOUS
            }
        )
        assertEquals(
            3,
            Spike5GrammarAndPrompts.BENCHMARK_PROMPTS.count {
                it.category == Spike5GrammarAndPrompts.PromptCategory.OUT_OF_SCOPE
            }
        )
        val distinctSkills = Spike5GrammarAndPrompts.BENCHMARK_PROMPTS.map { it.expectedSkill }.toSet()
        assertEquals(8, distinctSkills.size)

        assertEquals(25, Spike5GrammarAndPrompts.HELD_OUT_PROMPTS.size)
        assertEquals(
            14,
            Spike5GrammarAndPrompts.HELD_OUT_PROMPTS.count {
                it.category == Spike5GrammarAndPrompts.PromptCategory.SKILL
            }
        )
        assertEquals(
            8,
            Spike5GrammarAndPrompts.HELD_OUT_PROMPTS.count {
                it.category == Spike5GrammarAndPrompts.PromptCategory.AMBIGUOUS
            }
        )
        assertEquals(
            3,
            Spike5GrammarAndPrompts.HELD_OUT_PROMPTS.count {
                it.category == Spike5GrammarAndPrompts.PromptCategory.OUT_OF_SCOPE
            }
        )
        assertEquals(8, Spike5GrammarAndPrompts.HELD_OUT_PROMPTS.map { it.expectedSkill }.toSet().size)
    }

    @Test
    fun evaluatesValidAndInvalidToolCallOutputs() {
        val case1 = Spike5GrammarAndPrompts.BENCHMARK_PROMPTS.first()
        val ok = Spike5Evaluator.evaluate(
            case = case1,
            rawOutput = """{"skill":"skill_create_passport_photo","parameters":{"background_color":"white","aspect_ratio":"1:1","target_width_px":600,"target_height_px":600,"max_file_size_kb":240}}""",
            ttftMs = 400L,
            totalMs = 1400L,
            tokenCount = 41
        )
        assertTrue(ok.validJson)
        assertTrue(ok.correctSkill)
        assertTrue(ok.correctParams)

        val wrongSkill = Spike5Evaluator.evaluate(
            case = case1,
            rawOutput = """{"skill":"skill_recolor_garment","parameters":{"target_color":"white"}}""",
            ttftMs = 400L,
            totalMs = 900L,
            tokenCount = 15
        )
        assertTrue(wrongSkill.validJson)
        assertFalse(wrongSkill.correctSkill)
        assertFalse(wrongSkill.correctParams)
    }
}
