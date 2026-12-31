package io.github.premkumar4701.dailytool.ui.chat.components

import android.content.res.Configuration
import android.graphics.Bitmap
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import io.github.premkumar4701.dailytool.R
import io.github.premkumar4701.dailytool.core.designsystem.component.ActionChipItem
import io.github.premkumar4701.dailytool.core.designsystem.component.ActionChipRow
import io.github.premkumar4701.dailytool.core.designsystem.component.NoticeBanner
import io.github.premkumar4701.dailytool.core.designsystem.component.ResultCardShell
import io.github.premkumar4701.dailytool.core.designsystem.component.WarningBanner
import io.github.premkumar4701.dailytool.core.designsystem.theme.DailyToolTheme
import io.github.premkumar4701.dailytool.core.modeldelivery.model.ModelState
import io.github.premkumar4701.dailytool.core.storage.session.SessionFileKind
import io.github.premkumar4701.dailytool.domain.skills.registry.dispatch.SkillNotice
import io.github.premkumar4701.dailytool.feature.studio.ClarificationChip
import io.github.premkumar4701.dailytool.feature.studio.StudioErrorRecovery
import io.github.premkumar4701.dailytool.feature.studio.StudioEvent
import io.github.premkumar4701.dailytool.feature.studio.StudioExportFormat
import io.github.premkumar4701.dailytool.feature.studio.TimelineItem
import io.github.premkumar4701.dailytool.ui.chat.markdown.MarkdownText

