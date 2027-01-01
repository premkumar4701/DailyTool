package io.github.premkumar4701.dailytool.ui.chat.components

import android.content.res.Configuration
import android.graphics.Bitmap
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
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
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import io.github.premkumar4701.dailytool.R
import io.github.premkumar4701.dailytool.core.designsystem.component.ActionChipItem
import io.github.premkumar4701.dailytool.core.designsystem.component.ActionChipRow
import io.github.premkumar4701.dailytool.core.designsystem.component.NoticeBanner
import io.github.premkumar4701.dailytool.core.designsystem.component.ResultCardShell
import io.github.premkumar4701.dailytool.core.designsystem.component.WarningBanner
import io.github.premkumar4701.dailytool.core.designsystem.theme.DailyToolTheme
import io.github.premkumar4701.dailytool.domain.skills.registry.dispatch.SkillNotice
import io.github.premkumar4701.dailytool.feature.studio.ClarificationChip
import io.github.premkumar4701.dailytool.feature.studio.TimelineItem

/**
 * Stateless result card for photo skills featuring before/after comparison slider,
 * dimensions/KB/budget metadata, passport info, warnings, Save/Share/Undo actions,
 * and refinement chips.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ImageResultCard(
    item: TimelineItem.ImageResultCard,
    beforeBitmap: Bitmap?,
    afterBitmap: Bitmap?,
    splitFraction: Float,
    canUndo: Boolean,
    onSplitFractionChange: (Float) -> Unit,
    onToggleSlider: () -> Unit,
    onApplyClick: () -> Unit,
    onSaveClick: () -> Unit,
    onShareClick: () -> Unit,
    onUndoClick: () -> Unit,
    onChipClick: (ClarificationChip) -> Unit,
    noticeRenderer: @Composable (List<SkillNotice>) -> Unit = {},
    modifier: Modifier = Modifier,
) {
    val spacing = DailyToolTheme.spacing
    val titleSuffix = if (item.accepted) {
        " • ${stringResource(R.string.card_image_accepted_label)}"
    } else {
        ""
    }
    ResultCardShell(
        modifier = modifier,
        title = stringResource(R.string.chat_card_image_result_title) + titleSuffix,
        banners = {
            noticeRenderer(item.notices)
            item.warnings.forEach { WarningBanner(message = it) }
        },
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(spacing.sm)) {
            if (item.beforePreviewPath != null || item.afterPreviewPath != null) {
                BeforeAfterImageSlider(
                    beforeBitmap = beforeBitmap,
                    afterBitmap = afterBitmap,
                    splitFraction = splitFraction,
                    onSplitFractionChange = onSplitFractionChange,
                    onToggleClick = onToggleSlider,
                )
            }

            // Dimensions, KB size, and explicit budget status (icon + text, never colour alone)
            val metaParts = mutableListOf<String>()
            val outW = item.outputWidthPx
            val outH = item.outputHeightPx
            val sizeKb = item.outputSizeKb
            val maxKb = item.targetMaxKb
            val withinBudget = item.withinTargetBudget
            if (outW != null && outH != null) {
                metaParts += stringResource(R.string.card_image_size_dims, outW, outH)
            }
            if (sizeKb != null) {
                metaParts += stringResource(R.string.card_image_size_kb, sizeKb)
            }
            if (metaParts.isNotEmpty()) {
                Text(
                    text = metaParts.joinToString(" • "),
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.onSurface,
                )
            }
            if (maxKb != null && withinBudget != null) {
                val msg = if (withinBudget) {
                    stringResource(R.string.card_image_budget_met, maxKb)
                } else {
                    stringResource(R.string.card_image_budget_exceeded, maxKb)
                }
                if (withinBudget) {
                    NoticeBanner(message = msg)
                } else {
                    WarningBanner(message = msg)
                }
            }
            val passportInfo = item.passportInfo
            if (!passportInfo.isNullOrBlank()) {
                Text(
                    text = passportInfo,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }

            // Actions: Apply (if pending), Save, Share, Undo
            val compactPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp)
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(spacing.xs),
                verticalArrangement = Arrangement.spacedBy(spacing.xs),
                modifier = Modifier.fillMaxWidth(),
            ) {
                if (!item.accepted) {
                    Button(
                        onClick = onApplyClick,
                        contentPadding = compactPadding,
                        modifier = Modifier.heightIn(min = spacing.minTouchTarget),
                    ) {
                        Icon(
                            painter = painterResource(R.drawable.ic_card_check),
                            contentDescription = null,
                            modifier = Modifier
                                .padding(end = 4.dp)
                                .size(16.dp),
                        )
                        Text(text = stringResource(R.string.card_action_keep))
                    }
                }
                if (item.stagedOutputPath != null) {
                    OutlinedButton(
                        onClick = onSaveClick,
                        contentPadding = compactPadding,
                        modifier = Modifier.heightIn(min = spacing.minTouchTarget),
                    ) {
                        Icon(
                            painter = painterResource(R.drawable.ic_card_save),
                            contentDescription = null,
                            modifier = Modifier
                                .padding(end = 4.dp)
                                .size(16.dp),
                        )
                        Text(text = stringResource(R.string.card_action_save))
                    }
                    OutlinedButton(
                        onClick = onShareClick,
                        contentPadding = compactPadding,
                        modifier = Modifier.heightIn(min = spacing.minTouchTarget),
                    ) {
                        Icon(
                            painter = painterResource(R.drawable.ic_card_share),
                            contentDescription = null,
                            modifier = Modifier
                                .padding(end = 4.dp)
                                .size(16.dp),
                        )
                        Text(text = stringResource(R.string.card_action_share))
                    }
                }
                TextButton(
                    onClick = onUndoClick,
                    enabled = canUndo,
                    contentPadding = PaddingValues(horizontal = 8.dp, vertical = 8.dp),
                    modifier = Modifier.heightIn(min = spacing.minTouchTarget),
                ) {
                    Icon(
                        painter = painterResource(R.drawable.ic_card_undo),
                        contentDescription = null,
                        modifier = Modifier
                            .padding(end = 4.dp)
                            .size(16.dp),
                    )
                    Text(text = stringResource(R.string.card_action_undo))
                }
            }

            if (item.refinementChips.isNotEmpty()) {
                ActionChipRow(
                    chips = item.refinementChips.map { ActionChipItem(it.id, it.label) },
                    onChipClick = { clicked ->
                        item.refinementChips.firstOrNull { it.id == clicked.id }?.let(onChipClick)
                    },
                )
            }
        }
    }
}

@Preview(name = "ImageResultCard - Light", showBackground = true)
@Preview(name = "ImageResultCard - Dark", uiMode = Configuration.UI_MODE_NIGHT_YES, showBackground = true)
@Composable
private fun ImageResultCardPreview() {
    DailyToolTheme {
        Surface(modifier = Modifier.padding(16.dp)) {
            ImageResultCard(
                item = TimelineItem.ImageResultCard(
                    id = "img1",
                    skillId = "skill_create_passport_photo",
                    summary = "US Passport: 600x600",
                    beforePreviewPath = null,
                    afterPreviewPath = null,
                    stagedOutputPath = "/tmp/out.jpg",
                    outputWidthPx = 600,
                    outputHeightPx = 600,
                    outputSizeKb = 42.3,
                    targetMaxKb = 50,
                    withinTargetBudget = true,
                    passportInfo = "Head is 60% of the photo",
                    warnings = listOf("Check lighting near shoulders."),
                    refinementChips = listOf(
                        ClarificationChip("c1", "Light blue bg", "passport photo light blue background"),
                        ClarificationChip("c2", "Smaller size", "compress photo under 30kb"),
                    ),
                ),
                beforeBitmap = null,
                afterBitmap = null,
                splitFraction = 0.5f,
                canUndo = true,
                onSplitFractionChange = {},
                onToggleSlider = {},
                onApplyClick = {},
                onSaveClick = {},
                onShareClick = {},
                onUndoClick = {},
                onChipClick = {},
            )
        }
    }
}
