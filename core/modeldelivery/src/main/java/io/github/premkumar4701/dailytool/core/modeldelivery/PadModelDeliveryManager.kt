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
 * Lightweight, JVM-testable snapshot of Play Core's `AssetPackState`.
 */
data class RawAssetPackState(
    val name: String,
    val status: Int,
    val errorCode: Int = 0,
    val bytesDownloaded: Long = 0L,
    val totalBytesToDownload: Long = 0L,
    val transferProgressPercent: Int = 0
)

/**
 * Lightweight, JVM-testable snapshot of Play Core's `AssetPackLocation`.
 */
data class RawAssetPackLocation(
    val assetsPath: String?,
    val storageMethod: Int
)

/**
 * Thin seam over [AssetPackManager] so [PadModelDeliveryManager] can be unit-tested with fakes.
 */
interface AssetPackClient {
    fun registerListener(onStateUpdate: (RawAssetPackState) -> Unit)
    fun unregisterListener()
    fun getPackLocation(packName: String): RawAssetPackLocation?
    fun getPackStates(
        packName: String,
        onSuccess: (RawAssetPackState?) -> Unit,
        onFailure: (Throwable) -> Unit
    )
    fun fetch(
        packName: String,
        onSuccess: (RawAssetPackState?) -> Unit,
        onFailure: (Throwable) -> Unit
    )
    fun cancel(packName: String): RawAssetPackState?
    fun showConfirmationDialog(launcher: ActivityResultLauncher<IntentSenderRequest>)
}

internal class PlayCoreAssetPackClient(
    private val assetPackManager: AssetPackManager
) : AssetPackClient {

    private var activeListener: AssetPackStateUpdateListener? = null

    override fun registerListener(onStateUpdate: (RawAssetPackState) -> Unit) {
        if (activeListener != null) return
        val listener = AssetPackStateUpdateListener { packState ->
            onStateUpdate(packState.toRaw())
        }
        activeListener = listener
        assetPackManager.registerListener(listener)
    }

    override fun unregisterListener() {
        val listener = activeListener ?: return
        assetPackManager.unregisterListener(listener)
        activeListener = null
    }

    override fun getPackLocation(packName: String): RawAssetPackLocation? {
        val location: AssetPackLocation = assetPackManager.getPackLocation(packName) ?: return null
        return RawAssetPackLocation(
            assetsPath = location.assetsPath(),
            storageMethod = location.packStorageMethod()
        )
    }

    override fun getPackStates(
        packName: String,
        onSuccess: (RawAssetPackState?) -> Unit,
        onFailure: (Throwable) -> Unit
    ) {
        assetPackManager.getPackStates(listOf(packName))
            .addOnSuccessListener { states -> onSuccess(states.packStates()[packName]?.toRaw()) }
            .addOnFailureListener(onFailure)
    }

    override fun fetch(
        packName: String,
        onSuccess: (RawAssetPackState?) -> Unit,
        onFailure: (Throwable) -> Unit
    ) {
        assetPackManager.fetch(listOf(packName))
            .addOnSuccessListener { states -> onSuccess(states.packStates()[packName]?.toRaw()) }
            .addOnFailureListener(onFailure)
    }

    override fun cancel(packName: String): RawAssetPackState? {
        return assetPackManager.cancel(listOf(packName)).packStates()[packName]?.toRaw()
    }

    override fun showConfirmationDialog(launcher: ActivityResultLauncher<IntentSenderRequest>) {
        assetPackManager.showConfirmationDialog(launcher)
    }

    private fun AssetPackState.toRaw(): RawAssetPackState = RawAssetPackState(
        name = name(),
        status = status(),
        errorCode = errorCode(),
        bytesDownloaded = bytesDownloaded(),
        totalBytesToDownload = totalBytesToDownload(),
        transferProgressPercent = transferProgressPercentage()
    )
}

/**
 * Play Asset Delivery implementation of [ModelDeliveryManager] for fast-follow model delivery.
 */
