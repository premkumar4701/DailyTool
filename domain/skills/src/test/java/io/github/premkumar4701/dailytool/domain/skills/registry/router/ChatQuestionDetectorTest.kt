package io.github.premkumar4701.dailytool.domain.skills.registry.router

import io.github.premkumar4701.dailytool.domain.skills.registry.SkillRegistry
import io.github.premkumar4701.dailytool.domain.skills.registry.model.FileKind
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ChatQuestionDetectorTest {

    @Test
    fun `detects English and Hindi or Hinglish questions`() {
        assertTrue(ChatQuestionDetector.looksLikeQuestion("What is photosynthesis?"))
        assertTrue(ChatQuestionDetector.looksLikeQuestion("why is the sky blue"))
        assertTrue(ChatQuestionDetector.looksLikeQuestion("how does RAM work"))
        assertTrue(ChatQuestionDetector.looksLikeQuestion("who invented Linux"))
        assertTrue(ChatQuestionDetector.looksLikeQuestion("explain gravity simply"))
        assertTrue(ChatQuestionDetector.looksLikeQuestion("tell me a joke"))
        assertTrue(ChatQuestionDetector.looksLikeQuestion("ye kya hai"))
        assertTrue(ChatQuestionDetector.looksLikeQuestion("kaise banate hain"))
        assertTrue(ChatQuestionDetector.looksLikeQuestion("kyun hota hai"))
        assertTrue(ChatQuestionDetector.looksLikeQuestion("mujhe batao"))
        assertTrue(ChatQuestionDetector.looksLikeQuestion("चाय कैसे बनाते हैं"))
        assertTrue(ChatQuestionDetector.looksLikeQuestion("hello?"))
    }

    @Test
    fun `rejects vague non-question statements`() {
        assertFalse(ChatQuestionDetector.looksLikeQuestion(""))
        assertFalse(ChatQuestionDetector.looksLikeQuestion("fix this"))
        assertFalse(ChatQuestionDetector.looksLikeQuestion("make it better"))
        assertFalse(ChatQuestionDetector.looksLikeQuestion("hmm ok"))
    }

    @Test
    fun `router marks no-match fallback flag without breaking skill or live-info routes`() {
        val weather = SkillPreRouter.route("what's the weather", FileKind.UNKNOWN)
        assertTrue(weather is RoutingResult.Unsupported)
        assertEquals("web_or_live_info", (weather as RoutingResult.Unsupported).capability.id)

        val visa = SkillPreRouter.route("make a US visa photo", FileKind.UNKNOWN)
        assertTrue(visa is RoutingResult.Dispatch)
        assertEquals(SkillRegistry.ID_PASSPORT_PHOTO, (visa as RoutingResult.Dispatch).skillId)

        val vague = SkillPreRouter.route("hmm hello", FileKind.IMAGE)
        assertTrue(vague is RoutingResult.NeedClarification)
        assertTrue((vague as RoutingResult.NeedClarification).isNoMatchFallback)
    }
}
