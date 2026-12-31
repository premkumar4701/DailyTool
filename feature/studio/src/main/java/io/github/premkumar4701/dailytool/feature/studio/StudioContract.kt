package io.github.premkumar4701.dailytool.feature.studio

import io.github.premkumar4701.dailytool.core.modeldelivery.model.ModelState
import io.github.premkumar4701.dailytool.core.storage.session.SessionFileKind
import io.github.premkumar4701.dailytool.domain.skills.PatchProposal
import io.github.premkumar4701.dailytool.domain.skills.executors.DocumentSearchHitOutput
import io.github.premkumar4701.dailytool.domain.skills.registry.dispatch.SkillNotice
import io.github.premkumar4701.dailytool.domain.skills.registry.model.SearchMode
import io.github.premkumar4701.dailytool.domain.skills.registry.router.RoutingResult

/**
 * Supported MIME types for the single SAF attachment picker and external share/view intents.
 */
val STUDIO_DOCUMENT_MIME_TYPES: List<String> = listOf(
    "application/pdf",
    "application/vnd.openxmlformats-officedocument.wordprocessingml.document",
    "text/plain",
    "text/markdown",
)

val STUDIO_SUPPORTED_MIME_TYPES: List<String> = listOf("image/*") + STUDIO_DOCUMENT_MIME_TYPES

private val IMAGE_EXTENSIONS = setOf("jpg", "jpeg", "png", "webp", "heic", "heif", "bmp", "gif")
private val DOCUMENT_EXTENSIONS = setOf("pdf", "docx", "txt", "md", "markdown")

/**
 * Detects whether an attached file is a photo or document strictly from its MIME type
 * (falling back to filename extension when the provider reports a generic MIME type).
 */
fun resolveSessionFileKind(
    mimeType: String?,
    displayNameOrUri: String? = null,
): SessionFileKind? {
    val normalizedMime = mimeType?.trim()?.lowercase()?.substringBefore(';')
    if (!normalizedMime.isNullOrEmpty()) {
        when {
            normalizedMime.startsWith("image/") -> return SessionFileKind.IMAGE
            normalizedMime == "application/pdf" ||
                normalizedMime == "application/vnd.openxmlformats-officedocument.wordprocessingml.document" ||
                normalizedMime == "text/plain" ||
                normalizedMime == "text/markdown" ||
                normalizedMime == "text/x-markdown" -> return SessionFileKind.DOCUMENT
        }
    }
    val ext = displayNameOrUri
        ?.substringAfterLast('/')
        ?.substringBefore('?')
        ?.substringAfterLast('.', "")
        ?.lowercase()
        .orEmpty()
    return when {
        ext in IMAGE_EXTENSIONS -> SessionFileKind.IMAGE
        ext in DOCUMENT_EXTENSIONS -> SessionFileKind.DOCUMENT
        else -> null
    }
}

data class ActiveFileInfo(
    val sessionId: String,
    val displayName: String,
    val fileKind: SessionFileKind,
    val mimeType: String,
    val sizeBytes: Long,
    val activeVersionLabel: String,
    val activeVersionCount: Int,
    val thumbnailPath: String? = null,
    val unitCount: Int? = null,
    val unitLabel: String? = null,
    val containsOcrText: Boolean = false,
    val imageWidthPx: Int? = null,
    val imageHeightPx: Int? = null,
)

data class PendingFileReplacement(
    val uriString: String,
    val fileKind: SessionFileKind,
    val displayName: String? = null,
    val mimeType: String? = null,
)

enum class StudioExportFormat(val extension: String, val mimeType: String) {
    IMAGE_ACTIVE("jpg", "image/jpeg"),
    DOCUMENT_TXT("txt", "text/plain"),
    DOCUMENT_MARKDOWN("md", "text/markdown"),
    DOCUMENT_PDF("pdf", "application/pdf"),
}

data class ClarificationChip(
    val id: String,
    val label: String,
    val commandText: String,
    val forceChat: Boolean = false,
)

sealed interface PendingResultPreview {
    data class Image(
        val skillId: String,
        val summary: String,
        val beforePreviewPath: String?,
        val afterPreviewPath: String?,
        val stagedOutputPath: String,
        val outputExtension: String,
        val outputMimeType: String,
        val warnings: List<String> = emptyList(),
        val notices: List<SkillNotice> = emptyList(),
    ) : PendingResultPreview

    data class Patch(
        val proposal: PatchProposal,
        val warnings: List<String> = emptyList(),
        val notices: List<SkillNotice> = emptyList(),
    ) : PendingResultPreview
}

data class PasswordPromptState(
    val fileName: String,
    val isWrongPassword: Boolean,
    val message: String,
)

data class LargeFillConfirmationState(
    val commandText: String,
    val routing: RoutingResult.Dispatch,
    val boxWidthPx: Int,
    val boxHeightPx: Int,
    val imageWidthPx: Int,
    val imageHeightPx: Int,
    val areaSummary: String,
)

enum class StudioErrorRecovery {
    RETRY,
    OPEN_SETUP,
    PICK_ANOTHER_FILE,
    ENTER_PASSWORD,
    ADJUST_COMMAND,
    NONE,
}

