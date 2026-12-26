package io.github.premkumar4701.dailytool.core.storage.session

import android.content.Context
import android.net.Uri
import android.os.StatFs
import android.provider.OpenableColumns
import java.io.File
import java.io.InputStream
import java.io.OutputStream

/**
 * Metadata retrieved from a SAF content provider without reading file contents.
 */
data class InputFileMetadata(
    val displayName: String?,
    val sizeBytes: Long,
    val mimeType: String?
)

/**
 * Injectable I/O seam so [SessionCacheManager] can be unit-tested cleanly on the JVM.
 * Implementations must never log file names, URIs, or contents.
 */
interface SessionStorageIo {
    fun queryMetadata(uriString: String): InputFileMetadata
    fun openInputStream(uriString: String): InputStream?
    fun openOutputStream(uriString: String): OutputStream?
    fun availableSpaceBytes(dir: File): Long
    fun nowMs(): Long
}

/**
 * Android `ContentResolver` + `StatFs` implementation of [SessionStorageIo].
 * Never logs file names, URIs, or contents.
 */
class AndroidSessionStorageIo(context: Context) : SessionStorageIo {
    private val appContext = context.applicationContext

    override fun queryMetadata(uriString: String): InputFileMetadata {
        val uri = Uri.parse(uriString)
        var displayName: String? = null
        var size = -1L
        val mimeType = runCatching { appContext.contentResolver.getType(uri) }.getOrNull()

        runCatching {
            appContext.contentResolver.query(
                uri,
                arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE),
                null,
                null,
                null
            )?.use { cursor ->
                if (cursor.moveToFirst()) {
                    val nameIdx = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                    if (nameIdx >= 0 && !cursor.isNull(nameIdx)) {
                        displayName = cursor.getString(nameIdx)
                    }
                    val sizeIdx = cursor.getColumnIndex(OpenableColumns.SIZE)
                    if (sizeIdx >= 0 && !cursor.isNull(sizeIdx)) {
                        size = cursor.getLong(sizeIdx)
                    }
                }
            }
        }

        if (size <= 0L) {
            size = runCatching {
                appContext.contentResolver.openAssetFileDescriptor(uri, "r")?.use { it.length } ?: -1L
            }.getOrDefault(-1L)
        }

        return InputFileMetadata(
            displayName = displayName,
            sizeBytes = size,
            mimeType = mimeType
        )
    }

    override fun openInputStream(uriString: String): InputStream? {
        val uri = Uri.parse(uriString)
        return appContext.contentResolver.openInputStream(uri)
    }

    override fun openOutputStream(uriString: String): OutputStream? {
        val uri = Uri.parse(uriString)
        return appContext.contentResolver.openOutputStream(uri, "wt")
            ?: appContext.contentResolver.openOutputStream(uri)
    }

    override fun availableSpaceBytes(dir: File): Long {
        if (!dir.exists()) {
            dir.mkdirs()
        }
        return runCatching { StatFs(dir.absolutePath).availableBytes }.getOrDefault(0L)
    }

    override fun nowMs(): Long = System.currentTimeMillis()
}
