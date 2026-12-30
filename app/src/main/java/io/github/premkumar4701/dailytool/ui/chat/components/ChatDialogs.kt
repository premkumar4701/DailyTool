package io.github.premkumar4701.dailytool.ui.chat.components

import android.content.res.Configuration
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.tooling.preview.Preview
import io.github.premkumar4701.dailytool.R
import io.github.premkumar4701.dailytool.core.designsystem.component.WarningBanner
import io.github.premkumar4701.dailytool.core.designsystem.theme.DailyToolTheme

@Composable
fun NewChatDiscardDialog(
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
    title: String = stringResource(R.string.dialog_new_chat_title),
    body: String = stringResource(R.string.dialog_new_chat_body),
    confirmLabel: String = stringResource(R.string.dialog_new_chat_confirm),
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(text = title) },
        text = { Text(text = body) },
        confirmButton = {
            Button(onClick = onConfirm) {
                Text(text = confirmLabel)
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(text = stringResource(R.string.dialog_cancel))
            }
        },
    )
}

@Composable
fun PasswordPromptDialog(
    fileName: String,
    isWrongPassword: Boolean,
    password: String,
    onPasswordChange: (String) -> Unit,
    onSubmit: () -> Unit,
    onDismiss: () -> Unit,
) {
    val spacing = DailyToolTheme.spacing
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(text = stringResource(R.string.dialog_password_title)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(spacing.sm)) {
                Text(text = fileName, style = MaterialTheme.typography.titleSmall)
                if (isWrongPassword) {
                    WarningBanner(message = stringResource(R.string.dialog_password_wrong))
                }
                OutlinedTextField(
                    value = password,
                    onValueChange = onPasswordChange,
                    label = { Text(text = stringResource(R.string.dialog_password_hint)) },
                    singleLine = true,
                    visualTransformation = PasswordVisualTransformation(),
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        },
        confirmButton = {
            Button(
                onClick = onSubmit,
                enabled = password.isNotEmpty(),
            ) {
                Text(text = stringResource(R.string.dialog_password_submit))
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(text = stringResource(R.string.dialog_cancel))
            }
        },
    )
}

@Composable
fun LargeFillConfirmationDialog(
    areaSummary: String,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(text = stringResource(R.string.dialog_large_fill_title)) },
        text = { Text(text = areaSummary) },
        confirmButton = {
            Button(onClick = onConfirm) {
                Text(text = stringResource(R.string.dialog_large_fill_confirm))
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(text = stringResource(R.string.dialog_cancel))
            }
        },
    )
}

@Preview(name = "NewChatDiscardDialog", showBackground = true)
@Composable
private fun NewChatDiscardDialogPreview() {
    DailyToolTheme {
        NewChatDiscardDialog(onConfirm = {}, onDismiss = {})
    }
}

@Preview(name = "PasswordPromptDialog - Wrong", uiMode = Configuration.UI_MODE_NIGHT_YES, showBackground = true)
@Composable
private fun PasswordPromptDialogPreview() {
    DailyToolTheme {
        PasswordPromptDialog(
            fileName = "statement.pdf",
            isWrongPassword = true,
            password = "",
            onPasswordChange = {},
            onSubmit = {},
            onDismiss = {},
        )
    }
}

@Preview(name = "LargeFillConfirmationDialog", showBackground = true)
@Composable
private fun LargeFillConfirmationDialogPreview() {
    DailyToolTheme {
        LargeFillConfirmationDialog(
            areaSummary = "Selected area (420×380 px) is large for this 1200×1600 px photo.",
            onConfirm = {},
            onDismiss = {},
        )
    }
}
