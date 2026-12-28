package io.github.premkumar4701.dailytool.engine.document

import io.github.premkumar4701.dailytool.engine.document.docx.SaxDocxExtractor
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

class DocumentExtractorFactoryTest {

    @Test
    fun selectsPdfExtractorForPdfMimeType() {
        val extractor = DocumentExtractorFactory.createForMimeType("application/pdf")
        assertTrue(extractor is PdfiumTextExtractor)
        assertFalse(extractor.isLogicalPagination)
        assertTrue(DocumentExtractorFactory.isSupported("application/pdf; charset=binary"))
        extractor.close()
    }

    @Test
    fun selectsSaxDocxExtractorForDocxMimeType() {
        val extractor = DocumentExtractorFactory.createForMimeType(DocumentMimeTypes.DOCX)
        assertTrue(extractor is SaxDocxExtractor)
        assertTrue(extractor.isLogicalPagination)
        assertTrue(DocumentExtractorFactory.isSupported(DocumentMimeTypes.DOCX))
        extractor.close()
    }

    @Test
    fun rejectsLegacyDocWithClearUnsupportedError() {
        try {
            DocumentExtractorFactory.createForMimeType("application/msword")
            fail("Expected DocumentException for legacy .doc")
        } catch (e: DocumentException) {
            assertEquals(DocumentError.UNSUPPORTED_FORMAT, e.documentError)
            assertTrue(e.message.orEmpty().contains(".doc", ignoreCase = true))
        }
        assertFalse(DocumentExtractorFactory.isSupported("application/msword"))
    }

    @Test
    fun rejectsUnknownMimeType() {
        try {
            DocumentExtractorFactory.createForMimeType("application/x-unknown")
            fail("Expected DocumentException for unknown MIME type")
        } catch (e: DocumentException) {
            assertEquals(DocumentError.UNSUPPORTED_FORMAT, e.documentError)
        }
    }
}
