package io.github.premkumar4701.dailytool.core.modeldelivery

import androidx.activity.result.ActivityResultLauncher
import androidx.activity.result.IntentSenderRequest
import com.google.android.play.core.assetpacks.model.AssetPackStatus
import com.google.android.play.core.assetpacks.model.AssetPackStorageMethod
import io.github.premkumar4701.dailytool.core.modeldelivery.model.PadDeliveryState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

private class FakeAssetPackClient : AssetPackClient {
    private var listener: ((RawAssetPackState) -> Unit)? = null
    var location: RawAssetPackLocation? = null
    var nextPackState: RawAssetPackState? = null
    var fetchState: RawAssetPackState? = null
    var fetchError: Throwable? = null
    var cancelState: RawAssetPackState? = null
    var fetchCalls = 0
    var cancelCalls = 0
    var confirmationCalls = 0
    var registeredCount = 0
    var unregisteredCount = 0

    fun emit(state: RawAssetPackState) {
        listener?.invoke(state)
    }

    override fun registerListener(onStateUpdate: (RawAssetPackState) -> Unit) {
        registeredCount++
        listener = onStateUpdate
    }

    override fun unregisterListener() {
        unregisteredCount++
        listener = null
    }

    override fun getPackLocation(packName: String): RawAssetPackLocation? = location

    override fun getPackStates(
        packName: String,
        onSuccess: (RawAssetPackState?) -> Unit,
        onFailure: (Throwable) -> Unit
    ) {
        onSuccess(nextPackState)
    }

    override fun fetch(
        packName: String,
        onSuccess: (RawAssetPackState?) -> Unit,
        onFailure: (Throwable) -> Unit
    ) {
        fetchCalls++
        val err = fetchError
        if (err != null) {
            onFailure(err)
        } else {
            onSuccess(fetchState)
        }
    }

    override fun cancel(packName: String): RawAssetPackState? {
        cancelCalls++
        return cancelState
    }

    override fun showConfirmationDialog(launcher: ActivityResultLauncher<IntentSenderRequest>) {
        confirmationCalls++
    }
}

class PadModelDeliveryManagerTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    @Test
    fun `observes all fast-follow PAD statuses and ignores other packs`() {
        val packDir = tempFolder.newFolder("pad_pack")
        val gguf = File(packDir, "qwen2.5-1.5b-instruct-q4_k_m.gguf").apply { writeBytes(ByteArray(128)) }

        val client = FakeAssetPackClient()
        val mgr = PadModelDeliveryManager(client)
        mgr.registerListener()

        client.emit(RawAssetPackState("other_pack", AssetPackStatus.FAILED, errorCode = -1))
        assertEquals(PadDeliveryState.Idle, mgr.state.value)

        client.emit(RawAssetPackState(PadModelDeliveryManager.PACK_NAME, AssetPackStatus.NOT_INSTALLED))
        assertTrue((mgr.state.value as PadDeliveryState.NotAvailable).isNotInstalled)

        client.emit(RawAssetPackState(PadModelDeliveryManager.PACK_NAME, AssetPackStatus.PENDING, 0, 0, 1000))
        val pending = mgr.state.value as PadDeliveryState.Downloading
        assertEquals("PENDING", pending.statusLabel)

        client.emit(RawAssetPackState(PadModelDeliveryManager.PACK_NAME, AssetPackStatus.DOWNLOADING, 0, 500, 1000))
        val dl = mgr.state.value as PadDeliveryState.Downloading
        assertEquals(0.5f, dl.progress, 0.001f)

        client.emit(
            RawAssetPackState(
                name = PadModelDeliveryManager.PACK_NAME,
                status = AssetPackStatus.TRANSFERRING,
                bytesDownloaded = 1000,
                totalBytesToDownload = 1000,
                transferProgressPercent = 72
            )
        )
        val tr = mgr.state.value as PadDeliveryState.Downloading
        assertEquals("TRANSFERRING", tr.statusLabel)
        assertEquals(0.72f, tr.progress, 0.001f)

        client.emit(RawAssetPackState(PadModelDeliveryManager.PACK_NAME, AssetPackStatus.REQUIRES_USER_CONFIRMATION))
        assertEquals("REQUIRES_USER_CONFIRMATION", (mgr.state.value as PadDeliveryState.NeedsConfirmation).statusLabel)

        client.emit(RawAssetPackState(PadModelDeliveryManager.PACK_NAME, AssetPackStatus.FAILED, errorCode = -10))
        assertEquals(-10, (mgr.state.value as PadDeliveryState.Error).errorCode)

        client.emit(RawAssetPackState(PadModelDeliveryManager.PACK_NAME, AssetPackStatus.CANCELED))
        assertTrue(mgr.state.value is PadDeliveryState.Canceled)

        client.location = RawAssetPackLocation(packDir.absolutePath, AssetPackStorageMethod.STORAGE_FILES)
        client.emit(RawAssetPackState(PadModelDeliveryManager.PACK_NAME, AssetPackStatus.COMPLETED))
        val ready = mgr.state.value as PadDeliveryState.Ready
        assertEquals(gguf.absolutePath, ready.inspection.preferredMmapTarget?.absolutePath)

        mgr.unregisterListener()
        assertEquals(1, client.registeredCount)
        assertEquals(1, client.unregisteredCount)
    }

    @Test
    fun `fetch retry and cancel actions update state properly`() {
        val client = FakeAssetPackClient()
        val mgr = PadModelDeliveryManager(client)

        client.fetchError = RuntimeException("network down")
        mgr.fetchPack()
        assertTrue(mgr.state.value is PadDeliveryState.Error)

        client.fetchError = null
        client.fetchState = RawAssetPackState(PadModelDeliveryManager.PACK_NAME, AssetPackStatus.DOWNLOADING, 0, 200, 1000)
        mgr.fetchPack()
        assertTrue(mgr.state.value is PadDeliveryState.Downloading)
        assertEquals(2, client.fetchCalls)

        client.cancelState = RawAssetPackState(PadModelDeliveryManager.PACK_NAME, AssetPackStatus.CANCELED)
        mgr.cancelPack()
        assertTrue(mgr.state.value is PadDeliveryState.Canceled)
        assertEquals(1, client.cancelCalls)
    }

    @Test
    fun `completed state with APK_ASSETS storage method reports NotAvailable`() {
        val dir = tempFolder.newFolder("apk_assets_pack")
        File(dir, "qwen2.5-1.5b-instruct-q4_k_m.gguf").writeBytes(ByteArray(64))

        val client = FakeAssetPackClient().apply {
            location = RawAssetPackLocation(dir.absolutePath, AssetPackStorageMethod.APK_ASSETS)
        }
        val mgr = PadModelDeliveryManager(client)
        mgr.checkPackLocation()

        assertTrue(mgr.state.value is PadDeliveryState.NotAvailable)
    }
}
