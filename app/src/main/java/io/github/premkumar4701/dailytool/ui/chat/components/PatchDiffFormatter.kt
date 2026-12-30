package io.github.premkumar4701.dailytool.ui.chat.components

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import io.github.premkumar4701.dailytool.domain.skills.DiffOp
import io.github.premkumar4701.dailytool.domain.skills.DiffToken

/**
 * Formats word-level diff tokens into an [AnnotatedString] using strike-through for
 * deletions and underline for insertions so changes are readable without color alone.
 */
object PatchDiffFormatter {
    fun format(
        tokens: List<DiffToken>,
        deleteBackground: Color = Color.Transparent,
        insertBackground: Color = Color.Transparent,
        deleteColor: Color = Color.Unspecified,
        insertColor: Color = Color.Unspecified,
    ): AnnotatedString = buildAnnotatedString {
        tokens.forEachIndexed { idx, token ->
            if (idx > 0) append(' ')
            val start = length
            append(token.text)
            when (token.op) {
                DiffOp.DELETE -> addStyle(
                    SpanStyle(
                        textDecoration = TextDecoration.LineThrough,
                        background = deleteBackground,
                        color = deleteColor,
                    ),
                    start = start,
                    end = length,
                )
                DiffOp.INSERT -> addStyle(
                    SpanStyle(
                        fontWeight = FontWeight.SemiBold,
                        textDecoration = TextDecoration.Underline,
                        background = insertBackground,
                        color = insertColor,
                    ),
                    start = start,
                    end = length,
                )
                DiffOp.EQUAL -> Unit
            }
        }
    }
}
