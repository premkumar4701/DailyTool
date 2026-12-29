package io.github.premkumar4701.dailytool.engine.document.ingest

import android.graphics.Paint
import android.graphics.pdf.PdfDocument
import android.net.Uri
import android.os.Build
import android.os.ParcelFileDescriptor
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import io.github.premkumar4701.dailytool.core.storage.search.PageKind
import io.github.premkumar4701.dailytool.core.storage.search.SearchResult
import io.github.premkumar4701.dailytool.core.storage.search.SessionSearchStore
import io.github.premkumar4701.dailytool.engine.document.DocumentMimeTypes
import io.github.premkumar4701.dailytool.engine.document.DocumentType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.io.FileOutputStream
import java.nio.charset.StandardCharsets
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

@RunWith(AndroidJUnit4::class)
class DocumentIngestorInstrumentedTest {

    @Test
    fun ingests100PageDocxSearchesAndCleansUpOnCancel() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val tempDir = File(context.cacheDir, "task42_docx_${System.nanoTime()}").apply { mkdirs() }
        val docxFile = File(tempDir, "hundred_pages.docx")
        val dbFile = File(tempDir, SessionSearchStore.DEFAULT_DB_NAME)

        try {
            generate100PageDocx(docxFile)
            val store = SessionSearchStore(context, dbFile, batchSize = 20)
            try {
                val ingestor = DocumentIngestor()
                val res = ingestor.ingestUri(
                    context = context,
                    uri = Uri.fromFile(docxFile),
                    mimeType = DocumentMimeTypes.DOCX,
                    fileName = docxFile.name,
                    docId = "docx-100",
                    searchStore = store,
                )
                assertTrue("Expected Success, got $res", res is DocumentIngestResult.Success)
                val info = (res as DocumentIngestResult.Success).info
                assertEquals(DocumentType.DOCX, info.type)
                assertEquals(PageKind.SECTION, info.pageKind)
                assertEquals(100, info.unitCount)
                assertTrue(info.paragraphCount >= 200)
                assertTrue(info.pagesNeedingOcr.isEmpty())

                // Paragraph lookup (1-based global index)
                val p1 = store.getParagraph("docx-100", 1)
                assertNotNull(p1)
                assertEquals(PageKind.SECTION, p1!!.kind)
                assertEquals(1, p1.pageNum)
                assertTrue(p1.text.contains("Chapter 1"))

                // Exact phrase, amount, and regex search
                val hit = store.searchPhrase("aurora meridian") as SearchResult.Success
                assertEquals(listOf(42), hit.hits.map { it.pageNum })

                val amt = store.searchAmount("\$10,000") as SearchResult.Success
                assertEquals(listOf(10, 77), amt.hits.map { it.pageNum }.sorted())

                val rx = store.searchRegex("""INV-\d{4}-\d{3}""") as SearchResult.Success
                assertEquals(listOf(15, 65), rx.hits.map { it.pageNum }.sorted())

                // Cancel mid-stream MUST leave zero partial rows for that docId
                var seen = 0
                val cancelled = ingestor.ingestUri(
                    context = context,
                    uri = Uri.fromFile(docxFile),
                    mimeType = DocumentMimeTypes.DOCX,
                    fileName = docxFile.name,
                    docId = "docx-cancel",
                    searchStore = store,
                    isCancelled = { ++seen > 35 },
                )
                assertEquals(DocumentIngestResult.Cancelled, cancelled)
                assertEquals(null, store.getPageText("docx-cancel", 1))
                assertEquals(null, store.getPageText("docx-cancel", 20))
                assertEquals(null, store.getParagraph("docx-cancel", 1))
                // Original doc must remain untouched
                assertEquals(100, store.getPageCount())
            } finally {
                store.close()
            }
        } finally {
            tempDir.deleteRecursively()
        }
    }

    @Test
    fun ingests100PagePdfOnArm64MarksOcrPagesAndSearches() {
        assumeTrue(
            "libpdfium.so is arm64-v8a primary ABI only",
            Build.SUPPORTED_ABIS.firstOrNull() == "arm64-v8a"
        )
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val tempDir = File(context.cacheDir, "task42_pdf_${System.nanoTime()}").apply { mkdirs() }
        val pdfFile = File(tempDir, "hundred_pages.pdf")
        val dbFile = File(tempDir, SessionSearchStore.DEFAULT_DB_NAME)

        try {
            generate100PagePdf(pdfFile)
            val store = SessionSearchStore(context, dbFile, batchSize = 20)
            try {
                val ingestor = DocumentIngestor(ocrCharThreshold = 30)
                val res = ParcelFileDescriptor.open(pdfFile, ParcelFileDescriptor.MODE_READ_ONLY).use { pfd ->
                    ingestor.ingest(
                        docId = "pdf-100",
                        mimeType = DocumentMimeTypes.PDF,
                        fileName = pdfFile.name,
                        sink = SessionSearchStoreIndexSink(store),
                        openExtractor = { it.open(pfd, null) },
                    )
                }
                assertTrue("Expected Success, got $res", res is DocumentIngestResult.Success)
                val info = (res as DocumentIngestResult.Success).info
                assertEquals(DocumentType.PDF, info.type)
                assertEquals(PageKind.PAGE, info.pageKind)
                assertEquals(100, info.unitCount)
                assertEquals(listOf(1, 50), info.pagesNeedingOcr)

                val p = store.getParagraph("pdf-100", 1)
                assertNotNull(p)
                assertEquals(PageKind.PAGE, p!!.kind)

                val hit = store.searchPhrase("cobalt horizon") as SearchResult.Success
                assertEquals(listOf(33), hit.hits.map { it.pageNum })

                val rx = store.searchRegex("""DOC-\d{4}-\d{3}""") as SearchResult.Success
                assertEquals(listOf(88), rx.hits.map { it.pageNum })
            } finally {
                store.close()
            }
        } finally {
            tempDir.deleteRecursively()
        }
    }

    private fun generate100PageDocx(out: File) {
        ZipOutputStream(FileOutputStream(out)).use { zos ->
            zos.putNextEntry(ZipEntry("[Content_Types].xml"))
            zos.write(
                """<?xml version="1.0" encoding="UTF-8" standalone="yes"?><Types xmlns="http://schemas.openxmlformats.org/package/2006/content-types"><Default Extension="xml" ContentType="application/xml"/></Types>"""
                    .toByteArray(StandardCharsets.UTF_8)
            )
            zos.closeEntry()

            zos.putNextEntry(ZipEntry("word/document.xml"))
            val body = StringBuilder()
            body.append("""<?xml version="1.0" encoding="UTF-8" standalone="yes"?><w:document xmlns:w="http://schemas.openxmlformats.org/wordprocessingml/2006/main"><w:body>""")
            for (i in 1..100) {
                body.append("""<w:p><w:pPr><w:pStyle w:val="Heading1"/></w:pPr><w:r><w:t>Chapter $i Summary</w:t></w:r></w:p>""")
                val extra = when (i) {
                    10 -> " Escrow deposit equals \$10,000 payable upon signing."
                    15 -> " Invoice reference INV-2026-015 attached."
                    42 -> " Special code phrase aurora meridian recorded here."
                    65 -> " Invoice reference INV-2026-065 settled."
                    77 -> " Final payout is \$10,000."
                    else -> ""
                }
                body.append("""<w:p><w:r><w:t>Standard operational benchmark record for section $i covering FTS5 search latency and memory bounds.$extra</w:t></w:r></w:p>""")
                if (i < 100) {
                    body.append("""<w:p><w:r><w:br w:type="page"/></w:r></w:p>""")
                }
            }
            body.append("""<w:sectPr/></w:body></w:document>""")
            zos.write(body.toString().toByteArray(StandardCharsets.UTF_8))
            zos.closeEntry()
        }
    }

    private fun generate100PagePdf(out: File) {
        val doc = PdfDocument()
        val paint = Paint().apply { textSize = 12f }
        try {
            for (i in 1..100) {
                val info = PdfDocument.PageInfo.Builder(595, 842, i).create()
                val page = doc.startPage(info)
                val canvas = page.canvas
                when (i) {
                    1 -> canvas.drawText("Cover", 40f, 80f, paint) // < 30 chars -> NEEDS_OCR
                    50 -> Unit // blank page -> NEEDS_OCR
                    33 -> canvas.drawText("Page 33 contains the unique marker cobalt horizon for search verification.", 40f, 80f, paint)
                    88 -> canvas.drawText("Page 88 references document identifier DOC-2026-088 for regex verification.", 40f, 80f, paint)
                    else -> canvas.drawText("Page $i contains standard digital text for offline PDFium ingestion benchmarks.", 40f, 80f, paint)
                }
                doc.finishPage(page)
            }
            FileOutputStream(out).use { fos -> doc.writeTo(fos) }
        } finally {
            doc.close()
        }
    }
}
