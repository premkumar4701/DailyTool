package com.arm.aichat

import com.arm.aichat.InferenceEngine.State
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.StateFlow

/**
 * Interface defining the core LLM inference operations.
 */
interface InferenceEngine {
    /**
     * Current state of the inference engine
     */
    val state: StateFlow<State>

    /**
     * Load a model from the given path.
     *
     * @throws UnsupportedArchitectureException if model architecture not supported
     */
    suspend fun loadModel(pathToModel: String)

    /**
     * Load a model from the given path with configurable context/batch/temperature/GBNF grammar (Spike 5).
     */
    suspend fun loadModelWithConfig(
        pathToModel: String,
        nCtx: Int,
        nBatch: Int,
        temp: Float,
        grammar: String?,
        useExtraBufts: Boolean = true
    )

    /**
     * Loads only the GGUF weights (mmap) without initializing llama_context (Spike 5 memory probe).
     */
    suspend fun loadWeightsOnly(pathToModel: String, useExtraBufts: Boolean = true)

    /**
     * Saves the evaluated system-prompt KV state in memory (Spike 5b). Returns saved state bytes.
     */
    suspend fun saveSystemPromptState(): Long

    /**
     * Restores the saved system-prompt KV state into the active context (Spike 5b).
     */
    suspend fun restoreSystemPromptState()

    /**
     * Returns llama_print_system_info() from native code (Spike 5b).
     */
    suspend fun getNativeSystemInfo(): String

    /**
     * Initializes or recreates llama_context on an already-loaded model (Spike 5).
     */
    suspend fun recreateContext(nCtx: Int, nBatch: Int, temp: Float, grammar: String?)

    suspend fun recreateContextWithSampling(
        nCtx: Int,
        nBatch: Int,
        temp: Float,
        topP: Float,
        topK: Int,
        repeatPenalty: Float,
        grammar: String? = null
    ) {
        recreateContext(nCtx, nBatch, temp, grammar)
    }

    fun requestCancelGeneration() {}

    fun continueGeneration(predictLength: Int = DEFAULT_PREDICT_LENGTH): Flow<String> =
        throw UnsupportedOperationException("Continue generation not supported")

    fun getLastChatTurnMeta(): String = "0|0|0|0|0|0"

    /**
     * Frees llama_context and sampler while keeping GGUF weights loaded (Spike 5).
     */
    suspend fun freeContextOnly()

    /**
     * Clears KV cache memory while keeping llama_context allocated (Spike 5).
     */
    suspend fun clearKvCache(clearData: Boolean = true)

    /**
     * Resets conversation KV cache and sampler state back to the processed system prompt (Spike 5).
     */
    suspend fun resetToSystemPrompt()

    /**
     * Sends a system prompt to the loaded model
     */
    suspend fun setSystemPrompt(systemPrompt: String)

    /**
     * Sends a user prompt to the loaded model and returns a Flow of generated tokens.
     */
    fun sendUserPrompt(message: String, predictLength: Int = DEFAULT_PREDICT_LENGTH): Flow<String>

    /**
     * Runs a benchmark with the specified parameters.
     */
    suspend fun bench(pp: Int, tg: Int, pl: Int, nr: Int = 1): String

    /**
     * Verifies direct zero-copy POSIX mmap() access on the specified file path.
     */
    suspend fun verifyPosixMmap(filePath: String): String

    /**
     * Scores candidate classification options via exact grammar-trie log-probabilities.
     */
    suspend fun classifyWithGrammar(userPrompt: String, options: List<String>): String

    /**
     * Unloads the currently loaded model.
     */
    fun cleanUp()

    /**
     * Cleans up resources when the engine is no longer needed.
     */
    fun destroy()

    /**
     * States of the inference engine
     */
    sealed class State {
        object Uninitialized : State()
        object Initializing : State()
        object Initialized : State()

        object LoadingModel : State()
        object UnloadingModel : State()
        object ModelReady : State()

        object Benchmarking : State()
        object ProcessingSystemPrompt : State()
        object ProcessingUserPrompt : State()

        object Generating : State()

        data class Error(val exception: Exception) : State()
    }

    companion object {
        const val DEFAULT_PREDICT_LENGTH = 1024
    }
}

val State.isUninterruptible
    get() = this is State.Initializing ||
        this is State.LoadingModel ||
        this is State.UnloadingModel ||
        this is State.Benchmarking ||
        this is State.ProcessingSystemPrompt ||
        this is State.ProcessingUserPrompt

val State.isModelLoaded: Boolean
    get() = this is State.ModelReady ||
        this is State.Benchmarking ||
        this is State.ProcessingSystemPrompt ||
        this is State.ProcessingUserPrompt ||
        this is State.Generating

class UnsupportedArchitectureException(
    message: String = "Failed to load model: unsupported architecture or missing compute backend"
) : Exception(message)

class ContextFullException(
    message: String = "This chat is getting long - start a new one"
) : Exception(message)