sealed interface StudioPhase {
    data object NoFile : StudioPhase

    data class Staging(
        val fileKind: SessionFileKind,
        val displayName: String? = null,
    ) : StudioPhase

    data class Ready(
        val fileInfo: ActiveFileInfo,
    ) : StudioPhase

    data class Processing(
        val fileInfo: ActiveFileInfo,
        val skillId: String,
        val statusLabel: String,
        val progress: Float? = null,
        val cancellable: Boolean = true,
    ) : StudioPhase

    data class Chatting(
        val messageId: String,
        val loadingModel: Boolean = false,
    ) : StudioPhase

    data class HasResult(
        val fileInfo: ActiveFileInfo,
        val preview: PendingResultPreview,
    ) : StudioPhase

    data class Error(
        val fileInfo: ActiveFileInfo?,
        val message: String,
        val recoveryAction: StudioErrorRecovery,
        val retryEvent: StudioEvent? = null,
    ) : StudioPhase
}

sealed interface TimelineItem {
    val id: String

    data class UserMessage(
        override val id: String,
        val text: String,
        val attachmentName: String? = null,
        val attachmentKind: SessionFileKind? = null,
        val attachmentSizeBytes: Long? = null,
    ) : TimelineItem

    data class AssistantMessage(
        override val id: String,
        val text: String,
        val notices: List<SkillNotice> = emptyList(),
        val isChatReply: Boolean = false,
        val isStreaming: Boolean = false,
        val isLoadingModel: Boolean = false,
        val canContinue: Boolean = false,
        val contextShifted: Boolean = false,
        val isContextFull: Boolean = false,
        val prefillMs: Long? = null,
        val firstTokenMs: Long? = null,
        val tokensPerSecond: Float? = null,
        val generatedTokens: Int? = null,
        val tamilAccuracyNotice: Boolean = false,
    ) : TimelineItem

    data class AttachRequiredCard(
        override val id: String,
        val message: String,
        val pendingCommand: String? = null,
    ) : TimelineItem

    data class ModelSetupCard(
        override val id: String,
        val modelState: ModelState,
        val message: String,
        val canImport: Boolean = true,
    ) : TimelineItem

    data class ImageResultCard(
        override val id: String,
        val skillId: String,
        val summary: String,
        val beforePreviewPath: String?,
        val afterPreviewPath: String?,
        val stagedOutputPath: String? = null,
        val outputExtension: String = "jpg",
        val outputMimeType: String = "image/jpeg",
        val outputWidthPx: Int? = null,
        val outputHeightPx: Int? = null,
        val outputSizeKb: Double? = null,
        val targetMaxKb: Int? = null,
        val withinTargetBudget: Boolean? = null,
        val passportInfo: String? = null,
        val refinementChips: List<ClarificationChip> = emptyList(),
        val warnings: List<String> = emptyList(),
        val notices: List<SkillNotice> = emptyList(),
        val accepted: Boolean = false,
        val rejected: Boolean = false,
    ) : TimelineItem

    data class SearchResultCard(
        override val id: String,
        val query: String,
        val mode: SearchMode,
        val hits: List<DocumentSearchHitOutput>,
        val truncated: Boolean,
        val warnings: List<String> = emptyList(),
        val notices: List<SkillNotice> = emptyList(),
    ) : TimelineItem

    data class SummaryResultCard(
        override val id: String,
        val summaryText: String,
        val sourceRangeLabel: String,
        val usedMapReduce: Boolean,
        val refinementChips: List<ClarificationChip> = emptyList(),
        val warnings: List<String> = emptyList(),
        val notices: List<SkillNotice> = emptyList(),
    ) : TimelineItem

    data class PatchProposalCard(
        override val id: String,
        val proposal: PatchProposal,
        val warnings: List<String> = emptyList(),
        val notices: List<SkillNotice> = emptyList(),
        val accepted: Boolean = false,
        val rejected: Boolean = false,
    ) : TimelineItem

    data class OcrCopyOnlyCard(
        override val id: String,
        val locationLabel: String,
        val reason: String,
        val suggestedText: String,
        val notices: List<SkillNotice> = listOf(SkillNotice.OcrCopyOnly),
    ) : TimelineItem

    data class ClarificationCard(
        override val id: String,
        val question: String,
        val chips: List<ClarificationChip>,
        val selectedChipId: String? = null,
        val answered: Boolean = false,
    ) : TimelineItem

    data class UnsupportedCard(
        override val id: String,
        val query: String,
        val reason: String,
        val alternatives: List<ClarificationChip> = emptyList(),
    ) : TimelineItem

    data class ErrorCard(
        override val id: String,
        val message: String,
        val recoveryAction: StudioErrorRecovery,
        val canRetry: Boolean = false,
        val alternativeChips: List<ClarificationChip> = emptyList(),
        val retryEvent: StudioEvent? = null,
    ) : TimelineItem
}

