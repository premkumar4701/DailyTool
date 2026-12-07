package io.github.premkumar4701.dailytool.engine.llm

import io.github.premkumar4701.dailytool.engine.llm.model.MmapProbeResult
import kotlinx.coroutines.flow.Flow

/**
 * Abstract interface for local on-device LLM inference.
 * Decouples the application from the underlying runtime (llama.cpp, LiteRT, etc.)
 */
interface LlmEngine {
    val isInitialized: Boolean

    suspend fun loadModel(modelPath: String): Result<Unit>

    suspend fun setSystemPrompt(systemPrompt: String): Result<Unit>

    fun generate(userPrompt: String, maxTokens: Int = 512): Flow<String>

    suspend fun runBenchmark(pp: Int = 512, tg: Int = 128): Result<String>

    suspend fun verifyPosixMmap(filePath: String): Result<MmapProbeResult>

    fun unload()
}
