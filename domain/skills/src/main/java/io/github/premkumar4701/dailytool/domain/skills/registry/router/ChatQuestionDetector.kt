package io.github.premkumar4701.dailytool.domain.skills.registry.router

/**
 * Lightweight deterministic heuristic checking whether an unmatched prompt reads like
 * a general question (English, Hindi/Hinglish, or Tamil/Tanglish), so the router can
 * send it to chat instead of showing file-action chips.
 */
object ChatQuestionDetector {
    private val QUESTION_WORD_REGEX = Regex(
        """(?i)\b(?:what|what's|whats|why|how|who|who's|explain|tell\s+me|kya|kaise|kyun|kyu|batao|bata|bataiye|enna|eppadi|sollu|theriyuma|panna|vendum|irukku|seri|kudu|maathu|kammi)\b"""
    )

    private val DEVANAGARI_QUESTION_WORDS = listOf("क्या", "कैसे", "क्यों", "बताओ", "बताइए", "बता")

    fun looksLikeQuestion(rawText: String): Boolean {
        val text = rawText.trim()
        if (text.isEmpty()) return false
        return text.contains('?') ||
            QUESTION_WORD_REGEX.containsMatchIn(text) ||
            DEVANAGARI_QUESTION_WORDS.any { text.contains(it) } ||
            ReplyLanguageDetector.containsTamilScript(text)
    }
}
