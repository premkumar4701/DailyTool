package io.github.premkumar4701.dailytool.ui.chat.markdown

/**
 * Block-level nodes produced by [SimpleMarkdownParser.parseBlocks].
 */
sealed interface MarkdownBlock {
    data class Paragraph(val text: String) : MarkdownBlock

    data class BulletList(val items: List<String>) : MarkdownBlock

    data class NumberedList(val items: List<NumberedListItem>) : MarkdownBlock

    data class CodeBlock(
        val code: String,
        val language: String? = null,
    ) : MarkdownBlock
}
