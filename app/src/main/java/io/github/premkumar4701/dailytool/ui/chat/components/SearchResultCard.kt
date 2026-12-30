package io.github.premkumar4701.dailytool.ui.chat.components

import android.content.res.Configuration
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import io.github.premkumar4701.dailytool.R
import io.github.premkumar4701.dailytool.core.designsystem.component.ResultCardShell
import io.github.premkumar4701.dailytool.core.designsystem.component.WarningBanner
import io.github.premkumar4701.dailytool.core.designsystem.theme.DailyToolTheme
import io.github.premkumar4701.dailytool.core.storage.search.PageKind
import io.github.premkumar4701.dailytool.domain.skills.executors.DocumentSearchHitOutput
import io.github.premkumar4701.dailytool.domain.skills.registry.dispatch.SkillNotice
import io.github.premkumar4701.dailytool.domain.skills.registry.model.SearchMode
import io.github.premkumar4701.dailytool.feature.studio.TimelineItem

/**
 * Stateless search result card showing query, hit count, highlighted matches
 * (bold + underline), page/section labels, "Show more" paging, OCR notices,
 * and tap-to-copy per hit.
 */
@Composable
fun SearchResultCard(
    item: TimelineItem.SearchResultCard,
    visibleCount: Int,
    onShowMoreClick: () -> Unit,
    onCopyHit: (String) -> Unit,
    noticeRenderer: @Composable (List<SkillNotice>) -> Unit = {},
    modifier: Modifier = Modifier,
) {
    val spacing = DailyToolTheme.spacing
    val shownHits = item.hits.take(visibleCount)
    val remaining = (item.hits.size - shownHits.size).coerceAtLeast(0)

    ResultCardShell(
        modifier = modifier,
        title = stringResource(R.string.chat_card_search_result_title),
        banners = {
            noticeRenderer(item.notices)
            item.warnings.forEach { WarningBanner(message = it) }
        },
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(spacing.sm)) {
            Text(
                text = if (item.hits.isEmpty()) {
                    stringResource(R.string.card_search_no_matches, item.query)
                } else {
                    pluralStringResource(R.plurals.card_search_match_count, item.hits.size, item.hits.size, item.query)
                },
                style = MaterialTheme.typography.titleSmall,
                color = MaterialTheme.colorScheme.onSurface,
            )

            shownHits.forEachIndexed { idx, hit ->
                val hitCd = stringResource(R.string.card_search_hit_cd, hit.label)
                val highlighted = remember(hit.snippet, item.query) {
                    SearchSnippetHighlighter.highlight(hit.snippet, item.query)
                }
                val plainSnippet = remember(hit.snippet) {
                    SearchSnippetHighlighter.stripMarkers(hit.snippet)
                }
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = spacing.minTouchTarget)
                        .clickable { onCopyHit(plainSnippet) }
                        .semantics { contentDescription = hitCd }
                        .padding(vertical = spacing.xs),
                    verticalArrangement = Arrangement.spacedBy(spacing.xxs),
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = hit.label,
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.primary,
                        )
                        Icon(
                            painter = painterResource(R.drawable.ic_chat_copy),
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(16.dp),
                        )
                    }
                    Text(
                        text = highlighted,
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurface,
                    )
                }
                if (idx < shownHits.lastIndex) {
                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                }
            }

            if (remaining > 0) {
                OutlinedButton(
                    onClick = onShowMoreClick,
                    modifier = Modifier.heightIn(min = spacing.minTouchTarget),
                ) {
                    Text(text = stringResource(R.string.card_search_show_more, remaining))
                }
            }
        }
    }
}

@Preview(name = "SearchResultCard - Light", showBackground = true)
@Preview(name = "SearchResultCard - Dark", uiMode = Configuration.UI_MODE_NIGHT_YES, showBackground = true)
@Composable
private fun SearchResultCardPreview() {
    DailyToolTheme {
        Surface(modifier = Modifier.padding(16.dp)) {
            SearchResultCard(
                item = TimelineItem.SearchResultCard(
                    id = "s1",
                    query = "total",
                    mode = SearchMode.EXACT,
                    hits = listOf(
                        DocumentSearchHitOutput("d1", 2, PageKind.PAGE, "Invoice total due is $1,250.00.", 1),
                        DocumentSearchHitOutput("d1", 5, PageKind.PAGE, "Grand total includes shipping.", 1),
                        DocumentSearchHitOutput("d1", 9, PageKind.PAGE, "Total tax applied at 18%.", 1),
                    ),
                    truncated = false,
                    notices = listOf(SkillNotice.OcrVerify),
                ),
                visibleCount = 2,
                onShowMoreClick = {},
                onCopyHit = {},
            )
        }
    }
}
