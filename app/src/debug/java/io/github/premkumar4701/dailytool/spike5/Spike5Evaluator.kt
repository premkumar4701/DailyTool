package io.github.premkumar4701.dailytool.spike5

data class PromptEvalOutcome(
    val caseId: Int,
    val category: Spike5GrammarAndPrompts.PromptCategory,
    val userPrompt: String,
    val expectedSkill: String,
    val rawOutput: String,
    val validJson: Boolean,
    val correctSkill: Boolean,
    val correctParams: Boolean,
    val failureReason: String?,
    val ttftMs: Long,
    val totalMs: Long,
    val tokenCount: Int
) {
    val tokensPerSec: Double
        get() {
            val decodeMs = (totalMs - ttftMs).coerceAtLeast(1L)
            return if (tokenCount > 1) ((tokenCount - 1) * 1000.0) / decodeMs else (tokenCount * 1000.0) / totalMs.coerceAtLeast(1L)
        }
}

/**
 * Pure-Kotlin JSON parser and evaluator for Spike 5 tool-calling benchmark outputs
 * (avoids Android stub org.json.JSONObject in JVM unit tests).
 */
object Spike5Evaluator {

    fun evaluate(
        case: Spike5GrammarAndPrompts.BenchmarkPromptCase,
        rawOutput: String,
        ttftMs: Long,
        totalMs: Long,
        tokenCount: Int
    ): PromptEvalOutcome {
        val parsed = runCatching { parseJsonObjectStrict(rawOutput) }.getOrNull()
        if (parsed == null) {
            return PromptEvalOutcome(
                caseId = case.id,
                category = case.category,
                userPrompt = case.userPrompt,
                expectedSkill = case.expectedSkill,
                rawOutput = rawOutput,
                validJson = false,
                correctSkill = false,
                correctParams = false,
                failureReason = "Invalid JSON",
                ttftMs = ttftMs,
                totalMs = totalMs,
                tokenCount = tokenCount
            )
        }

        val actualSkill = parsed["skill"] as? String
        @Suppress("UNCHECKED_CAST")
        val paramsObj = parsed["parameters"] as? Map<String, Any?>
        if (actualSkill.isNullOrBlank() || paramsObj == null) {
            return PromptEvalOutcome(
                caseId = case.id,
                category = case.category,
                userPrompt = case.userPrompt,
                expectedSkill = case.expectedSkill,
                rawOutput = rawOutput,
                validJson = false,
                correctSkill = false,
                correctParams = false,
                failureReason = "Missing skill or parameters object",
                ttftMs = ttftMs,
                totalMs = totalMs,
                tokenCount = tokenCount
            )
        }

        val skillOk = actualSkill == case.expectedSkill
        val (paramsOk, paramReason) = if (!skillOk) {
            false to "Wrong skill: expected ${case.expectedSkill}, got $actualSkill"
        } else {
            case.paramValidator(paramsObj)
        }

        return PromptEvalOutcome(
            caseId = case.id,
            category = case.category,
            userPrompt = case.userPrompt,
            expectedSkill = case.expectedSkill,
            rawOutput = rawOutput,
            validJson = true,
            correctSkill = skillOk,
            correctParams = paramsOk,
            failureReason = paramReason,
            ttftMs = ttftMs,
            totalMs = totalMs,
            tokenCount = tokenCount
        )
    }

    private fun parseJsonObjectStrict(input: String): Map<String, Any?> {
        val p = JsonParser(input)
        val value = p.parseValue()
        p.skipWs()
        require(p.eof()) { "Trailing characters after JSON object" }
        @Suppress("UNCHECKED_CAST")
        return value as? Map<String, Any?> ?: error("Root is not a JSON object")
    }

    private class JsonParser(private val s: String) {
        private var pos = 0

        fun eof(): Boolean = pos >= s.length

        fun skipWs() {
            while (pos < s.length && s[pos].isWhitespace()) pos++
        }

