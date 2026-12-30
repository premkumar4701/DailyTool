package io.github.premkumar4701.dailytool.ui.chat.markdown

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight

/**
 * Lightweight zero-dependency Markdown parser for assistant chat bubbles.
 * Supports bold (`**`/`__`), italic (`*`/`_`), bullets (`- `/` * `), numbered lists (`1. `),
 * inline code (`` `code` ``), and fenced code blocks (```` ``` ````), handling unclosed markers
 * gracefully during token streaming.
 */
object SimpleMarkdownParser {

    private val BULLET_REGEX = Regex("""^\s*[-*]\s+(.+)$""")
    private val NUMBERED_REGEX = Regex("""^\s*(\d+)[.)]\s+(.+)$""")
    private val FENCE_REGEX = Regex("""^\s*```([a-zA-Z0-9_+-]*)\s*$""")

    fun parseBlocks(raw: String): List<MarkdownBlock> {
        if (raw.isEmpty()) return emptyList()
        val lines = raw.replace("\r\n", "\n").split('\n')
        val blocks = mutableListOf<MarkdownBlock>()

        val paragraphLines = mutableListOf<String>()
        val bulletItems = mutableListOf<String>()
        val numberedItems = mutableListOf<NumberedListItem>()
        var inCodeBlock = false
        var codeLang: String? = null
        val codeLines = mutableListOf<String>()

        fun flushParagraph() {
            if (paragraphLines.isNotEmpty()) {
                blocks += MarkdownBlock.Paragraph(paragraphLines.joinToString("\n"))
                paragraphLines.clear()
            }
        }

        fun flushBullets() {
            if (bulletItems.isNotEmpty()) {
                blocks += MarkdownBlock.BulletList(bulletItems.toList())
                bulletItems.clear()
            }
        }

        fun flushNumbered() {
            if (numberedItems.isNotEmpty()) {
                blocks += MarkdownBlock.NumberedList(numberedItems.toList())
                numberedItems.clear()
            }
        }

        fun flushAllText() {
            flushParagraph()
            flushBullets()
            flushNumbered()
        }

        for (line in lines) {
            val fenceMatch = FENCE_REGEX.matchEntire(line)
            if (fenceMatch != null) {
                if (inCodeBlock) {
                    blocks += MarkdownBlock.CodeBlock(
                        code = codeLines.joinToString("\n"),
                        language = codeLang,
                    )
                    codeLines.clear()
                    codeLang = null
                    inCodeBlock = false
                } else {
                    flushAllText()
                    inCodeBlock = true
                    codeLang = fenceMatch.groupValues[1].takeIf { it.isNotBlank() }
                }
                continue
            }

            if (inCodeBlock) {
                codeLines += line
                continue
            }

            if (line.isBlank()) {
                flushAllText()
                continue
            }

            val bulletMatch = BULLET_REGEX.matchEntire(line)
            if (bulletMatch != null) {
                flushParagraph()
                flushNumbered()
                bulletItems += bulletMatch.groupValues[1]
                continue
            }

            val numberedMatch = NUMBERED_REGEX.matchEntire(line)
            if (numberedMatch != null) {
                flushParagraph()
                flushBullets()
                val num = numberedMatch.groupValues[1].toIntOrNull() ?: (numberedItems.size + 1)
                numberedItems += NumberedListItem(num, numberedMatch.groupValues[2])
                continue
            }

            flushBullets()
            flushNumbered()
            paragraphLines += line
        }

        if (inCodeBlock) {
            blocks += MarkdownBlock.CodeBlock(
                code = codeLines.joinToString("\n"),
                language = codeLang,
            )
        } else {
            flushAllText()
        }

        return blocks
    }

    fun parseInline(
        raw: String,
        codeBackground: Color = Color(0x1F808080),
        codeColor: Color = Color.Unspecified,
    ): AnnotatedString = buildAnnotatedString {
        var i = 0
        val len = raw.length
        while (i < len) {
            when {
                // Inline code: `code`
                raw[i] == '`' -> {
                    val close = raw.indexOf('`', startIndex = i + 1)
                    if (close > i + 1) {
                        val start = length
                        append(raw.substring(i + 1, close))
                        addStyle(
                            style = SpanStyle(
                                fontFamily = FontFamily.Monospace,
                                background = codeBackground,
                                color = codeColor,
                            ),
                            start = start,
                            end = length,
                        )
                        i = close + 1
                    } else {
                        append('`')
                        i++
                    }
                }
                // Bold: **text** or __text__
                (raw.startsWith("**", i) || raw.startsWith("__", i)) -> {
                    val delim = raw.substring(i, i + 2)
                    val close = findClosingDelimiter(raw, delim, startIndex = i + 2)
                    if (close > i + 2) {
                        val start = length
                        val inner = parseInline(raw.substring(i + 2, close), codeBackground, codeColor)
                        append(inner)
                        addStyle(
                            style = SpanStyle(fontWeight = FontWeight.Bold),
                            start = start,
                            end = length,
                        )
                        i = close + 2
                    } else {
                        append(delim)
                        i += 2
                    }
                }
                // Italic: *text* or _text_
                (raw[i] == '*' || raw[i] == '_') && isOpeningItalic(raw, i) -> {
                    val delim = raw[i]
                    val close = findClosingItalic(raw, delim, startIndex = i + 1)
                    if (close > i + 1) {
                        val start = length
                        val inner = parseInline(raw.substring(i + 1, close), codeBackground, codeColor)
                        append(inner)
                        addStyle(
                            style = SpanStyle(fontStyle = FontStyle.Italic),
                            start = start,
                            end = length,
                        )
                        i = close + 1
                    } else {
                        append(delim)
                        i++
                    }
                }
                else -> {
                    append(raw[i])
                    i++
                }
            }
        }
    }

    private fun findClosingDelimiter(raw: String, delim: String, startIndex: Int): Int {
        var idx = startIndex
        while (idx < raw.length) {
            if (raw[idx] == '`') {
                val closeCode = raw.indexOf('`', idx + 1)
                idx = if (closeCode != -1) closeCode + 1 else idx + 1
                continue
            }
            if (raw.startsWith(delim, idx) && !raw[idx - 1].isWhitespace()) {
                return idx
            }
            idx++
        }
        return -1
    }

    private fun isOpeningItalic(raw: String, index: Int): Boolean {
        if (index + 1 >= raw.length || raw[index + 1].isWhitespace()) return false
        val ch = raw[index]
        // Avoid treating snake_case underscores inside words as italic markers.
        if (ch == '_' && index > 0 && raw[index - 1].isLetterOrDigit()) return false
        return true
    }

    private fun findClosingItalic(raw: String, delim: Char, startIndex: Int): Int {
        var idx = startIndex
        while (idx < raw.length) {
            if (raw[idx] == '`') {
                val closeCode = raw.indexOf('`', idx + 1)
                idx = if (closeCode != -1) closeCode + 1 else idx + 1
                continue
            }
            if (raw[idx] == delim && !raw[idx - 1].isWhitespace()) {
                // Skip doubled delimiter so **bold** isn't split early.
                val nextIsSame = idx + 1 < raw.length && raw[idx + 1] == delim
                val prevIsSame = raw[idx - 1] == delim
                if (!nextIsSame && !prevIsSame) {
                    if (delim == '_' && idx + 1 < raw.length && raw[idx + 1].isLetterOrDigit()) {
                        idx++
                        continue
                    }
                    return idx
                }
            }
            idx++
        }
        return -1
    }
}
