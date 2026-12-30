package io.github.premkumar4701.dailytool.ui.chat

import android.content.res.Configuration
import android.graphics.Bitmap
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.Scaffold
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.tooling.preview.Preview
import io.github.premkumar4701.dailytool.core.designsystem.component.ProgressCard
import io.github.premkumar4701.dailytool.core.designsystem.theme.DailyToolTheme
import io.github.premkumar4701.dailytool.core.modeldelivery.model.ModelState
import io.github.premkumar4701.dailytool.feature.studio.DiscardConfirmationMode
import io.github.premkumar4701.dailytool.feature.studio.StudioErrorRecovery
import io.github.premkumar4701.dailytool.feature.studio.StudioEvent
import io.github.premkumar4701.dailytool.feature.studio.StudioPhase
import io.github.premkumar4701.dailytool.feature.studio.StudioUiState
import io.github.premkumar4701.dailytool.feature.studio.TimelineItem
import io.github.premkumar4701.dailytool.ui.chat.components.AttachMenuBottomSheet
import io.github.premkumar4701.dailytool.ui.chat.components.ChatComposerBar
import io.github.premkumar4701.dailytool.ui.chat.components.ChatEmptyState
import io.github.premkumar4701.dailytool.ui.chat.components.ChatTopBar
import io.github.premkumar4701.dailytool.ui.chat.components.LargeFillConfirmationDialog
import io.github.premkumar4701.dailytool.ui.chat.components.NewChatDiscardDialog
import io.github.premkumar4701.dailytool.ui.chat.components.PasswordPromptDialog
import io.github.premkumar4701.dailytool.ui.chat.components.PinnedFileBar
import io.github.premkumar4701.dailytool.ui.chat.components.ReportReplyDialog
import io.github.premkumar4701.dailytool.ui.chat.components.ScrollToBottomButton
import io.github.premkumar4701.dailytool.ui.chat.components.TimelineItemRow
import io.github.premkumar4701.dailytool.ui.chat.model.ReportReason
import io.github.premkumar4701.dailytool.R
import androidx.compose.ui.res.stringResource

/**
 * Stateless chat-first screen for DailyTool.
 * All ephemeral UI state and Android side effects (clipboard, email, toasts, bitmap decoding)
 * are hoisted into [ChatRoute].
 */
