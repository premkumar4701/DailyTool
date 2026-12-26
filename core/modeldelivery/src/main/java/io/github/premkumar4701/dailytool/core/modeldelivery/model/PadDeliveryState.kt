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
        val totalBytes: Long,
        val transferProgressPercent: Int = -1
    ) : PadDeliveryState {
        val progress: Float
            get() = when {
                statusLabel == "TRANSFERRING" && transferProgressPercent in 0..100 ->
                    (transferProgressPercent / 100f).coerceIn(0f, 1f)
                totalBytes > 0L ->
                    (bytesDownloaded.toFloat() / totalBytes.toFloat()).coerceIn(0f, 1f)
                else -> 0f
            }
    }

    data class NeedsConfirmation(
        val statusCode: Int,
        val statusLabel: String,
        val message: String
    ) : PadDeliveryState

    data class Canceled(
        val message: String = "Asset pack download was canceled."
    ) : PadDeliveryState

    data class NotAvailable(
        val reason: String,
        val isNotInstalled: Boolean = false
    ) : PadDeliveryState

    data class Error(val message: String, val errorCode: Int? = null) : PadDeliveryState
}
