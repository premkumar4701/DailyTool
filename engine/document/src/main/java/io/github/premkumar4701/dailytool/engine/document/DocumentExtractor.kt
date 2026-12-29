package io.github.premkumar4701.dailytool.engine.document

import android.os.ParcelFileDescriptor
import io.github.premkumar4701.dailytool.core.storage.search.DocumentPage
import io.github.premkumar4701.dailytool.engine.document.docx.SaxDocxExtractor
import io.github.premkumar4701.dailytool.engine.document.text.TextDocumentExtractor
import java.io.Closeable

/**
 * Canonical MIME types handled by the document extraction pipeline.
 */
object DocumentMimeTypes {
    const val PDF = "application/pdf"
    const val DOCX = "application/vnd.openxmlformats-officedocument.wordprocessingml.document"
    const val TXT = "text/plain"
    const val MARKDOWN = "text/markdown"
    const val X_MARKDOWN = "text/x-markdown"
    const val JPEG = "image/jpeg"
    const val JPG = "image/jpg"
    const val PNG = "image/png"
    const val WEBP = "image/webp"
    const val LEGACY_DOC = "application/msword"

    val IMAGE_TYPES: Set<String> = setOf(JPEG, JPG, PNG, WEBP)
    val SUPPORTED: Set<String> = setOf(PDF, DOCX, TXT, MARKDOWN, X_MARKDOWN) + IMAGE_TYPES
}

enum class DocumentType(val displayName: String) {
    PDF("PDF"),
    DOCX("DOCX"),
    TXT("TXT"),
    MARKDOWN("Markdown"),
    IMAGE_OCR("Scanned Image (OCR)")
}

enum class DocumentError {
    PASSWORD_REQUIRED,
    WRONG_PASSWORD,
    CORRUPTED,
    UNSUPPORTED_FORMAT,
    LIMIT_EXCEEDED,
    TIMEOUT,
    IO_ERROR,
}

open class DocumentException(
    val documentError: DocumentError,
    message: String,
    cause: Throwable? = null,
) : Exception(message, cause)

enum class DocumentWarningCode {
    TRACKED_CHANGES_PRESENT,
    ENTRIES_SKIPPED_OR_TRUNCATED,
    EXTRA_PARTS_TRUNCATED,
    PAGES_NEED_OCR,
    ENCODING_FALLBACK,
    OCR_APPROXIMATE_TEXT,
    OCR_AMOUNT_UNCERTAIN,
}

data class DocumentWarning(
    val code: DocumentWarningCode,
    val message: String,
)

data class DocumentMetadata(
    val hasTrackedChanges: Boolean = false,
    val isLogicalPagination: Boolean = false,
    val entryCount: Int = 0,
    val uncompressedBytesRead: Long = 0L,
    val headerCount: Int = 0,
    val footerCount: Int = 0,
    val footnoteCount: Int = 0,
    val detectedEncoding: String? = null,
)

/**
 * Shared abstraction over PDF and DOCX extractors so the document pipeline
 * can pick an implementation by MIME type and feed [DocumentPage] sections
 * directly into `SessionSearchStore` (FTS5) and summarization skills.
 */
interface DocumentExtractor : Closeable {
    val supportedMimeTypes: Set<String>

    /**
     * Number of pages/sections if known upfront, or `-1` for streaming formats
     * (e.g., DOCX) until [extractPages] finishes.
     */
    val pageCount: Int

    /**
     * True when pagination represents logical sections (~3,000 chars or explicit
     * page breaks) rather than physical fixed pages.
     */
    val isLogicalPagination: Boolean

    val warnings: List<DocumentWarning>

    val metadata: DocumentMetadata

    @Throws(DocumentException::class)
    fun open(fd: ParcelFileDescriptor, password: String? = null)

    /**
     * Streams extracted [DocumentPage] entries (1-indexed [DocumentPage.pageNum])
     * with bounded memory so large documents can be indexed incrementally.
     */
    @Throws(DocumentException::class)
    fun extractPages(docId: String): Sequence<DocumentPage>

    @Throws(DocumentException::class)
    fun extractPage(docId: String, pageIndex: Int): DocumentPage

    override fun close()
}

/**
 * Selects a [DocumentExtractor] by MIME type, failing with a clear error for
 * unsupported formats such as legacy `.doc` (`application/msword`).
 */
object DocumentExtractorFactory {
    fun resolveDocumentType(mimeType: String?, fileName: String? = null): DocumentType? {
        val normalized = normalizeMime(mimeType)
        when (normalized) {
            DocumentMimeTypes.PDF -> return DocumentType.PDF
            DocumentMimeTypes.DOCX -> return DocumentType.DOCX
            DocumentMimeTypes.MARKDOWN, DocumentMimeTypes.X_MARKDOWN -> return DocumentType.MARKDOWN
            DocumentMimeTypes.TXT -> {
                val ext = fileName?.substringAfterLast('.', "")?.lowercase().orEmpty()
                return if (ext == "md" || ext == "markdown") DocumentType.MARKDOWN else DocumentType.TXT
            }
            DocumentMimeTypes.JPEG, DocumentMimeTypes.JPG, DocumentMimeTypes.PNG, DocumentMimeTypes.WEBP ->
                return DocumentType.IMAGE_OCR
            DocumentMimeTypes.LEGACY_DOC -> return null
        }
        val ext = fileName?.substringAfterLast('.', "")?.lowercase().orEmpty()
        return when (ext) {
            "pdf" -> DocumentType.PDF
            "docx" -> DocumentType.DOCX
            "md", "markdown" -> DocumentType.MARKDOWN
            "txt" -> DocumentType.TXT
            "jpg", "jpeg", "png", "webp" -> DocumentType.IMAGE_OCR
            else -> null
        }
    }

    @Throws(DocumentException::class)
    fun createForMimeType(mimeType: String?, fileName: String? = null): DocumentExtractor {
        val normalized = normalizeMime(mimeType)
        val ext = fileName?.substringAfterLast('.', "")?.lowercase().orEmpty()
        if (normalized == DocumentMimeTypes.LEGACY_DOC || (normalized.isEmpty() && ext == "doc") || ext == "doc") {
            if (normalized != DocumentMimeTypes.DOCX && normalized != DocumentMimeTypes.PDF) {
                throw DocumentException(
                    DocumentError.UNSUPPORTED_FORMAT,
                    "Legacy .doc format is not supported. Please convert or save the file as .docx or PDF."
                )
            }
        }
        return when (resolveDocumentType(normalized, fileName)) {
            DocumentType.PDF -> PdfiumTextExtractor()
            DocumentType.DOCX -> SaxDocxExtractor()
            DocumentType.TXT -> TextDocumentExtractor(isMarkdown = false)
            DocumentType.MARKDOWN -> TextDocumentExtractor(isMarkdown = true)
            DocumentType.IMAGE_OCR -> throw DocumentException(
                DocumentError.UNSUPPORTED_FORMAT,
                "Image documents require the OCR bridge (PdfRendererOcrBridge)."
            )
            null -> throw DocumentException(
                DocumentError.UNSUPPORTED_FORMAT,
                "Unsupported document format: ${normalized.ifBlank { ext.ifBlank { "unknown" } }}. Supported formats are PDF, DOCX, TXT, Markdown, and scanned images (JPG/PNG)."
            )
        }
    }

    fun isSupported(mimeType: String?, fileName: String? = null): Boolean =
        resolveDocumentType(mimeType, fileName) != null

    private fun normalizeMime(mimeType: String?): String =
        mimeType?.trim()?.lowercase()?.substringBefore(';')?.trim().orEmpty()
}