class PadModelDeliveryManager internal constructor(
    private val client: AssetPackClient,
    override val packName: String = PACK_NAME
) : ModelDeliveryManager {

    constructor(context: Context) : this(
        client = PlayCoreAssetPackClient(
            AssetPackManagerFactory.getInstance(context.applicationContext)
        ),
        packName = PACK_NAME
    )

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

    private val _state = MutableStateFlow<PadDeliveryState>(PadDeliveryState.Idle)
    override val state: StateFlow<PadDeliveryState> = _state.asStateFlow()

    private var listenerRegistered = false

    override fun registerListener() {
        if (!listenerRegistered) {
            client.registerListener { packState ->
                if (packState.name == packName) {
                    handlePackState(packState)
                }
            }
            listenerRegistered = true
        }
    }

    override fun unregisterListener() {
        if (listenerRegistered) {
            client.unregisterListener()
            listenerRegistered = false
        }
    }

    override fun checkPackLocation() {
        _state.value = PadDeliveryState.Checking
        val location = runCatching {
            client.getPackLocation(packName)
        }.onFailure { err ->
            Log.w(TAG, "getPackLocation failed", err)
        }.getOrNull()

        if (location != null) {
            val inspection = PadPackInspector.inspectAssetsDir(
                assetsPath = location.assetsPath,
                storageMethod = location.storageMethod
            )
            _state.value = if (inspection.isMmapReady) {
                PadDeliveryState.Ready(inspection)
            } else {
                PadDeliveryState.NotAvailable(inspection.diagnosticMessage)
            }
            return
        }

        client.getPackStates(
            packName = packName,
            onSuccess = { packState ->
                if (packState != null) {
                    handlePackState(packState)
                } else {
                    _state.value = PadDeliveryState.NotAvailable(
                        reason = "Pack '$packName' not registered. Install via AAB + bundletool --local-testing or Play Store.",
                        isNotInstalled = true
                    )
                }
            },
            onFailure = { err ->
                val errorCode = (err as? AssetPackException)?.errorCode
                _state.value = PadDeliveryState.NotAvailable(
                    reason = "PAD pack unavailable (${err.message ?: err::class.simpleName}). " +
                        "Note: Plain APK installs do not include Play Asset Delivery packs; use ./gradlew bundleRelease + bundletool --local-testing.",
                    isNotInstalled = true
                )
                Log.w(TAG, "getPackStates failed (code=$errorCode)", err)
            }
        )
    }

    override fun fetchPack() {
        _state.value = PadDeliveryState.Checking
        client.fetch(
            packName = packName,
            onSuccess = { packState ->
                if (packState != null) {
                    handlePackState(packState)
                } else {
                    _state.value = PadDeliveryState.NotAvailable(
                        reason = "Fetch returned no state for '$packName'.",
                        isNotInstalled = true
                    )
                }
            },
            onFailure = { err ->
                val errorCode = (err as? AssetPackException)?.errorCode
                _state.value = PadDeliveryState.Error(
                    message = "Fetch failed: ${err.message ?: err::class.simpleName}",
                    errorCode = errorCode
                )
            }
        )
    }

    override fun cancelPack() {
        runCatching {
            client.cancel(packName)
        }.onSuccess { cancelledState ->
            if (cancelledState != null && cancelledState.status == AssetPackStatus.COMPLETED) {
                handlePackState(cancelledState)
            } else {
                _state.value = PadDeliveryState.Canceled(
                    message = "Asset pack '$packName' download canceled."
                )
            }
        }.onFailure { err ->
            val errorCode = (err as? AssetPackException)?.errorCode
            _state.value = PadDeliveryState.Error(
                message = "Cancel failed: ${err.message ?: err::class.simpleName}",
                errorCode = errorCode
            )
        }
    }

    override fun launchConfirmationDialog(launcher: ActivityResultLauncher<IntentSenderRequest>) {
        runCatching {
            client.showConfirmationDialog(launcher)
        }.onFailure { err ->
            _state.value = PadDeliveryState.Error(
                message = "Unable to open confirmation dialog: ${err.message}"
            )
        }
    }

    private fun handlePackState(packState: RawAssetPackState) {
        val status = packState.status
        val label = statusLabel(status)
        when (status) {
            AssetPackStatus.COMPLETED -> {
                val location = runCatching { client.getPackLocation(packName) }.getOrNull()
                val inspection = PadPackInspector.inspectAssetsDir(
                    assetsPath = location?.assetsPath,
                    storageMethod = location?.storageMethod ?: -1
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
                    bytesDownloaded = packState.bytesDownloaded,
                    totalBytes = packState.totalBytesToDownload,
                    transferProgressPercent = if (status == AssetPackStatus.TRANSFERRING) {
                        packState.transferProgressPercent
                    } else {
                        -1
                    }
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
                    reason = "Pack '$packName' is NOT_INSTALLED. Tap 'Fetch Pack' (or install via bundletool --local-testing).",
                    isNotInstalled = true
                )
            }

            AssetPackStatus.CANCELED -> {
                _state.value = PadDeliveryState.Canceled(
                    message = "Asset pack '$packName' download canceled."
                )
            }

            AssetPackStatus.FAILED -> {
                _state.value = PadDeliveryState.Error(
                    message = "Asset pack FAILED (errorCode=${packState.errorCode})",
                    errorCode = packState.errorCode
                )
            }

            else -> {
                _state.value = PadDeliveryState.NotAvailable("Asset pack status: $label")
            }
        }
    }
}
