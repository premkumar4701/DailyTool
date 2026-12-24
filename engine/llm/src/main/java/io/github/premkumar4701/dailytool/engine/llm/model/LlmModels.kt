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
        const val HIGH_RES_IMAGE_PIXEL_THRESHOLD = 8_000_000L
        const val DEFAULT_IDLE_TIMEOUT_MS = 120_000L

        val LOCKED_DEFAULT = LlmLoadConfig()
    }
}

data class LlmGenerateParams(
    val maxTokens: Int = 512,
    val temperature: Float = LlmLoadConfig.DEFAULT_TEMPERATURE,
    val systemPrompt: String? = null,
    val grammar: String? = null
)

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