@Composable
fun ChatScreen(
    uiState: StudioUiState,
    composerText: String,
    menuExpanded: Boolean,
    activeFileThumbnail: Bitmap?,
    isDarkTheme: Boolean,
    passwordInput: String,
    showReportDialog: Boolean,
    selectedReportReason: ReportReason,
    reportNote: String,
    onComposerTextChange: (String) -> Unit,
    onMenuExpandedChange: (Boolean) -> Unit,
    onToggleTheme: () -> Unit,
    onOpenSettings: () -> Unit,
    onSendClick: () -> Unit,
    onExampleClick: (String) -> Unit,
    onCopyReply: (String) -> Unit,
    onOpenReportDialog: (String) -> Unit,
    onDismissReportDialog: () -> Unit,
    onReportReasonSelected: (ReportReason) -> Unit,
    onReportNoteChange: (String) -> Unit,
    onCopyReport: () -> Unit,
    onSendReportEmail: () -> Unit,
    onPasswordInputChange: (String) -> Unit,
    onEvent: (StudioEvent) -> Unit,
    showScrollToBottom: Boolean = false,
    onScrollToBottomClick: () -> Unit = {},
    showAttachMenu: Boolean = false,
    onOpenAttachMenu: () -> Unit = { onEvent(StudioEvent.PickAnyFile) },
    onDismissAttachMenu: () -> Unit = {},
    imagePreviews: Map<String, Pair<Bitmap?, Bitmap?>> = emptyMap(),
    imageSliderFractions: Map<String, Float> = emptyMap(),
    onImageSliderChange: (cardId: String, fraction: Float) -> Unit = { _, _ -> },
    searchVisibleCounts: Map<String, Int> = emptyMap(),
    onSearchShowMore: (cardId: String) -> Unit = {},
    expandedExportMenuCardId: String? = null,
    onExportMenuExpandedChange: (cardId: String, expanded: Boolean) -> Unit = { _, _ -> },
    modifier: Modifier = Modifier,
    listState: LazyListState = rememberLazyListState(),
    debugOverflowItems: @Composable ((dismissMenu: () -> Unit) -> Unit)? = null,
) {
    val spacing = DailyToolTheme.spacing
    val processing = uiState.phase as? StudioPhase.Processing
    val chatting = uiState.phase as? StudioPhase.Chatting
    val pendingComposerFile = uiState.activeFile.takeIf { uiState.hasPendingAttachmentInComposer }
    val pinnedActiveFile = uiState.activeFile.takeIf { !uiState.hasPendingAttachmentInComposer }

    Scaffold(
        modifier = modifier
            .fillMaxSize()
            .imePadding(),
        topBar = {
            ChatTopBar(
                isDarkTheme = isDarkTheme,
                menuExpanded = menuExpanded,
                onToggleTheme = onToggleTheme,
                onMenuExpandedChange = onMenuExpandedChange,
                onNewChatClick = { onEvent(StudioEvent.CloseSession(forceDiscard = false)) },
                onSettingsClick = onOpenSettings,
                debugOverflowItems = debugOverflowItems,
            )
        },
        bottomBar = {
            ChatComposerBar(
                text = composerText,
                onTextChange = onComposerTextChange,
                activeFile = pendingComposerFile,
                activeFileThumbnail = activeFileThumbnail,
                isProcessing = processing != null,
                isGenerating = chatting != null,
                onAttachClick = onOpenAttachMenu,
                onRemoveAttachment = { onEvent(StudioEvent.RemovePendingAttachment) },
                onStopClick = { onEvent(StudioEvent.StopChat) },
                onSendClick = onSendClick,
            )
        },
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding),
        ) {
            if (pinnedActiveFile != null) {
                PinnedFileBar(
                    file = pinnedActiveFile,
                    thumbnail = activeFileThumbnail,
                    onRemove = { onEvent(StudioEvent.RemoveAttachment) },
                )
            }
            if (uiState.timeline.isEmpty() && processing == null) {
                ChatEmptyState(
                    onExampleClick = onExampleClick,
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxSize(),
                )
            } else {
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxSize(),
                ) {
                    LazyColumn(
                        state = listState,
                        modifier = Modifier.fillMaxSize(),
                        contentPadding = PaddingValues(
                            horizontal = spacing.lg,
                            vertical = spacing.md,
                        ),
                        verticalArrangement = Arrangement.spacedBy(spacing.md),
                    ) {
                        items(
                            items = uiState.timeline,
                            key = { it.id },
                        ) { item ->
                            val previewPair = imagePreviews[item.id]
                            TimelineItemRow(
                                item = item,
                                onEvent = onEvent,
                                onCopyText = onCopyReply,
                                onReportReply = onOpenReportDialog,
                                canUndo = uiState.canUndo,
                                canRedo = uiState.canRedo,
                                activeFileName = uiState.activeFile?.displayName,
                                imageBeforeBitmap = previewPair?.first,
                                imageAfterBitmap = previewPair?.second,
                                imageSliderFraction = imageSliderFractions[item.id] ?: 0.5f,
                                onImageSliderChange = { frac -> onImageSliderChange(item.id, frac) },
                                searchVisibleHits = searchVisibleCounts[item.id] ?: DEFAULT_SEARCH_VISIBLE_HITS,
                                onSearchShowMore = { onSearchShowMore(item.id) },
                                patchExportMenuExpanded = expandedExportMenuCardId == item.id,
                                onPatchExportMenuExpandedChange = { exp ->
                                    onExportMenuExpandedChange(item.id, exp)
                                },
                            )
                        }
                        if (processing != null) {
                            item(key = "active_progress_card") {
                                ProgressCard(
                                    title = processing.statusLabel,
                                    progress = processing.progress,
                                    cancellable = processing.cancellable,
                                    onCancel = { onEvent(StudioEvent.Cancel) },
                                )
                            }
                        }
                    }
                    androidx.compose.animation.AnimatedVisibility(
                        visible = showScrollToBottom,
                        enter = fadeIn() + scaleIn(),
                        exit = fadeOut() + scaleOut(),
                        modifier = Modifier
                            .align(Alignment.BottomEnd)
                            .padding(end = spacing.lg, bottom = spacing.md),
                    ) {
                        ScrollToBottomButton(onClick = onScrollToBottomClick)
                    }
                }
            }
        }
    }

    if (showAttachMenu) {
        AttachMenuBottomSheet(
            onPickPhotos = {
                onDismissAttachMenu()
                onEvent(StudioEvent.PickPhotos)
            },
            onPickCamera = {
                onDismissAttachMenu()
                onEvent(StudioEvent.PickCamera)
            },
            onPickFiles = {
                onDismissAttachMenu()
                onEvent(StudioEvent.PickDocuments)
            },
            onDismiss = onDismissAttachMenu,
        )
    }

    if (uiState.pendingDiscardConfirmation || uiState.pendingNewChatConfirmation != null) {
        val isReplacingFile = uiState.pendingNewChatConfirmation != null
        val isRemovingFile = !isReplacingFile && uiState.pendingDiscardMode == DiscardConfirmationMode.REMOVE_FILE
        NewChatDiscardDialog(
            title = when {
                isReplacingFile -> stringResource(R.string.dialog_replace_file_title)
                isRemovingFile -> stringResource(R.string.dialog_remove_file_title)
                else -> stringResource(R.string.dialog_new_chat_title)
            },
            body = when {
                isReplacingFile -> stringResource(R.string.dialog_replace_file_body)
                isRemovingFile -> stringResource(R.string.dialog_remove_file_body)
                else -> stringResource(R.string.dialog_new_chat_body)
            },
            confirmLabel = when {
                isReplacingFile -> stringResource(R.string.dialog_replace_file_confirm)
                isRemovingFile -> stringResource(R.string.dialog_remove_file_confirm)
                else -> stringResource(R.string.dialog_new_chat_confirm)
            },
            onConfirm = {
                if (isReplacingFile) {
                    onEvent(StudioEvent.ConfirmReplaceFile)
                } else {
                    onEvent(StudioEvent.CloseSession(forceDiscard = true))
                }
            },
            onDismiss = {
                if (isReplacingFile) {
                    onEvent(StudioEvent.DismissReplaceFile)
                } else {
                    onEvent(StudioEvent.DismissDiscardConfirmation)
                }
            },
        )
    }

    val passwordPrompt = uiState.pendingPasswordPrompt
    if (passwordPrompt != null) {
        PasswordPromptDialog(
            fileName = passwordPrompt.fileName,
            isWrongPassword = passwordPrompt.isWrongPassword,
            password = passwordInput,
            onPasswordChange = onPasswordInputChange,
            onSubmit = { onEvent(StudioEvent.EnterPassword(passwordInput)) },
            onDismiss = { onEvent(StudioEvent.DismissPasswordPrompt) },
        )
    }

    val largeFill = uiState.pendingLargeFillConfirmation
    if (largeFill != null) {
        LargeFillConfirmationDialog(
            areaSummary = largeFill.areaSummary,
            onConfirm = { onEvent(StudioEvent.ConfirmLargeFill) },
            onDismiss = { onEvent(StudioEvent.DismissLargeFillConfirmation) },
        )
    }

    if (showReportDialog) {
        ReportReplyDialog(
            selectedReason = selectedReportReason,
            note = reportNote,
            onReasonSelected = onReportReasonSelected,
            onNoteChange = onReportNoteChange,
            onCopyReport = onCopyReport,
            onSendEmail = onSendReportEmail,
            onDismiss = onDismissReportDialog,
        )
    }
}

