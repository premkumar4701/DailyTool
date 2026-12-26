package io.github.premkumar4701.dailytool.core.storage.search

import io.github.premkumar4701.dailytool.core.storage.AmountQueryNormalizer

/**
 * Pure-Kotlin FTS5 query builder that ALWAYS escapes/quotes user tokens so characters such as
 * `$`, `,`, `"`, `*`, `-`, `:`, `(`, `)` and FTS5 operators (`AND`, `OR`, `NOT`, `NEAR`) never
 * cause FTS5 syntax errors. Returned strings are bound as SQL parameters (`MATCH ?`), never
 * concatenated into SQL statements.
 */
object Fts5QueryBuilder {

    private val WHITESPACE = Regex("""\s+""")
    private val HAS_ALNUM = Regex("""[\p{L}\p{N}]""")
    private val SURROUNDING_PUNCT = Regex("""^[\s"'(\[{,;!?]+|[\s"')\]}.,;!?]+$""")

    /**
     * Wraps a literal token inside FTS5 double-quotes, escaping internal quotes (`"` -> `""`)
     * and stripping NUL bytes.
     */
    fun escapeQuotedToken(token: String): String {
        val sanitized = token.replace("\u0000", "").replace("\"", "\"\"")
        return "\"$sanitized\""
    }

    /**
     * Builds a safe FTS5 keyword AND expression over all tokens containing letters or digits.
     * Returns `null` when the query has no searchable terms (e.g. blank or punctuation-only).
     */
    fun buildKeywordMatch(userQuery: String): String? {
        val tokens = tokenizeSearchable(userQuery)
        if (tokens.isEmpty()) return null
        return tokens.joinToString(" ") { escapeQuotedToken(it) }
    }

    /**
     * Builds a safe FTS5 exact phrase expression.
     * Returns `null` when the query has no searchable terms.
     */
    fun buildPhraseMatch(userQuery: String): String? {
        val trimmed = userQuery.replace("\u0000", "").trim()
        if (trimmed.isEmpty() || !HAS_ALNUM.containsMatchIn(trimmed)) return null
        return escapeQuotedToken(trimmed)
    }

    /**
     * Builds a safe FTS5 prefix expression (`"stem"*`). Any trailing/embedded `*` in user input
     * is stripped or quoted so malformed input like `arbitra***` never triggers a syntax error.
     */
    fun buildPrefixMatch(userQuery: String): String? {
        val rawTokens = tokenizeSearchable(userQuery)
            .map { it.trimEnd('*') }
            .filter { HAS_ALNUM.containsMatchIn(it) }
        if (rawTokens.isEmpty()) return null

        return rawTokens.mapIndexed { idx, token ->
            val quoted = escapeQuotedToken(token)
            if (idx == rawTokens.lastIndex) "$quoted*" else quoted
        }.joinToString(" ")
    }

    /**
     * Builds a safe FTS5 normalized-token expression via [AmountQueryNormalizer].
     * Trims surrounding sentence punctuation (e.g. `"$10,000."` or `"($5,000)"`).
     * Returns `null` if [userQuery] is not a recognized single amount expression.
     */
    fun buildAmountMatch(userQuery: String): String? {
        val cleaned = userQuery.replace("\u0000", "").trim().replace(SURROUNDING_PUNCT, "")
        if (cleaned.isEmpty()) return null
        val normalized = AmountQueryNormalizer.normalizeAmountQuery(cleaned) ?: return null
        return "norm_tokens : ${escapeQuotedToken(normalized)}"
    }

    /**
     * Normalizes whitespace and caps snippet length to [maxChars] characters.
     */
    fun boundSnippet(
        rawSnippet: String,
        maxChars: Int = SearchDefaults.MAX_SNIPPET_CHARS
    ): String {
        if (maxChars <= 0) return ""
        val collapsed = rawSnippet.replace(WHITESPACE, " ").trim()
        if (collapsed.length <= maxChars) return collapsed
        if (maxChars <= 1) return collapsed.take(maxChars)
        return collapsed.take(maxChars - 1).trimEnd() + "…"
    }

    /**
     * Builds a bounded snippet centered around [matchStart]..[matchEnd] inside [text].
     */
    fun buildCenteredSnippet(
        text: String,
        matchStart: Int,
        matchEnd: Int,
        maxChars: Int = SearchDefaults.MAX_SNIPPET_CHARS
    ): String {
        if (text.isEmpty() || maxChars <= 0) return ""
        if (text.length <= maxChars) return boundSnippet(text, maxChars)

        val safeStart = matchStart.coerceIn(0, text.length)
        val safeEnd = matchEnd.coerceIn(safeStart, text.length)
        val matchLen = safeEnd - safeStart
        val halfContext = ((maxChars - matchLen) / 2).coerceAtLeast(0)

        var windowStart = (safeStart - halfContext).coerceAtLeast(0)
        var windowEnd = (windowStart + maxChars).coerceAtMost(text.length)
        if (windowEnd - windowStart < maxChars) {
            windowStart = (windowEnd - maxChars).coerceAtLeast(0)
        }

        val prefix = if (windowStart > 0) "…" else ""
        val suffix = if (windowEnd < text.length) "…" else ""
        val core = text.substring(windowStart, windowEnd).replace(WHITESPACE, " ").trim()
        return boundSnippet("$prefix$core$suffix", maxChars)
    }

    private fun tokenizeSearchable(query: String): List<String> {
        val sanitized = query.replace("\u0000", "").trim()
        if (sanitized.isEmpty()) return emptyList()
        return sanitized
            .split(WHITESPACE)
            .filter { token -> token.isNotEmpty() && HAS_ALNUM.containsMatchIn(token) }
    }
}
