package io.github.premkumar4701.dailytool.engine.llm.model

data class LlmGenerateParams(
    val maxTokens: Int = 512,
    val temperature: Float = LlmLoadConfig.DEFAULT_TEMPERATURE,
    val topP: Float = 0.95f,
    val topK: Int = 40,
    val repeatPenalty: Float = 1.0f,
    val systemPrompt: String? = null,
    val grammar: String? = null,
)
