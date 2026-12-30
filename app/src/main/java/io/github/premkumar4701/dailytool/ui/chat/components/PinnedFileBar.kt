package io.github.premkumar4701.dailytool.ui.chat.components

import android.content.res.Configuration
import android.graphics.Bitmap
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import io.github.premkumar4701.dailytool.R
import io.github.premkumar4701.dailytool.core.designsystem.theme.DailyToolTheme
import io.github.premkumar4701.dailytool.core.storage.session.SessionFileKind
import io.github.premkumar4701.dailytool.feature.studio.ActiveFileInfo

/**
 * Pinned bar shown below [ChatTopBar] for the active file session once sent.
 * Tapping `x` clears only the file session while keeping the chat timeline and result cards.
 */
@Composable
fun PinnedFileBar(
    file: ActiveFileInfo,
    thumbnail: Bitmap?,
    onRemove: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val spacing = DailyToolTheme.spacing
    Surface(
        modifier = modifier.fillMaxWidth(),
        color = MaterialTheme.colorScheme.surfaceContainerLow,
    ) {
        Column {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(start = spacing.lg, end = spacing.xs, top = spacing.xs, bottom = spacing.xs),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(spacing.sm),
            ) {
                if (thumbnail != null && !thumbnail.isRecycled && file.fileKind == SessionFileKind.IMAGE) {
                    Image(
                        bitmap = thumbnail.asImageBitmap(),
                        contentDescription = file.displayName,
                        contentScale = ContentScale.Crop,
                        modifier = Modifier
                            .size(32.dp)
                            .clip(MaterialTheme.shapes.small),
                    )
                } else {
                    Box(
                        modifier = Modifier
                            .size(32.dp)
                            .clip(MaterialTheme.shapes.small)
                            .background(MaterialTheme.colorScheme.primaryContainer),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(
                            painter = painterResource(
                                if (file.fileKind == SessionFileKind.IMAGE) {
                                    R.drawable.ic_home_photo
                                } else {
                                    R.drawable.ic_home_document
                                }
                            ),
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.onPrimaryContainer,
                            modifier = Modifier.size(18.dp),
                        )
                    }
                }
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = file.displayName,
                        style = MaterialTheme.typography.labelLarge,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    val meta = buildString {
                        append(formatFileSize(file.sizeBytes))
                        if (file.unitCount != null && !file.unitLabel.isNullOrBlank()) {
                            append(" • ")
                            append("${file.unitCount} ${file.unitLabel}")
                        }
                    }
                    Text(
                        text = meta,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                IconButton(
                    onClick = onRemove,
                    modifier = Modifier.size(spacing.minTouchTarget),
                ) {
                    Icon(
                        painter = painterResource(R.drawable.ic_chat_close),
                        contentDescription = stringResource(R.string.chat_remove_file_cd),
                        modifier = Modifier.size(18.dp),
                    )
                }
            }
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
        }
    }
}

@Preview(name = "PinnedFileBar - Light", showBackground = true)
@Preview(name = "PinnedFileBar - Dark", uiMode = Configuration.UI_MODE_NIGHT_YES, showBackground = true)
@Composable
private fun PinnedFileBarPreview() {
    DailyToolTheme {
        PinnedFileBar(
            file = ActiveFileInfo(
                sessionId = "s1",
                displayName = "contract_draft.pdf",
                fileKind = SessionFileKind.DOCUMENT,
                mimeType = "application/pdf",
                sizeBytes = 1_450_000L,
                activeVersionLabel = "Original",
                activeVersionCount = 1,
                unitCount = 12,
                unitLabel = "pages",
            ),
            thumbnail = null,
            onRemove = {},
        )
    }
}
