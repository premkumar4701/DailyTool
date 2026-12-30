package io.github.premkumar4701.dailytool.engine.llm.model

data class LlmLoadConfig(
    val nCtx: Int = LOCKED_N_CTX,
    val nBatch: Int = LOCKED_N_BATCH,
    val temp: Float = DEFAULT_TEMPERATURE,
    val useExtraBufts: Boolean = LOCKED_USE_EXTRA_BUFTS
) {
    companion object {
        const val LOCKED_N_CTX = 2048
        const val LOCKED_N_BATCH = 512
        const val LOCKED_USE_EXTRA_BUFTS = false
        const val DEFAULT_TEMPERATURE = 0.2f
        const val DEFAULT_CHAT_TEMPERATURE = 0.7f
        const val DEFAULT_CHAT_TOP_P = 0.9f
        const val DEFAULT_CHAT_TOP_K = 40
        const val DEFAULT_CHAT_REPEAT_PENALTY = 1.1f
        const val DEFAULT_CHAT_MAX_TOKENS = 400
        const val HIGH_RES_IMAGE_PIXEL_THRESHOLD = 8_000_000L
        const val DEFAULT_IDLE_TIMEOUT_MS = 300_000L

        val LOCKED_DEFAULT = LlmLoadConfig()
    }
}

data class LlmGenerateParams(
    val maxTokens: Int = 512,
    val temperature: Float = LlmLoadConfig.DEFAULT_TEMPERATURE,
    val topP: Float = 0.95f,
    val topK: Int = 40,
    val repeatPenalty: Float = 1.0f,
    val systemPrompt: String? = null,
    val grammar: String? = null
)

data class LlmChatTurnMeta(
    val prefillMs: Long = 0L,
    val stopReasonCode: Int = 0,
    val contextShifted: Boolean = false,
    val generatedTokens: Int = 0,
    val currentPositionsUsed: Int = 0,
    val contextCapacity: Int = LlmLoadConfig.LOCKED_N_CTX
) {
    companion object {
        const val STOP_NONE = 0
        const val STOP_EOG = 1
        const val STOP_MAX_TOKENS = 2
        const val STOP_CONTEXT_FULL = 3
        const val STOP_ERROR = 4

        fun parse(raw: String): LlmChatTurnMeta {
            val parts = raw.split('|')
            if (parts.size < 6) return LlmChatTurnMeta()
            return LlmChatTurnMeta(
                prefillMs = parts[0].toLongOrNull() ?: 0L,
                stopReasonCode = parts[1].toIntOrNull() ?: 0,
                contextShifted = parts[2] == "1",
                generatedTokens = parts[3].toIntOrNull() ?: 0,
                currentPositionsUsed = parts[4].toIntOrNull() ?: 0,
                contextCapacity = parts[5].toIntOrNull() ?: LlmLoadConfig.LOCKED_N_CTX
            )
        }
    }
}

sealed interface LlmState {
    data object NotLoaded : LlmState

    data class Loading(val modelPath: String) : LlmState

    data class Ready(
        val modelPath: String,
        val contextActive: Boolean = true
    ) : LlmState

    sealed interface Error : LlmState {
        val message: String

        data class ModelMissing(
            val modelPath: String,
            override val message: String = "Model file not found or unreadable: $modelPath"
        ) : Error

        data class RuntimeFailure(
            override val message: String,
            val cause: Throwable? = null
        ) : Error
    }
}
