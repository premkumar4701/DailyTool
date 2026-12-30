package io.github.premkumar4701.dailytool.ui.chat.components

import android.content.res.Configuration
import android.graphics.Bitmap
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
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

@Composable
fun AttachmentPreviewChip(
    file: ActiveFileInfo,
    thumbnail: Bitmap?,
    onRemove: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val spacing = DailyToolTheme.spacing
    Surface(
        modifier = modifier,
        shape = MaterialTheme.shapes.medium,
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
    ) {
        Row(
            modifier = Modifier.padding(
                start = spacing.sm,
                top = spacing.xs,
                bottom = spacing.xs,
                end = spacing.xxs,
            ),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(spacing.sm),
        ) {
            if (thumbnail != null && !thumbnail.isRecycled && file.fileKind == SessionFileKind.IMAGE) {
                Image(
                    bitmap = thumbnail.asImageBitmap(),
                    contentDescription = file.displayName,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier
                        .size(36.dp)
                        .clip(MaterialTheme.shapes.small),
                )
            } else {
                Box(
                    modifier = Modifier
                        .size(36.dp)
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
                        modifier = Modifier.size(20.dp),
                    )
                }
            }
            Column(modifier = Modifier.widthIn(max = 220.dp)) {
                Text(
                    text = file.displayName,
                    style = MaterialTheme.typography.labelLarge,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = formatFileSize(file.sizeBytes),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            IconButton(
                onClick = onRemove,
                modifier = Modifier.size(spacing.minTouchTarget),
            ) {
                Icon(
                    painter = painterResource(R.drawable.ic_chat_close),
                    contentDescription = stringResource(R.string.chat_remove_attachment_cd),
                    modifier = Modifier.size(18.dp),
                )
            }
        }
    }
}

@Composable
fun formatFileSize(bytes: Long): String = when {
    bytes >= 1024L * 1024L -> stringResource(R.string.chat_file_size_mb, bytes.toDouble() / (1024.0 * 1024.0))
    bytes >= 1024L -> stringResource(R.string.chat_file_size_kb, (bytes / 1024L).toInt())
    else -> stringResource(R.string.chat_file_size_bytes, bytes.coerceAtLeast(0L).toInt())
}

@Preview(name = "AttachmentPreviewChip - Photo", showBackground = true)
@Preview(name = "AttachmentPreviewChip - Dark", uiMode = Configuration.UI_MODE_NIGHT_YES, showBackground = true)
@Composable
private fun AttachmentPreviewChipPhotoPreview() {
    DailyToolTheme {
        AttachmentPreviewChip(
            file = ActiveFileInfo(
                sessionId = "s1",
                displayName = "passport_portrait.jpg",
                fileKind = SessionFileKind.IMAGE,
                mimeType = "image/jpeg",
                sizeBytes = 162_816L,
                activeVersionLabel = "Original",
                activeVersionCount = 1,
            ),
            thumbnail = null,
            onRemove = {},
        )
    }
}

@Preview(name = "AttachmentPreviewChip - Document", showBackground = true)
@Composable
private fun AttachmentPreviewChipDocPreview() {
    DailyToolTheme {
        AttachmentPreviewChip(
            file = ActiveFileInfo(
                sessionId = "s2",
                displayName = "contract_draft.pdf",
                fileKind = SessionFileKind.DOCUMENT,
                mimeType = "application/pdf",
                sizeBytes = 1_450_000L,
                activeVersionLabel = "Original",
                activeVersionCount = 1,
            ),
            thumbnail = null,
            onRemove = {},
        )
    }
}
