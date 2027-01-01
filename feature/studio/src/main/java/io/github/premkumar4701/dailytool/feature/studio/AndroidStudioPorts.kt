package io.github.premkumar4701.dailytool.feature.studio

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.os.ParcelFileDescriptor
import io.github.premkumar4701.dailytool.core.common.RecoveryAction
import io.github.premkumar4701.dailytool.core.common.SkillExecutionResult
import io.github.premkumar4701.dailytool.core.modeldelivery.model.ModelState
import io.github.premkumar4701.dailytool.core.storage.search.DocumentParagraph
import io.github.premkumar4701.dailytool.core.storage.search.SessionSearchStore
import io.github.premkumar4701.dailytool.core.storage.session.SaveErrorReason
import io.github.premkumar4701.dailytool.core.storage.session.SaveResult
import io.github.premkumar4701.dailytool.core.storage.session.SessionCacheManager
import io.github.premkumar4701.dailytool.core.storage.session.SessionFileKind
import io.github.premkumar4701.dailytool.core.storage.session.SessionSnapshot
import io.github.premkumar4701.dailytool.core.storage.session.StageResult
import io.github.premkumar4701.dailytool.core.storage.session.VersionCommitResult
import io.github.premkumar4701.dailytool.domain.skills.DocumentExportFormat
import io.github.premkumar4701.dailytool.domain.skills.DocumentExporter
import io.github.premkumar4701.dailytool.domain.skills.DocumentSummarySkill
import io.github.premkumar4701.dailytool.domain.skills.GarmentRecolorSkill
import io.github.premkumar4701.dailytool.domain.skills.InpaintBlemishSkill
import io.github.premkumar4701.dailytool.domain.skills.PassportPhotoSkill
import io.github.premkumar4701.dailytool.domain.skills.SmartPatchOutcome
import io.github.premkumar4701.dailytool.domain.skills.SmartPatchSkill
import io.github.premkumar4701.dailytool.domain.skills.SummaryOutcome
import io.github.premkumar4701.dailytool.domain.skills.executors.DocumentSearchSkillOutput
import io.github.premkumar4701.dailytool.domain.skills.executors.ImageSkillOutput
import io.github.premkumar4701.dailytool.domain.skills.executors.createSkillDispatcher
import io.github.premkumar4701.dailytool.domain.skills.pdfexport.PlatformPdfExporter
import io.github.premkumar4701.dailytool.domain.skills.registry.router.RoutingResult
import io.github.premkumar4701.dailytool.engine.document.ingest.DocumentIngestResult
import io.github.premkumar4701.dailytool.engine.document.ingest.DocumentIngestor
import io.github.premkumar4701.dailytool.engine.document.ingest.SessionSearchStoreIndexSink
import io.github.premkumar4701.dailytool.engine.image.ImageSegmenterEngine
import io.github.premkumar4701.dailytool.engine.llm.LlmEngine
import java.io.File
import java.io.FileOutputStream
import java.util.concurrent.ConcurrentHashMap

