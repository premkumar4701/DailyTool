package io.github.premkumar4701.dailytool.feature.studio

import io.github.premkumar4701.dailytool.core.modeldelivery.model.ModelState
import io.github.premkumar4701.dailytool.core.storage.session.SessionFileKind
import io.github.premkumar4701.dailytool.domain.skills.PatchProposal
import io.github.premkumar4701.dailytool.domain.skills.executors.DocumentSearchHitOutput
import io.github.premkumar4701.dailytool.domain.skills.registry.dispatch.SkillNotice
import io.github.premkumar4701.dailytool.domain.skills.registry.model.SearchMode
import io.github.premkumar4701.dailytool.domain.skills.registry.router.RoutingResult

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
    ) : TimelineItem

    data class AssistantMessage(
        override val id: String,
        val text: String,
        val notices: List<SkillNotice> = emptyList(),
    ) : TimelineItem

    data class ImageResultCard(
        override val id: String,
        val skillId: String,
        val summary: String,
        val beforePreviewPath: String?,
        val afterPreviewPath: String?,
        val warnings: List<String> = emptyList(),
        val notices: List<SkillNotice> = emptyList(),
        val accepted: Boolean = false,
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
        val warnings: List<String> = emptyList(),
        val notices: List<SkillNotice> = emptyList(),
    ) : TimelineItem

    data class PatchProposalCard(
        override val id: String,
        val proposal: PatchProposal,
        val warnings: List<String> = emptyList(),
        val notices: List<SkillNotice> = emptyList(),
        val accepted: Boolean = false,
    ) : TimelineItem

    data class ClarificationCard(
        override val id: String,
        val question: String,
        val chips: List<ClarificationChip>,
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
    ) : TimelineItem
}

data class StudioUiState(
    val phase: StudioPhase = StudioPhase.NoFile,
    val timeline: List<TimelineItem> = emptyList(),
    val activeFile: ActiveFileInfo? = null,
    val modelState: ModelState = ModelState.NotInstalled,
    val canUndo: Boolean = false,
    val canRedo: Boolean = false,
    val hasUnsavedEdits: Boolean = false,
    val pendingDiscardConfirmation: Boolean = false,
    val pendingPasswordPrompt: PasswordPromptState? = null,
    val pendingLargeFillConfirmation: LargeFillConfirmationState? = null,
    val pendingModelSetupPrompt: Boolean = false,
)

sealed interface StudioEvent {
    data class PickFile(val fileKind: SessionFileKind) : StudioEvent

    data class FileSelected(
        val uriString: String,
        val fileKind: SessionFileKind,
        val displayName: String? = null,
    ) : StudioEvent

    data class SendCommand(val text: String) : StudioEvent

    data class TapChip(val chip: ClarificationChip) : StudioEvent

    data object Accept : StudioEvent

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

    data object Retry : StudioEvent

    data object RestoreLastSession : StudioEvent
}

sealed interface StudioEffect {
    data class OpenFilePicker(val fileKind: SessionFileKind) : StudioEffect

    data class OpenSaveAs(
        val suggestedFileName: String,
        val mimeType: String,
        val format: StudioExportFormat,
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
}
