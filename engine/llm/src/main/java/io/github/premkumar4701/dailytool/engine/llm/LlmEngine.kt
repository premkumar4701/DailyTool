package io.github.premkumar4701.dailytool.engine.llm

import io.github.premkumar4701.dailytool.engine.llm.model.LlmChatTurnMeta
import io.github.premkumar4701.dailytool.engine.llm.model.LlmGenerateParams
import io.github.premkumar4701.dailytool.engine.llm.model.LlmLoadConfig
import io.github.premkumar4701.dailytool.engine.llm.model.LlmState
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.StateFlow

interface LlmEngine {
    val state: StateFlow<LlmState>

    suspend fun load(modelPath: String): Result<Unit>

    fun generate(
        prompt: String,
        params: LlmGenerateParams = LlmGenerateParams()
    ): Flow<String>

    suspend fun freeContext()

    suspend fun unload()

    suspend fun prepareForHighResImage(pixelCount: Long) {
        if (pixelCount > LlmLoadConfig.HIGH_RES_IMAGE_PIXEL_THRESHOLD) {
            unload()
        }
    }

    suspend fun prepareChatSession(systemPrompt: String, params: LlmGenerateParams) {
        // Default no-op for simple fake engines.
    }

    fun sendChatTurn(userMessage: String, params: LlmGenerateParams): Flow<String> =
        generate(userMessage, params)

    fun continueChatTurn(maxTokens: Int): Flow<String> =
        throw UnsupportedOperationException("continueChatTurn not supported")

    suspend fun resetChatSession() {
        freeContext()
    }

    fun cancelActiveGeneration() {}

    fun getLastChatTurnMeta(): LlmChatTurnMeta = LlmChatTurnMeta()

    fun onAppBackgrounded() {}

    fun onAppForegrounded() {}

    fun close() {}
}
