package io.github.premkumar4701.dailytool.engine.llm

data class ChatTurnStats(
    val turnNumber: Int,
    val prefillMs: Long,
    val firstTokenMs: Long,
    val totalMs: Long,
    val generatedTokens: Int,
    val tokensPerSecond: Float,
    val stopReason: ChatStopReason,
    val contextShifted: Boolean,
    val contextPositionsUsed: Int,
    val contextCapacity: Int,
)
