package io.github.premkumar4701.dailytool.core.storage.session

import java.util.Locale

/**
 * Coarse media category of a staged session file.
 */
enum class SessionFileKind {
    IMAGE,
    DOCUMENT,
    OTHER
}

/**
 * Single immutable version entry inside a session's bounded undo/redo stack.
 * Stored as a file on disk (never a live Bitmap in memory).
 */
data class SessionVersion(
    val versionId: String,
    val sequenceNumber: Int,
    val label: String,
    val fileName: String,
    val sizeBytes: Long,
    val mimeType: String,
    val thumbnailFileName: String?,
    val createdAtMs: Long
)

/**
 * Persisted snapshot of an active or restorable staging session.
 */
data class SessionSnapshot(
    val sessionId: String,
    val fileKind: SessionFileKind,
    val originalDisplayName: String,
    val originalExtension: String,
    val originalMimeType: String,
    val originalSizeBytes: Long,
    val createdAtMs: Long,
    val lastAccessedAtMs: Long,
    val versions: List<SessionVersion>,
    val activeVersionIndex: Int
) {
    val activeVersion: SessionVersion?
        get() = versions.getOrNull(activeVersionIndex)

    val canUndo: Boolean
        get() = activeVersionIndex > 0 && versions.isNotEmpty()

    val canRedo: Boolean
        get() = activeVersionIndex in 0 until (versions.size - 1)
}

/**
 * Structured errors emitted during staging or version commits.
 */
sealed interface StorageErrorReason {
    val message: String

    data class UnreadableInput(
        override val message: String = "The selected file is no longer readable."
    ) : StorageErrorReason

    data class InsufficientStorage(
        val requiredBytes: Long,
        val availableBytes: Long,
        override val message: String =
            "Not enough free storage. Need ${formatStorageMb(requiredBytes)}, available ${formatStorageMb(availableBytes)}."
    ) : StorageErrorReason

    data class SessionNotFound(
        val sessionId: String,
        override val message: String = "Active session is no longer available."
    ) : StorageErrorReason

    data class CorruptSession(
        override val message: String = "Session cache metadata was corrupted and has been cleaned up."
    ) : StorageErrorReason

    data class IoFailure(
        override val message: String = "A storage I/O error occurred."
    ) : StorageErrorReason
}

/**
 * Structured errors emitted during non-destructive SAF saving.
 * Staged files are always retained on error (and on success) until the session is closed.
 */
sealed interface SaveErrorReason {
    val message: String

    data class Cancelled(
        override val message: String = "Save was cancelled."
    ) : SaveErrorReason

    data class InsufficientStorage(
        val requiredBytes: Long,
        val availableBytes: Long,
        override val message: String =
            "Not enough storage space to save file. Need ${formatStorageMb(requiredBytes)}."
    ) : SaveErrorReason

    data class WriteFailed(
        override val message: String = "Failed to write output file."
    ) : SaveErrorReason

    data class NoActiveVersion(
        override val message: String = "No staged file version is available to save."
    ) : SaveErrorReason
}

sealed interface StageResult {
    data class Success(val snapshot: SessionSnapshot) : StageResult
    data class Failure(val reason: StorageErrorReason) : StageResult
}

sealed interface VersionCommitResult {
    data class Success(val snapshot: SessionSnapshot, val evictedCount: Int) : VersionCommitResult
    data class Failure(val reason: StorageErrorReason) : VersionCommitResult
}

sealed interface SaveResult {
    data class Saved(
        val destinationUri: String,
        val suggestedFileName: String,
        val bytesWritten: Long
    ) : SaveResult

    data class Error(val reason: SaveErrorReason) : SaveResult
}

data class CleanupReport(
    val deletedSessionDirs: Int,
    val deletedTempFiles: Int,
    val freedBytes: Long
)

internal fun formatStorageMb(bytes: Long): String {
    val mb = bytes.toDouble() / (1024.0 * 1024.0)
    return String.format(Locale.US, "%.1f MB", mb)
}
