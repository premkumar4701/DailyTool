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
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import io.github.premkumar4701.dailytool.R
import io.github.premkumar4701.dailytool.core.designsystem.theme.DailyToolTheme

/**
 * ChatGPT/Gemini-style attachment picker bottom sheet with Photos (system Photo Picker),
 * Camera (system camera intent via FileProvider, no CAMERA permission), and Files (PDF/DOCX/TXT/MD).
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AttachMenuBottomSheet(
    onPickPhotos: () -> Unit,
    onPickCamera: () -> Unit,
    onPickFiles: () -> Unit,
    onDismiss: () -> Unit,
) {
    ModalBottomSheet(onDismissRequest = onDismiss) {
        AttachMenuContent(
            onPickPhotos = onPickPhotos,
            onPickCamera = onPickCamera,
            onPickFiles = onPickFiles,
        )
    }
}

@Composable
internal fun AttachMenuContent(
    onPickPhotos: () -> Unit,
    onPickCamera: () -> Unit,
    onPickFiles: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val spacing = DailyToolTheme.spacing
    Column(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = spacing.lg, vertical = spacing.md),
        verticalArrangement = Arrangement.spacedBy(spacing.xs),
    ) {
        Text(
            text = stringResource(R.string.attach_sheet_title),
            style = MaterialTheme.typography.titleMedium,
            modifier = Modifier.padding(bottom = spacing.sm),
        )
        AttachMenuRow(
            iconRes = R.drawable.ic_attach_photos,
            title = stringResource(R.string.attach_photos_title),
            subtitle = stringResource(R.string.attach_photos_subtitle),
            onClick = onPickPhotos,
        )
        AttachMenuRow(
            iconRes = R.drawable.ic_attach_camera,
            title = stringResource(R.string.attach_camera_title),
            subtitle = stringResource(R.string.attach_camera_subtitle),
            onClick = onPickCamera,
        )
        AttachMenuRow(
            iconRes = R.drawable.ic_attach_files,
            title = stringResource(R.string.attach_files_title),
            subtitle = stringResource(R.string.attach_files_subtitle),
            onClick = onPickFiles,
        )
    }
}

@Composable
private fun AttachMenuRow(
    iconRes: Int,
    title: String,
    subtitle: String,
    onClick: () -> Unit,
) {
    val spacing = DailyToolTheme.spacing
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 56.dp)
            .clickable(onClick = onClick)
            .padding(vertical = spacing.sm, horizontal = spacing.xs),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(spacing.md),
    ) {
        Surface(
            shape = MaterialTheme.shapes.medium,
            color = MaterialTheme.colorScheme.secondaryContainer,
            contentColor = MaterialTheme.colorScheme.onSecondaryContainer,
            modifier = Modifier.size(40.dp),
        ) {
            Icon(
                painter = painterResource(iconRes),
                contentDescription = null,
                modifier = Modifier.padding(8.dp),
            )
        }
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = title,
                style = MaterialTheme.typography.titleSmall,
                color = MaterialTheme.colorScheme.onSurface,
            )
            Text(
                text = subtitle,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Preview(name = "AttachMenuContent - Light", showBackground = true)
@Preview(name = "AttachMenuContent - Dark", uiMode = Configuration.UI_MODE_NIGHT_YES, showBackground = true)
@Composable
private fun AttachMenuContentPreview() {
    DailyToolTheme {
        Surface {
            AttachMenuContent(
                onPickPhotos = {},
                onPickCamera = {},
                onPickFiles = {},
            )
        }
    }
}