class AndroidStudioSessionPort(
    private val cacheManager: SessionCacheManager,
) : StudioSessionPort {

    override fun startSessionFromUri(uriString: String, fileKind: SessionFileKind): StageResult =
        cacheManager.startSessionFromUri(uriString, fileKind)

    override fun listRestorableSessions(): List<SessionSnapshot> =
        cacheManager.listRestorableSessions()

    override fun restoreSession(sessionId: String): SessionSnapshot? =
        cacheManager.restoreSession(sessionId)

    override fun commitVersionFile(
        sessionId: String,
        sourcePath: String,
        label: String,
        extension: String?,
        mimeType: String?,
    ): VersionCommitResult = cacheManager.commitVersionFile(
        sessionId = sessionId,
        sourceFile = File(sourcePath),
        label = label,
        extension = extension,
        mimeType = mimeType,
    )

    override fun undo(sessionId: String): SessionSnapshot? = cacheManager.undo(sessionId)

    override fun redo(sessionId: String): SessionSnapshot? = cacheManager.redo(sessionId)

    override fun getActiveVersionFilePath(sessionId: String): String? =
        cacheManager.getActiveVersionFile(sessionId)?.absolutePath

    override fun getThumbnailFilePath(sessionId: String, snapshot: SessionSnapshot): String? {
        val active = snapshot.activeVersion ?: return null
        return cacheManager.getThumbnailFile(sessionId, active)?.absolutePath
    }

    override fun getPatchSessionFile(sessionId: String): File {
        val dbDir = cacheManager.getSessionSearchDbFile(sessionId).parentFile
        return File(dbDir, "patches.bin")
    }

    override fun getSuggestedSaveName(sessionId: String, format: StudioExportFormat): String? {
        if (format == StudioExportFormat.IMAGE_ACTIVE) {
            return cacheManager.getSuggestedSaveName(sessionId)
        }
        val base = cacheManager.getSnapshot(sessionId)?.originalDisplayName
            ?.substringBeforeLast('.')
            ?.ifBlank { "document" }
            ?: "document"
        val clean = if (base.endsWith("_edited")) "${base}_copy" else "${base}_edited"
        return "$clean.${format.extension}"
    }

    override fun saveActiveVersionToUri(sessionId: String, destinationUri: String): SaveResult =
        cacheManager.saveActiveVersionToUri(sessionId, destinationUri)

    override fun closeSession(sessionId: String) {
        cacheManager.closeSession(sessionId)
    }

    override fun readImageDimensions(filePath: String): StudioImageDimensions? {
        val opts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(filePath, opts)
        return if (opts.outWidth > 0 && opts.outHeight > 0) {
            StudioImageDimensions(opts.outWidth, opts.outHeight)
        } else {
            null
        }
    }
}

class AndroidStudioDocumentIngestPort(
    private val context: Context,
    private val cacheManager: SessionCacheManager,
    private val ingestor: DocumentIngestor = DocumentIngestor(),
) : StudioDocumentIngestPort {

    private val stores = ConcurrentHashMap<String, SessionSearchStore>()

    fun getOrOpenStore(sessionId: String): SessionSearchStore =
        stores.getOrPut(sessionId) {
            SessionSearchStore(context, cacheManager.getSessionSearchDbFile(sessionId))
        }

    override suspend fun ingest(
        sessionId: String,
        filePath: String,
        mimeType: String,
        fileName: String,
        password: String?,
        isCancelled: () -> Boolean,
        onProgress: (StudioProgressUpdate) -> Unit,
    ): DocumentIngestResult {
        val store = getOrOpenStore(sessionId)
        val file = File(filePath)
        var latestStatus = "Reading document…"
        var latestFraction: Float? = null
        onProgress(StudioProgressUpdate(latestStatus, latestFraction))
        return ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY).use { pfd ->
            ingestor.ingest(
                docId = sessionId,
                mimeType = mimeType,
                fileName = fileName,
                sink = SessionSearchStoreIndexSink(store),
                openExtractor = { it.open(pfd, password) },
                isCancelled = isCancelled,
                onStatusMessage = { status ->
                    latestStatus = status
                    onProgress(StudioProgressUpdate(latestStatus, latestFraction))
                },
                onProgress = { indexedUnits, totalUnits ->
                    val fraction = if (totalUnits > 0) {
                        (indexedUnits.toFloat() / totalUnits.toFloat()).coerceIn(0f, 1f)
                    } else {
                        null
                    }
                    latestFraction = fraction
                    val label = if (latestStatus.startsWith("OCR")) {
                        latestStatus
                    } else if (totalUnits > 0) {
                        "Reading page $indexedUnits of $totalUnits"
                    } else {
                        "Reading document…"
                    }
                    latestStatus = label
                    onProgress(StudioProgressUpdate(label, fraction))
                },
            )
        }
    }

    override fun getAllParagraphs(sessionId: String): List<DocumentParagraph> =
        stores[sessionId]?.getAllParagraphs(sessionId).orEmpty()

    override fun closeDocumentStore(sessionId: String) {
        stores.remove(sessionId)?.close()
    }
}

