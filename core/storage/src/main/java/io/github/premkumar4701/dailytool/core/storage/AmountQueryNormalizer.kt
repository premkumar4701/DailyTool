package io.github.premkumar4701.dailytool.core.storage

/**
 * Normalizes currency and formatted numeric expressions into punctuation-free
 * FTS5 tokens so amounts like "$10,000", "10,000.50", and "$5,000" are indexed
 * and queried without false splits on '$' / ',' / '.'.
 */
object AmountQueryNormalizer {

    private val CURRENCY_PATTERN = Regex("""\$\s*(\d{1,3}(?:,\d{3})+|\d+)(?:\.(\d+))?""")
    private val GROUPED_NUMBER_PATTERN = Regex("""\b(\d{1,3}(?:,\d{3})+)(?:\.(\d+))?\b""")
    private val DECIMAL_PATTERN = Regex("""\b(\d+)\.(\d+)\b""")

    /**
     * Emits space-separated normalized tokens for all currency/grouped/decimal
     * amounts found in [text], suitable for indexing into an auxiliary FTS5 column.
     */
    fun extractNormalizedTokens(text: String): String {
        val tokens = LinkedHashSet<String>()

        CURRENCY_PATTERN.findAll(text).forEach { m ->
            val whole = m.groupValues[1].replace(",", "")
            val frac = m.groupValues[2]
            if (frac.isNotEmpty()) {
                tokens += "amt_usd_${whole}_$frac"
                tokens += "amt_num_${whole}_$frac"
            } else {
                tokens += "amt_usd_$whole"
                tokens += "amt_num_$whole"
            }
        }

        GROUPED_NUMBER_PATTERN.findAll(text).forEach { m ->
            val whole = m.groupValues[1].replace(",", "")
            val frac = m.groupValues[2]
            tokens += if (frac.isNotEmpty()) {
                "amt_num_${whole}_$frac"
            } else {
                "amt_num_$whole"
            }
        }

        DECIMAL_PATTERN.findAll(text).forEach { m ->
            val whole = m.groupValues[1]
            val frac = m.groupValues[2]
            tokens += "amt_num_${whole}_$frac"
        }

        return tokens.joinToString(" ")
    }

    /**
     * Converts a single user amount query such as "$10,000", "10,000.50", or "$5,000"
     * into its normalized FTS5 token, or returns null if [query] is not an amount.
     */
    fun normalizeAmountQuery(query: String): String? {
        val trimmed = query.trim()
        CURRENCY_PATTERN.matchEntire(trimmed)?.let { m ->
            val whole = m.groupValues[1].replace(",", "")
            val frac = m.groupValues[2]
            return if (frac.isNotEmpty()) "amt_usd_${whole}_$frac" else "amt_usd_$whole"
        }
        GROUPED_NUMBER_PATTERN.matchEntire(trimmed)?.let { m ->
            val whole = m.groupValues[1].replace(",", "")
            val frac = m.groupValues[2]
            return if (frac.isNotEmpty()) "amt_num_${whole}_$frac" else "amt_num_$whole"
        }
        DECIMAL_PATTERN.matchEntire(trimmed)?.let { m ->
            val whole = m.groupValues[1]
            val frac = m.groupValues[2]
            return "amt_num_${whole}_$frac"
        }
        return null
    }
}
