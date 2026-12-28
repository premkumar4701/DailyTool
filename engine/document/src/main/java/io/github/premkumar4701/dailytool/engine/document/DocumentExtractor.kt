package io.github.premkumar4701.dailytool.engine.document

import android.os.ParcelFileDescriptor
import io.github.premkumar4701.dailytool.core.storage.search.DocumentPage
import io.github.premkumar4701.dailytool.engine.document.docx.SaxDocxExtractor
import java.io.Closeable

/**
 * Canonical MIME types handled by the document extraction pipeline.
 */
object DocumentMimeTypes {
    const val PDF = "application/pdf"
    const val DOCX = "application/vnd.openxmlformats-officedocument.wordprocessingml.document"
    const val LEGACY_DOC = "application/msword"

    val SUPPORTED: Set<String> = setOf(PDF, DOCX)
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
    @Throws(DocumentException::class)
    fun createForMimeType(mimeType: String?): DocumentExtractor {
        val normalized = mimeType?.trim()?.lowercase()?.substringBefore(';')?.trim().orEmpty()
        return when (normalized) {
            DocumentMimeTypes.PDF -> PdfiumTextExtractor()
            DocumentMimeTypes.DOCX -> SaxDocxExtractor()
            DocumentMimeTypes.LEGACY_DOC -> throw DocumentException(
                DocumentError.UNSUPPORTED_FORMAT,
                "Legacy .doc format is not supported. Please convert or save the file as .docx or PDF."
            )
            else -> throw DocumentException(
                DocumentError.UNSUPPORTED_FORMAT,
                "Unsupported document format: ${normalized.ifBlank { "unknown" }}. Supported formats are PDF and DOCX."
            )
        }
    }

    fun isSupported(mimeType: String?): Boolean {
        val normalized = mimeType?.trim()?.lowercase()?.substringBefore(';')?.trim().orEmpty()
        return normalized in DocumentMimeTypes.SUPPORTED
    }
}
