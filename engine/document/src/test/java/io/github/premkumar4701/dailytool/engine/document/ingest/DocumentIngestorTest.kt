package io.github.premkumar4701.dailytool.engine.document.ingest

import android.os.ParcelFileDescriptor
import io.github.premkumar4701.dailytool.core.storage.search.DocumentPage
import io.github.premkumar4701.dailytool.core.storage.search.DocumentParagraph
import io.github.premkumar4701.dailytool.core.storage.search.IndexResult
import io.github.premkumar4701.dailytool.core.storage.search.PageKind
import io.github.premkumar4701.dailytool.engine.document.DocumentError
import io.github.premkumar4701.dailytool.engine.document.DocumentException
import io.github.premkumar4701.dailytool.engine.document.DocumentExtractor
import io.github.premkumar4701.dailytool.engine.document.DocumentMetadata
import io.github.premkumar4701.dailytool.engine.document.DocumentMimeTypes
import io.github.premkumar4701.dailytool.engine.document.DocumentType
import io.github.premkumar4701.dailytool.engine.document.DocumentWarning
import io.github.premkumar4701.dailytool.engine.document.DocumentWarningCode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class DocumentIngestorTest {

    private class FakeExtractor(
        override val supportedMimeTypes: Set<String>,
        override val isLogicalPagination: Boolean,
        private val pages: List<DocumentPage>,
        private val openError: DocumentException? = null,
        private val streamErrorAt: Pair<Int, DocumentException>? = null,
        override val warnings: List<DocumentWarning> = emptyList(),
        override val metadata: DocumentMetadata = DocumentMetadata(isLogicalPagination = isLogicalPagination),
    ) : DocumentExtractor {
        override val pageCount: Int = if (isLogicalPagination) -1 else pages.size
        var closed = false

        override fun open(fd: ParcelFileDescriptor, password: String?) {
            openError?.let { throw it }
        }

        override fun extractPages(docId: String): Sequence<DocumentPage> = sequence {
            pages.forEachIndexed { idx, p ->
                if (streamErrorAt != null && streamErrorAt.first == idx) {
                    throw streamErrorAt.second
                }
                yield(p.copy(docId = docId))
            }
        }

        override fun extractPage(docId: String, pageIndex: Int): DocumentPage = pages[pageIndex].copy(docId = docId)
        override fun close() { closed = true }
    }

    private class FakeSink(
        private val cancelAfter: Int = Int.MAX_VALUE,
    ) : DocumentIndexSink {
        val stored = mutableListOf<DocumentPage>()
        val deletedDocIds = mutableListOf<String>()

        override fun indexPages(
            pages: Sequence<DocumentPage>,
            totalPagesHint: Int,
            isCancelled: () -> Boolean,
            onProgress: (indexedUnits: Int, totalUnits: Int) -> Unit,
        ): IndexResult {
            var count = 0
            for (p in pages) {
                if (isCancelled() || count >= cancelAfter) {
                    return IndexResult.Cancelled
                }
                stored.add(p)
                count++
                onProgress(count, totalPagesHint)
            }
            return IndexResult.Success(pageCount = count, dbSizeBytes = count * 100L)
        }

        override fun deleteDocument(docId: String) {
            deletedDocIds.add(docId)
            stored.removeAll { it.docId == docId }
        }
    }

    @Test
    fun ingestsPdfAndMarksLowTextPagesNeedingOcr() {
        val pages = listOf(
            DocumentPage("d", 1, "Cover", PageKind.PAGE, listOf(DocumentParagraph(1, 1, PageKind.PAGE, "Cover"))),
            DocumentPage("d", 2, "This page has plenty of digital PDF text to search cleanly.", PageKind.PAGE, listOf(DocumentParagraph(2, 2, PageKind.PAGE, "This page has plenty of digital PDF text to search cleanly."))),
            DocumentPage("d", 3, "   \n  ", PageKind.PAGE, emptyList()),
        )
        val fake = FakeExtractor(setOf(DocumentMimeTypes.PDF), isLogicalPagination = false, pages = pages)
        val sink = FakeSink()
        val progress = mutableListOf<Pair<Int, Int>>()

        val ingestor = DocumentIngestor(ocrCharThreshold = 30, extractorFactory = { _, _ -> fake })
        val res = ingestor.ingest(
            docId = "pdf-1",
            mimeType = DocumentMimeTypes.PDF,
            fileName = "contract.pdf",
            sink = sink,
            openExtractor = {},
            onProgress = { done, total -> progress.add(done to total) },
        )

        assertTrue(res is DocumentIngestResult.Success)
        val info = (res as DocumentIngestResult.Success).info
        assertEquals(DocumentType.PDF, info.type)
        assertEquals(PageKind.PAGE, info.pageKind)
        assertEquals("pages", info.unitLabel)
        assertEquals(3, info.unitCount)
        assertEquals(2, info.paragraphCount)
        assertEquals(listOf(1, 3), info.pagesNeedingOcr)
        assertTrue(info.warnings.any { it.code == DocumentWarningCode.PAGES_NEED_OCR })
        assertEquals(listOf(1 to 3, 2 to 3, 3 to 3), progress)
        assertTrue(fake.closed)
    }

    @Test
    fun handlesPasswordRequiredAndWrongPasswordAndRetrySuccess() {
        val needPw = FakeExtractor(
            setOf(DocumentMimeTypes.PDF),
            isLogicalPagination = false,
            pages = emptyList(),
            openError = DocumentException(DocumentError.PASSWORD_REQUIRED, "Password required."),
        )
        val sink = FakeSink()
        val r1 = DocumentIngestor(extractorFactory = { _, _ -> needPw }).ingest(
            docId = "enc",
            mimeType = DocumentMimeTypes.PDF,
            fileName = "enc.pdf",
            sink = sink,
            openExtractor = { throw DocumentException(DocumentError.PASSWORD_REQUIRED, "Password required.") },
        )
        assertTrue(r1 is DocumentIngestResult.PasswordRequired)
        assertTrue(needPw.closed)

        val r2 = DocumentIngestor(extractorFactory = { _, _ -> needPw }).ingest(
            docId = "enc",
            mimeType = DocumentMimeTypes.PDF,
            fileName = "enc.pdf",
            sink = sink,
            openExtractor = { throw DocumentException(DocumentError.WRONG_PASSWORD, "Wrong password.") },
        )
        assertTrue(r2 is DocumentIngestResult.WrongPassword)

        val unlocked = FakeExtractor(
            setOf(DocumentMimeTypes.PDF),
            isLogicalPagination = false,
            pages = listOf(DocumentPage("enc", 1, "Unlocked confidential invoice total $12,345.67.", PageKind.PAGE)),
        )
        val r3 = DocumentIngestor(extractorFactory = { _, _ -> unlocked }).ingest(
            docId = "enc",
            mimeType = DocumentMimeTypes.PDF,
            fileName = "enc.pdf",
            sink = sink,
            openExtractor = {},
        )
        assertTrue(r3 is DocumentIngestResult.Success)
        assertEquals(1, sink.stored.size)
    }

    @Test
    fun cancelMidStreamCleansUpPartialIndexRows() {
        val pages = (1..20).map {
            DocumentPage("doc-c", it, "Section $it content.", PageKind.SECTION)
        }
        val fake = FakeExtractor(
            setOf(DocumentMimeTypes.DOCX),
            isLogicalPagination = true,
            pages = pages,
            warnings = listOf(DocumentWarning(DocumentWarningCode.TRACKED_CHANGES_PRESENT, "Tracked changes present.")),
            metadata = DocumentMetadata(hasTrackedChanges = true, isLogicalPagination = true),
        )
        val sink = FakeSink(cancelAfter = 5)
        val res = DocumentIngestor(extractorFactory = { _, _ -> fake }).ingest(
            docId = "doc-c",
            mimeType = DocumentMimeTypes.DOCX,
            fileName = "report.docx",
            sink = sink,
            openExtractor = {},
        )
        assertEquals(DocumentIngestResult.Cancelled, res)
        assertTrue("Expected partial index rows deleted on cancel", sink.stored.isEmpty())
        assertTrue(sink.deletedDocIds.contains("doc-c"))
        assertTrue(fake.closed)
    }

    @Test
    fun rejectsLegacyDocClearly() {
        val sink = FakeSink()
        val res = DocumentIngestor().ingest(
            docId = "old",
            mimeType = DocumentMimeTypes.LEGACY_DOC,
            fileName = "old.doc",
            sink = sink,
            openExtractor = {},
        )
        assertTrue(res is DocumentIngestResult.Error)
        val err = res as DocumentIngestResult.Error
        assertEquals(DocumentError.UNSUPPORTED_FORMAT, err.error)
        assertTrue(err.message.contains(".doc", ignoreCase = true))
    }
}
