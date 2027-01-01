package io.github.premkumar4701.dailytool.ui.chat.components

import android.content.res.Configuration
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Button
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import io.github.premkumar4701.dailytool.R
import io.github.premkumar4701.dailytool.core.designsystem.component.NoticeBanner
import io.github.premkumar4701.dailytool.core.designsystem.component.ResultCardShell
import io.github.premkumar4701.dailytool.core.designsystem.component.WarningBanner
import io.github.premkumar4701.dailytool.core.designsystem.theme.DailyToolTheme
import io.github.premkumar4701.dailytool.core.storage.search.PageKind
import io.github.premkumar4701.dailytool.domain.skills.DiffOp
import io.github.premkumar4701.dailytool.domain.skills.DiffToken
import io.github.premkumar4701.dailytool.domain.skills.PatchProposal
import io.github.premkumar4701.dailytool.domain.skills.registry.dispatch.SkillNotice
import io.github.premkumar4701.dailytool.feature.studio.StudioExportFormat
import io.github.premkumar4701.dailytool.feature.studio.TimelineItem

/**
 * Stateless Smart Patch proposal card with word diff rendered via strike-through and
 * underline (not color alone), Accept/Reject, Undo/Redo, Export menu (TXT/MD/PDF),
 * and the edited-copy notice.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun PatchProposalCard(
    item: TimelineItem.PatchProposalCard,
    canUndo: Boolean,
    canRedo: Boolean,
    exportMenuExpanded: Boolean,
    onExportMenuExpandedChange: (Boolean) -> Unit,
    onAcceptClick: () -> Unit,
    onRejectClick: () -> Unit,
    onUndoClick: () -> Unit,
    onRedoClick: () -> Unit,
    onExportFormat: (StudioExportFormat) -> Unit,
    noticeRenderer: @Composable (List<SkillNotice>) -> Unit = {},
    modifier: Modifier = Modifier,
) {
    val spacing = DailyToolTheme.spacing
    val statusSuffix = when {
        item.accepted -> " • ${stringResource(R.string.card_action_accepted)}"
        item.rejected -> " • ${stringResource(R.string.card_action_rejected)}"
        else -> ""
    }
    val deleteBg = MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.55f)
    val insertBg = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.65f)
    val deleteColor = MaterialTheme.colorScheme.onErrorContainer
    val insertColor = MaterialTheme.colorScheme.onPrimaryContainer
    val diffAnnotated = remember(item.proposal.diffTokens, deleteBg, insertBg, deleteColor, insertColor) {
        PatchDiffFormatter.format(
            tokens = item.proposal.diffTokens,
            deleteBackground = deleteBg,
            insertBackground = insertBg,
            deleteColor = deleteColor,
            insertColor = insertColor,
        )
    }

    ResultCardShell(
        modifier = modifier,
        title = stringResource(R.string.chat_card_patch_result_title) + statusSuffix,
        banners = {
            NoticeBanner(message = stringResource(R.string.notice_edited_copy))
            noticeRenderer(item.notices.filterNot { it is SkillNotice.EditedCopy })
            item.warnings.forEach { WarningBanner(message = it) }
        },
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(spacing.sm)) {
            Text(
                text = item.proposal.locationLabel,
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.primary,
            )
            Surface(
                shape = MaterialTheme.shapes.small,
                color = MaterialTheme.colorScheme.surfaceContainerHighest,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Text(
                    text = diffAnnotated,
                    style = MaterialTheme.typography.bodyMedium,
                    modifier = Modifier.padding(spacing.md),
                )
            }
            Text(
                text = stringResource(R.string.card_patch_diff_legend),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )

            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(spacing.xs),
                verticalArrangement = Arrangement.spacedBy(spacing.xs),
                modifier = Modifier.fillMaxWidth(),
            ) {
                if (!item.accepted && !item.rejected) {
                    Button(
                        onClick = onAcceptClick,
                        modifier = Modifier.heightIn(min = spacing.minTouchTarget),
                    ) {
                        Text(text = stringResource(R.string.card_action_accept))
                    }
                    OutlinedButton(
                        onClick = onRejectClick,
                        modifier = Modifier.heightIn(min = spacing.minTouchTarget),
                    ) {
                        Text(text = stringResource(R.string.card_action_reject))
                    }
                }
                TextButton(
                    onClick = onUndoClick,
                    enabled = canUndo,
                    modifier = Modifier.heightIn(min = spacing.minTouchTarget),
                ) {
                    Icon(
                        painter = painterResource(R.drawable.ic_card_undo),
                        contentDescription = null,
                        modifier = Modifier
                            .padding(end = spacing.xs)
                            .size(16.dp),
                    )
                    Text(text = stringResource(R.string.card_action_undo))
                }
                TextButton(
                    onClick = onRedoClick,
                    enabled = canRedo,
                    modifier = Modifier.heightIn(min = spacing.minTouchTarget),
                ) {
                    Icon(
                        painter = painterResource(R.drawable.ic_card_redo),
                        contentDescription = null,
                        modifier = Modifier
                            .padding(end = spacing.xs)
                            .size(16.dp),
                    )
                    Text(text = stringResource(R.string.card_action_redo))
                }
                Box {
                    OutlinedButton(
                        onClick = { onExportMenuExpandedChange(true) },
                        modifier = Modifier.heightIn(min = spacing.minTouchTarget),
                    ) {
                        Icon(
                            painter = painterResource(R.drawable.ic_card_export),
                            contentDescription = null,
                            modifier = Modifier
                                .padding(end = spacing.xs)
                                .size(16.dp),
                        )
                        Text(text = stringResource(R.string.card_action_export))
                    }
                    DropdownMenu(
                        expanded = exportMenuExpanded,
                        onDismissRequest = { onExportMenuExpandedChange(false) },
                    ) {
                        DropdownMenuItem(
                            text = { Text(text = stringResource(R.string.card_export_txt)) },
                            onClick = {
                                onExportMenuExpandedChange(false)
                                onExportFormat(StudioExportFormat.DOCUMENT_TXT)
                            },
                        )
                        DropdownMenuItem(
                            text = { Text(text = stringResource(R.string.card_export_md)) },
                            onClick = {
                                onExportMenuExpandedChange(false)
                                onExportFormat(StudioExportFormat.DOCUMENT_MARKDOWN)
                            },
                        )
                        DropdownMenuItem(
                            text = { Text(text = stringResource(R.string.card_export_pdf)) },
                            onClick = {
                                onExportMenuExpandedChange(false)
                                onExportFormat(StudioExportFormat.DOCUMENT_PDF)
                            },
                        )
                    }
                }
            }
        }
    }
}

@Preview(name = "PatchProposalCard - Light", showBackground = true)
@Preview(name = "PatchProposalCard - Dark", uiMode = Configuration.UI_MODE_NIGHT_YES, showBackground = true)
@Composable
private fun PatchProposalCardPreview() {
    DailyToolTheme {
        Surface(modifier = Modifier.padding(16.dp)) {
            PatchProposalCard(
                item = TimelineItem.PatchProposalCard(
                    id = "p1",
                    proposal = PatchProposal(
                        paragraphIndex = 3,
                        requestedParagraph = 3,
                        requestedPage = 2,
                        resolvedFromPageLocal = true,
                        pageNum = 2,
                        pageKind = PageKind.PAGE,
                        beforeText = "Delivery within 14 days.",
                        afterText = "Delivery within 10 business days.",
                        diffTokens = listOf(
                            DiffToken(DiffOp.EQUAL, "Delivery"),
                            DiffToken(DiffOp.EQUAL, "within"),
                            DiffToken(DiffOp.DELETE, "14"),
                            DiffToken(DiffOp.INSERT, "10"),
                            DiffToken(DiffOp.INSERT, "business"),
                            DiffToken(DiffOp.EQUAL, "days."),
                        ),
                        diffText = "",
                        warnings = emptyList(),
                        locationLabel = "Page 2, paragraph 3",
                    ),
                ),
                canUndo = true,
                canRedo = false,
                exportMenuExpanded = false,
                onExportMenuExpandedChange = {},
                onAcceptClick = {},
                onRejectClick = {},
                onUndoClick = {},
                onRedoClick = {},
                onExportFormat = {},
            )
        }
    }
}
