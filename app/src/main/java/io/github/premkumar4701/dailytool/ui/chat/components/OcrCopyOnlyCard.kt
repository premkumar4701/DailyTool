package io.github.premkumar4701.dailytool.ui.chat.components

import android.content.res.Configuration
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import io.github.premkumar4701.dailytool.R
import io.github.premkumar4701.dailytool.core.designsystem.component.NoticeBanner
import io.github.premkumar4701.dailytool.core.designsystem.component.ResultCardShell
import io.github.premkumar4701.dailytool.core.designsystem.theme.DailyToolTheme
import io.github.premkumar4701.dailytool.feature.studio.TimelineItem

/**
 * Stateless OCR copy-only variant shown when Smart Patch refuses to modify scanned text.
 */
@Composable
fun OcrCopyOnlyCard(
    item: TimelineItem.OcrCopyOnlyCard,
    onCopyClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val spacing = DailyToolTheme.spacing
    ResultCardShell(
        modifier = modifier,
        title = stringResource(R.string.card_patch_ocr_title),
        banners = {
            NoticeBanner(message = stringResource(R.string.notice_ocr_copy_only))
        },
        actions = {
            Button(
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
        },
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(spacing.sm)) {
            if (item.locationLabel.isNotBlank()) {
                Text(
                    text = item.locationLabel,
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.primary,
                )
            }
            Text(
                text = item.reason,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            if (item.suggestedText.isNotBlank()) {
                Surface(
                    shape = MaterialTheme.shapes.small,
                    color = MaterialTheme.colorScheme.surfaceContainerHighest,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text(
                        text = item.suggestedText,
                        style = MaterialTheme.typography.bodyMedium,
                        modifier = Modifier.padding(spacing.md),
                    )
                }
            }
        }
    }
}

@Preview(name = "OcrCopyOnlyCard - Light", showBackground = true)
@Preview(name = "OcrCopyOnlyCard - Dark", uiMode = Configuration.UI_MODE_NIGHT_YES, showBackground = true)
@Composable
private fun OcrCopyOnlyCardPreview() {
    DailyToolTheme {
        Surface(modifier = Modifier.padding(16.dp)) {
            OcrCopyOnlyCard(
                item = TimelineItem.OcrCopyOnlyCard(
                    id = "ocr1",
                    locationLabel = "Page 1, paragraph 2",
                    reason = "Scanned (OCR) pages cannot be patched directly. Copy your updated text below:",
                    suggestedText = "Total amount verified: Rs 1,250.00.",
                ),
                onCopyClick = {},
            )
        }
    }
}
