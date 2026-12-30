package io.github.premkumar4701.dailytool.engine.llm

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.StateFlow

interface ChatSession {
    val lastTurnStats: StateFlow<ChatTurnStats?>
    val isModelLoaded: Boolean
    val isLoadingModel: StateFlow<Boolean>
    val canContinue: Boolean

    fun start(systemPrompt: String)

    /**
     * Updates the preferred reply language in the chat system prompt for subsequent turns.
     */
    fun setReplyLanguage(language: String?) {}

    /**
     * Loads the model and pre-warms the chat context + system prompt in the background
     * so the user's first question responds immediately without waiting for cold load.
     */
    suspend fun preload(): Result<Unit> = Result.success(Unit)

    fun send(userMessage: String): Flow<String>
    fun continueGeneration(): Flow<String>
    fun stop()
    suspend fun reset()
}
