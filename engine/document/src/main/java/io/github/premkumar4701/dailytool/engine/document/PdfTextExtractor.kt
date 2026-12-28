package io.github.premkumar4701.dailytool.engine.document

import android.os.ParcelFileDescriptor
import io.github.premkumar4701.dailytool.core.storage.search.DocumentPage

enum class PdfError {
    PASSWORD_REQUIRED,
    WRONG_PASSWORD,
    CORRUPTED,
    IO_ERROR;

    fun toDocumentError(): DocumentError = when (this) {
        PASSWORD_REQUIRED -> DocumentError.PASSWORD_REQUIRED
        WRONG_PASSWORD -> DocumentError.WRONG_PASSWORD
        CORRUPTED -> DocumentError.CORRUPTED
        IO_ERROR -> DocumentError.IO_ERROR
    }
}

class PdfException(
    val error: PdfError,
    message: String,
    cause: Throwable? = null,
) : DocumentException(error.toDocumentError(), message, cause)

data class PdfCharBox(
    val codepoint: Int,
    val left: Float,
    val top: Float,
    val right: Float,
    val bottom: Float,
    val isGenerated: Boolean = false,
    val isHyphen: Boolean = false,
    val hasUnicodeMapError: Boolean = false,
)

data class PdfPageText(
    val pageIndex: Int,
    val text: String,
    val chars: List<PdfCharBox>,
    val pageWidth: Float,
    val pageHeight: Float,
    val columnCount: Int = 1,
    val unicodeMapErrorCount: Int = 0,
    val ligatureCount: Int = 0,
    val normalizedNbspCount: Int = 0,
    val strippedWordJoinerCount: Int = 0,
)

/**
 * Abstraction over the underlying PDF text extraction library so engines
 * (e.g., PDFium) can be swapped or isolated in another process later.
 */
interface PdfTextExtractor : DocumentExtractor {
    override val supportedMimeTypes: Set<String>
        get() = setOf(DocumentMimeTypes.PDF)

    override val isLogicalPagination: Boolean
        get() = false

    override val warnings: List<DocumentWarning>
        get() = emptyList()

    override val metadata: DocumentMetadata
        get() = DocumentMetadata(isLogicalPagination = false)

    @Throws(PdfException::class)
    override fun open(fd: ParcelFileDescriptor, password: String?)

    override val pageCount: Int

    @Throws(PdfException::class)
    fun extractPage(pageIndex: Int): PdfPageText

    @Throws(PdfException::class)
    override fun extractPage(docId: String, pageIndex: Int): DocumentPage {
        val page = extractPage(pageIndex)
        return DocumentPage(
            docId = docId,
            pageNum = page.pageIndex + 1,
            text = page.text,
        )
    }

    @Throws(PdfException::class)
    override fun extractPages(docId: String): Sequence<DocumentPage> = sequence {
        val total = pageCount
        for (i in 0 until total) {
            yield(extractPage(docId, i))
        }
    }

    override fun close()
}
