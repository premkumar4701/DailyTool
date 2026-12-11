package io.github.premkumar4701.dailytool.core.modeldelivery.model

/**
 * UI-observable lifecycle state of Play Asset Delivery model pack acquisition.
 */
sealed interface PadDeliveryState {
    data object Idle : PadDeliveryState
    data object Checking : PadDeliveryState
    data class Ready(val inspection: PadPackInspection) : PadDeliveryState

    data class Downloading(
        val statusCode: Int,
        val statusLabel: String,
        val bytesDownloaded: Long,
        val totalBytes: Long
    ) : PadDeliveryState {
        val progress: Float
            get() = if (totalBytes > 0L) {
                (bytesDownloaded.toFloat() / totalBytes.toFloat()).coerceIn(0f, 1f)
            } else {
                0f
            }
    }

    data class NeedsConfirmation(
        val statusCode: Int,
        val statusLabel: String,
        val message: String
    ) : PadDeliveryState

    data class NotAvailable(val reason: String) : PadDeliveryState
    data class Error(val message: String, val errorCode: Int? = null) : PadDeliveryState
}
