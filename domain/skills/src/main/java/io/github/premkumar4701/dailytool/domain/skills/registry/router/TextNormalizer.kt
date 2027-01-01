package io.github.premkumar4701.dailytool.domain.skills.registry.router

import kotlin.math.abs
import kotlin.math.min

object TextNormalizer {

    private val FILLER_TOKENS = setOf("the", "a", "an", "my", "this", "that", "please", "pls", "plz")
    private val PUNCTUATION_REGEX = Regex("""[^\p{L}\p{N}\s]+""")
    private val WHITESPACE_REGEX = Regex("""\s+""")

    private val HINGLISH_PHRASE_CANONICAL = listOf(
        listOf("can", "you") to emptyList(),
        listOf("hata", "do") to listOf("hatao"),
        listOf("hatado") to listOf("hatao"),
        listOf("kar", "do") to listOf("karo"),
        listOf("kardo") to listOf("karo"),
        listOf("badal", "do") to listOf("badlo"),
        listOf("badaldo") to listOf("badlo"),
        listOf("bhej", "do") to listOf("bhejo"),
        listOf("bhejdo") to listOf("bhejo"),
        listOf("bata", "do") to listOf("batao"),
        listOf("batado") to listOf("batao"),
        listOf("bana", "do") to listOf("banao"),
        listOf("banado") to listOf("banao"),
        listOf("mita", "do") to listOf("mitao"),
        listOf("mitado") to listOf("mitao"),
        listOf("de", "do") to listOf("dedo"),
        listOf("dhundo") to listOf("dhoondo"),
        listOf("chhota") to listOf("chota")
    )

    private val SINGULAR_PRESERVE_SUFFIXES = listOf("ss", "us", "is")
    private val SINGULAR_PRESERVE_WORDS = setOf("news", "lens")

    fun normalizeToTokens(raw: String): List<String> {
        val cleaned = raw
            .lowercase()
            .replace(PUNCTUATION_REGEX, " ")
            .replace(WHITESPACE_REGEX, " ")
            .trim()
        if (cleaned.isEmpty()) return emptyList()

        val tokens = cleaned.split(" ").filter { it.isNotEmpty() }
        val canonical = applyPhraseReplacements(tokens)
        return canonical.filterNot { it in FILLER_TOKENS }
    }

    fun normalize(raw: String): String = normalizeToTokens(raw).joinToString(" ")

    fun stem(token: String): String {
        if (token.length <= 3) return token
        if (token in SINGULAR_PRESERVE_WORDS) return token
        if (SINGULAR_PRESERVE_SUFFIXES.any { token.endsWith(it) }) return token
        return when {
            token.endsWith("ies") && token.length > 4 -> token.dropLast(3) + "y"
            token.endsWith("ches") || token.endsWith("shes") || token.endsWith("xes") || token.endsWith("zes") ->
                token.dropLast(2)
            token.endsWith("s") -> token.dropLast(1)
            else -> token
        }
    }

    fun tokenMatches(textToken: String, keywordToken: String): Boolean {
        if (textToken == keywordToken) return true
        val stemmedText = stem(textToken)
        val stemmedKeyword = stem(keywordToken)
        if (stemmedText == stemmedKeyword) return true

        // Edit-distance-1 typo tolerance only for words of 5+ letters to avoid short-word false hits.
        return keywordToken.length >= 5 &&
            textToken.length >= 5 &&
            abs(textToken.length - keywordToken.length) <= 1 &&
            levenshteinDistance(textToken, keywordToken) <= 1
    }

    fun containsPhrase(textTokens: List<String>, phraseRaw: String): Boolean {
        val phraseTokens = normalizeToTokens(phraseRaw)
        if (phraseTokens.isEmpty() || phraseTokens.size > textTokens.size) return false

        for (start in 0..(textTokens.size - phraseTokens.size)) {
            var allMatch = true
            for (offset in phraseTokens.indices) {
                if (!tokenMatches(textTokens[start + offset], phraseTokens[offset])) {
                    allMatch = false
                    break
                }
            }
            if (allMatch) return true
        }
        return false
    }

    fun levenshteinDistance(a: String, b: String): Int {
        if (a == b) return 0
        if (a.isEmpty()) return b.length
        if (b.isEmpty()) return a.length

        var prev = IntArray(b.length + 1) { it }
        var curr = IntArray(b.length + 1)

        for (i in 1..a.length) {
            curr[0] = i
            for (j in 1..b.length) {
                val cost = if (a[i - 1] == b[j - 1]) 0 else 1
                curr[j] = min(
                    min(curr[j - 1] + 1, prev[j] + 1),
                    prev[j - 1] + cost
                )
            }
            val tmp = prev
            prev = curr
            curr = tmp
        }
        return prev[b.length]
    }

    private fun applyPhraseReplacements(tokens: List<String>): List<String> {
        val result = mutableListOf<String>()
        var i = 0
        while (i < tokens.size) {
            var matched = false
            for ((pattern, replacement) in HINGLISH_PHRASE_CANONICAL) {
                if (i + pattern.size <= tokens.size &&
                    pattern.indices.all { offset -> tokens[i + offset] == pattern[offset] }
                ) {
                    result.addAll(replacement)
                    i += pattern.size
                    matched = true
                    break
                }
            }
            if (!matched) {
                result.add(tokens[i])
                i++
            }
        }
        return result
    }
}
