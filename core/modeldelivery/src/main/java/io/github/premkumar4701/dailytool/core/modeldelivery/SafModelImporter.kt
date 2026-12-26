package io.github.premkumar4701.dailytool.core.modeldelivery

import android.content.Context
import android.net.Uri
import android.os.StatFs
import android.provider.OpenableColumns
import io.github.premkumar4701.dailytool.core.modeldelivery.Sha256Verifier.toHexLower
import io.github.premkumar4701.dailytool.core.modeldelivery.model.ModelAllowlist
import io.github.premkumar4701.dailytool.core.modeldelivery.model.ModelErrorReason
import io.github.premkumar4701.dailytool.core.modeldelivery.model.ModelVerificationMarker
import io.github.premkumar4701.dailytool.core.modeldelivery.model.ModelVerificationMarkerStore
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.io.InputStream
import java.nio.file.AtomicMoveNotSupportedException
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.security.MessageDigest
import java.util.UUID

/**
 * Progress events emitted while [SafModelImporter] streams and verifies a SAF model file.
 */
sealed interface ModelImportEvent {
    data class Importing(
        val progress: Float,
        val bytesCopied: Long,
        val totalBytes: Long
    ) : ModelImportEvent

    data class Verifying(
        val message: String = "Verifying model SHA-256..."
    ) : ModelImportEvent
}

/**
 * Structured outcome of a SAF model import attempt.
 */
sealed interface ModelImportResult {
    data class Success(
        val modelId: String,
        val path: String,
        val sha256: String,
        val sizeBytes: Long,
        val durationMs: Long
    ) : ModelImportResult {
        val throughputMbPerSec: Double
            get() = if (durationMs > 0L) {
                (sizeBytes.toDouble() / (1024.0 * 1024.0)) / (durationMs.toDouble() / 1000.0)
            } else {
                0.0
            }
    }

    data object Cancelled : ModelImportResult

    data class Failure(val reason: ModelErrorReason) : ModelImportResult
}

/**
 * Streams a user-picked SAF `.gguf` URI into app-private storage with:
 * - Pre-copy free-space check (file size + 200 MiB margin)
 * - Temp file isolation & atomic rename on success
 * - Streaming SHA-256 verification against [ModelAllowlist]
 * - Cancellation support and guaranteed partial-file cleanup
 */
object SafModelImporter {
    const val MODELS_DIR_NAME = "models"
    const val SAFETY_MARGIN_BYTES = 200L * 1024L * 1024L
    const val COPY_BUFFER_SIZE_BYTES = 256 * 1024
    internal const val TEMP_PREFIX = ".import_"
    internal const val TEMP_SUFFIX = ".tmp"

    fun modelsDir(context: Context): File = File(context.filesDir, MODELS_DIR_NAME)

    /**
     * Deletes partial temp files created by interrupted or failed imports.
     * Returns the number of deleted files.
     */
    fun cleanupTempFiles(dir: File): Int {
        if (!dir.exists() || !dir.isDirectory) return 0
        val children = dir.listFiles().orEmpty()
        var deleted = 0
        for (file in children) {
            if (file.isFile && isTempFile(file.name)) {
                if (file.delete()) {
                    deleted++
                }
            }
        }
        return deleted
    }

    private fun isTempFile(fileName: String): Boolean =
        fileName.startsWith(TEMP_PREFIX) || fileName.endsWith(TEMP_SUFFIX)

    /**
     * Backward-compatible spike entry point delegating to [importModel].
     */
    fun importToInternalStorage(
        context: Context,
        uri: Uri,
        onProgress: (Float) -> Unit
    ): String? {
        val allowlist = runCatching { ModelAllowlist.loadFromAssets(context) }.getOrNull()
            ?: return null
        val result = importModel(
            context = context,
            uri = uri,
            allowlist = allowlist,
            onEvent = { event ->
                if (event is ModelImportEvent.Importing) {
                    onProgress(event.progress)
                }
            }
        )
        return (result as? ModelImportResult.Success)?.path
    }

