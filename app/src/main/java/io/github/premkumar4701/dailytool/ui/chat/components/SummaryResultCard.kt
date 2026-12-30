package io.github.premkumar4701.dailytool.ui.chat.components

import android.content.res.Configuration
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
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
import io.github.premkumar4701.dailytool.domain.skills.registry.dispatch.SkillNotice
import io.github.premkumar4701.dailytool.feature.studio.ClarificationChip
import io.github.premkumar4701.dailytool.feature.studio.TimelineItem
import io.github.premkumar4701.dailytool.ui.chat.markdown.MarkdownText

/**
 * Stateless summary result card with explicit AI disclosure, Markdown rendering,
 * Copy/Share/Export actions, and refinement chips.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun SummaryResultCard(
    item: TimelineItem.SummaryResultCard,
    onCopyClick: () -> Unit,
    onShareClick: () -> Unit,
    onExportClick: () -> Unit,
    onChipClick: (ClarificationChip) -> Unit,
    noticeRenderer: @Composable (List<SkillNotice>) -> Unit = {},
    modifier: Modifier = Modifier,
) {
    val spacing = DailyToolTheme.spacing
    val rangeLabel = item.sourceRangeLabel.ifBlank { "document" }
    val disclosure = stringResource(R.string.card_summary_disclosure, rangeLabel)

    ResultCardShell(
        modifier = modifier,
        title = stringResource(R.string.chat_card_summary_result_title),
        banners = {
            NoticeBanner(message = disclosure)
            noticeRenderer(item.notices.filterNot { it is SkillNotice.AiGeneratedSummary })
            item.warnings.forEach { WarningBanner(message = it) }
        },
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(spacing.sm)) {
            MarkdownText(
                markdown = item.summaryText,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurface,
            )

            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(spacing.xs),
                verticalArrangement = Arrangement.spacedBy(spacing.xs),
                modifier = Modifier.fillMaxWidth(),
            ) {
                TextButton(
                    onClick = onCopyClick,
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
                OutlinedButton(
                    onClick = onShareClick,
                    modifier = Modifier.heightIn(min = spacing.minTouchTarget),
                ) {
                    Icon(
                        painter = painterResource(R.drawable.ic_card_share),
                        contentDescription = null,
                        modifier = Modifier
                            .padding(end = spacing.xs)
                            .size(16.dp),
                    )
                    Text(text = stringResource(R.string.card_action_share))
                }
                OutlinedButton(
                    onClick = onExportClick,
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
            }

            if (item.refinementChips.isNotEmpty()) {
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(spacing.sm),
                    verticalArrangement = Arrangement.spacedBy(spacing.xs),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    item.refinementChips.forEach { chip ->
                        AssistChip(
                            onClick = { onChipClick(chip) },
                            shape = MaterialTheme.shapes.small,
                            modifier = Modifier.heightIn(min = spacing.minTouchTarget),
                            label = {
                                Text(
                                    text = chip.label,
                                    style = MaterialTheme.typography.labelLarge,
                                )
                            },
                        )
                    }
                }
            }
        }
    }
}

@Preview(name = "SummaryResultCard - Light", showBackground = true)
@Preview(name = "SummaryResultCard - Dark", uiMode = Configuration.UI_MODE_NIGHT_YES, showBackground = true)
@Composable
private fun SummaryResultCardPreview() {
    DailyToolTheme {
        Surface(modifier = Modifier.padding(16.dp)) {
            SummaryResultCard(
                item = TimelineItem.SummaryResultCard(
                    id = "sum1",
                    summaryText = "- **Key point:** Payments due within 30 days.\n- Renewal is automatic unless cancelled.",
                    sourceRangeLabel = "pages 2-9",
                    usedMapReduce = true,
                    refinementChips = listOf(
                        ClarificationChip("r1", "Detailed summary", "detailed summary"),
                        ClarificationChip("r2", "Summarize another range", "summarize pages 1-2"),
                    ),
                ),
                onCopyClick = {},
                onShareClick = {},
                onExportClick = {},
                onChipClick = {},
            )
        }
    }
}
