package io.github.premkumar4701.dailytool.engine.llm

import io.github.premkumar4701.dailytool.engine.llm.model.LlmGenerateParams
import io.github.premkumar4701.dailytool.engine.llm.model.LlmLoadConfig

data class LlmChatConfig(
    val maxTokensPerReply: Int = LlmLoadConfig.DEFAULT_CHAT_MAX_TOKENS,
    val temperature: Float = LlmLoadConfig.DEFAULT_CHAT_TEMPERATURE,
    val topP: Float = LlmLoadConfig.DEFAULT_CHAT_TOP_P,
    val topK: Int = LlmLoadConfig.DEFAULT_CHAT_TOP_K,
    val repeatPenalty: Float = LlmLoadConfig.DEFAULT_CHAT_REPEAT_PENALTY,
) {
    fun toGenerateParams(systemPrompt: String? = null): LlmGenerateParams = LlmGenerateParams(
        maxTokens = maxTokensPerReply,
        temperature = temperature,
        topP = topP,
        topK = topK,
        repeatPenalty = repeatPenalty,
        systemPrompt = systemPrompt,
        grammar = null,
    )
}
