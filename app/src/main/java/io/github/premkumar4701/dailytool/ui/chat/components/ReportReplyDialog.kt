package io.github.premkumar4701.dailytool.ui.chat.components

import android.content.res.Configuration
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.tooling.preview.Preview
import io.github.premkumar4701.dailytool.R
import io.github.premkumar4701.dailytool.core.designsystem.theme.DailyToolTheme
import io.github.premkumar4701.dailytool.ui.chat.model.ReportReason

@Composable
fun ReportReplyDialog(
    selectedReason: ReportReason,
    note: String,
    onReasonSelected: (ReportReason) -> Unit,
    onNoteChange: (String) -> Unit,
    onCopyReport: () -> Unit,
    onSendEmail: () -> Unit,
    onDismiss: () -> Unit,
) {
    val spacing = DailyToolTheme.spacing
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(text = stringResource(R.string.chat_report_title)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(spacing.xs)) {
                Text(
                    text = stringResource(R.string.chat_report_privacy_note),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                ReportReason.entries.forEach { reason ->
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = spacing.minTouchTarget)
                            .clickable { onReasonSelected(reason) },
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        RadioButton(
                            selected = selectedReason == reason,
                            onClick = { onReasonSelected(reason) },
                        )
                        Text(
                            text = stringResource(reason.labelRes),
                            style = MaterialTheme.typography.bodyMedium,
                        )
                    }
                }
                OutlinedTextField(
                    value = note,
                    onValueChange = onNoteChange,
                    label = { Text(text = stringResource(R.string.chat_report_note_hint)) },
                    modifier = Modifier.fillMaxWidth(),
                    maxLines = 3,
                )
            }
        },
        confirmButton = {
            Row(horizontalArrangement = Arrangement.spacedBy(spacing.xs)) {
                TextButton(onClick = onSendEmail) {
                    Text(text = stringResource(R.string.chat_report_email))
                }
                Button(onClick = onCopyReport) {
                    Text(text = stringResource(R.string.chat_report_copy))
                }
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(text = stringResource(R.string.dialog_cancel))
            }
        },
    )
}

@Preview(name = "ReportReplyDialog - Light", showBackground = true)
@Preview(name = "ReportReplyDialog - Dark", uiMode = Configuration.UI_MODE_NIGHT_YES, showBackground = true)
@Composable
private fun ReportReplyDialogPreview() {
    DailyToolTheme {
        ReportReplyDialog(
            selectedReason = ReportReason.INACCURATE,
            note = "Wrong calculation result.",
            onReasonSelected = {},
            onNoteChange = {},
            onCopyReport = {},
            onSendEmail = {},
            onDismiss = {},
        )
    }
}