data class StudioUiState(
    val phase: StudioPhase = StudioPhase.NoFile,
    val timeline: List<TimelineItem> = emptyList(),
    val activeFile: ActiveFileInfo? = null,
    val hasPendingAttachmentInComposer: Boolean = false,
    val modelState: ModelState = ModelState.NotInstalled,
    val canUndo: Boolean = false,
    val canRedo: Boolean = false,
    val hasUnsavedEdits: Boolean = false,
    val pendingDiscardConfirmation: Boolean = false,
    val pendingDiscardMode: DiscardConfirmationMode = DiscardConfirmationMode.NEW_CHAT,
    val pendingNewChatConfirmation: PendingFileReplacement? = null,
    val pendingPasswordPrompt: PasswordPromptState? = null,
    val pendingLargeFillConfirmation: LargeFillConfirmationState? = null,
    val pendingModelSetupPrompt: Boolean = false,
    val replyLanguage: String? = null,
    val hasShownTamilNotice: Boolean = false,
)

sealed interface StudioEvent {
    data object PickAnyFile : StudioEvent

    data object PickPhotos : StudioEvent

    data object PickCamera : StudioEvent

    data object PickDocuments : StudioEvent

    data class PickFile(val fileKind: SessionFileKind) : StudioEvent

    data class FileSelected(
        val uriString: String,
        val fileKind: SessionFileKind? = null,
        val displayName: String? = null,
        val mimeType: String? = null,
        val fromExternalIntent: Boolean = false,
    ) : StudioEvent

    data object ConfirmReplaceFile : StudioEvent

    data object DismissReplaceFile : StudioEvent

    data object RemovePendingAttachment : StudioEvent

    data object RemoveAttachment : StudioEvent

    data class SendCommand(val text: String) : StudioEvent

    data class AskAiDirect(val text: String) : StudioEvent

    data object StopChat : StudioEvent

    data class ContinueChat(val messageId: String) : StudioEvent

    data class TapChip(
        val chip: ClarificationChip,
        val cardId: String? = null,
    ) : StudioEvent

    data object Accept : StudioEvent

    /** Accept/apply a specific result card (works after Undo or when another card was shown). */
    data class AcceptCard(val cardId: String) : StudioEvent

    data class RejectPatch(val cardId: String) : StudioEvent

    data class SaveImageCopy(
        val stagedOutputPath: String,
        val suggestedName: String,
        val mimeType: String,
    ) : StudioEvent

    data class ShareImage(
        val stagedOutputPath: String,
        val mimeType: String,
        val displayName: String,
    ) : StudioEvent

    data class ShareText(
        val text: String,
        val subject: String,
    ) : StudioEvent

    data class ExportSummary(
        val text: String,
        val suggestedName: String,
        val format: StudioExportFormat,
    ) : StudioEvent

    data object Undo : StudioEvent

    data object Redo : StudioEvent

    data class Export(val format: StudioExportFormat? = null) : StudioEvent

    data class ExportDestinationSelected(
        val destinationUri: String,
        val format: StudioExportFormat,
    ) : StudioEvent

    data object Cancel : StudioEvent

    data class CloseSession(val forceDiscard: Boolean = false) : StudioEvent

    data object DismissDiscardConfirmation : StudioEvent

    data class EnterPassword(val password: String) : StudioEvent

    data object DismissPasswordPrompt : StudioEvent

    data object ConfirmLargeFill : StudioEvent

    data object DismissLargeFillConfirmation : StudioEvent

    data object DismissModelSetupPrompt : StudioEvent

    data object OpenModelSetup : StudioEvent

    data object ImportModel : StudioEvent

    data object RetryModelDownload : StudioEvent

    data object Retry : StudioEvent

    data object RestoreLastSession : StudioEvent
}

sealed interface StudioEffect {
    data object OpenAttachMenu : StudioEffect

    data object OpenPhotoPicker : StudioEffect

    data object OpenCamera : StudioEffect

    data class OpenFilePicker(
        val fileKind: SessionFileKind? = null,
        val mimeTypes: List<String> = STUDIO_SUPPORTED_MIME_TYPES,
    ) : StudioEffect

    data class OpenSaveAs(
        val suggestedFileName: String,
        val mimeType: String,
        val format: StudioExportFormat,
    ) : StudioEffect

    data class OpenSaveFile(
        val sourcePath: String,
        val suggestedFileName: String,
        val mimeType: String,
    ) : StudioEffect

    data class OpenSaveSummary(
        val text: String,
        val suggestedFileName: String,
        val mimeType: String,
    ) : StudioEffect

    data class ShareFile(
        val filePath: String,
        val mimeType: String,
        val displayName: String,
    ) : StudioEffect

    data class ShareText(
        val text: String,
        val subject: String,
    ) : StudioEffect

    data class ShowMessage(val message: String) : StudioEffect

    data class RequestPassword(
        val fileName: String,
        val isWrongPassword: Boolean,
    ) : StudioEffect

    data class RequestLargeFillConfirmation(
        val areaSummary: String,
    ) : StudioEffect

    data object NavigateToSetup : StudioEffect

    data object OpenModelImporter : StudioEffect

    data object TriggerModelDownload : StudioEffect
}
