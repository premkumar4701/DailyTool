package io.github.premkumar4701.dailytool.engine.llm.model

data class LlmChatTurnMeta(
    val prefillMs: Long = 0L,
    val stopReasonCode: Int = 0,
    val contextShifted: Boolean = false,
    val generatedTokens: Int = 0,
    val currentPositionsUsed: Int = 0,
    val contextCapacity: Int = LlmLoadConfig.LOCKED_N_CTX,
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
                contextCapacity = parts[5].toIntOrNull() ?: LlmLoadConfig.LOCKED_N_CTX,
            )
        }
    }
}
