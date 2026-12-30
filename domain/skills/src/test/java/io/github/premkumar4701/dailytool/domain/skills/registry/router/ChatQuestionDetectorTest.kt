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
        // Tanglish & Tamil script questions
        assertTrue(ChatQuestionDetector.looksLikeQuestion("idhu enna"))
        assertTrue(ChatQuestionDetector.looksLikeQuestion("eppadi pannuvanga"))
        assertTrue(ChatQuestionDetector.looksLikeQuestion("konjam sollu"))
        assertTrue(ChatQuestionDetector.looksLikeQuestion("unakku theriyuma"))
        assertTrue(ChatQuestionDetector.looksLikeQuestion("enna panna vendum"))
        assertTrue(ChatQuestionDetector.looksLikeQuestion("evlo neram irukku"))
        assertTrue(ChatQuestionDetector.looksLikeQuestion("seri po"))
        assertTrue(ChatQuestionDetector.looksLikeQuestion("oru idea kudu"))
        assertTrue(ChatQuestionDetector.looksLikeQuestion("maathu"))
        assertTrue(ChatQuestionDetector.looksLikeQuestion("kammi"))
        assertTrue(ChatQuestionDetector.looksLikeQuestion("தமிழில் பதில் சொல்லு"))
    }

    @Test
    fun `reply language detector handles explicit language requests and ignores translate`() {
        assertEquals("Tamil", ReplyLanguageDetector.detectRequestedLanguage("answer in Tamil"))
        assertEquals("Hindi", ReplyLanguageDetector.detectRequestedLanguage("reply in Hindi"))
        assertEquals("Tamil", ReplyLanguageDetector.detectRequestedLanguage("explain in Tamil please"))
        assertTrue(ReplyLanguageDetector.detectRequestedLanguage("answer in Tanglish")?.contains("Tanglish") == true)
        assertTrue(ReplyLanguageDetector.detectRequestedLanguage("tamil la sollu") == "Tamil")
        assertEquals(null, ReplyLanguageDetector.detectRequestedLanguage("translate this pdf into tamil"))
        assertTrue(ReplyLanguageDetector.containsTamilScript("வணக்கம்"))
        assertFalse(ReplyLanguageDetector.containsTamilScript("vanakkam"))
    }

    @Test
    fun `Tanglish skill keywords route cleanly without collisions`() {
        assertTrue(SkillRegistry.findKeywordCollisions().isEmpty())
        val compress = SkillPreRouter.route("size kammi pannu 50kb", FileKind.IMAGE)
        assertTrue(compress is RoutingResult.Dispatch)
        assertEquals(SkillRegistry.ID_RESIZE_COMPRESS_PHOTO, (compress as RoutingResult.Dispatch).skillId)

        val summary = SkillPreRouter.route("summary kudu", FileKind.DOCUMENT)
        assertTrue(summary is RoutingResult.Dispatch)
        assertEquals(SkillRegistry.ID_SUMMARIZE_DOCUMENT, (summary as RoutingResult.Dispatch).skillId)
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
