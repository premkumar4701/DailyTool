package io.github.premkumar4701.dailytool.core.designsystem.component

import android.content.res.Configuration
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import io.github.premkumar4701.dailytool.core.designsystem.R
import io.github.premkumar4701.dailytool.core.designsystem.theme.DailyToolTheme

/**
 * Offline privacy indicator: full banner text by default ("Works offline, no internet permission")
 * or compact pill ("Offline") for tight spaces such as top app bars.
 */
@Composable
fun PrivacyBadge(
    modifier: Modifier = Modifier,
    compact: Boolean = false,
) {
    val spacing = DailyToolTheme.spacing
    val colors = DailyToolTheme.colors
    val accessibilityText = stringResource(R.string.ds_privacy_badge_cd)
    val label = stringResource(
        if (compact) R.string.ds_privacy_badge_compact else R.string.ds_privacy_badge
    )

    Surface(
        modifier = modifier.semantics(mergeDescendants = true) {
            contentDescription = accessibilityText
        },
        shape = RoundedCornerShape(50),
        color = colors.privacyContainer,
        contentColor = colors.onPrivacyContainer,
    ) {
        Row(
            modifier = Modifier.padding(
                horizontal = if (compact) spacing.sm else spacing.md,
                vertical = if (compact) spacing.xs else spacing.xs + spacing.xxs,
            ),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(spacing.xs),
        ) {
            Icon(
                painter = painterResource(R.drawable.ic_ds_shield),
                contentDescription = null,
                tint = colors.privacyIcon,
                modifier = Modifier.size(if (compact) 14.dp else 16.dp),
            )
            Text(
                text = label,
                style = if (compact) {
                    MaterialTheme.typography.labelSmall
                } else {
                    MaterialTheme.typography.labelMedium
                },
            )
        }
    }
}

@Preview(name = "PrivacyBadge - Light", showBackground = true)
@Preview(name = "PrivacyBadge - Dark", uiMode = Configuration.UI_MODE_NIGHT_YES, showBackground = true)
@Composable
private fun PrivacyBadgePreview() {
    DailyToolTheme {
        Surface {
            Row(
                modifier = Modifier.padding(16.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                PrivacyBadge()
                PrivacyBadge(compact = true)
            }
        }
    }
}
