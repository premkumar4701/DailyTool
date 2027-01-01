package io.github.premkumar4701.dailytool.domain.skills.registry.router

/**
 * Deterministic detector for chat reply-language requests (e.g., "answer in Tamil",
 * "reply in Hindi", "explain in Tanglish") and Tamil script presence.
 */
object ReplyLanguageDetector {

    private val REPLY_LANG_PATTERN = Regex(
        """(?i)\b(?:answer|reply|respond|explain|talk|speak|write|tell\s+me|chat)\s+(?:me\s+)?in\s+([a-zA-Z]+)(?:\s+please|\s+pls)?\b"""
    )

    private val TANGLISH_EXPLICIT_PATTERN = Regex(
        """(?i)\b(?:tanglish(?:\s+la\s+sollu)?|tamil\s+in\s+english(?:\s+letters)?|in\s+tanglish)\b"""
    )

    private val TAMIL_DIRECTIVE_PATTERN = Regex(
        """(?i)\b(?:tamil\s+la\s+(?:sollu|pesu|batao|reply)|tamilil\s+(?:sollu|pesu)|in\s+tamil(?:\s+please|\s+pls)?)\b"""
    )

    private val HINDI_DIRECTIVE_PATTERN = Regex(
        """(?i)\b(?:hindi\s+mein\s+(?:batao|bolo|jawab|reply|explain)|in\s+hindi(?:\s+please|\s+pls)?)\b"""
    )

    private val HINGLISH_DIRECTIVE_PATTERN = Regex(
        """(?i)\b(?:in\s+hinglish|hinglish\s+mein\s+(?:batao|bolo|reply))\b"""
    )

    private val TRANSLATE_VERB_PATTERN = Regex(
        """(?i)\b(?:translate|translation|convert\s+language|anuvad|bhasha\s+badlo|hindi\s+mein\s+convert)\b"""
    )

    private val SUPPORTED_CHAT_LANGUAGES = mapOf(
        "tamil" to "Tamil",
        "tanglish" to "Tanglish (Tamil written in English letters)",
        "hindi" to "Hindi",
        "hinglish" to "Hinglish (Hindi written in English letters)",
        "english" to "English",
        "telugu" to "Telugu",
        "malayalam" to "Malayalam",
        "kannada" to "Kannada",
        "bengali" to "Bengali",
        "marathi" to "Marathi",
        "gujarati" to "Gujarati",
        "punjabi" to "Punjabi",
        "urdu" to "Urdu",
        "french" to "French",
        "spanish" to "Spanish",
        "german" to "German",
        "japanese" to "Japanese",
    )

    /**
     * Returns the canonical language label if the user explicitly asks the assistant
     * to answer/reply/explain in a language (e.g., `"Tamil"`, `"Tanglish (Tamil written in English letters)"`,
     * `"Hindi"`), or `null` otherwise. Never triggers on explicit document translation requests.
     */
    fun detectRequestedLanguage(rawText: String): String? {
        val text = rawText.trim()
        if (text.isEmpty()) return null
        if (TRANSLATE_VERB_PATTERN.containsMatchIn(text)) return null

        if (TANGLISH_EXPLICIT_PATTERN.containsMatchIn(text)) {
            return SUPPORTED_CHAT_LANGUAGES.getValue("tanglish")
        }

        REPLY_LANG_PATTERN.find(text)?.let { match ->
            val rawLang = match.groupValues[1].lowercase()
            SUPPORTED_CHAT_LANGUAGES[rawLang]?.let { return it }
        }

        if (TAMIL_DIRECTIVE_PATTERN.containsMatchIn(text)) {
            return SUPPORTED_CHAT_LANGUAGES.getValue("tamil")
        }
        if (HINDI_DIRECTIVE_PATTERN.containsMatchIn(text)) {
            return SUPPORTED_CHAT_LANGUAGES.getValue("hindi")
        }
        if (HINGLISH_DIRECTIVE_PATTERN.containsMatchIn(text)) {
            return SUPPORTED_CHAT_LANGUAGES.getValue("hinglish")
        }
        return null
    }

    /** Returns `true` when the text asks explicitly to translate text/files. */
    fun hasExplicitTranslateIntent(rawText: String): Boolean =
        TRANSLATE_VERB_PATTERN.containsMatchIn(rawText)

    /** Returns `true` when the text contains any Tamil Unicode script character (U+0B80..U+0BFF). */
    fun containsTamilScript(rawText: String): Boolean =
        rawText.any { it.code in 0x0B80..0x0BFF }

    /** Returns `true` when the language label refers to Tamil or Tanglish. */
    fun isTamilOrTanglish(language: String?): Boolean {
        val lower = language?.lowercase() ?: return false
        return lower.contains("tamil") || lower.contains("tanglish")
    }

    /**
     * Returns `true` when [rawText] is only a reply-language switch command
     * (e.g., `"answer in Tamil"`, `"reply in Tanglish please"`, `"tamil la sollu"`)
     * with no substantive question attached.
     */
    fun isBareLanguageDirective(rawText: String): Boolean {
        val trimmed = rawText.trim()
        if (trimmed.isEmpty() || hasExplicitTranslateIntent(trimmed)) return false
        if (detectRequestedLanguage(trimmed) == null) return false
        val stripped = trimmed
            .replace(REPLY_LANG_PATTERN, "")
            .replace(TANGLISH_EXPLICIT_PATTERN, "")
            .replace(TAMIL_DIRECTIVE_PATTERN, "")
            .replace(HINDI_DIRECTIVE_PATTERN, "")
            .replace(HINGLISH_DIRECTIVE_PATTERN, "")
            .replace(Regex("""(?i)\b(?:please|pls|thanks|thank\s+you|now|always|can\s+you|could\s+you|from\s+now\s+on)\b"""), "")
            .replace(Regex("""[\s.,!?:;-]+"""), "")
        return stripped.isEmpty()
    }
}
