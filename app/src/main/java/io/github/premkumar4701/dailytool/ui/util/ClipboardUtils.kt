package io.github.premkumar4701.dailytool.ui.util

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context

fun copyTextToClipboard(context: Context, label: String, text: String) {
    val clipboard = context.applicationContext
        .getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
        ?: return
    clipboard.setPrimaryClip(ClipData.newPlainText(label, text))
}