        fun parseValue(): Any? {
            skipWs()
            require(!eof()) { "Unexpected EOF" }
            return when (val c = s[pos]) {
                '{' -> parseObject()
                '[' -> parseArray()
                '"' -> parseString()
                't' -> parseLiteral("true", true)
                'f' -> parseLiteral("false", false)
                'n' -> parseLiteral("null", null)
                '-', in '0'..'9' -> parseNumber()
                else -> error("Unexpected char '$c' at $pos")
            }
        }

        private fun parseObject(): Map<String, Any?> {
            pos++ // '{'
            skipWs()
            val map = LinkedHashMap<String, Any?>()
            if (pos < s.length && s[pos] == '}') {
                pos++
                return map
            }
            while (true) {
                skipWs()
                val key = parseString()
                skipWs()
                require(pos < s.length && s[pos] == ':') { "Expected ':' at $pos" }
                pos++
                val v = parseValue()
                map[key] = v
                skipWs()
                require(pos < s.length) { "Unterminated object" }
                when (s[pos]) {
                    ',' -> pos++
                    '}' -> {
                        pos++
                        return map
                    }
                    else -> error("Expected ',' or '}' at $pos")
                }
            }
        }

        private fun parseArray(): List<Any?> {
            pos++ // '['
            skipWs()
            val list = ArrayList<Any?>()
            if (pos < s.length && s[pos] == ']') {
                pos++
                return list
            }
            while (true) {
                list += parseValue()
                skipWs()
                require(pos < s.length) { "Unterminated array" }
                when (s[pos]) {
                    ',' -> pos++
                    ']' -> {
                        pos++
                        return list
                    }
                    else -> error("Expected ',' or ']' at $pos")
                }
            }
        }

        private fun parseString(): String {
            require(pos < s.length && s[pos] == '"') { "Expected '\"' at $pos" }
            pos++
            val sb = StringBuilder()
            while (pos < s.length) {
                val c = s[pos++]
                when (c) {
                    '"' -> return sb.toString()
                    '\\' -> {
                        require(pos < s.length) { "Unterminated escape" }
                        when (val e = s[pos++]) {
                            '"', '\\', '/' -> sb.append(e)
                            'b' -> sb.append('\b')
                            'f' -> sb.append('\u000C')
                            'n' -> sb.append('\n')
                            'r' -> sb.append('\r')
                            't' -> sb.append('\t')
                            'u' -> {
                                require(pos + 4 <= s.length) { "Short unicode escape" }
                                sb.append(s.substring(pos, pos + 4).toInt(16).toChar())
                                pos += 4
                            }
                            else -> error("Bad escape '\\$e'")
                        }
                    }
                    else -> {
                        require(c.code >= 0x20) { "Unescaped control char" }
                        sb.append(c)
                    }
                }
            }
            error("Unterminated string")
        }

        private fun parseLiteral(lit: String, value: Any?): Any? {
            require(s.startsWith(lit, pos)) { "Expected $lit at $pos" }
            pos += lit.length
            return value
        }

        private fun parseNumber(): Number {
            val start = pos
            if (s[pos] == '-') pos++
            require(pos < s.length && s[pos].isDigit()) { "Bad number at $start" }
            while (pos < s.length && s[pos].isDigit()) pos++
            var isFloat = false
            if (pos < s.length && s[pos] == '.') {
                isFloat = true
                pos++
                require(pos < s.length && s[pos].isDigit()) { "Bad fraction at $start" }
                while (pos < s.length && s[pos].isDigit()) pos++
            }
            if (pos < s.length && (s[pos] == 'e' || s[pos] == 'E')) {
                isFloat = true
                pos++
                if (pos < s.length && (s[pos] == '+' || s[pos] == '-')) pos++
                require(pos < s.length && s[pos].isDigit()) { "Bad exponent at $start" }
                while (pos < s.length && s[pos].isDigit()) pos++
            }
            val raw = s.substring(start, pos)
            return if (isFloat) raw.toDouble() else raw.toLong()
        }
    }
}
