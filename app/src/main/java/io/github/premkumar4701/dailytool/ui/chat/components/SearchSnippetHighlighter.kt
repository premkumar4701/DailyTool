package io.github.premkumar4701.dailytool.ui.chat.components

import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration

/**
 * Highlights query matches inside a search snippet using bold + underline
 * so matches are distinguishable without relying on color alone.
 * Strips SQLite FTS `[` `]` marker delimiters when present.
 */
object SearchSnippetHighlighter {
    private val FTS_MARKER_REGEX = Regex("""\[([^\[\]]+)]""")

    /** Returns the plain snippet text without `[` `]` highlight delimiters. */
    fun stripMarkers(snippet: String): String =
        FTS_MARKER_REGEX.replace(snippet) { it.groupValues[1] }

    fun highlight(snippet: String, query: String): AnnotatedString = buildAnnotatedString {
        if (snippet.isEmpty()) return@buildAnnotatedString

        val highlightStyle = SpanStyle(
            fontWeight = FontWeight.Bold,
            textDecoration = TextDecoration.Underline,
        )

        val matches = FTS_MARKER_REGEX.findAll(snippet).toList()
        if (matches.isNotEmpty()) {
            var cursor = 0
            for (match in matches) {
                if (match.range.first > cursor) {
                    append(snippet.substring(cursor, match.range.first))
                }
                val start = length
                append(match.groupValues[1])
                addStyle(highlightStyle, start = start, end = length)
                cursor = match.range.last + 1
            }
            if (cursor < snippet.length) {
                append(snippet.substring(cursor))
            }
            return@buildAnnotatedString
        }

        append(snippet)
        val trimmed = query.trim()
        if (trimmed.isEmpty()) return@buildAnnotatedString

        val terms = trimmed
            .split(Regex("""\s+"""))
            .filter { it.isNotEmpty() }
            .distinct()
        val lowerSnippet = snippet.lowercase()

        for (term in terms) {
            val needle = term.lowercase()
            var start = 0
            while (start < lowerSnippet.length) {
                val found = lowerSnippet.indexOf(needle, startIndex = start)
                if (found < 0) break
                addStyle(highlightStyle, start = found, end = found + needle.length)
                start = found + needle.length
            }
        }
    }
}
