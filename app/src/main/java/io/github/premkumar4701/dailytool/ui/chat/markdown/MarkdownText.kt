package io.github.premkumar4701.dailytool.ui.chat.markdown

import android.content.res.Configuration
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import io.github.premkumar4701.dailytool.core.designsystem.theme.DailyToolTheme

/**
 * Renders basic Markdown (bold, italic, bullets, numbered lists, inline code,
 * and fenced code blocks) in assistant chat bubbles without third-party dependencies.
 */
@Composable
fun MarkdownText(
    markdown: String,
    modifier: Modifier = Modifier,
    style: TextStyle = MaterialTheme.typography.bodyLarge,
    color: Color = MaterialTheme.colorScheme.onBackground,
) {
    val spacing = DailyToolTheme.spacing
    val codeBackground = MaterialTheme.colorScheme.surfaceContainerHighest
    val codeColor = MaterialTheme.colorScheme.onSurface
    val blocks = remember(markdown) { SimpleMarkdownParser.parseBlocks(markdown) }

    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(spacing.sm),
    ) {
        for (block in blocks) {
            when (block) {
                is MarkdownBlock.Paragraph -> {
                    val annotated = remember(block.text, codeBackground, codeColor) {
                        SimpleMarkdownParser.parseInline(
                            raw = block.text,
                            codeBackground = codeBackground,
                            codeColor = codeColor,
                        )
                    }
                    Text(
                        text = annotated,
                        style = style,
                        color = color,
                    )
                }
                is MarkdownBlock.BulletList -> Column(
                    verticalArrangement = Arrangement.spacedBy(spacing.xs),
                ) {
                    for (item in block.items) {
                        val annotated = remember(item, codeBackground, codeColor) {
                            SimpleMarkdownParser.parseInline(
                                raw = item,
                                codeBackground = codeBackground,
                                codeColor = codeColor,
                            )
                        }
                        Row(
                            horizontalArrangement = Arrangement.spacedBy(spacing.sm),
                            modifier = Modifier.padding(start = spacing.xs),
                        ) {
                            Text(text = "•", style = style, color = color)
                            Text(text = annotated, style = style, color = color, modifier = Modifier.weight(1f))
                        }
                    }
                }
                is MarkdownBlock.NumberedList -> Column(
                    verticalArrangement = Arrangement.spacedBy(spacing.xs),
                ) {
                    for (item in block.items) {
                        val annotated = remember(item.text, codeBackground, codeColor) {
                            SimpleMarkdownParser.parseInline(
                                raw = item.text,
                                codeBackground = codeBackground,
                                codeColor = codeColor,
                            )
                        }
                        Row(
                            horizontalArrangement = Arrangement.spacedBy(spacing.sm),
                            modifier = Modifier.padding(start = spacing.xs),
                        ) {
                            Text(text = "${item.number}.", style = style, color = color)
                            Text(text = annotated, style = style, color = color, modifier = Modifier.weight(1f))
                        }
                    }
                }
                is MarkdownBlock.CodeBlock -> Surface(
                    modifier = Modifier.fillMaxWidth(),
                    shape = MaterialTheme.shapes.medium,
                    color = codeBackground,
                    contentColor = codeColor,
                ) {
                    Column(
                        modifier = Modifier.padding(spacing.md),
                        verticalArrangement = Arrangement.spacedBy(spacing.xs),
                    ) {
                        if (!block.language.isNullOrBlank()) {
                            Text(
                                text = block.language,
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        Text(
                            text = block.code,
                            style = MaterialTheme.typography.bodyMedium.copy(fontFamily = FontFamily.Monospace),
                            modifier = Modifier.horizontalScroll(rememberScrollState()),
                        )
                    }
                }
            }
        }
    }
}

@Preview(name = "MarkdownText - Light", showBackground = true)
@Preview(name = "MarkdownText - Dark", uiMode = Configuration.UI_MODE_NIGHT_YES, showBackground = true)
@Composable
private fun MarkdownTextPreview() {
    DailyToolTheme {
        Surface {
            MarkdownText(
                markdown = """
                    Here is **bold** and *italic* with `inlineCode()`.

                    - First bullet
                    - Second **bold** bullet

                    1. Step one
                    2. Step two

                    ```kotlin
                    val x = 17 * 24
                    ```
                """.trimIndent(),
                modifier = Modifier.padding(16.dp),
            )
        }
    }
}
