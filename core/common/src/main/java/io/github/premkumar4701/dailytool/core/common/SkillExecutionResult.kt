package io.github.premkumar4701.dailytool.core.common

/**
 * Deterministic outcome contract for domain skills (Architecture Spec §9.2).
 */
sealed interface SkillExecutionResult<out T> {
    data class Success<T>(val data: T, val summary: String) : SkillExecutionResult<T>

    data class PartialFailure(
        val rollbackState: Any?,
        val reason: String,
        val recoveryAction: RecoveryAction
    ) : SkillExecutionResult<Nothing>

    data class Unrecoverable(
        val cause: Throwable,
        val userMessage: String
    ) : SkillExecutionResult<Nothing>
}

enum class RecoveryAction {
    PROMPT_USER_FOR_PARAMS,
    MANUAL_CROP_FALLBACK,
    RETRY_INFERENCE_ONCE,
    MODEL_PACK_UNAVAILABLE
}
