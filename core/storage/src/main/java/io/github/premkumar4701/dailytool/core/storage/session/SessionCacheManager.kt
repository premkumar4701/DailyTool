package io.github.premkumar4701.dailytool.core.storage.session

import android.content.Context
import io.github.premkumar4701.dailytool.core.storage.internal.SimpleJson
import io.github.premkumar4701.dailytool.core.storage.search.SessionSearchStore
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.IOException
import java.io.OutputStream
import java.nio.file.AtomicMoveNotSupportedException
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.util.UUID

/**
 * Manages non-destructive per-session staging directories under `cacheDir/sessions/<sessionId>/`.
 *
 * Design guarantees:
 * - Original SAF input files are never modified; they are streamed into staging once.
 * - Results are stored as files on disk (never in-memory Bitmaps) with bounded version history (default 5).
 * - Each version gets a downsampled thumbnail/preview file generated off full-res decoding.
 * - Session metadata (`session.json`) is persisted atomically so sessions can be restored or cleaned
 *   after process death.
 * - Stale sessions (> 24 h), corrupt sessions, orphaned `.tmp` files, and low-storage inactive
 *   sessions are cleaned automatically.
 * - Saving always uses a non-destructive suggested name (`name_edited.ext`) via SAF `CreateDocument`
 *   and retains staged files until [closeSession] is explicitly called.
 * - Never logs file names, URIs, or contents.
 */
