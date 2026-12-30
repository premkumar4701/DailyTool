package io.github.premkumar4701.dailytool.ui.chat.components

import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration

/**
 * Highlights query matches inside a search snippet using bold + underline
 * so matches are distinguishable without relying on color alone.
 */
object SearchSnippetHighlighter {
    fun highlight(snippet: String, query: String): AnnotatedString = buildAnnotatedString {
        append(snippet)
        val trimmed = query.trim()
        if (trimmed.isEmpty() || snippet.isEmpty()) return@buildAnnotatedString

        val terms = trimmed
            .split(Regex("""\s+"""))
            .filter { it.isNotEmpty() }
            .distinct()
        val lowerSnippet = snippet.lowercase()
        val highlightStyle = SpanStyle(
            fontWeight = FontWeight.Bold,
            textDecoration = TextDecoration.Underline,
        )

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
