package io.github.premkumar4701.dailytool.domain.skills.registry.model

data class PromptExample(
    val userPrompt: String,
    val parameters: Map<String, Any?> = emptyMap()
)

data class GeneratedPromptBundle(
    val systemPrompt: String,
    val grammarGbnf: String,
    val classificationGbnf: String,
    val promptSha256: String,
    val promptCharCount: Int,
    val estimatedTokens: Int,
    val grammarBytes: Int,
    val classificationGrammarBytes: Int
)
