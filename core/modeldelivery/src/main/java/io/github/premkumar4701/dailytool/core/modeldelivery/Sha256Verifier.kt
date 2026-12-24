package io.github.premkumar4701.dailytool.core.modeldelivery

import java.io.File
import java.io.FileInputStream
import java.security.MessageDigest

/**
 * Result of hashing a file on disk with wall-clock timing.
 */
data class FileHashResult(
    val sha256: String,
    val sizeBytes: Long,
    val durationMs: Long
) {
    val throughputMbPerSec: Double
        get() = if (durationMs > 0L) {
            (sizeBytes.toDouble() / (1024.0 * 1024.0)) / (durationMs.toDouble() / 1000.0)
        } else {
            0.0
        }
}

/**
 * Streaming SHA-256 helper shared across SAF import verification and on-device timing checks.
 */
object Sha256Verifier {
    const val DEFAULT_BUFFER_SIZE_BYTES = 256 * 1024

    fun computeSha256(
        file: File,
        bufferSizeBytes: Int = DEFAULT_BUFFER_SIZE_BYTES,
        isCancelled: () -> Boolean = { false },
        onProgress: ((Float) -> Unit)? = null
    ): FileHashResult {
        val totalBytes = file.length()
        val digest = MessageDigest.getInstance("SHA-256")
        val buffer = ByteArray(bufferSizeBytes)
        var bytesReadTotal = 0L
        var lastReportedPercent = -1
        val startNs = System.nanoTime()

        FileInputStream(file).use { input ->
            var read = input.read(buffer)
            while (read >= 0) {
                if (isCancelled()) {
                    throw InterruptedException("SHA-256 verification cancelled")
                }
                if (read > 0) {
                    digest.update(buffer, 0, read)
                    bytesReadTotal += read
                    if (onProgress != null && totalBytes > 0L) {
                        val percent = ((bytesReadTotal * 100L) / totalBytes).toInt().coerceIn(0, 100)
                        if (percent != lastReportedPercent) {
                            lastReportedPercent = percent
                            onProgress(bytesReadTotal.toFloat() / totalBytes.toFloat())
                        }
                    }
                }
                read = input.read(buffer)
            }
        }

        val durationMs = (System.nanoTime() - startNs) / 1_000_000L
        return FileHashResult(
            sha256 = digest.digest().toHexLower(),
            sizeBytes = bytesReadTotal,
            durationMs = durationMs
        )
    }

    internal fun ByteArray.toHexLower(): String {
        val hexChars = "0123456789abcdef"
        val out = CharArray(size * 2)
        for (i in indices) {
            val v = this[i].toInt() and 0xFF
            out[i * 2] = hexChars[v ushr 4]
            out[i * 2 + 1] = hexChars[v and 0x0F]
        }
        return String(out)
    }
}
