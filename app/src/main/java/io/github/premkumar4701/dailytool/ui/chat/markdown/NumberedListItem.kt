package io.github.premkumar4701.dailytool.ui.chat.markdown

/**
 * Single item in a [MarkdownBlock.NumberedList] preserving its original numeric label.
 */
data class NumberedListItem(
    val number: Int,
    val text: String,
)
