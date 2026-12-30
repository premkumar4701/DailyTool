package io.github.premkumar4701.dailytool.engine.llm.model

data class LlmLoadConfig(
    val nCtx: Int = LOCKED_N_CTX,
    val nBatch: Int = LOCKED_N_BATCH,
    val temp: Float = DEFAULT_TEMPERATURE,
    val useExtraBufts: Boolean = LOCKED_USE_EXTRA_BUFTS,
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