class AndroidStudioSkillDispatchPort(
    private val context: Context,
    private val llmEngine: LlmEngine,
    private val segmenterEngine: ImageSegmenterEngine,
    private val ingestPort: AndroidStudioDocumentIngestPort,
) : StudioSkillDispatchPort {

    private val passportSkill = PassportPhotoSkill(segmenterEngine)
    private val garmentRecolorSkill = GarmentRecolorSkill(segmenterEngine)
    private val inpaintBlemishSkill = InpaintBlemishSkill()
    private val smartPatchSkill = SmartPatchSkill()

    override suspend fun dispatch(
        activeFile: ActiveFileInfo,
        filePath: String,
        routing: RoutingResult.Dispatch,
        modelState: ModelState,
        isCancelled: () -> Boolean,
        onProgress: (StudioProgressUpdate) -> Unit,
    ): StudioDispatchOutcome {
        val file = File(filePath)
        val isImage = activeFile.fileKind == SessionFileKind.IMAGE
        if (isImage) {
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeFile(filePath, bounds)
            val pixelCount = if (bounds.outWidth > 0 && bounds.outHeight > 0) {
                bounds.outWidth.toLong() * bounds.outHeight.toLong()
            } else {
                0L
            }
            if (pixelCount > 0L) {
                llmEngine.prepareForHighResImage(pixelCount)
            }
        }
        val searchStore = if (!isImage) ingestPort.getOrOpenStore(activeFile.sessionId) else null
        val summarySkill = DocumentSummarySkill(
            llmEngine = llmEngine,
            modelStateProvider = { modelState },
        )

        val dispatcher = createSkillDispatcher(
            context = if (isImage) context else null,
            imageUri = if (isImage) Uri.fromFile(file) else null,
            passportSkill = if (isImage) passportSkill else null,
            segmenterEngine = if (isImage) segmenterEngine else null,
            garmentRecolorSkill = if (isImage) garmentRecolorSkill else null,
            inpaintBlemishSkill = if (isImage) inpaintBlemishSkill else null,
            searchStore = searchStore,
            docId = if (!isImage) activeFile.sessionId else null,
            summarySkill = if (!isImage) summarySkill else null,
            smartPatchSkill = if (!isImage) smartPatchSkill else null,
            isCancelled = isCancelled,
            onSummaryProgress = { p ->
                onProgress(StudioProgressUpdate(p.label, p.progressFraction))
            },
            onImageProgress = { label, fraction ->
                onProgress(StudioProgressUpdate(label, fraction))
            },
        )

        val output = dispatcher.dispatch(routing)
        return when (val result = output.result) {
            is SkillExecutionResult.Success -> when (val data = result.data) {
                is ImageSkillOutput -> {
                    val tempDir = File(context.cacheDir, "studio_previews").apply { mkdirs() }
                    val beforeFile = File(tempDir, "${activeFile.sessionId}_before_${System.nanoTime()}.jpg")
                    val afterFile = File(tempDir, "${activeFile.sessionId}_after_${System.nanoTime()}.jpg")
                    val outputFile = File(tempDir, "${activeFile.sessionId}_out_${System.nanoTime()}.jpg")
                    saveBitmapJpeg(data.beforePreviewBitmap, beforeFile, 85)
                    saveBitmapJpeg(data.afterBitmap, afterFile, 90)
                    saveBitmapJpeg(data.afterBitmap, outputFile, 95)
                    val diskKb = outputFile.length().takeIf { it > 0L }?.let { it / 1024.0 }
                    val outW = data.outputWidthPx ?: data.afterBitmap.width.takeIf { it > 0 }
                    val outH = data.outputHeightPx ?: data.afterBitmap.height.takeIf { it > 0 }
                    StudioDispatchOutcome.ImageReady(
                        skillId = output.skillId,
                        summary = data.summary,
                        beforePreviewPath = beforeFile.absolutePath,
                        afterPreviewPath = afterFile.absolutePath,
                        stagedOutputPath = outputFile.absolutePath,
                        outputExtension = "jpg",
                        outputMimeType = "image/jpeg",
                        warnings = output.warnings,
                        notices = output.notices,
                        outputWidthPx = outW,
                        outputHeightPx = outH,
                        outputSizeKb = data.outputSizeKb ?: diskKb,
                        targetMaxKb = data.targetMaxKb,
                        withinTargetBudget = data.withinTargetBudget,
                        passportInfo = data.passportInfo,
                    )
                }
                is DocumentSearchSkillOutput -> StudioDispatchOutcome.SearchReady(
                    query = data.query,
                    mode = data.mode,
                    hits = data.hits,
                    truncated = data.truncated,
                    summary = data.summary,
                    warnings = output.warnings,
                    notices = output.notices,
                )
                is SummaryOutcome.Success -> StudioDispatchOutcome.SummaryReady(
                    summaryText = data.summaryText,
                    sourceRangeLabel = data.sourceRangeLabel,
                    usedMapReduce = data.usedMapReduce,
                    warnings = output.warnings,
                    notices = output.notices,
                )
                is SmartPatchOutcome.Proposed -> StudioDispatchOutcome.PatchProposed(
                    proposal = data.proposal,
                    warnings = output.warnings,
                    notices = output.notices,
                )
                else -> StudioDispatchOutcome.Failed(
                    message = result.summary,
                    recoveryAction = StudioErrorRecovery.NONE,
                    warnings = output.warnings,
                    notices = output.notices,
                )
            }
            is SkillExecutionResult.PartialFailure -> {
                val ocrRefusal = result.rollbackState as? SmartPatchOutcome.RefusedOcrOnly
                when {
                    ocrRefusal != null -> {
                        val unitLabel = if (ocrRefusal.pageKind.name == "SECTION") "Section" else "Page"
                        StudioDispatchOutcome.RefusedOcrOnly(
                            reason = ocrRefusal.reason,
                            suggestedText = ocrRefusal.suggestedText,
                            locationLabel = "$unitLabel ${ocrRefusal.pageNum}, paragraph ${ocrRefusal.paragraphIndex}",
                            notices = output.notices,
                        )
                    }
                    result.recoveryAction == RecoveryAction.MODEL_PACK_UNAVAILABLE ->
                        StudioDispatchOutcome.ModelMissing(result.reason)
                    result.rollbackState is SummaryOutcome.Cancelled ->
                        StudioDispatchOutcome.Cancelled(result.reason)
                    else -> StudioDispatchOutcome.Failed(
                        message = result.reason,
                        recoveryAction = StudioErrorRecovery.ADJUST_COMMAND,
                        warnings = output.warnings,
                        notices = output.notices,
                    )
                }
            }
            is SkillExecutionResult.Unrecoverable -> StudioDispatchOutcome.Failed(
                message = result.userMessage,
                recoveryAction = StudioErrorRecovery.RETRY,
                warnings = output.warnings,
                notices = output.notices,
            )
        }
    }

    private fun saveBitmapJpeg(bitmap: Bitmap, file: File, quality: Int) {
        if (bitmap.isRecycled) return
        FileOutputStream(file).use { out ->
            bitmap.compress(Bitmap.CompressFormat.JPEG, quality, out)
        }
    }
}

