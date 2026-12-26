package io.github.premkumar4701.dailytool.core.storage.session

/**
 * Produces safe, non-destructive "Save as new file" names (e.g. `photo.jpg` -> `photo_edited.jpg`)
 * so exported outputs never overwrite the user's original file.
 */
object SuggestedFileName {
    private const val DEFAULT_BASE_NAME = "output"
    private const val SUFFIX = "_edited"
    private const val MAX_BASE_LENGTH = 80
    private val UNSAFE_CHARS = Regex("""[/\\:*?"<>|\u0000-\u001F]""")

    fun forExport(
        originalDisplayName: String?,
        fallbackExtension: String? = null,
        mimeType: String? = null
    ): String {
        val cleaned = sanitizeRawName(originalDisplayName)
        val (base, ext) = splitNameAndExtension(cleaned)
        val finalExt = ext
            .ifBlank { fallbackExtension.orEmpty().trim().trimStart('.') }
            .ifBlank { extensionForMimeType(mimeType) }
            .lowercase()

        val safeBase = base
            .trim()
            .trimEnd('.')
            .take(MAX_BASE_LENGTH)
            .ifBlank { DEFAULT_BASE_NAME }

        return if (finalExt.isNotEmpty()) {
            "$safeBase$SUFFIX.$finalExt"
        } else {
            "$safeBase$SUFFIX"
        }
    }

    fun extractExtension(displayName: String?, mimeType: String? = null): String {
        val cleaned = sanitizeRawName(displayName)
        val (_, ext) = splitNameAndExtension(cleaned)
        return ext.ifBlank { extensionForMimeType(mimeType) }.lowercase()
    }

    fun extensionForMimeType(mimeType: String?): String = when (mimeType?.lowercase()?.substringBefore(';')?.trim()) {
        "image/jpeg", "image/jpg" -> "jpg"
        "image/png" -> "png"
        "image/webp" -> "webp"
        "image/heic" -> "heic"
        "image/heif" -> "heif"
        "application/pdf" -> "pdf"
        "text/plain" -> "txt"
        "text/markdown" -> "md"
        "application/vnd.openxmlformats-officedocument.wordprocessingml.document" -> "docx"
        else -> ""
    }

    private fun sanitizeRawName(raw: String?): String {
        if (raw.isNullOrBlank()) return ""
        val leaf = raw.substringAfterLast('/').substringAfterLast('\\')
        return leaf.replace(UNSAFE_CHARS, "_").trim()
    }

    private fun splitNameAndExtension(name: String): Pair<String, String> {
        if (name.isBlank()) return "" to ""
        val dotIndex = name.lastIndexOf('.')
        if (dotIndex <= 0) {
            // Either no extension or dotfile like ".hidden"
            return name.trimStart('.') to ""
        }
        if (dotIndex == name.lastIndex) {
            return name.substring(0, dotIndex) to ""
        }
        return name.substring(0, dotIndex) to name.substring(dotIndex + 1)
    }
}
