package io.github.premkumar4701.dailytool.engine.llm

import java.time.LocalDateTime
import java.time.format.DateTimeFormatter

/**
 * Builds the concise (<150 tokens) system prompt for offline general chat,
 * including the current device date and time.
 */
object ChatSystemPromptBuilder {
    private val formatter = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm")

    fun build(
        now: LocalDateTime = LocalDateTime.now(),
    ): String =
        "You are DailyTool, a helpful offline AI assistant running entirely on the user's phone with no internet. " +
            "Current device time: ${now.format(formatter)}. " +
            "You cannot browse the web or look up live information (news, weather, prices, scores). " +
            "Your knowledge may be outdated or wrong—say so when unsure. " +
            "Never refuse harmless requests; if you do not understand, ask the user to rephrase. " +
            "Reply concisely in the user's language (including Hindi or Hinglish). " +
            "You cannot see the user's files unless text is provided here, and you never edit files yourself."
}
