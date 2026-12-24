package io.github.premkumar4701.dailytool.core.modeldelivery

import androidx.activity.result.ActivityResultLauncher
import androidx.activity.result.IntentSenderRequest
import io.github.premkumar4701.dailytool.core.modeldelivery.model.PadDeliveryState
import kotlinx.coroutines.flow.StateFlow

/**
 * Contract for managing on-demand / fast-follow model asset pack delivery.
 */
interface ModelDeliveryManager {
    val packName: String
    val state: StateFlow<PadDeliveryState>

    fun registerListener()
    fun unregisterListener()
    fun checkPackLocation()
    fun fetchPack()
    fun cancelPack()
    fun launchConfirmationDialog(launcher: ActivityResultLauncher<IntentSenderRequest>)
}
