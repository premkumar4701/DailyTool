package io.github.premkumar4701.dailytool.feature.studio

import io.github.premkumar4701.dailytool.core.modeldelivery.model.ModelState
import io.github.premkumar4701.dailytool.core.storage.search.DocumentParagraph
import io.github.premkumar4701.dailytool.core.storage.session.SaveResult
import io.github.premkumar4701.dailytool.core.storage.session.SessionFileKind
import io.github.premkumar4701.dailytool.core.storage.session.SessionSnapshot
import io.github.premkumar4701.dailytool.core.storage.session.StageResult
import io.github.premkumar4701.dailytool.core.storage.session.VersionCommitResult
import io.github.premkumar4701.dailytool.domain.skills.PatchProposal
import io.github.premkumar4701.dailytool.domain.skills.executors.DocumentSearchHitOutput
import io.github.premkumar4701.dailytool.domain.skills.registry.dispatch.SkillNotice
import io.github.premkumar4701.dailytool.domain.skills.registry.model.SearchMode
import io.github.premkumar4701.dailytool.domain.skills.registry.router.RoutingResult
import io.github.premkumar4701.dailytool.engine.document.ingest.DocumentIngestResult
import java.io.File

data class StudioImageDimensions(
    val widthPx: Int,
    val heightPx: Int,
)

/**
 * Typed dispatch outcomes consumed by [StudioViewModel] so orchestration stays
 * completely decoupled from Android `Bitmap` and JNI handles during headless testing.
 */
sealed interface StudioDispatchOutcome {
    data class ImageReady(
        val skillId: String,
        val summary: String,
        val beforePreviewPath: String?,
        val afterPreviewPath: String?,
        val stagedOutputPath: String,
        val outputExtension: String = "jpg",
        val outputMimeType: String = "image/jpeg",
        val warnings: List<String> = emptyList(),
        val notices: List<SkillNotice> = emptyList(),
        val outputWidthPx: Int? = null,
        val outputHeightPx: Int? = null,
        val outputSizeKb: Double? = null,
        val targetMaxKb: Int? = null,
        val withinTargetBudget: Boolean? = null,
        val passportInfo: String? = null,
    ) : StudioDispatchOutcome

    data class SearchReady(
        val query: String,
        val mode: SearchMode,
        val hits: List<DocumentSearchHitOutput>,
        val truncated: Boolean,
        val summary: String,
        val warnings: List<String> = emptyList(),
        val notices: List<SkillNotice> = emptyList(),
    ) : StudioDispatchOutcome

    data class SummaryReady(
        val summaryText: String,
        val sourceRangeLabel: String,
        val usedMapReduce: Boolean,
        val warnings: List<String> = emptyList(),
        val notices: List<SkillNotice> = emptyList(),
    ) : StudioDispatchOutcome

    data class PatchProposed(
        val proposal: PatchProposal,
        val warnings: List<String> = emptyList(),
        val notices: List<SkillNotice> = emptyList(),
    ) : StudioDispatchOutcome

    data class RefusedOcrOnly(
        val reason: String,
        val suggestedText: String,
        val locationLabel: String = "",
        val notices: List<SkillNotice> = listOf(SkillNotice.OcrCopyOnly),
    ) : StudioDispatchOutcome

    data class ModelMissing(
        val message: String,
    ) : StudioDispatchOutcome

    data class Cancelled(
        val message: String = "Cancelled.",
    ) : StudioDispatchOutcome

    data class Failed(
        val message: String,
        val recoveryAction: StudioErrorRecovery = StudioErrorRecovery.RETRY,
        val warnings: List<String> = emptyList(),
        val notices: List<SkillNotice> = emptyList(),
    ) : StudioDispatchOutcome
}

data class StudioProgressUpdate(
    val statusLabel: String,
    val progress: Float? = null,
)

interface StudioSessionPort {
    fun startSessionFromUri(uriString: String, fileKind: SessionFileKind): StageResult
    fun listRestorableSessions(): List<SessionSnapshot>
    fun restoreSession(sessionId: String): SessionSnapshot?
    fun commitVersionFile(
        sessionId: String,
        sourcePath: String,
        label: String,
        extension: String?,
        mimeType: String?,
    ): VersionCommitResult
    fun undo(sessionId: String): SessionSnapshot?
    fun redo(sessionId: String): SessionSnapshot?
    fun getActiveVersionFilePath(sessionId: String): String?
    fun getThumbnailFilePath(sessionId: String, snapshot: SessionSnapshot): String?
    fun getPatchSessionFile(sessionId: String): File?
    fun getSuggestedSaveName(sessionId: String, format: StudioExportFormat): String?
    fun saveActiveVersionToUri(sessionId: String, destinationUri: String): SaveResult
    fun closeSession(sessionId: String)
    fun readImageDimensions(filePath: String): StudioImageDimensions?
}

interface StudioDocumentIngestPort {
    suspend fun ingest(
        sessionId: String,
        filePath: String,
        mimeType: String,
        fileName: String,
        password: String?,
        isCancelled: () -> Boolean,
        onProgress: (StudioProgressUpdate) -> Unit,
    ): DocumentIngestResult

    fun getAllParagraphs(sessionId: String): List<DocumentParagraph>
    fun closeDocumentStore(sessionId: String)
}

interface StudioSkillDispatchPort {
    suspend fun dispatch(
        activeFile: ActiveFileInfo,
        filePath: String,
        routing: RoutingResult.Dispatch,
        modelState: ModelState,
        isCancelled: () -> Boolean,
        onProgress: (StudioProgressUpdate) -> Unit,
    ): StudioDispatchOutcome
}

interface StudioExportPort {
    suspend fun export(
        sessionId: String,
        activeFile: ActiveFileInfo,
        destinationUri: String,
        format: StudioExportFormat,
        patchedParagraphs: List<DocumentParagraph>?,
        appliedPatchCount: Int,
        onProgress: (StudioProgressUpdate) -> Unit = {},
    ): SaveResult
}
