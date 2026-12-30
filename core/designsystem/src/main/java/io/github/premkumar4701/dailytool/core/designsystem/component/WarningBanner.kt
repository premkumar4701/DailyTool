package io.github.premkumar4701.dailytool.core.designsystem.component

import android.content.res.Configuration
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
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
import io.github.premkumar4701.dailytool.core.designsystem.R
import io.github.premkumar4701.dailytool.core.designsystem.theme.DailyToolTheme

/**
 * High-contrast amber warning banner for honest limitations, missed budgets, or fallback behavior.
 */
@Composable
fun WarningBanner(
    message: String,
    modifier: Modifier = Modifier,
    actionLabel: String? = null,
    onActionClick: (() -> Unit)? = null,
) {
    val spacing = DailyToolTheme.spacing
    val colors = DailyToolTheme.colors

    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.medium,
        color = colors.warningContainer,
        contentColor = colors.onWarningContainer,
    ) {
        Row(
            modifier = Modifier.padding(
                horizontal = spacing.md,
                vertical = spacing.sm + spacing.xxs,
            ),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(spacing.sm),
        ) {
            Icon(
                painter = painterResource(R.drawable.ic_ds_warning),
                contentDescription = stringResource(R.string.ds_warning_cd),
                tint = colors.warningIcon,
                modifier = Modifier.size(20.dp),
            )
            Text(
                text = message,
                style = MaterialTheme.typography.bodySmall,
                modifier = Modifier.weight(1f),
            )
            if (actionLabel != null && onActionClick != null) {
                TextButton(onClick = onActionClick) {
                    Text(
                        text = actionLabel,
                        color = colors.onWarningContainer,
                    )
                }
            }
        }
    }
}

@Preview(name = "WarningBanner - Light", showBackground = true)
@Preview(name = "WarningBanner - Dark", uiMode = Configuration.UI_MODE_NIGHT_YES, showBackground = true)
@Composable
private fun WarningBannerPreview() {
    DailyToolTheme {
        Surface {
            WarningBanner(
                message = stringResource(R.string.ds_privacy_badge_cd),
                actionLabel = stringResource(R.string.ds_dismiss),
                onActionClick = {},
                modifier = Modifier.padding(16.dp),
            )
        }
    }
}
