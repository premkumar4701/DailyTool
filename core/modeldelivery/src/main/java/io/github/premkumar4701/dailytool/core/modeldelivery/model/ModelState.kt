package io.github.premkumar4701.dailytool.core.modeldelivery.model

import java.util.Locale

/**
 * Structured failure reasons emitted inside [ModelState.Error].
 */
sealed interface ModelErrorReason {
    val message: String

    data class InsufficientStorage(
        val requiredBytes: Long,
        val availableBytes: Long,
        override val message: String =
            "Not enough storage space. Need ${formatBytesMb(requiredBytes)}, available ${formatBytesMb(availableBytes)}."
    ) : ModelErrorReason

    data class HashMismatch(
        val expectedSha256: String,
        val actualSha256: String,
        override val message: String =
            "Model file integrity check failed (SHA-256 mismatch). Please re-download or re-import the model."
    ) : ModelErrorReason

    data class UnsupportedModel(
        val actualSha256: String?,
        val fileSizeBytes: Long?,
        override val message: String =
            "Unsupported model file. Only allowlisted v1.0 models (Qwen2.5-1.5B-Instruct Q4_K_M or Q3_K_M) are accepted."
    ) : ModelErrorReason

    data class DownloadFailed(
        val errorCode: Int? = null,
        val detail: String? = null,
        override val message: String = detail
            ?: "Model download failed${errorCode?.let { " (errorCode=$it)" }.orEmpty()}."
    ) : ModelErrorReason

    data object ImportCancelled : ModelErrorReason {
        override val message: String = "Model import was cancelled."
    }

    data class DownloadCancelled(
        override val message: String = "Model download was cancelled."
    ) : ModelErrorReason

    data class PackUnavailable(
        override val message: String
    ) : ModelErrorReason

    data class IoFailure(
        override val message: String,
        val causeMessage: String? = null
    ) : ModelErrorReason
}

/**
 * Single observable state for model acquisition (PAD + SAF), verification, and readiness.
 * Feeds the Model-Pending UI (Task 5.2) and `LlmEngine.load(path)`.
 */
sealed interface ModelState {
    data object NotInstalled : ModelState

    data class Downloading(
        val progress: Float,
        val bytesDownloaded: Long,
        val totalBytes: Long,
        val statusLabel: String = "DOWNLOADING"
    ) : ModelState

    data class AwaitingUserConfirmation(
        val statusCode: Int = 0,
        val statusLabel: String = "REQUIRES_USER_CONFIRMATION",
        val message: String = "Download over mobile data requires your confirmation."
    ) : ModelState

    data class Importing(
        val progress: Float,
        val bytesCopied: Long = 0L,
        val totalBytes: Long = -1L
    ) : ModelState

    data class Verifying(
        val progress: Float? = null,
        val message: String = "Verifying model integrity..."
    ) : ModelState

    data class Ready(
        val path: String,
        val modelId: String
    ) : ModelState

    data class Error(
        val reason: ModelErrorReason
    ) : ModelState {
        val message: String
            get() = reason.message
    }
}

internal fun formatBytesMb(bytes: Long): String {
    val mb = bytes.toDouble() / (1024.0 * 1024.0)
    return String.format(Locale.US, "%.1f MB", mb)
}
