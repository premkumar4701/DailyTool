package io.github.premkumar4701.dailytool.engine.llm

import android.content.Context
import com.arm.aichat.AiChat
import com.arm.aichat.InferenceEngine
import kotlinx.coroutines.flow.Flow

/**
 * llama.cpp JNI implementation of [LlmEngine] with ARM NEON / KleidiAI optimizations.
 */
class LlamaCppEngine(private val context: Context) : LlmEngine {

    private val inferenceEngine: InferenceEngine by lazy {
        AiChat.getInferenceEngine(context)
    }

    override val isInitialized: Boolean
        get() = inferenceEngine.state.value !is InferenceEngine.State.Uninitialized

    override suspend fun loadModel(modelPath: String): Result<Unit> = runCatching {
        inferenceEngine.loadModel(modelPath)
    }

    override suspend fun setSystemPrompt(systemPrompt: String): Result<Unit> = runCatching {
        inferenceEngine.setSystemPrompt(systemPrompt)
    }

    override fun generate(userPrompt: String, maxTokens: Int): Flow<String> {
        return inferenceEngine.sendUserPrompt(userPrompt, maxTokens)
    }

    override suspend fun runBenchmark(pp: Int, tg: Int): Result<String> = runCatching {
        inferenceEngine.bench(pp = pp, tg = tg, pl = 1, nr = 1)
    }

    override fun unload() {
        inferenceEngine.cleanUp()
    }
}
