package io.github.premkumar4701.dailytool.ui.util

import android.content.Context
import android.content.Intent
import android.net.Uri

fun buildReportText(reasonLabel: String, note: String, replyText: String): String = buildString {
    appendLine("Reason: $reasonLabel")
    if (note.isNotBlank()) {
        appendLine("Note: ${note.trim()}")
    }
    appendLine()
    appendLine("Reported reply:")
    append(replyText)
}

fun launchReportEmail(context: Context, subject: String, body: String): Boolean {
    val intent = Intent(Intent.ACTION_SENDTO).apply {
        data = Uri.parse("mailto:")
        putExtra(Intent.EXTRA_SUBJECT, subject)
        putExtra(Intent.EXTRA_TEXT, body)
    }
    return runCatching { context.startActivity(intent) }.isSuccess
}