class AndroidStudioExportPort(
    private val context: Context,
    private val cacheManager: SessionCacheManager,
) : StudioExportPort {

    private val pdfExporter = PlatformPdfExporter()

    override suspend fun export(
        sessionId: String,
        activeFile: ActiveFileInfo,
        destinationUri: String,
        format: StudioExportFormat,
        patchedParagraphs: List<DocumentParagraph>?,
        appliedPatchCount: Int,
        onProgress: (StudioProgressUpdate) -> Unit,
    ): SaveResult {
        onProgress(StudioProgressUpdate("Preparing export…", null))
        if (format == StudioExportFormat.IMAGE_ACTIVE) {
            onProgress(StudioProgressUpdate("Saving image…", 0.5f))
            val res = cacheManager.saveActiveVersionToUri(sessionId, destinationUri)
            if (res is SaveResult.Saved) {
                onProgress(StudioProgressUpdate("Saved", 1f))
            }
            return res
        }
        val paragraphs = patchedParagraphs
            ?: return SaveResult.Error(SaveErrorReason.NoActiveVersion("No document content available to export."))
        val uri = Uri.parse(destinationUri)
        return try {
            when (format) {
                StudioExportFormat.DOCUMENT_TXT -> {
                    onProgress(StudioProgressUpdate("Writing text file…", 0.4f))
                    val result = DocumentExporter.export(
                        paragraphs = paragraphs,
                        format = DocumentExportFormat.TXT,
                        sourceFileName = activeFile.displayName,
                        appliedPatchCount = appliedPatchCount,
                    )
                    val bytes = result.content.toByteArray(Charsets.UTF_8)
                    val out = context.contentResolver.openOutputStream(uri)
                        ?: return SaveResult.Error(SaveErrorReason.WriteFailed())
                    onProgress(StudioProgressUpdate("Saving file…", 0.85f))
                    out.use { it.write(bytes) }
                    onProgress(StudioProgressUpdate("Saved", 1f))
                    SaveResult.Saved(destinationUri, result.suggestedFileName, bytes.size.toLong())
                }
                StudioExportFormat.DOCUMENT_MARKDOWN -> {
                    onProgress(StudioProgressUpdate("Writing Markdown…", 0.4f))
                    val result = DocumentExporter.export(
                        paragraphs = paragraphs,
                        format = DocumentExportFormat.MARKDOWN,
                        sourceFileName = activeFile.displayName,
                        appliedPatchCount = appliedPatchCount,
                    )
                    val bytes = result.content.toByteArray(Charsets.UTF_8)
                    val out = context.contentResolver.openOutputStream(uri)
                        ?: return SaveResult.Error(SaveErrorReason.WriteFailed())
                    onProgress(StudioProgressUpdate("Saving file…", 0.85f))
                    out.use { it.write(bytes) }
                    onProgress(StudioProgressUpdate("Saved", 1f))
                    SaveResult.Saved(destinationUri, result.suggestedFileName, bytes.size.toLong())
                }
                StudioExportFormat.DOCUMENT_PDF -> {
                    val out = context.contentResolver.openOutputStream(uri)
                        ?: return SaveResult.Error(SaveErrorReason.WriteFailed())
                    val pdfResult = out.use { stream ->
                        pdfExporter.exportToStream(
                            paragraphs = paragraphs,
                            outputStream = stream,
                            sourceFileName = activeFile.displayName,
                            appliedPatchCount = appliedPatchCount,
                            onProgress = { label, fraction ->
                                onProgress(StudioProgressUpdate(label, fraction))
                            },
                        )
                    }
                    onProgress(StudioProgressUpdate("Saved", 1f))
                    SaveResult.Saved(destinationUri, pdfResult.suggestedFileName, pdfResult.bytesWritten)
                }
                StudioExportFormat.IMAGE_ACTIVE -> error("Handled above")
            }
        } catch (t: Throwable) {
            SaveResult.Error(SaveErrorReason.WriteFailed(t.message ?: "Failed to export file."))
        }
    }
}
