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
 * Prominent offline privacy indicator ("Works offline, no internet permission").
 */
@Composable
fun PrivacyBadge(
    modifier: Modifier = Modifier,
) {
    val spacing = DailyToolTheme.spacing
    val colors = DailyToolTheme.colors
    val accessibilityText = stringResource(R.string.ds_privacy_badge_cd)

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
                horizontal = spacing.md,
                vertical = spacing.xs + spacing.xxs,
            ),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(spacing.xs + spacing.xxs),
        ) {
            Icon(
                painter = painterResource(R.drawable.ic_ds_shield),
                contentDescription = null,
                tint = colors.privacyIcon,
                modifier = Modifier.size(16.dp),
            )
            Text(
                text = stringResource(R.string.ds_privacy_badge),
                style = MaterialTheme.typography.labelMedium,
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
            PrivacyBadge(modifier = Modifier.padding(16.dp))
        }
    }
}
