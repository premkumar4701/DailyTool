package io.github.premkumar4701.dailytool.engine.llm

enum class ChatStopReason {
    END_OF_TURN,
    MAX_TOKENS,
    STOPPED,
    CONTEXT_FULL,
    ERROR,
}
