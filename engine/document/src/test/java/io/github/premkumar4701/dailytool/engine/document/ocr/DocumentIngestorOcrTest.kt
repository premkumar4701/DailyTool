package io.github.premkumar4701.dailytool.engine.document.ocr

import android.os.ParcelFileDescriptor
import io.github.premkumar4701.dailytool.core.storage.search.DocumentPage
import io.github.premkumar4701.dailytool.core.storage.search.DocumentParagraph
import io.github.premkumar4701.dailytool.core.storage.search.IndexResult
import io.github.premkumar4701.dailytool.core.storage.search.OCR_VERIFICATION_NOTICE
import io.github.premkumar4701.dailytool.core.storage.search.PageKind
import io.github.premkumar4701.dailytool.core.storage.search.PatchEligibility
import io.github.premkumar4701.dailytool.core.storage.search.TextProvenance
import io.github.premkumar4701.dailytool.core.storage.search.checkPatchEligibility
import io.github.premkumar4701.dailytool.engine.document.DocumentExtractor
import io.github.premkumar4701.dailytool.engine.document.DocumentMetadata
import io.github.premkumar4701.dailytool.engine.document.DocumentMimeTypes
import io.github.premkumar4701.dailytool.engine.document.DocumentType
import io.github.premkumar4701.dailytool.engine.document.DocumentWarning
import io.github.premkumar4701.dailytool.engine.document.DocumentWarningCode
import io.github.premkumar4701.dailytool.engine.document.ingest.DocumentIndexSink
import io.github.premkumar4701.dailytool.engine.document.ingest.DocumentIngestResult
import io.github.premkumar4701.dailytool.engine.document.ingest.DocumentIngestor
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DocumentIngestorOcrTest {

    private class FakePdfExtractor(private val pages: List<DocumentPage>) : DocumentExtractor {
        override val supportedMimeTypes = setOf(DocumentMimeTypes.PDF)
        override val pageCount = pages.size
        override val isLogicalPagination = false
        override val warnings = emptyList<DocumentWarning>()
        override val metadata = DocumentMetadata(isLogicalPagination = false)
        override fun open(fd: ParcelFileDescriptor, password: String?) = Unit
        override fun extractPages(docId: String): Sequence<DocumentPage> = pages.asSequence().map { it.copy(docId = docId) }
        override fun extractPage(docId: String, pageIndex: Int): DocumentPage = pages[pageIndex].copy(docId = docId)
        override fun close() = Unit
    }

    private class FakeOcrBridge(
        private val pdfResults: Map<Int, OcrPageResult>,
        private val imageResult: OcrPageResult? = null,
    ) : PageOcrBridge {
        override fun ocrPdfPage(
            pageIndex: Int,
            pageNum: Int,
            totalPages: Int,
            isCancelled: () -> Boolean,
        ): OcrPageResult? = if (isCancelled()) null else pdfResults[pageNum]

        override fun ocrImage(isCancelled: () -> Boolean): OcrPageResult? =
            if (isCancelled()) null else imageResult

        override fun close() = Unit
    }

    private class MemorySink : DocumentIndexSink {
        val pages = mutableListOf<DocumentPage>()
        override fun indexPages(
            pages: Sequence<DocumentPage>,
            totalPagesHint: Int,
            isCancelled: () -> Boolean,
            onProgress: (indexedUnits: Int, totalUnits: Int) -> Unit,
        ): IndexResult {
            var c = 0
            for (p in pages) {
                if (isCancelled()) return IndexResult.Cancelled
                this.pages.add(p)
                c++
                onProgress(c, totalPagesHint)
            }
            return IndexResult.Success(c, c * 100L)
        }
        override fun deleteDocument(docId: String) {
            pages.removeAll { it.docId == docId }
        }
    }

    @Test
    fun ocrsLowTextPdfPagesPreservesDigitalAndEnforcesSmartPatchGuard() {
        val digitalPage = DocumentPage(
            "d",
            1,
            "Digital contract text exceeding thirty characters cleanly.",
            PageKind.PAGE,
            listOf(DocumentParagraph(1, 1, PageKind.PAGE, "Digital contract text exceeding thirty characters cleanly.")),
            provenance = TextProvenance.DIGITAL,
        )
        val scannedPage = DocumentPage("d", 2, "", PageKind.PAGE, emptyList())
        val sink = MemorySink()
        val messages = mutableListOf<String>()

        val bridge = FakeOcrBridge(
            mapOf(
                2 to OcrPageResult(
                    pageNum = 2,
                    text = "Scanned receipt total 7149.52 dated 19/12/2026",
                    lines = listOf(
                        OcrCleanedLine(
                            "Scanned receipt total 7149.52 dated 19/12/2026",
                            setOf(OcrLineFlag.OCR_APPROXIMATE, OcrLineFlag.AMOUNT_UNCERTAIN)
                        )
                    ),
                    rotationUsed = 0,
                    score = 100.0,
                    columnCount = 1,
                    hasUncertainAmount = true,
                    confidence = 0.85f,
                )
            )
        )

        val res = DocumentIngestor(
            ocrCharThreshold = 30,
            extractorFactory = { _, _ -> FakePdfExtractor(listOf(digitalPage, scannedPage)) },
        ).ingest(
            docId = "mixed-pdf",
            mimeType = DocumentMimeTypes.PDF,
            fileName = "mixed.pdf",
            sink = sink,
            openExtractor = {},
            ocrBridge = bridge,
            onStatusMessage = { messages.add(it) },
        )

        assertTrue(res is DocumentIngestResult.Success)
        val info = (res as DocumentIngestResult.Success).info
        assertEquals(listOf(2), info.ocrProcessedPages)
        assertTrue(info.pagesNeedingOcr.isEmpty())
        assertTrue(info.containsOcrText)
        assertTrue(info.hasUncertainAmounts)
        assertTrue(messages.contains("OCR page 2 of 2"))
        assertTrue(info.warnings.any { it.code == DocumentWarningCode.OCR_APPROXIMATE_TEXT && it.message == OCR_VERIFICATION_NOTICE })
        assertTrue(info.warnings.any { it.code == DocumentWarningCode.OCR_AMOUNT_UNCERTAIN })

        // Verify Smart Patch type-system guard
        val pDigital = sink.pages[0].paragraphs.single()
        val pOcr = sink.pages[1].paragraphs.single()
        assertFalse(pDigital.isOcrDerived)
        assertTrue(pOcr.isOcrDerived)
        assertEquals(2, pOcr.index)
        assertTrue(pDigital.checkPatchEligibility() is PatchEligibility.Allowed)
        assertTrue(pOcr.checkPatchEligibility() is PatchEligibility.RefusedOcrOnly)
    }

    @Test
    fun ingestsImageDocumentAsOcrPageWithNotice() {
        val sink = MemorySink()
        val bridge = FakeOcrBridge(
            pdfResults = emptyMap(),
            imageResult = OcrPageResult(
                pageNum = 1,
                text = "Bill No 42\n\nTotal 1,971.50",
                lines = emptyList(),
                rotationUsed = 90,
                score = 50.0,
                columnCount = 1,
                hasUncertainAmount = false,
                confidence = 0.88f,
            ),
        )
        val res = DocumentIngestor().ingestImage(
            docId = "photo-doc",
            sink = sink,
            ocrBridge = bridge,
        )
        assertTrue(res is DocumentIngestResult.Success)
        val info = (res as DocumentIngestResult.Success).info
        assertEquals(DocumentType.IMAGE_OCR, info.type)
        assertTrue(info.containsOcrText)
        assertEquals(2, info.paragraphCount)
        assertTrue(sink.pages.single().isOcrDerived)
        assertTrue(sink.pages.single().paragraphs.all { it.isOcrDerived })
    }
}