    /**
     * Android SAF entry point for importing and verifying a `.gguf` content URI.
     */
    fun importModel(
        context: Context,
        uri: Uri,
        allowlist: ModelAllowlist,
        expectedModelId: String? = null,
        isCancelled: () -> Boolean = { false },
        onEvent: (ModelImportEvent) -> Unit = {}
    ): ModelImportResult {
        val dir = modelsDir(context)
        if (!dir.exists()) {
            dir.mkdirs()
        }
        val (displayName, reportedSize) = resolveSafMetadata(context, uri)
        val availableBytes = runCatching {
            StatFs(dir.absolutePath).availableBytes
        }.getOrElse {
            return ModelImportResult.Failure(
                ModelErrorReason.IoFailure(
                    message = "Unable to check available storage space.",
                    causeMessage = it.message
                )
            )
        }

        return importStream(
            modelsDir = dir,
            openInputStream = { context.contentResolver.openInputStream(uri) },
            reportedSizeBytes = reportedSize,
            reportedFileName = displayName,
            availableSpaceBytes = availableBytes,
            allowlist = allowlist,
            expectedModelId = expectedModelId,
            isCancelled = isCancelled,
            onEvent = onEvent
        )
    }

    /**
     * Pure-Kotlin JVM-testable core import implementation.
     */
    fun importStream(
        modelsDir: File,
        openInputStream: () -> InputStream?,
        reportedSizeBytes: Long,
        reportedFileName: String? = null,
        availableSpaceBytes: Long,
        allowlist: ModelAllowlist,
        expectedModelId: String? = null,
        safetyMarginBytes: Long = SAFETY_MARGIN_BYTES,
        bufferSizeBytes: Int = COPY_BUFFER_SIZE_BYTES,
        markerStore: ModelVerificationMarkerStore = ModelVerificationMarkerStore(modelsDir),
        nowMs: () -> Long = System::currentTimeMillis,
        isCancelled: () -> Boolean = { false },
        onEvent: (ModelImportEvent) -> Unit = {}
    ): ModelImportResult {
        if (!modelsDir.exists() && !modelsDir.mkdirs()) {
            return ModelImportResult.Failure(
                ModelErrorReason.IoFailure("Could not create model storage directory.")
            )
        }

        cleanupTempFiles(modelsDir)

        if (isCancelled()) {
            return ModelImportResult.Cancelled
        }

        val requiredBytes = if (reportedSizeBytes > 0L) {
            reportedSizeBytes + safetyMarginBytes
        } else {
            safetyMarginBytes
        }
        if (availableSpaceBytes < requiredBytes) {
            return ModelImportResult.Failure(
                ModelErrorReason.InsufficientStorage(
                    requiredBytes = requiredBytes,
                    availableBytes = availableSpaceBytes
                )
            )
        }

        val tempFile = File(modelsDir, "${TEMP_PREFIX}${UUID.randomUUID()}.gguf$TEMP_SUFFIX")
        var promoted = false
        val startNs = System.nanoTime()

        try {
            val input = openInputStream() ?: return ModelImportResult.Failure(
                ModelErrorReason.IoFailure("Could not open the selected file.")
            )

            val digest = MessageDigest.getInstance("SHA-256")
            var bytesCopied = 0L
            var lastReportedPercent = -1

            input.use { stream ->
                FileOutputStream(tempFile).use { output ->
                    val buffer = ByteArray(bufferSizeBytes)
                    var read = stream.read(buffer)
                    while (read >= 0) {
                        if (isCancelled()) {
                            return ModelImportResult.Cancelled
                        }
                        if (read > 0) {
                            if (reportedSizeBytes <= 0L && bytesCopied + read + safetyMarginBytes > availableSpaceBytes) {
                                return ModelImportResult.Failure(
                                    ModelErrorReason.InsufficientStorage(
                                        requiredBytes = bytesCopied + read + safetyMarginBytes,
                                        availableBytes = availableSpaceBytes
                                    )
                                )
                            }
                            output.write(buffer, 0, read)
                            digest.update(buffer, 0, read)
                            bytesCopied += read
                            if (reportedSizeBytes > 0L) {
                                val percent = ((bytesCopied * 100L) / reportedSizeBytes)
                                    .toInt()
                                    .coerceIn(0, 100)
                                if (percent != lastReportedPercent) {
                                    lastReportedPercent = percent
                                    onEvent(
                                        ModelImportEvent.Importing(
                                            progress = (bytesCopied.toFloat() / reportedSizeBytes.toFloat())
                                                .coerceIn(0f, 1f),
                                            bytesCopied = bytesCopied,
                                            totalBytes = reportedSizeBytes
                                        )
                                    )
                                }
                            } else {
                                onEvent(
                                    ModelImportEvent.Importing(
                                        progress = 0f,
                                        bytesCopied = bytesCopied,
                                        totalBytes = -1L
                                    )
                                )
                            }
                        }
                        read = stream.read(buffer)
                    }
                    output.flush()
                    output.fd.sync()
                }
            }

            if (isCancelled()) {
                return ModelImportResult.Cancelled
            }

            onEvent(ModelImportEvent.Verifying())
            val actualSha256 = digest.digest().toHexLower()

            val matched = allowlist.matchBySha256(actualSha256)
            if (matched == null) {
                val candidate = allowlist.findMismatchCandidate(
                    expectedModelId = expectedModelId,
                    fileName = reportedFileName,
                    sizeBytes = bytesCopied
                )
                return if (candidate != null) {
                    ModelImportResult.Failure(
                        ModelErrorReason.HashMismatch(
                            expectedSha256 = candidate.sha256.lowercase(),
                            actualSha256 = actualSha256
                        )
                    )
                } else {
                    ModelImportResult.Failure(
                        ModelErrorReason.UnsupportedModel(
                            actualSha256 = actualSha256,
                            fileSizeBytes = bytesCopied
                        )
                    )
                }
            }

            if (matched.sizeBytes != bytesCopied) {
                return ModelImportResult.Failure(
                    ModelErrorReason.HashMismatch(
                        expectedSha256 = matched.sha256.lowercase(),
                        actualSha256 = actualSha256
                    )
                )
            }

            if (isCancelled()) {
                return ModelImportResult.Cancelled
            }

            val destFile = File(modelsDir, matched.fileName)
            atomicMove(tempFile, destFile)
            promoted = true

            val marker = ModelVerificationMarker(
                modelId = matched.id,
                fileName = matched.fileName,
                filePath = destFile.absolutePath,
                sizeBytes = destFile.length(),
                lastModifiedMs = destFile.lastModified(),
                sha256 = actualSha256,
                verifiedAtMs = nowMs()
            )
            markerStore.save(marker)

            val durationMs = (System.nanoTime() - startNs) / 1_000_000L
            return ModelImportResult.Success(
                modelId = matched.id,
                path = destFile.absolutePath,
                sha256 = actualSha256,
                sizeBytes = destFile.length(),
                durationMs = durationMs
            )
        } catch (e: IOException) {
            val isNoSpace = e.message?.contains("ENOSPC", ignoreCase = true) == true ||
                e.message?.contains("No space left", ignoreCase = true) == true
            return if (isNoSpace) {
                ModelImportResult.Failure(
                    ModelErrorReason.InsufficientStorage(
                        requiredBytes = requiredBytes,
                        availableBytes = availableSpaceBytes
                    )
                )
            } else {
                ModelImportResult.Failure(
                    ModelErrorReason.IoFailure(
                        message = "Failed while copying model file: ${e.message ?: "I/O error"}",
                        causeMessage = e.message
                    )
                )
            }
        } catch (e: Exception) {
            return ModelImportResult.Failure(
                ModelErrorReason.IoFailure(
                    message = "Unexpected error while importing model: ${e.message ?: e::class.simpleName}",
                    causeMessage = e.message
                )
            )
        } finally {
            if (!promoted && tempFile.exists()) {
                tempFile.delete()
            }
        }
    }

    private fun atomicMove(source: File, target: File) {
        try {
            Files.move(
                source.toPath(),
                target.toPath(),
                StandardCopyOption.ATOMIC_MOVE,
                StandardCopyOption.REPLACE_EXISTING
            )
        } catch (_: AtomicMoveNotSupportedException) {
            Files.move(
                source.toPath(),
                target.toPath(),
                StandardCopyOption.REPLACE_EXISTING
            )
        }
    }

    private fun resolveSafMetadata(context: Context, uri: Uri): Pair<String?, Long> {
        var displayName: String? = null
        var size = -1L

        runCatching {
            context.contentResolver.query(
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
                context.contentResolver.openAssetFileDescriptor(uri, "r")?.use { it.length } ?: -1L
            }.getOrDefault(-1L)
        }

        return displayName to size
    }
}
