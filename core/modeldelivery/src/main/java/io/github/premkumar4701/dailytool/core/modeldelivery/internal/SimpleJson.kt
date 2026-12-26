package io.github.premkumar4701.dailytool.core.modeldelivery.internal

/**
 * Minimal RFC-8259 JSON parser/writer for model allowlist and verification marker files.
 * Kept pure Kotlin so JVM unit tests run without Android stub `org.json` errors or extra deps.
 */
internal object SimpleJson {

    fun parseObject(json: String): Map<String, Any?> {
        val parser = Parser(json)
        val value = parser.parseValue()
        parser.skipWhitespace()
        if (!parser.isAtEnd()) {
            throw IllegalArgumentException("Unexpected trailing characters at index ${parser.index}")
        }
        @Suppress("UNCHECKED_CAST")
        return value as? Map<String, Any?>
            ?: throw IllegalArgumentException("Expected JSON object at root")
    }

    fun quote(value: String): String = buildString(value.length + 2) {
        append('"')
        for (ch in value) {
            when (ch) {
                '\\' -> append("\\\\")
                '"' -> append("\\\"")
                '\b' -> append("\\b")
                '\u000C' -> append("\\f")
                '\n' -> append("\\n")
                '\r' -> append("\\r")
                '\t' -> append("\\t")
                else -> if (ch < ' ') {
                    append("\\u")
                    append(ch.code.toString(16).padStart(4, '0'))
                } else {
                    append(ch)
                }
            }
        }
        append('"')
    }

    private class Parser(private val src: String) {
        var index: Int = 0

        fun isAtEnd(): Boolean = index >= src.length

        fun skipWhitespace() {
            while (index < src.length && src[index].isWhitespace()) {
                index++
            }
        }

        fun parseValue(): Any? {
            skipWhitespace()
            if (isAtEnd()) throw IllegalArgumentException("Unexpected end of JSON input")
            return when (src[index]) {
                '{' -> parseObject()
                '[' -> parseArray()
                '"' -> parseString()
                't' -> expectLiteral("true", true)
                'f' -> expectLiteral("false", false)
                'n' -> expectLiteral("null", null)
                '-', in '0'..'9' -> parseNumber()
                else -> throw IllegalArgumentException("Unexpected char '${src[index]}' at index $index")
            }
        }

        private fun parseObject(): Map<String, Any?> {
            index++ // '{'
            val map = linkedMapOf<String, Any?>()
            skipWhitespace()
            if (!isAtEnd() && src[index] == '}') {
                index++
                return map
            }
            while (true) {
                skipWhitespace()
                if (isAtEnd() || src[index] != '"') {
                    throw IllegalArgumentException("Expected string key at index $index")
                }
                val key = parseString()
                skipWhitespace()
                if (isAtEnd() || src[index] != ':') {
                    throw IllegalArgumentException("Expected ':' after key '$key' at index $index")
                }
                index++
                map[key] = parseValue()
                skipWhitespace()
                if (isAtEnd()) throw IllegalArgumentException("Unterminated JSON object")
                when (src[index]) {
                    ',' -> index++
                    '}' -> {
                        index++
                        return map
                    }
                    else -> throw IllegalArgumentException("Expected ',' or '}' at index $index")
                }
            }
        }

        private fun parseArray(): List<Any?> {
            index++ // '['
            val list = mutableListOf<Any?>()
            skipWhitespace()
            if (!isAtEnd() && src[index] == ']') {
                index++
                return list
            }
            while (true) {
                list.add(parseValue())
                skipWhitespace()
                if (isAtEnd()) throw IllegalArgumentException("Unterminated JSON array")
                when (src[index]) {
                    ',' -> index++
                    ']' -> {
                        index++
                        return list
                    }
                    else -> throw IllegalArgumentException("Expected ',' or ']' at index $index")
                }
            }
        }

        private fun parseString(): String {
            index++ // '"'
            val sb = StringBuilder()
            while (index < src.length) {
                val ch = src[index++]
                when (ch) {
                    '"' -> return sb.toString()
                    '\\' -> {
                        if (isAtEnd()) throw IllegalArgumentException("Unterminated escape sequence")
                        when (val esc = src[index++]) {
                            '"' -> sb.append('"')
                            '\\' -> sb.append('\\')
                            '/' -> sb.append('/')
                            'b' -> sb.append('\b')
                            'f' -> sb.append('\u000C')
                            'n' -> sb.append('\n')
                            'r' -> sb.append('\r')
                            't' -> sb.append('\t')
                            'u' -> {
                                if (index + 4 > src.length) {
                                    throw IllegalArgumentException("Truncated unicode escape at index $index")
                                }
                                val hex = src.substring(index, index + 4)
                                sb.append(hex.toInt(16).toChar())
                                index += 4
                            }
                            else -> throw IllegalArgumentException("Invalid escape '\\$esc' at index ${index - 1}")
                        }
                    }
                    else -> sb.append(ch)
                }
            }
            throw IllegalArgumentException("Unterminated JSON string")
        }

        private fun parseNumber(): Number {
            val start = index
            if (src[index] == '-') index++
            while (index < src.length && src[index].isDigit()) index++
            var isFloat = false
            if (index < src.length && src[index] == '.') {
                isFloat = true
                index++
                while (index < src.length && src[index].isDigit()) index++
            }
            if (index < src.length && (src[index] == 'e' || src[index] == 'E')) {
                isFloat = true
                index++
                if (index < src.length && (src[index] == '+' || src[index] == '-')) index++
                while (index < src.length && src[index].isDigit()) index++
            }
            val token = src.substring(start, index)
            return if (isFloat) token.toDouble() else token.toLong()
        }

        private fun expectLiteral(literal: String, value: Any?): Any? {
            if (!src.startsWith(literal, startIndex = index)) {
                throw IllegalArgumentException("Expected '$literal' at index $index")
            }
            index += literal.length
            return value
        }
    }
}
