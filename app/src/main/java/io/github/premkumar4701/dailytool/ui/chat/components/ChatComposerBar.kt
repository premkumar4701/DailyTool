package io.github.premkumar4701.dailytool.ui.chat.components

import android.content.res.Configuration
import android.graphics.Bitmap
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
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
fun ChatComposerBar(
    text: String,
    onTextChange: (String) -> Unit,
    activeFile: ActiveFileInfo?,
    activeFileThumbnail: Bitmap?,
    isProcessing: Boolean,
    isGenerating: Boolean,
    onAttachClick: () -> Unit,
    onRemoveAttachment: () -> Unit,
    onStopClick: () -> Unit,
    onSendClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val spacing = DailyToolTheme.spacing
    Surface(
        modifier = modifier,
        tonalElevation = 2.dp,
        color = MaterialTheme.colorScheme.surfaceContainerLow,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .padding(horizontal = spacing.md, vertical = spacing.sm),
            verticalArrangement = Arrangement.spacedBy(spacing.sm),
        ) {
            if (activeFile != null) {
                AttachmentPreviewChip(
                    file = activeFile,
                    thumbnail = activeFileThumbnail,
                    onRemove = onRemoveAttachment,
                )
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.Bottom,
                horizontalArrangement = Arrangement.spacedBy(spacing.xs),
            ) {
                IconButton(
                    onClick = onAttachClick,
                    modifier = Modifier.size(spacing.minTouchTarget),
                ) {
                    Icon(
                        painter = painterResource(R.drawable.ic_chat_attach),
                        contentDescription = stringResource(R.string.chat_attach_cd),
                    )
                }
                OutlinedTextField(
                    value = text,
                    onValueChange = onTextChange,
                    modifier = Modifier.weight(1f),
                    placeholder = {
                        Text(
                            text = stringResource(R.string.chat_composer_placeholder),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    },
                    shape = MaterialTheme.shapes.extraLarge,
                    maxLines = 4,
                )
                if (isGenerating) {
                    IconButton(
                        onClick = onStopClick,
                        modifier = Modifier.size(spacing.minTouchTarget),
                        colors = IconButtonDefaults.filledIconButtonColors(
                            containerColor = MaterialTheme.colorScheme.error,
                            contentColor = MaterialTheme.colorScheme.onError,
                        ),
                    ) {
                        Icon(
                            painter = painterResource(R.drawable.ic_chat_stop),
                            contentDescription = stringResource(R.string.chat_stop_cd),
                        )
                    }
                } else {
                    IconButton(
                        onClick = onSendClick,
                        enabled = text.isNotBlank() && !isProcessing,
                        modifier = Modifier.size(spacing.minTouchTarget),
                        colors = IconButtonDefaults.filledIconButtonColors(),
                    ) {
                        Icon(
                            painter = painterResource(R.drawable.ic_chat_send),
                            contentDescription = stringResource(R.string.chat_send_cd),
                        )
                    }
                }
            }
        }
    }
}

@Preview(name = "ChatComposerBar - Idle", showBackground = true)
@Composable
private fun ChatComposerBarIdlePreview() {
    DailyToolTheme {
        ChatComposerBar(
            text = "",
            onTextChange = {},
            activeFile = null,
            activeFileThumbnail = null,
            isProcessing = false,
            isGenerating = false,
            onAttachClick = {},
            onRemoveAttachment = {},
            onStopClick = {},
            onSendClick = {},
        )
    }
}

@Preview(name = "ChatComposerBar - Generating (Dark)", uiMode = Configuration.UI_MODE_NIGHT_YES, showBackground = true)
@Composable
private fun ChatComposerBarGeneratingPreview() {
    DailyToolTheme {
        ChatComposerBar(
            text = "",
            onTextChange = {},
            activeFile = ActiveFileInfo(
                sessionId = "s1",
                displayName = "receipt.pdf",
                fileKind = SessionFileKind.DOCUMENT,
                mimeType = "application/pdf",
                sizeBytes = 248_000L,
                activeVersionLabel = "Original",
                activeVersionCount = 1,
            ),
            activeFileThumbnail = null,
            isProcessing = false,
            isGenerating = true,
            onAttachClick = {},
            onRemoveAttachment = {},
            onStopClick = {},
            onSendClick = {},
        )
    }
}