private const val DEFAULT_SEARCH_VISIBLE_HITS = 3

@Preview(name = "ChatScreen Empty - Light", showBackground = true)
@Preview(name = "ChatScreen Empty - Dark", uiMode = Configuration.UI_MODE_NIGHT_YES, showBackground = true)
@Composable
private fun ChatScreenEmptyPreview() {
    DailyToolTheme {
        ChatScreen(
            uiState = StudioUiState(),
            composerText = "",
            menuExpanded = false,
            activeFileThumbnail = null,
            isDarkTheme = false,
            passwordInput = "",
            showReportDialog = false,
            selectedReportReason = ReportReason.INACCURATE,
            reportNote = "",
            onComposerTextChange = {},
            onMenuExpandedChange = {},
            onToggleTheme = {},
            onOpenSettings = {},
            onSendClick = {},
            onExampleClick = {},
            onCopyReply = {},
            onOpenReportDialog = {},
            onDismissReportDialog = {},
            onReportReasonSelected = {},
            onReportNoteChange = {},
            onCopyReport = {},
            onSendReportEmail = {},
            onPasswordInputChange = {},
            onEvent = {},
            showScrollToBottom = true,
            onScrollToBottomClick = {},
        )
    }
}

@Preview(name = "ChatScreen Conversation - Light", showBackground = true)
@Preview(name = "ChatScreen Conversation - Dark", uiMode = Configuration.UI_MODE_NIGHT_YES, showBackground = true)
@Composable
private fun ChatScreenConversationPreview() {
    DailyToolTheme {
        ChatScreen(
            uiState = StudioUiState(
                timeline = listOf(
                    TimelineItem.UserMessage("u1", "What is the capital of Japan?"),
                    TimelineItem.AssistantMessage(
                        id = "a1",
                        text = "The capital of Japan is Tokyo.",
                        isChatReply = true,
                    ),
                    TimelineItem.UserMessage("u2", "what's the weather"),
                    TimelineItem.AssistantMessage(
                        id = "a2",
                        text = "I run fully offline with no internet access, so I can't check live information.",
                    ),
                    TimelineItem.ModelSetupCard(
                        id = "m1",
                        modelState = ModelState.NotInstalled,
                        message = "General chat needs the offline AI model.",
                    ),
                    TimelineItem.ErrorCard(
                        id = "e1",
                        message = "Could not finish.",
                        recoveryAction = StudioErrorRecovery.RETRY,
                        canRetry = true,
                    ),
                ),
            ),
            composerText = "Ask a follow-up",
            menuExpanded = false,
            activeFileThumbnail = null,
            isDarkTheme = false,
            passwordInput = "",
            showReportDialog = false,
            selectedReportReason = ReportReason.INACCURATE,
            reportNote = "",
            onComposerTextChange = {},
            onMenuExpandedChange = {},
            onToggleTheme = {},
            onOpenSettings = {},
            onSendClick = {},
            onExampleClick = {},
            onCopyReply = {},
            onOpenReportDialog = {},
            onDismissReportDialog = {},
            onReportReasonSelected = {},
            onReportNoteChange = {},
            onCopyReport = {},
            onSendReportEmail = {},
            onPasswordInputChange = {},
            onEvent = {},
            showScrollToBottom = true,
            onScrollToBottomClick = {},
        )
    }
}