@Composable
fun TimelineItemRow(
    item: TimelineItem,
    onEvent: (StudioEvent) -> Unit,
    onCopyText: (String) -> Unit,
    onReportReply: (String) -> Unit,
    canUndo: Boolean = false,
    canRedo: Boolean = false,
    activeFileName: String? = null,
    imageBeforeBitmap: Bitmap? = null,
    imageAfterBitmap: Bitmap? = null,
    imageSliderFraction: Float = 0.5f,
    onImageSliderChange: (Float) -> Unit = {},
    searchVisibleHits: Int = 3,
    onSearchShowMore: () -> Unit = {},
    patchExportMenuExpanded: Boolean = false,
    onPatchExportMenuExpandedChange: (Boolean) -> Unit = {},
    modifier: Modifier = Modifier,
) {
    val spacing = DailyToolTheme.spacing
    when (item) {
        is TimelineItem.UserMessage -> Row(
            modifier = modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.End,
        ) {
            Surface(
                shape = RoundedCornerShape(
                    topStart = 18.dp,
                    topEnd = 18.dp,
                    bottomStart = 18.dp,
                    bottomEnd = 4.dp,
                ),
                color = MaterialTheme.colorScheme.primaryContainer,
                contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
                modifier = Modifier.widthIn(max = 300.dp),
            ) {
                Column(
                    modifier = Modifier.padding(horizontal = spacing.lg, vertical = spacing.md),
                    verticalArrangement = Arrangement.spacedBy(spacing.xs),
                ) {
                    if (item.attachmentName != null) {
                        val kindLabel = stringResource(
                            if (item.attachmentKind == SessionFileKind.IMAGE) {
                                R.string.chat_attachment_photo
                            } else {
                                R.string.chat_attachment_document
                            }
                        )
                        val sizePart = item.attachmentSizeBytes?.let { " • ${formatFileSize(it)}" }.orEmpty()
                        Text(
                            text = "$kindLabel: ${item.attachmentName}$sizePart",
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onPrimaryContainer,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    if (item.text.isNotEmpty()) {
                        Text(
                            text = item.text,
                            style = MaterialTheme.typography.bodyLarge,
                        )
                    }
                }
            }
        }

        is TimelineItem.AssistantMessage -> Column(
            modifier = modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(spacing.xs),
        ) {
            if (item.isLoadingModel) {
                Column(verticalArrangement = Arrangement.spacedBy(spacing.xs)) {
                    Text(
                        text = stringResource(R.string.chat_loading_model),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                }
            }
            if (item.text.isNotEmpty() || !item.isLoadingModel) {
                MarkdownText(
                    markdown = item.text,
                    style = MaterialTheme.typography.bodyLarge,
                    color = MaterialTheme.colorScheme.onBackground,
                )
            }
            if (item.tamilAccuracyNotice) {
                NoticeBanner(message = stringResource(R.string.chat_tamil_accuracy_note))
            }
            if (item.contextShifted) {
                NoticeBanner(message = stringResource(R.string.chat_context_shifted))
            }
            if (item.isContextFull) {
                WarningBanner(message = stringResource(R.string.chat_context_full))
            }
            SkillNoticeBanners(item.notices)
            if (item.isChatReply && !item.isStreaming && item.text.isNotEmpty()) {
                Text(
                    text = stringResource(R.string.chat_ai_mistakes_note),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(spacing.xs),
                ) {
                    TextButton(
                        onClick = { onCopyText(item.text) },
                        modifier = Modifier.heightIn(min = spacing.minTouchTarget),
                    ) {
                        Icon(
                            painter = painterResource(R.drawable.ic_chat_copy),
                            contentDescription = null,
                            modifier = Modifier
                                .padding(end = spacing.xs)
                                .size(16.dp),
                        )
                        Text(text = stringResource(R.string.chat_copy_label))
                    }
                    TextButton(
                        onClick = { onReportReply(item.text) },
                        modifier = Modifier.heightIn(min = spacing.minTouchTarget),
                    ) {
                        Icon(
                            painter = painterResource(R.drawable.ic_chat_flag),
                            contentDescription = null,
                            modifier = Modifier
                                .padding(end = spacing.xs)
                                .size(16.dp),
                        )
                        Text(text = stringResource(R.string.chat_report_action))
                    }
                    if (item.canContinue) {
                        OutlinedButton(
                            onClick = { onEvent(StudioEvent.ContinueChat(item.id)) },
                            modifier = Modifier.heightIn(min = spacing.minTouchTarget),
                        ) {
                            Text(text = stringResource(R.string.chat_continue_label))
                        }
                    }
                }
            }
        }

        is TimelineItem.AttachRequiredCard -> ResultCardShell(
            modifier = modifier,
            title = stringResource(R.string.chat_card_attach_title),
            actions = {
                Button(
                    onClick = { onEvent(StudioEvent.PickAnyFile) },
                    modifier = Modifier.heightIn(min = spacing.minTouchTarget),
                ) {
                    Text(text = stringResource(R.string.chat_attach_button))
                }
            },
        ) {
            Text(
                text = item.message,
                style = MaterialTheme.typography.bodyMedium,
            )
        }

        is TimelineItem.ModelSetupCard -> {
            val state = item.modelState
            val progressFraction = when (state) {
                is ModelState.Downloading -> state.progress.coerceIn(0f, 1f)
                is ModelState.Importing -> state.progress.coerceIn(0f, 1f)
                else -> null
            }
            val showProgress = state is ModelState.Downloading ||
                state is ModelState.Importing ||
                state is ModelState.Verifying
            ResultCardShell(
                modifier = modifier,
                title = stringResource(R.string.chat_card_model_setup_title),
                actions = {
                    if (state is ModelState.Error) {
                        OutlinedButton(
                            onClick = { onEvent(StudioEvent.RetryModelDownload) },
                            modifier = Modifier
                                .padding(end = spacing.sm)
                                .heightIn(min = spacing.minTouchTarget),
                        ) {
                            Text(text = stringResource(R.string.chat_download_retry))
                        }
                    }
                    if (item.canImport && state !is ModelState.Ready) {
                        Button(
                            onClick = { onEvent(StudioEvent.ImportModel) },
                            modifier = Modifier.heightIn(min = spacing.minTouchTarget),
                        ) {
                            Text(text = stringResource(R.string.chat_import_model))
                        }
                    }
                },
            ) {
                Text(
                    text = item.message,
                    style = MaterialTheme.typography.bodyMedium,
                )
                if (showProgress) {
                    if (progressFraction != null) {
                        LinearProgressIndicator(
                            progress = { progressFraction },
                            modifier = Modifier.fillMaxWidth(),
                        )
                    } else {
                        LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                    }
                }
            }
        }

        is TimelineItem.ImageResultCard -> {
            val baseName = activeFileName?.substringBeforeLast('.')?.ifBlank { "photo" } ?: "photo"
            val suggestedName = "${baseName}_edited.${item.outputExtension}"
            ImageResultCard(
                item = item,
                beforeBitmap = imageBeforeBitmap,
                afterBitmap = imageAfterBitmap,
                splitFraction = imageSliderFraction,
                canUndo = canUndo,
                onSplitFractionChange = onImageSliderChange,
                onToggleSlider = {
                    val toggled = if (imageSliderFraction > 0.5f) 0f else 1f
                    onImageSliderChange(toggled)
                },
                onApplyClick = { onEvent(StudioEvent.AcceptCard(item.id)) },
                onSaveClick = {
                    val path = item.stagedOutputPath ?: return@ImageResultCard
                    onEvent(StudioEvent.SaveImageCopy(path, suggestedName, item.outputMimeType))
                },
                onShareClick = {
                    val path = item.stagedOutputPath ?: return@ImageResultCard
                    onEvent(StudioEvent.ShareImage(path, item.outputMimeType, suggestedName))
                },
                onUndoClick = { onEvent(StudioEvent.Undo) },
                onChipClick = { chip -> onEvent(StudioEvent.TapChip(chip)) },
                noticeRenderer = { SkillNoticeBanners(it) },
                modifier = modifier,
            )
        }

        is TimelineItem.SearchResultCard -> SearchResultCard(
            item = item,
            visibleCount = searchVisibleHits,
            onShowMoreClick = onSearchShowMore,
            onCopyHit = onCopyText,
            noticeRenderer = { SkillNoticeBanners(it) },
            modifier = modifier,
        )

        is TimelineItem.SummaryResultCard -> {
            val baseName = activeFileName?.substringBeforeLast('.')?.ifBlank { "document" } ?: "document"
            val summaryFileName = "${baseName}_summary.md"
            val range = item.sourceRangeLabel.ifBlank { "document" }
            val subject = stringResource(R.string.card_summary_share_subject, range)
            SummaryResultCard(
                item = item,
                onCopyClick = { onCopyText(item.summaryText) },
                onShareClick = { onEvent(StudioEvent.ShareText(item.summaryText, subject)) },
                onExportClick = {
                    onEvent(
                        StudioEvent.ExportSummary(
                            text = item.summaryText,
                            suggestedName = summaryFileName,
                            format = StudioExportFormat.DOCUMENT_MARKDOWN,
                        )
                    )
                },
                onChipClick = { chip -> onEvent(StudioEvent.TapChip(chip)) },
                noticeRenderer = { SkillNoticeBanners(it) },
                modifier = modifier,
            )
        }

        is TimelineItem.PatchProposalCard -> PatchProposalCard(
            item = item,
            canUndo = canUndo,
            canRedo = canRedo,
            exportMenuExpanded = patchExportMenuExpanded,
            onExportMenuExpandedChange = onPatchExportMenuExpandedChange,
            onAcceptClick = { onEvent(StudioEvent.AcceptCard(item.id)) },
            onRejectClick = { onEvent(StudioEvent.RejectPatch(item.id)) },
            onUndoClick = { onEvent(StudioEvent.Undo) },
            onRedoClick = { onEvent(StudioEvent.Redo) },
            onExportFormat = { fmt -> onEvent(StudioEvent.Export(fmt)) },
            noticeRenderer = { SkillNoticeBanners(it) },
            modifier = modifier,
        )

        is TimelineItem.OcrCopyOnlyCard -> OcrCopyOnlyCard(
            item = item,
            onCopyClick = { onCopyText(item.suggestedText.ifBlank { item.reason }) },
            modifier = modifier,
        )

        is TimelineItem.ClarificationCard -> ResultCardShell(
            modifier = modifier,
            title = if (item.answered) {
                "${stringResource(R.string.chat_card_clarification_title)} • ${stringResource(R.string.chat_clarification_answered)}"
            } else {
                stringResource(R.string.chat_card_clarification_title)
            },
        ) {
            Text(text = item.question, style = MaterialTheme.typography.bodyMedium)
            ActionChipRow(
                chips = item.chips.toActionChipItems(
                    enabled = !item.answered,
                    selectedChipId = item.selectedChipId,
                ),
                onChipClick = { chip ->
                    if (!item.answered) {
                        item.chips.firstOrNull { it.id == chip.id }?.let {
                            onEvent(StudioEvent.TapChip(it, cardId = item.id))
                        }
                    }
                },
            )
        }

        is TimelineItem.UnsupportedCard -> ResultCardShell(
            modifier = modifier,
            title = stringResource(R.string.chat_card_unsupported_title),
        ) {
            Text(text = item.reason, style = MaterialTheme.typography.bodyMedium)
            if (item.alternatives.isNotEmpty()) {
                ActionChipRow(
                    chips = item.alternatives.toActionChipItems(),
                    onChipClick = { chip ->
                        item.alternatives.firstOrNull { it.id == chip.id }?.let {
                            onEvent(StudioEvent.TapChip(it))
                        }
                    },
                )
            }
        }

        is TimelineItem.ErrorCard -> ResultCardShell(
            modifier = modifier,
            title = stringResource(R.string.chat_card_error_title),
            banners = {
                WarningBanner(message = item.message)
            },
            actions = if (item.canRetry) {
                {
                    OutlinedButton(
                        onClick = { onEvent(item.retryEvent ?: StudioEvent.Retry) },
                        modifier = Modifier.heightIn(min = spacing.minTouchTarget),
                    ) {
                        Text(text = stringResource(R.string.chat_retry))
                    }
                }
            } else {
                null
            },
        ) {
            if (item.alternativeChips.isNotEmpty()) {
                ActionChipRow(
                    chips = item.alternativeChips.toActionChipItems(),
                    onChipClick = { chip ->
                        item.alternativeChips.firstOrNull { it.id == chip.id }?.let {
                            onEvent(StudioEvent.TapChip(it))
                        }
                    },
                )
            }
        }
    }
}

@Composable
private fun SkillNoticeBanners(notices: List<SkillNotice>) {
    for (notice in notices) {
        val message = when (notice) {
            SkillNotice.OcrVerify -> stringResource(R.string.notice_ocr_verify)
            is SkillNotice.AiGeneratedSummary -> stringResource(R.string.notice_ai_summary, notice.range)
            SkillNotice.EditedCopy -> stringResource(R.string.notice_edited_copy)
            SkillNotice.LargeArea -> stringResource(R.string.notice_large_area)
            SkillNotice.OcrCopyOnly -> stringResource(R.string.notice_ocr_copy_only)
        }
        NoticeBanner(message = message)
    }
}

private fun List<ClarificationChip>.toActionChipItems(
    enabled: Boolean = true,
    selectedChipId: String? = null,
): List<ActionChipItem> = map {
    ActionChipItem(
        id = it.id,
        label = it.label,
        enabled = enabled,
        selected = selectedChipId == it.id,
    )
}

@Preview(name = "Timeline - Chat Reply (Light)", showBackground = true)
@Preview(name = "Timeline - Chat Reply (Dark)", uiMode = Configuration.UI_MODE_NIGHT_YES, showBackground = true)
@Composable
private fun TimelineAssistantReplyPreview() {
    DailyToolTheme {
        TimelineItemRow(
            item = TimelineItem.AssistantMessage(
                id = "a1",
                text = "The capital of Japan is Tokyo.",
                isChatReply = true,
                canContinue = true,
            ),
            onEvent = {},
            onCopyText = {},
            onReportReply = {},
        )
    }
}

@Preview(name = "Timeline - Loading Model", showBackground = true)
@Composable
private fun TimelineLoadingPreview() {
    DailyToolTheme {
        TimelineItemRow(
            item = TimelineItem.AssistantMessage(
                id = "a2",
                text = "",
                isChatReply = true,
                isStreaming = true,
                isLoadingModel = true,
            ),
            onEvent = {},
            onCopyText = {},
            onReportReply = {},
        )
    }
}

@Preview(name = "Timeline - Clarification + Ask AI", showBackground = true)
@Composable
private fun TimelineClarificationPreview() {
    DailyToolTheme {
        TimelineItemRow(
            item = TimelineItem.ClarificationCard(
                id = "c1",
                question = "I'm not sure which action you want. Choose an option:",
                chips = listOf(
                    ClarificationChip("s1", "Summarize", "summarize document"),
                    ClarificationChip("s2", "Search text", "search"),
                    ClarificationChip("ai", "Ask AI", "hmm hello", forceChat = true),
                ),
            ),
            onEvent = {},
            onCopyText = {},
            onReportReply = {},
        )
    }
}

@Preview(name = "Timeline - Error Card", showBackground = true)
@Composable
private fun TimelineErrorPreview() {
    DailyToolTheme {
        TimelineItemRow(
            item = TimelineItem.ErrorCard(
                id = "e1",
                message = "Could not finish generation.",
                recoveryAction = StudioErrorRecovery.RETRY,
                canRetry = true,
            ),
            onEvent = {},
            onCopyText = {},
            onReportReply = {},
        )
    }
}
