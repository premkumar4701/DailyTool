package io.github.premkumar4701.dailytool.ui.util

import android.content.Context
import android.content.Intent
import androidx.core.content.FileProvider
import java.io.File

private const val SHARED_EXPORTS_DIR = "shared_exports"

/**
 * Copies a staged file into `cacheDir/shared_exports/` and opens the system share sheet
 * using a temporary `FileProvider` `content://` URI (zero storage or camera permissions).
 */
fun shareFileViaProvider(
    context: Context,
    sourcePath: String,
    mimeType: String,
    displayName: String,
): Boolean = runCatching {
    val src = File(sourcePath)
    if (!src.exists()) return false
    val shareDir = File(context.cacheDir, SHARED_EXPORTS_DIR).apply { mkdirs() }
    val safeName = displayName.replace(Regex("""[^a-zA-Z0-9._-]"""), "_").ifBlank { "dailytool_share.jpg" }
    val dest = File(shareDir, safeName)
    src.copyTo(dest, overwrite = true)

    val uri = FileProvider.getUriForFile(
        context,
        "${context.packageName}.fileprovider",
        dest,
    )
    val intent = Intent(Intent.ACTION_SEND).apply {
        type = mimeType
        putExtra(Intent.EXTRA_STREAM, uri)
        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    }
    context.startActivity(Intent.createChooser(intent, displayName))
    true
}.getOrDefault(false)

/**
 * Shares plain text via the system `ACTION_SEND` chooser without requiring any permission.
 */
fun sharePlainText(
    context: Context,
    text: String,
    subject: String,
): Boolean = runCatching {
    val intent = Intent(Intent.ACTION_SEND).apply {
        type = "text/plain"
        putExtra(Intent.EXTRA_SUBJECT, subject)
        putExtra(Intent.EXTRA_TEXT, text)
    }
    context.startActivity(Intent.createChooser(intent, subject))
    true
}.getOrDefault(false)
