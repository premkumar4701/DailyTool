package io.github.premkumar4701.dailytool.engine.document

import android.os.ParcelFileDescriptor

/**
 * [PdfTextExtractor] backed by prebuilt PDFium (`chromium/8230`, `162.0.8230.0`,
 * non-V8, non-XFA) via our thin JNI wrapper (`libdailytool_pdfium.so`).
 */
class PdfiumTextExtractor : PdfTextExtractor {
    private var handle: Long = 0L

    override val pageCount: Int
        get() {
            val h = handle
            if (h == 0L) return 0
            return PdfiumNative.nativePageCount(h).coerceAtLeast(0)
        }

    override fun open(fd: ParcelFileDescriptor, password: String?) {
        close()
        val outHandle = LongArray(1)
        val rc = PdfiumNative.nativeOpenFd(fd.fd, password, outHandle)
        when (rc) {
            PdfiumNative.RESULT_OK -> handle = outHandle[0]
            PdfiumNative.RESULT_PASSWORD_REQUIRED ->
                throw PdfException(PdfError.PASSWORD_REQUIRED, "PDF requires a password.")
            PdfiumNative.RESULT_WRONG_PASSWORD ->
                throw PdfException(PdfError.WRONG_PASSWORD, "Incorrect PDF password.")
            PdfiumNative.RESULT_IO_ERROR ->
                throw PdfException(PdfError.IO_ERROR, "Unable to read PDF file descriptor.")
            else ->
                throw PdfException(PdfError.CORRUPTED, "PDF is corrupted or unsupported (code=$rc).")
        }
    }

    override fun extractPage(pageIndex: Int): PdfPageText {
        val h = handle
        if (h == 0L) {
            throw PdfException(PdfError.IO_ERROR, "PDF document is not open.")
        }
        val raw = PdfiumNative.nativeExtractPage(h, pageIndex)
            ?: throw PdfException(PdfError.CORRUPTED, "Failed to extract page $pageIndex.")

        val codepoints = raw[0] as IntArray
        val boxes = raw[1] as FloatArray
        val flags = raw[2] as IntArray
        val pageSize = raw[3] as FloatArray
        val pageWidth = pageSize[0]
        val pageHeight = pageSize[1]

        val charCount = codepoints.size
        val chars = ArrayList<PdfCharBox>(charCount)
        for (i in 0 until charCount) {
            val bIdx = i * 4
            val f = flags[i]
            chars.add(
                PdfCharBox(
                    codepoint = codepoints[i],
                    left = boxes[bIdx],
                    top = boxes[bIdx + 1],
                    right = boxes[bIdx + 2],
                    bottom = boxes[bIdx + 3],
                    isGenerated = (f and 1) != 0,
                    isHyphen = (f and 2) != 0,
                    hasUnicodeMapError = (f and 4) != 0,
                )
            )
        }

        val layout = PdfTextLayout.build(chars, pageWidth, pageHeight)
        return PdfPageText(
            pageIndex = pageIndex,
            text = layout.text,
            chars = chars,
            pageWidth = pageWidth,
            pageHeight = pageHeight,
            columnCount = layout.columnCount,
            unicodeMapErrorCount = layout.unicodeMapErrorCount,
            ligatureCount = layout.ligatureCount,
            normalizedNbspCount = layout.normalizedNbspCount,
            strippedWordJoinerCount = layout.strippedWordJoinerCount,
        )
    }

    override fun close() {
        val h = handle
        if (h != 0L) {
            handle = 0L
            PdfiumNative.nativeClose(h)
        }
    }
}
