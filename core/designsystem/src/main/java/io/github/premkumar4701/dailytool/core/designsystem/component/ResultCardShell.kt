package io.github.premkumar4701.dailytool.core.designsystem.component

import android.content.res.Configuration
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedCard
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import io.github.premkumar4701.dailytool.core.designsystem.R
import io.github.premkumar4701.dailytool.core.designsystem.theme.DailyToolTheme

/**
 * Shared container for skill output cards (image, search, summary, patch, clarification, error).
 */
@Composable
fun ResultCardShell(
    title: String,
    modifier: Modifier = Modifier,
    subtitle: String? = null,
    trailingHeader: (@Composable () -> Unit)? = null,
    banners: (@Composable ColumnScope.() -> Unit)? = null,
    actions: (@Composable RowScope.() -> Unit)? = null,
    content: @Composable ColumnScope.() -> Unit,
) {
    val spacing = DailyToolTheme.spacing
    OutlinedCard(
        modifier = modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.large,
        colors = CardDefaults.outlinedCardColors(
            containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
        ),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(spacing.lg),
            verticalArrangement = Arrangement.spacedBy(spacing.md),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.Top,
            ) {
                Column(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(spacing.xxs),
                ) {
                    Text(
                        text = title,
                        style = MaterialTheme.typography.titleMedium,
                        color = MaterialTheme.colorScheme.onSurface,
                    )
                    if (!subtitle.isNullOrBlank()) {
                        Text(
                            text = subtitle,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
                if (trailingHeader != null) {
                    trailingHeader()
                }
            }

            if (banners != null) {
                Column(verticalArrangement = Arrangement.spacedBy(spacing.sm)) {
                    banners()
                }
            }

            content()

            if (actions != null) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.End,
                    verticalAlignment = Alignment.CenterVertically,
                    content = actions,
                )
            }
        }
    }
}

@Preview(name = "ResultCardShell - Light", showBackground = true)
@Preview(name = "ResultCardShell - Dark", uiMode = Configuration.UI_MODE_NIGHT_YES, showBackground = true)
@Composable
private fun ResultCardShellPreview() {
    DailyToolTheme {
        Surface {
            ResultCardShell(
                title = stringResource(R.string.ds_privacy_badge),
                subtitle = stringResource(R.string.ds_notice_cd),
                modifier = Modifier.padding(16.dp),
                banners = {
                    NoticeBanner(message = stringResource(R.string.ds_privacy_badge_cd))
                },
                actions = {
                    TextButton(onClick = {}) {
                        Text(text = stringResource(R.string.ds_dismiss))
                    }
                },
            ) {
                Text(
                    text = stringResource(R.string.ds_privacy_badge_cd),
                    style = MaterialTheme.typography.bodyMedium,
                )
            }
        }
    }
}