class SessionCacheManager internal constructor(
    private val sessionsRootDir: File,
    private val io: SessionStorageIo,
    private val thumbnailGenerator: ThumbnailGenerator = AndroidThumbnailGenerator,
    private val maxVersions: Int = DEFAULT_MAX_VERSIONS,
    private val staleAgeMs: Long = DEFAULT_STALE_AGE_MS,
    private val safetyMarginBytes: Long = DEFAULT_SAFETY_MARGIN_BYTES,
    private val lowStorageThresholdBytes: Long = DEFAULT_LOW_STORAGE_THRESHOLD_BYTES,
    private val thumbnailMaxPx: Int = DEFAULT_THUMBNAIL_MAX_PX,
    private val copyBufferSizeBytes: Int = COPY_BUFFER_SIZE_BYTES
) {
    constructor(
        context: Context,
        maxVersions: Int = DEFAULT_MAX_VERSIONS,
        staleAgeMs: Long = DEFAULT_STALE_AGE_MS,
        safetyMarginBytes: Long = DEFAULT_SAFETY_MARGIN_BYTES,
        lowStorageThresholdBytes: Long = DEFAULT_LOW_STORAGE_THRESHOLD_BYTES
    ) : this(
        sessionsRootDir = File(context.applicationContext.cacheDir, SESSIONS_ROOT_DIR_NAME),
        io = AndroidSessionStorageIo(context.applicationContext),
        thumbnailGenerator = AndroidThumbnailGenerator,
        maxVersions = maxVersions,
        staleAgeMs = staleAgeMs,
        safetyMarginBytes = safetyMarginBytes,
        lowStorageThresholdBytes = lowStorageThresholdBytes
    )

    private val lock = Any()

    init {
        require(maxVersions >= 1) { "maxVersions must be >= 1" }
        require(staleAgeMs >= 0L) { "staleAgeMs must be >= 0" }
        require(copyBufferSizeBytes > 0) { "copyBufferSizeBytes must be > 0" }
    }

    /**
     * Cleans orphaned temp files, corrupt session dirs, stale sessions (> 24 h), and (if free
     * space is below [lowStorageThresholdBytes]) oldest inactive sessions.
     */
    fun cleanupOnStartup(activeSessionId: String? = null): CleanupReport = synchronized(lock) {
        if (!sessionsRootDir.exists()) {
            return CleanupReport(0, 0, 0L)
        }

        val now = io.nowMs()
        var deletedDirs = 0
        var deletedTemps = 0
        var freedBytes = 0L

        val dirs = sessionsRootDir.listFiles()?.filter { it.isDirectory }.orEmpty()
        val surviving = mutableListOf<Pair<File, SessionSnapshot>>()

        for (dir in dirs) {
            val tmpResult = deleteTempFilesInDir(dir)
            deletedTemps += tmpResult.first
            freedBytes += tmpResult.second

            val snapshot = readSnapshotLocked(dir)
            val isActive = activeSessionId != null && dir.name == activeSessionId
            val isCorrupt = snapshot == null || !isSnapshotUsable(dir, snapshot)
            val isStale = snapshot != null && !isActive && (now - snapshot.lastAccessedAtMs > staleAgeMs)

            if (isCorrupt || isStale) {
                val bytes = dirSizeBytes(dir)
                if (dir.deleteRecursively()) {
                    deletedDirs++
                    freedBytes += bytes
                }
            } else {
                surviving += dir to snapshot
            }
        }

        // Also remove any stray top-level temp files directly inside sessionsRootDir.
        val rootTmp = deleteTempFilesInDir(sessionsRootDir)
        deletedTemps += rootTmp.first
        freedBytes += rootTmp.second

        val lowStorageReport = evictInactiveForLowStorageLocked(
            candidates = surviving,
            activeSessionId = activeSessionId,
            targetFreeBytes = lowStorageThresholdBytes
        )

        return CleanupReport(
            deletedSessionDirs = deletedDirs + lowStorageReport.deletedSessionDirs,
            deletedTempFiles = deletedTemps,
            freedBytes = freedBytes + lowStorageReport.freedBytes
        )
    }

    /**
     * Evicts oldest inactive sessions until available storage is at least [requiredBytes]
     * or no inactive sessions remain.
     */
    fun cleanupForLowStorage(
        activeSessionId: String? = null,
        requiredBytes: Long = lowStorageThresholdBytes
    ): CleanupReport = synchronized(lock) {
        if (!sessionsRootDir.exists()) return CleanupReport(0, 0, 0L)
        val candidates = sessionsRootDir.listFiles()
            ?.filter { it.isDirectory }
            .orEmpty()
            .mapNotNull { dir -> readSnapshotLocked(dir)?.let { dir to it } }
        return evictInactiveForLowStorageLocked(candidates, activeSessionId, requiredBytes)
    }

    /**
     * Lists valid persisted sessions on disk (e.g., to restore after process death).
     */
    fun listRestorableSessions(): List<SessionSnapshot> = synchronized(lock) {
        if (!sessionsRootDir.exists()) return emptyList()
        return sessionsRootDir.listFiles()
            ?.filter { it.isDirectory }
            .orEmpty()
            .mapNotNull { dir ->
                val snapshot = readSnapshotLocked(dir) ?: return@mapNotNull null
                if (isSnapshotUsable(dir, snapshot)) snapshot else null
            }
            .sortedByDescending { it.lastAccessedAtMs }
    }

    /**
     * Restores a persisted session after process death. Removes corrupt/missing session dirs.
     */
    fun restoreSession(sessionId: String): SessionSnapshot? = synchronized(lock) {
        val dir = sessionDir(sessionId)
        if (!dir.exists() || !dir.isDirectory) return null
        deleteTempFilesInDir(dir)

        val snapshot = readSnapshotLocked(dir)
        if (snapshot == null || !isSnapshotUsable(dir, snapshot)) {
            dir.deleteRecursively()
            return null
        }

        val updated = snapshot.copy(lastAccessedAtMs = io.nowMs())
        writeSnapshotLocked(dir, updated)
        return updated
    }

    /**
     * Streams a SAF input URI into a brand-new per-session staging directory.
     * The original file is never modified. On any failure, no partial files remain.
     */
    fun startSessionFromUri(
        uriString: String,
        fileKind: SessionFileKind = SessionFileKind.IMAGE
    ): StageResult = synchronized(lock) {
        if (!sessionsRootDir.exists() && !sessionsRootDir.mkdirs()) {
            return StageResult.Failure(StorageErrorReason.IoFailure("Could not create staging cache directory."))
        }

        val metadata = runCatching { io.queryMetadata(uriString) }.getOrElse {
            return StageResult.Failure(StorageErrorReason.UnreadableInput())
        }

        val inputStream = try {
            io.openInputStream(uriString)
        } catch (_: SecurityException) {
            return StageResult.Failure(StorageErrorReason.UnreadableInput("Permission to read the selected file has expired."))
        } catch (_: IOException) {
            return StageResult.Failure(StorageErrorReason.UnreadableInput("The selected file could not be opened."))
        } catch (_: Exception) {
            return StageResult.Failure(StorageErrorReason.UnreadableInput())
        } ?: return StageResult.Failure(StorageErrorReason.UnreadableInput())

        val requiredBytes = if (metadata.sizeBytes > 0L) {
            metadata.sizeBytes + safetyMarginBytes
        } else {
            safetyMarginBytes
        }

        // Proactively reclaim space from stale/inactive sessions if storage is tight.
        evictInactiveForLowStorageLocked(
            candidates = sessionsRootDir.listFiles()
                ?.filter { it.isDirectory }
                .orEmpty()
                .mapNotNull { dir -> readSnapshotLocked(dir)?.let { dir to it } },
            activeSessionId = null,
            targetFreeBytes = maxOf(requiredBytes, lowStorageThresholdBytes)
        )

        val availableBytes = io.availableSpaceBytes(sessionsRootDir)
        if (availableBytes < requiredBytes) {
            runCatching { inputStream.close() }
            return StageResult.Failure(
                StorageErrorReason.InsufficientStorage(
                    requiredBytes = requiredBytes,
                    availableBytes = availableBytes
                )
            )
        }

        val sessionId = UUID.randomUUID().toString()
        val dir = sessionDir(sessionId)
        if (!dir.mkdirs()) {
            runCatching { inputStream.close() }
            return StageResult.Failure(StorageErrorReason.IoFailure("Could not create session directory."))
        }

        val ext = SuggestedFileName.extractExtension(metadata.displayName, metadata.mimeType)
        val mimeType = metadata.mimeType?.takeIf { it.isNotBlank() } ?: defaultMimeTypeFor(fileKind, ext)
        val versionId = "v0_${shortId()}"
        val dataFileName = versionDataFileName(versionId, ext)
        val dataFile = File(dir, dataFileName)
        val tempFile = File(dir, "$dataFileName$TEMP_SUFFIX")
        var committed = false

        try {
            var bytesCopied = 0L
            inputStream.use { input ->
                FileOutputStream(tempFile).use { output ->
                    val buffer = ByteArray(copyBufferSizeBytes)
                    var read = input.read(buffer)
                    while (read >= 0) {
                        if (read > 0) {
                            if (metadata.sizeBytes <= 0L && bytesCopied + read + safetyMarginBytes > availableBytes) {
                                return StageResult.Failure(
                                    StorageErrorReason.InsufficientStorage(
                                        requiredBytes = bytesCopied + read + safetyMarginBytes,
                                        availableBytes = availableBytes
                                    )
                                )
                            }
                            output.write(buffer, 0, read)
                            bytesCopied += read
                        }
                        read = input.read(buffer)
                    }
                    output.flush()
                    output.fd.sync()
                }
            }

            atomicMove(tempFile, dataFile)

            val thumbFileName = generateThumbnailSafe(dir, versionId, dataFile, fileKind, mimeType)
            val now = io.nowMs()
            val version = SessionVersion(
                versionId = versionId,
                sequenceNumber = 0,
                label = "Original",
                fileName = dataFileName,
                sizeBytes = dataFile.length(),
                mimeType = mimeType,
                thumbnailFileName = thumbFileName,
                createdAtMs = now
            )

            val snapshot = SessionSnapshot(
                sessionId = sessionId,
                fileKind = fileKind,
                originalDisplayName = metadata.displayName.orEmpty(),
                originalExtension = ext,
                originalMimeType = mimeType,
                originalSizeBytes = version.sizeBytes,
                createdAtMs = now,
                lastAccessedAtMs = now,
                versions = listOf(version),
                activeVersionIndex = 0
            )
            writeSnapshotLocked(dir, snapshot)
            committed = true
            return StageResult.Success(snapshot)
        } catch (e: IOException) {
            return StageResult.Failure(mapIoException(e, requiredBytes, availableBytes))
        } catch (_: SecurityException) {
            return StageResult.Failure(StorageErrorReason.UnreadableInput())
        } catch (_: Exception) {
            return StageResult.Failure(StorageErrorReason.IoFailure())
        } finally {
            if (!committed) {
                dir.deleteRecursively()
            } else if (tempFile.exists()) {
                tempFile.delete()
            }
        }
    }

    /**
     * Commits a newly generated file version into the session's bounded undo/redo stack.
     * - Discards any redo branch past the current active index.
     * - Evicts oldest versions (and their thumbnails) when total count exceeds [maxVersions].
     */
    fun commitVersionFile(
        sessionId: String,
        sourceFile: File,
        label: String,
        extension: String? = null,
        mimeType: String? = null
    ): VersionCommitResult {
        if (!sourceFile.exists() || !sourceFile.isFile || !sourceFile.canRead()) {
            return VersionCommitResult.Failure(StorageErrorReason.UnreadableInput("Generated result file is unreadable."))
        }
        return commitVersionStream(
            sessionId = sessionId,
            label = label,
            extension = extension ?: sourceFile.extension.ifBlank { null },
            mimeType = mimeType,
            expectedSizeBytes = sourceFile.length(),
            writer = { out ->
                FileInputStream(sourceFile).use { input ->
                    val buffer = ByteArray(copyBufferSizeBytes)
                    var read = input.read(buffer)
                    while (read >= 0) {
                        if (read > 0) out.write(buffer, 0, read)
                        read = input.read(buffer)
                    }
                }
            }
        )
    }

    /**
     * Streams a newly generated version directly into staging via [writer].
     */
    fun commitVersionStream(
        sessionId: String,
        label: String,
        extension: String? = null,
        mimeType: String? = null,
        expectedSizeBytes: Long = -1L,
        writer: (OutputStream) -> Unit
    ): VersionCommitResult = synchronized(lock) {
        val dir = sessionDir(sessionId)
        val snapshot = readSnapshotLocked(dir)
            ?: return VersionCommitResult.Failure(StorageErrorReason.SessionNotFound(sessionId))

        val requiredBytes = if (expectedSizeBytes > 0L) {
            expectedSizeBytes + safetyMarginBytes
        } else {
            safetyMarginBytes
        }

        evictInactiveForLowStorageLocked(
            candidates = sessionsRootDir.listFiles()
                ?.filter { it.isDirectory }
                .orEmpty()
                .mapNotNull { d -> readSnapshotLocked(d)?.let { d to it } },
            activeSessionId = sessionId,
            targetFreeBytes = maxOf(requiredBytes, lowStorageThresholdBytes)
        )

        val availableBytes = io.availableSpaceBytes(dir)
        if (availableBytes < requiredBytes) {
            return VersionCommitResult.Failure(
                StorageErrorReason.InsufficientStorage(
                    requiredBytes = requiredBytes,
                    availableBytes = availableBytes
                )
            )
        }

        val nextSeq = (snapshot.versions.maxOfOrNull { it.sequenceNumber } ?: 0) + 1
        val ext = (extension ?: snapshot.originalExtension).trim().trimStart('.').lowercase()
        val resolvedMime = mimeType?.takeIf { it.isNotBlank() } ?: defaultMimeTypeFor(snapshot.fileKind, ext)
        val versionId = "v${nextSeq}_${shortId()}"
        val dataFileName = versionDataFileName(versionId, ext)
        val dataFile = File(dir, dataFileName)
        val tempFile = File(dir, "$dataFileName$TEMP_SUFFIX")
        var promoted = false

        try {
            FileOutputStream(tempFile).use { out ->
                writer(out)
                out.flush()
                out.fd.sync()
            }
            atomicMove(tempFile, dataFile)
            promoted = true

            val thumbFileName = generateThumbnailSafe(dir, versionId, dataFile, snapshot.fileKind, resolvedMime)
            val now = io.nowMs()
            val newVersion = SessionVersion(
                versionId = versionId,
                sequenceNumber = nextSeq,
                label = label,
                fileName = dataFileName,
                sizeBytes = dataFile.length(),
                mimeType = resolvedMime,
                thumbnailFileName = thumbFileName,
                createdAtMs = now
            )

            // Truncate any undone ("redo") versions before appending the new version.
            val kept = snapshot.versions.take(snapshot.activeVersionIndex + 1).toMutableList()
            val droppedRedo = snapshot.versions.drop(snapshot.activeVersionIndex + 1)
            droppedRedo.forEach { deleteVersionFiles(dir, it) }

            kept.add(newVersion)

            // Enforce bounded history (default 5 versions).
            var evictedCount = 0
            while (kept.size > maxVersions) {
                val oldest = kept.removeAt(0)
                deleteVersionFiles(dir, oldest)
                evictedCount++
            }

            val updated = snapshot.copy(
                lastAccessedAtMs = now,
                versions = kept,
                activeVersionIndex = kept.lastIndex
            )
            writeSnapshotLocked(dir, updated)
            return VersionCommitResult.Success(updated, evictedCount)
        } catch (e: IOException) {
            return VersionCommitResult.Failure(mapIoException(e, requiredBytes, availableBytes))
        } catch (_: Exception) {
            return VersionCommitResult.Failure(StorageErrorReason.IoFailure())
        } finally {
            if (!promoted && tempFile.exists()) {
                tempFile.delete()
            }
        }
    }

    fun undo(sessionId: String): SessionSnapshot? = synchronized(lock) {
        val dir = sessionDir(sessionId)
        val snapshot = readSnapshotLocked(dir) ?: return null
        if (!snapshot.canUndo) return snapshot
        val updated = snapshot.copy(
            activeVersionIndex = snapshot.activeVersionIndex - 1,
            lastAccessedAtMs = io.nowMs()
        )
        writeSnapshotLocked(dir, updated)
        return updated
    }

    fun redo(sessionId: String): SessionSnapshot? = synchronized(lock) {
        val dir = sessionDir(sessionId)
        val snapshot = readSnapshotLocked(dir) ?: return null
        if (!snapshot.canRedo) return snapshot
        val updated = snapshot.copy(
            activeVersionIndex = snapshot.activeVersionIndex + 1,
            lastAccessedAtMs = io.nowMs()
        )
        writeSnapshotLocked(dir, updated)
        return updated
    }

    fun getSnapshot(sessionId: String): SessionSnapshot? = synchronized(lock) {
        readSnapshotLocked(sessionDir(sessionId))
    }

    fun getActiveVersionFile(sessionId: String): File? = synchronized(lock) {
        val dir = sessionDir(sessionId)
        val snapshot = readSnapshotLocked(dir) ?: return null
        val version = snapshot.activeVersion ?: return null
        return File(dir, version.fileName).takeIf { it.exists() && it.isFile }
    }

    fun getVersionFile(sessionId: String, version: SessionVersion): File =
        File(sessionDir(sessionId), version.fileName)

    /**
     * Returns the ephemeral FTS5 database path located strictly inside the session staging dir.
     * Calling [closeSession] deletes this file automatically along with all staged versions.
     */
    fun getSessionSearchDbFile(sessionId: String): File =
        File(sessionDir(sessionId), SessionSearchStore.DEFAULT_DB_NAME)

    fun getThumbnailFile(sessionId: String, version: SessionVersion): File? {
        val thumbName = version.thumbnailFileName ?: return null
        return File(sessionDir(sessionId), thumbName).takeIf { it.exists() && it.isFile }
    }

    /**
     * Suggested non-destructive filename for SAF `CreateDocument` (e.g. `photo_edited.jpg`).
     */
    fun getSuggestedSaveName(sessionId: String): String? = synchronized(lock) {
        val snapshot = readSnapshotLocked(sessionDir(sessionId)) ?: return null
        val activeMime = snapshot.activeVersion?.mimeType ?: snapshot.originalMimeType
        return SuggestedFileName.forExport(
            originalDisplayName = snapshot.originalDisplayName,
            fallbackExtension = snapshot.originalExtension,
            mimeType = activeMime
        )
    }

    /**
     * Streams the active staged version to a user-chosen SAF `CreateDocument` URI.
     * Never overwrites the original and ALWAYS retains the staged file (on both success and error)
     * until [closeSession] is called.
     */
    fun saveActiveVersionToUri(
        sessionId: String,
        destinationUri: String?
    ): SaveResult = synchronized(lock) {
        if (destinationUri.isNullOrBlank()) {
            return SaveResult.Error(SaveErrorReason.Cancelled())
        }

        val dir = sessionDir(sessionId)
        val snapshot = readSnapshotLocked(dir)
            ?: return SaveResult.Error(SaveErrorReason.NoActiveVersion("Active session not found."))
        val activeVersion = snapshot.activeVersion
            ?: return SaveResult.Error(SaveErrorReason.NoActiveVersion())
        val sourceFile = File(dir, activeVersion.fileName)
        if (!sourceFile.exists() || !sourceFile.isFile || !sourceFile.canRead()) {
            return SaveResult.Error(SaveErrorReason.NoActiveVersion("Staged file is missing or unreadable."))
        }

        val suggestedName = SuggestedFileName.forExport(
            originalDisplayName = snapshot.originalDisplayName,
            fallbackExtension = snapshot.originalExtension,
            mimeType = activeVersion.mimeType
        )

        val outputStream = try {
            io.openOutputStream(destinationUri)
        } catch (_: SecurityException) {
            return SaveResult.Error(SaveErrorReason.WriteFailed("Permission denied for the chosen save location."))
        } catch (e: IOException) {
            return SaveResult.Error(mapSaveIoException(e, sourceFile.length(), io.availableSpaceBytes(dir)))
        } catch (_: Exception) {
            return SaveResult.Error(SaveErrorReason.WriteFailed())
        } ?: return SaveResult.Error(SaveErrorReason.WriteFailed("Could not open output stream for the chosen location."))

        var bytesWritten = 0L
        try {
            FileInputStream(sourceFile).use { input ->
                outputStream.use { output ->
                    val buffer = ByteArray(copyBufferSizeBytes)
                    var read = input.read(buffer)
                    while (read >= 0) {
                        if (read > 0) {
                            output.write(buffer, 0, read)
                            bytesWritten += read
                        }
                        read = input.read(buffer)
                    }
                    output.flush()
                }
            }

            val updated = snapshot.copy(lastAccessedAtMs = io.nowMs())
            writeSnapshotLocked(dir, updated)

            return SaveResult.Saved(
                destinationUri = destinationUri,
                suggestedFileName = suggestedName,
                bytesWritten = bytesWritten
            )
        } catch (e: IOException) {
            return SaveResult.Error(mapSaveIoException(e, sourceFile.length(), io.availableSpaceBytes(dir)))
        } catch (_: SecurityException) {
            return SaveResult.Error(SaveErrorReason.WriteFailed("Permission denied while writing output file."))
        } catch (_: Exception) {
            return SaveResult.Error(SaveErrorReason.WriteFailed())
        }
    }

    /**
     * Deletes the session directory (all staged versions, thumbnails, temp files, and metadata).
     */
    fun closeSession(sessionId: String): CleanupReport = synchronized(lock) {
        val dir = sessionDir(sessionId)
        if (!dir.exists()) return CleanupReport(0, 0, 0L)
        val freed = dirSizeBytes(dir)
        val deleted = dir.deleteRecursively()
        return CleanupReport(
            deletedSessionDirs = if (deleted) 1 else 0,
            deletedTempFiles = 0,
            freedBytes = if (deleted) freed else 0L
        )
    }

    fun isCacheEmpty(): Boolean = synchronized(lock) {
        if (!sessionsRootDir.exists()) return true
        return sessionsRootDir.listFiles().isNullOrEmpty()
    }

    fun totalCacheBytes(): Long = synchronized(lock) {
        if (!sessionsRootDir.exists()) return 0L
        return dirSizeBytes(sessionsRootDir)
    }

    private fun evictInactiveForLowStorageLocked(
        candidates: List<Pair<File, SessionSnapshot>>,
        activeSessionId: String?,
        targetFreeBytes: Long
    ): CleanupReport {
        var available = io.availableSpaceBytes(sessionsRootDir)
        if (available >= targetFreeBytes) {
            return CleanupReport(0, 0, 0L)
        }

        var deletedDirs = 0
        var freedBytes = 0L
        val inactive = candidates
            .filter { (dir, _) -> activeSessionId == null || dir.name != activeSessionId }
            .sortedBy { (_, snapshot) -> snapshot.lastAccessedAtMs }

        for ((dir, _) in inactive) {
            if (available >= targetFreeBytes) break
            val bytes = dirSizeBytes(dir)
            if (dir.deleteRecursively()) {
                deletedDirs++
                freedBytes += bytes
                available = maxOf(available + bytes, io.availableSpaceBytes(sessionsRootDir))
            }
        }

        return CleanupReport(deletedDirs, 0, freedBytes)
    }

    private fun sessionDir(sessionId: String): File = File(sessionsRootDir, sessionId)

    private fun versionDataFileName(versionId: String, ext: String): String =
        if (ext.isNotEmpty()) "$versionId.$ext" else versionId

    private fun generateThumbnailSafe(
        dir: File,
        versionId: String,
        sourceFile: File,
        fileKind: SessionFileKind,
        mimeType: String
    ): String? {
        val thumbName = "thumb_$versionId.jpg"
        val thumbFile = File(dir, thumbName)
        val ok = runCatching {
            thumbnailGenerator.generate(sourceFile, thumbFile, fileKind, mimeType, thumbnailMaxPx)
        }.getOrDefault(false)
        return if (ok && thumbFile.exists() && thumbFile.length() > 0L) {
            thumbName
        } else {
            if (thumbFile.exists()) thumbFile.delete()
            null
        }
    }

    private fun deleteVersionFiles(dir: File, version: SessionVersion) {
        File(dir, version.fileName).takeIf { it.exists() }?.delete()
        version.thumbnailFileName?.let { thumb ->
            File(dir, thumb).takeIf { it.exists() }?.delete()
        }
    }

    private fun deleteTempFilesInDir(dir: File): Pair<Int, Long> {
        var count = 0
        var bytes = 0L
        dir.listFiles()?.forEach { file ->
            if (file.isFile && file.name.endsWith(TEMP_SUFFIX)) {
                val len = file.length()
                if (file.delete()) {
                    count++
                    bytes += len
                }
            }
        }
        return count to bytes
    }

    private fun isSnapshotUsable(dir: File, snapshot: SessionSnapshot): Boolean {
        val active = snapshot.activeVersion ?: return false
        val activeFile = File(dir, active.fileName)
        return activeFile.exists() && activeFile.isFile
    }

    private fun readSnapshotLocked(dir: File): SessionSnapshot? {
        val metaFile = File(dir, METADATA_FILE_NAME)
        if (!metaFile.exists() || !metaFile.isFile) return null
        return runCatching {
            parseSnapshotJson(metaFile.readText())
        }.getOrNull()
    }

    private fun writeSnapshotLocked(dir: File, snapshot: SessionSnapshot) {
        val metaFile = File(dir, METADATA_FILE_NAME)
        val tmp = File(dir, "$METADATA_FILE_NAME$TEMP_SUFFIX")
        try {
            tmp.writeText(serializeSnapshotJson(snapshot))
            atomicMove(tmp, metaFile)
        } finally {
            if (tmp.exists()) {
                tmp.delete()
            }
        }
    }

    private fun serializeSnapshotJson(s: SessionSnapshot): String = buildString {
        append('{')
        append("\"schemaVersion\":").append(METADATA_SCHEMA_VERSION).append(',')
        append("\"sessionId\":").append(SimpleJson.quote(s.sessionId)).append(',')
        append("\"fileKind\":").append(SimpleJson.quote(s.fileKind.name)).append(',')
        append("\"originalDisplayName\":").append(SimpleJson.quote(s.originalDisplayName)).append(',')
        append("\"originalExtension\":").append(SimpleJson.quote(s.originalExtension)).append(',')
        append("\"originalMimeType\":").append(SimpleJson.quote(s.originalMimeType)).append(',')
        append("\"originalSizeBytes\":").append(s.originalSizeBytes).append(',')
        append("\"createdAtMs\":").append(s.createdAtMs).append(',')
        append("\"lastAccessedAtMs\":").append(s.lastAccessedAtMs).append(',')
        append("\"activeVersionIndex\":").append(s.activeVersionIndex).append(',')
        append("\"versions\":[")
        s.versions.forEachIndexed { idx, v ->
            if (idx > 0) append(',')
            append('{')
            append("\"versionId\":").append(SimpleJson.quote(v.versionId)).append(',')
            append("\"sequenceNumber\":").append(v.sequenceNumber).append(',')
            append("\"label\":").append(SimpleJson.quote(v.label)).append(',')
            append("\"fileName\":").append(SimpleJson.quote(v.fileName)).append(',')
            append("\"sizeBytes\":").append(v.sizeBytes).append(',')
            append("\"mimeType\":").append(SimpleJson.quote(v.mimeType)).append(',')
            append("\"thumbnailFileName\":")
            if (v.thumbnailFileName != null) append(SimpleJson.quote(v.thumbnailFileName)) else append("null")
            append(',')
            append("\"createdAtMs\":").append(v.createdAtMs)
            append('}')
        }
        append("]}")
    }

    private fun parseSnapshotJson(json: String): SessionSnapshot {
        val obj = SimpleJson.parseObject(json)
        @Suppress("UNCHECKED_CAST")
        val rawVersions = obj["versions"] as? List<Any?>
            ?: throw IllegalArgumentException("Missing versions array")
        val versions = rawVersions.map { entry ->
            @Suppress("UNCHECKED_CAST")
            val v = entry as? Map<String, Any?> ?: throw IllegalArgumentException("Invalid version object")
            SessionVersion(
                versionId = v["versionId"] as String,
                sequenceNumber = (v["sequenceNumber"] as Long).toInt(),
                label = v["label"] as String,
                fileName = v["fileName"] as String,
                sizeBytes = v["sizeBytes"] as Long,
                mimeType = v["mimeType"] as String,
                thumbnailFileName = v["thumbnailFileName"] as? String,
                createdAtMs = v["createdAtMs"] as Long
            )
        }
        val kindName = obj["fileKind"] as String
        return SessionSnapshot(
            sessionId = obj["sessionId"] as String,
            fileKind = SessionFileKind.valueOf(kindName),
            originalDisplayName = obj["originalDisplayName"] as String,
            originalExtension = obj["originalExtension"] as String,
            originalMimeType = obj["originalMimeType"] as String,
            originalSizeBytes = obj["originalSizeBytes"] as Long,
            createdAtMs = obj["createdAtMs"] as Long,
            lastAccessedAtMs = obj["lastAccessedAtMs"] as Long,
            versions = versions,
            activeVersionIndex = (obj["activeVersionIndex"] as Long).toInt()
        )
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

    private fun mapIoException(e: IOException, requiredBytes: Long, availableBytes: Long): StorageErrorReason {
        val isNoSpace = e.message?.contains("ENOSPC", ignoreCase = true) == true ||
            e.message?.contains("No space left", ignoreCase = true) == true
        return if (isNoSpace) {
            StorageErrorReason.InsufficientStorage(requiredBytes, availableBytes)
        } else {
            StorageErrorReason.IoFailure()
        }
    }

    private fun mapSaveIoException(e: IOException, requiredBytes: Long, availableBytes: Long): SaveErrorReason {
        val isNoSpace = e.message?.contains("ENOSPC", ignoreCase = true) == true ||
            e.message?.contains("No space left", ignoreCase = true) == true
        return if (isNoSpace) {
            SaveErrorReason.InsufficientStorage(requiredBytes, availableBytes)
        } else {
            SaveErrorReason.WriteFailed()
        }
    }

    private fun dirSizeBytes(dir: File): Long =
        dir.walkTopDown().filter { it.isFile }.sumOf { it.length() }

    private fun shortId(): String = UUID.randomUUID().toString().substring(0, 8)

    private fun defaultMimeTypeFor(kind: SessionFileKind, ext: String): String = when (ext) {
        "jpg", "jpeg" -> "image/jpeg"
        "png" -> "image/png"
        "webp" -> "image/webp"
        "pdf" -> "application/pdf"
        "txt" -> "text/plain"
        "md" -> "text/markdown"
        "docx" -> "application/vnd.openxmlformats-officedocument.wordprocessingml.document"
        else -> when (kind) {
            SessionFileKind.IMAGE -> "image/jpeg"
            SessionFileKind.DOCUMENT -> "application/pdf"
            SessionFileKind.OTHER -> "application/octet-stream"
        }
    }

    companion object {
        const val SESSIONS_ROOT_DIR_NAME = "sessions"
        const val METADATA_FILE_NAME = "session.json"
        const val METADATA_SCHEMA_VERSION = 1
        const val TEMP_SUFFIX = ".tmp"
        const val DEFAULT_MAX_VERSIONS = 5
        const val DEFAULT_STALE_AGE_MS = 24L * 60L * 60L * 1000L
        const val DEFAULT_SAFETY_MARGIN_BYTES = 64L * 1024L * 1024L
        const val DEFAULT_LOW_STORAGE_THRESHOLD_BYTES = 200L * 1024L * 1024L
        const val DEFAULT_THUMBNAIL_MAX_PX = 384
        const val COPY_BUFFER_SIZE_BYTES = 256 * 1024
    }
}
