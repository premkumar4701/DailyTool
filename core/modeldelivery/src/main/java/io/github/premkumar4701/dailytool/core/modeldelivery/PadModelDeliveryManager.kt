package io.github.premkumar4701.dailytool.core.modeldelivery

import android.content.Context
import android.util.Log
import androidx.activity.result.ActivityResultLauncher
import androidx.activity.result.IntentSenderRequest
import com.google.android.play.core.assetpacks.AssetPackException
import com.google.android.play.core.assetpacks.AssetPackLocation
import com.google.android.play.core.assetpacks.AssetPackManager
import com.google.android.play.core.assetpacks.AssetPackManagerFactory
import com.google.android.play.core.assetpacks.AssetPackState
import com.google.android.play.core.assetpacks.AssetPackStateUpdateListener
import com.google.android.play.core.assetpacks.model.AssetPackStatus
import io.github.premkumar4701.dailytool.core.modeldelivery.model.PadDeliveryState
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Play Asset Delivery implementation of [ModelDeliveryManager] for Spike 2.
 */
class PadModelDeliveryManager(context: Context) : ModelDeliveryManager {

    companion object {
        private const val TAG = "PadModelDeliveryMgr"
        const val PACK_NAME = "ai_models"

        fun statusLabel(status: Int): String = when (status) {
            AssetPackStatus.UNKNOWN -> "UNKNOWN"
            AssetPackStatus.PENDING -> "PENDING"
            AssetPackStatus.DOWNLOADING -> "DOWNLOADING"
            AssetPackStatus.TRANSFERRING -> "TRANSFERRING"
            AssetPackStatus.COMPLETED -> "COMPLETED"
            AssetPackStatus.FAILED -> "FAILED"
            AssetPackStatus.CANCELED -> "CANCELED"
            AssetPackStatus.WAITING_FOR_WIFI -> "WAITING_FOR_WIFI"
            AssetPackStatus.REQUIRES_USER_CONFIRMATION -> "REQUIRES_USER_CONFIRMATION"
            AssetPackStatus.NOT_INSTALLED -> "NOT_INSTALLED"
            else -> "STATUS_$status"
        }
    }

    override val packName: String = PACK_NAME

    private val assetPackManager: AssetPackManager =
        AssetPackManagerFactory.getInstance(context.applicationContext)

    private val _state = MutableStateFlow<PadDeliveryState>(PadDeliveryState.Idle)
    override val state: StateFlow<PadDeliveryState> = _state.asStateFlow()

    private val listener = AssetPackStateUpdateListener { packState ->
        if (packState.name() == PACK_NAME) {
            handlePackState(packState)
        }
    }

    private var listenerRegistered = false

    override fun registerListener() {
        if (!listenerRegistered) {
            assetPackManager.registerListener(listener)
            listenerRegistered = true
        }
    }

    override fun unregisterListener() {
        if (listenerRegistered) {
            assetPackManager.unregisterListener(listener)
            listenerRegistered = false
        }
    }

    override fun checkPackLocation() {
        _state.value = PadDeliveryState.Checking
        val location: AssetPackLocation? = runCatching {
            assetPackManager.getPackLocation(PACK_NAME)
        }.onFailure { err ->
            Log.w(TAG, "getPackLocation failed", err)
        }.getOrNull()

        if (location != null) {
            val inspection = PadPackInspector.inspectAssetsDir(
                assetsPath = location.assetsPath(),
                storageMethod = location.packStorageMethod()
            )
            _state.value = if (inspection.isMmapReady) {
                PadDeliveryState.Ready(inspection)
            } else {
                PadDeliveryState.NotAvailable(inspection.diagnosticMessage)
            }
            return
        }

        assetPackManager.getPackStates(listOf(PACK_NAME))
            .addOnSuccessListener { states ->
                val packState = states.packStates()[PACK_NAME]
                if (packState != null) {
                    handlePackState(packState)
                } else {
                    _state.value = PadDeliveryState.NotAvailable(
                        "Pack '$PACK_NAME' not registered. Install via AAB + bundletool --local-testing or Play Store."
                    )
                }
            }
            .addOnFailureListener { err ->
                val errorCode = (err as? AssetPackException)?.errorCode
                _state.value = PadDeliveryState.NotAvailable(
                    "PAD pack unavailable (${err.message ?: err::class.simpleName}). " +
                        "Note: Plain APK installs do not include Play Asset Delivery packs; use ./gradlew bundleRelease + bundletool --local-testing."
                )
                Log.w(TAG, "getPackStates failed (code=$errorCode)", err)
            }
    }

    override fun fetchPack() {
        _state.value = PadDeliveryState.Checking
        assetPackManager.fetch(listOf(PACK_NAME))
            .addOnSuccessListener { states ->
                val packState = states.packStates()[PACK_NAME]
                if (packState != null) {
                    handlePackState(packState)
                } else {
                    _state.value = PadDeliveryState.NotAvailable("Fetch returned no state for '$PACK_NAME'.")
                }
            }
            .addOnFailureListener { err ->
                val errorCode = (err as? AssetPackException)?.errorCode
                _state.value = PadDeliveryState.Error(
                    message = "Fetch failed: ${err.message ?: err::class.simpleName}",
                    errorCode = errorCode
                )
            }
    }

    override fun launchConfirmationDialog(launcher: ActivityResultLauncher<IntentSenderRequest>) {
        runCatching {
            assetPackManager.showConfirmationDialog(launcher)
        }.onFailure { err ->
            _state.value = PadDeliveryState.Error("Unable to open confirmation dialog: ${err.message}")
        }
    }

    private fun handlePackState(packState: AssetPackState) {
        val status = packState.status()
        val label = statusLabel(status)
        when (status) {
            AssetPackStatus.COMPLETED -> {
                val location = assetPackManager.getPackLocation(PACK_NAME)
                val inspection = PadPackInspector.inspectAssetsDir(
                    assetsPath = location?.assetsPath(),
                    storageMethod = location?.packStorageMethod() ?: -1
                )
                _state.value = if (inspection.isMmapReady) {
                    PadDeliveryState.Ready(inspection)
                } else {
                    PadDeliveryState.NotAvailable(inspection.diagnosticMessage)
                }
            }

            AssetPackStatus.PENDING,
            AssetPackStatus.DOWNLOADING,
            AssetPackStatus.TRANSFERRING -> {
                _state.value = PadDeliveryState.Downloading(
                    statusCode = status,
                    statusLabel = label,
                    bytesDownloaded = packState.bytesDownloaded(),
                    totalBytes = packState.totalBytesToDownload()
                )
            }

            AssetPackStatus.WAITING_FOR_WIFI,
            AssetPackStatus.REQUIRES_USER_CONFIRMATION -> {
                _state.value = PadDeliveryState.NeedsConfirmation(
                    statusCode = status,
                    statusLabel = label,
                    message = "Play Asset Delivery requires user confirmation ($label)."
                )
            }

            AssetPackStatus.NOT_INSTALLED -> {
                _state.value = PadDeliveryState.NotAvailable(
                    "Pack '$PACK_NAME' is NOT_INSTALLED. Tap 'Fetch Pack' (or install via bundletool --local-testing)."
                )
            }

            AssetPackStatus.FAILED,
            AssetPackStatus.CANCELED -> {
                _state.value = PadDeliveryState.Error(
                    message = "Asset pack $label (errorCode=${packState.errorCode()})",
                    errorCode = packState.errorCode()
                )
            }

            else -> {
                _state.value = PadDeliveryState.NotAvailable("Asset pack status: $label")
            }
        }
    }
}
