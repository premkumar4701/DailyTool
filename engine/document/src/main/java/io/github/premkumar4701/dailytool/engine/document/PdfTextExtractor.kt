package io.github.premkumar4701.dailytool.engine.document

import android.os.ParcelFileDescriptor
import java.io.Closeable

enum class PdfError {
    PASSWORD_REQUIRED,
    WRONG_PASSWORD,
    CORRUPTED,
    IO_ERROR,
}

class PdfException(
    val error: PdfError,
    message: String,
    cause: Throwable? = null,
) : Exception(message, cause)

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
interface PdfTextExtractor : Closeable {
    @Throws(PdfException::class)
    fun open(fd: ParcelFileDescriptor, password: String? = null)

    val pageCount: Int

    @Throws(PdfException::class)
    fun extractPage(pageIndex: Int): PdfPageText

    override fun close()
}
