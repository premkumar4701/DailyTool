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
 * Informational notice banner for typed skill notices such as OCR verification,
 * AI-generated summary disclosures, edited-copy reminders, and large-area notes.
 */
@Composable
fun NoticeBanner(
    message: String,
    modifier: Modifier = Modifier,
) {
    val spacing = DailyToolTheme.spacing
    val colors = DailyToolTheme.colors

    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.medium,
        color = colors.noticeContainer,
        contentColor = colors.onNoticeContainer,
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
                painter = painterResource(R.drawable.ic_ds_info),
                contentDescription = stringResource(R.string.ds_notice_cd),
                tint = colors.noticeIcon,
                modifier = Modifier.size(20.dp),
            )
            Text(
                text = message,
                style = MaterialTheme.typography.bodySmall,
                modifier = Modifier.weight(1f),
            )
        }
    }
}

@Preview(name = "NoticeBanner - Light", showBackground = true)
@Preview(name = "NoticeBanner - Dark", uiMode = Configuration.UI_MODE_NIGHT_YES, showBackground = true)
@Composable
private fun NoticeBannerPreview() {
    DailyToolTheme {
        Surface {
            NoticeBanner(
                message = stringResource(R.string.ds_privacy_badge),
                modifier = Modifier.padding(16.dp),
            )
        }
    }
}
