package io.github.premkumar4701.dailytool.engine.document.ocr

/**
 * Conservative OCR post-processor that ONLY removes spurious whitespace inside
 * numbers, dates, times, and phone numbers. It NEVER modifies digits or
 * auto-corrects characters (such as a misread Indian Rupee sign `₹`).
 */
object OcrNumberCleanup {
    // Numbers: "1,971. 50" -> "1,971.50", "1 , 234" -> "1,234", "100 . 00" -> "100.00"
    private val COMMA_SPACE_REGEX = Regex("""(\d)(?:\s+,\s*|\s*,\s+)(\d{3})\b""")
    private val DECIMAL_SPACE_REGEX = Regex("""(\d)\s*\.\s*(\d{1,4})\b""")

    // Dates: "19/ 12/2026" -> "19/12/2026", "19 - 12 - 2026" -> "19-12-2026"
    private val DATE_SLASH_REGEX = Regex("""(\b\d{1,2})\s*/\s*(\d{1,2})\s*/\s*(\d{2,4}\b)""")
    private val DATE_DASH_REGEX = Regex("""(\b\d{1,2})\s*-\s*(\d{1,2})\s*-\s*(\d{4}\b)""")
    private val DATE_ISO_REGEX = Regex("""(\b\d{4})\s*-\s*(\d{1,2})\s*-\s*(\d{1,2}\b)""")

    // Times: "18 : 42:15" -> "18:42:15", "09 : 30" -> "09:30"
    private val TIME_FULL_REGEX = Regex("""(\b\d{1,2})\s*:\s*(\d{2})\s*:\s*(\d{2}\b)""")
    private val TIME_SHORT_REGEX = Regex("""(\b\d{1,2})\s*:\s*(\d{2}\b)""")

    // Phone numbers: "080-4123- 7890" -> "080-4123-7890"
    private val PHONE_DASH_REGEX = Regex("""(\d{2,5})\s*-\s*(\d{3,5})\s*-\s*(\d{3,5}\b)""")
    private val PHONE_PAIR_REGEX = Regex("""(\d{3,5})\s*-\s*(\d{4,6}\b)""")

    // Possible misread Indian Rupee sign (`₹` -> `7`, `R`, `F`, or `3`) directly
    // before an amount. Flag only — NEVER rewrite digits or symbols.
    private val UNCERTAIN_RS_ALPHA = Regex("""(?:^|[\s(|])[RF]\s?\d[\d,]*(?:\.\d{1,2})?(?=$|[\s.,;:)|])""")
    private val UNCERTAIN_RS_DIGIT_DECIMAL = Regex("""(?:^|[\s(|])[73]\d{2,}(?:,\d{3})*\.\d{2}(?=$|[\s.,;:)|])""")
    private val UNCERTAIN_RS_DIGIT_INT = Regex("""(?:^|[\s(|])[73]\d{3,5}(?=$|[\s.,;:)|])""")

    // Context keywords hinting that a plain integer starting with 7/3 might be a rupee amount.
    private val AMOUNT_CONTEXT_REGEX = Regex(
        """\b(total|amt|amount|rs|inr|paid|due|balance|subtotal|tax|gst|cgst|sgst|fee|price|fare|bill|grand|net|payable|mrp)\b""",
        RegexOption.IGNORE_CASE
    )

    fun cleanLine(rawLine: String): OcrCleanedLine {
        var text = rawLine.trim()
        if (text.isEmpty()) {
            return OcrCleanedLine("", setOf(OcrLineFlag.OCR_APPROXIMATE))
        }

        // Order matters: dates/times/phones before generic comma/decimal spacing.
        text = DATE_SLASH_REGEX.replace(text, "$1/$2/$3")
        text = DATE_ISO_REGEX.replace(text, "$1-$2-$3")
        text = DATE_DASH_REGEX.replace(text, "$1-$2-$3")
        text = TIME_FULL_REGEX.replace(text, "$1:$2:$3")
        text = TIME_SHORT_REGEX.replace(text, "$1:$2")
        text = PHONE_DASH_REGEX.replace(text, "$1-$2-$3")
        text = PHONE_PAIR_REGEX.replace(text, "$1-$2")

        // Repeat comma collapse for multi-group numbers like "1 , 234 , 567"
        var prev: String
        do {
            prev = text
            text = COMMA_SPACE_REGEX.replace(text, "$1,$2")
        } while (text != prev)
        text = DECIMAL_SPACE_REGEX.replace(text, "$1.$2")

        val flags = mutableSetOf(OcrLineFlag.OCR_APPROXIMATE)
        if (hasUncertainRupeeMarker(text)) {
            flags.add(OcrLineFlag.AMOUNT_UNCERTAIN)
        }
        return OcrCleanedLine(text = text, flags = flags)
    }

    internal fun hasUncertainRupeeMarker(line: String): Boolean {
        // Explicit currency codes (`INR 300.00`, `Rs 350.00`) are unambiguous — avoid false positives
        // on 3-digit amounts starting with `3` or `7`.
        val strippedKnownCurrency = Regex("""\b(?:INR|RS\.?|USD|EUR|GBP)\s*\d[\d,]*(?:\.\d{1,2})?""", RegexOption.IGNORE_CASE)
            .replace(line, " ")
        if (UNCERTAIN_RS_ALPHA.containsMatchIn(strippedKnownCurrency)) return true
        if (UNCERTAIN_RS_DIGIT_DECIMAL.containsMatchIn(strippedKnownCurrency)) return true
        if (UNCERTAIN_RS_DIGIT_INT.containsMatchIn(strippedKnownCurrency) && AMOUNT_CONTEXT_REGEX.containsMatchIn(line)) {
            return true
        }
        return false
    }
}
