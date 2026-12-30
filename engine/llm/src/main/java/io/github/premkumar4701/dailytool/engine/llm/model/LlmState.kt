package io.github.premkumar4701.dailytool.engine.llm.model

sealed interface LlmState {
    data object NotLoaded : LlmState

    data class Loading(val modelPath: String) : LlmState

    data class Ready(
        val modelPath: String,
        val contextActive: Boolean = true,
    ) : LlmState

    sealed interface Error : LlmState {
        val message: String

        data class ModelMissing(
            val modelPath: String,
            override val message: String = "Model file not found or unreadable: $modelPath",
        ) : Error

        data class RuntimeFailure(
            override val message: String,
            val cause: Throwable? = null,
        ) : Error
    }
}
