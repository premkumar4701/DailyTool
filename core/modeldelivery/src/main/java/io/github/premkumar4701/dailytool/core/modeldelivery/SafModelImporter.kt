package io.github.premkumar4701.dailytool.core.modeldelivery

import android.content.Context
import android.net.Uri
import java.io.File
import java.io.FileOutputStream

/**
 * Streams a user-picked SAF content URI into app-private storage so native mmap() can open it.
 */
object SafModelImporter {
    private const val DEFAULT_MODEL_FILE_NAME = "imported_model.gguf"
    private const val COPY_BUFFER_SIZE_BYTES = 64 * 1024

    fun importToInternalStorage(
        context: Context,
        uri: Uri,
        onProgress: (Float) -> Unit
    ): String? {
        return try {
            val destFile = File(context.filesDir, DEFAULT_MODEL_FILE_NAME)
            val fileSize = context.contentResolver
                .openAssetFileDescriptor(uri, "r")
                ?.use { it.length }
                ?: -1L

            context.contentResolver.openInputStream(uri)?.use { input ->
                FileOutputStream(destFile).use { output ->
                    val buffer = ByteArray(COPY_BUFFER_SIZE_BYTES)
                    var bytesCopied = 0L
                    var bytesRead = input.read(buffer)
                    while (bytesRead >= 0) {
                        output.write(buffer, 0, bytesRead)
                        bytesCopied += bytesRead
                        if (fileSize > 0) {
                            onProgress(bytesCopied.toFloat() / fileSize.toFloat())
                        }
                        bytesRead = input.read(buffer)
                    }
                }
            } ?: return null

            destFile.absolutePath
        } catch (e: Exception) {
            e.printStackTrace()
            null
        }
    }
}
