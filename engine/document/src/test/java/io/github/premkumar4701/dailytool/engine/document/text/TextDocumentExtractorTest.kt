package io.github.premkumar4701.dailytool.engine.document.text

import io.github.premkumar4701.dailytool.core.storage.search.DocumentParagraphIndex
import io.github.premkumar4701.dailytool.core.storage.search.PageKind
import io.github.premkumar4701.dailytool.engine.document.DocumentError
import io.github.premkumar4701.dailytool.engine.document.DocumentException
import io.github.premkumar4701.dailytool.engine.document.DocumentWarningCode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.io.ByteArrayInputStream
import java.nio.charset.Charset
import java.nio.charset.StandardCharsets

class TextDocumentExtractorTest {

    @Test
    fun detectsUtf8BomAndNormalizesLineEndings() {
        val raw = byteArrayOf(0xEF.toByte(), 0xBB.toByte(), 0xBF.toByte()) +
            "Alpha\r\nBeta\r\rGamma\nDelta".toByteArray(StandardCharsets.UTF_8)
        val extractor = TextDocumentExtractor(isMarkdown = true)
        val sections = extractor.extractFromStream("md-1") { ByteArrayInputStream(raw) }.toList()

        assertEquals(1, sections.size)
        assertEquals(PageKind.SECTION, sections[0].kind)
        assertEquals("UTF-8-BOM", extractor.metadata.detectedEncoding)
        assertEquals("Alpha\nBeta\nGamma\nDelta", sections[0].text)
        assertEquals(2, sections[0].paragraphs.size)
        assertEquals("Alpha\nBeta", sections[0].paragraphs[0].text)
        assertEquals("Gamma\nDelta", sections[0].paragraphs[1].text)
        assertEquals(1, sections[0].paragraphs[0].index)
        assertEquals(2, sections[0].paragraphs[1].index)
    }

    @Test
    fun detectsUtf16LeAndBeWithBom() {
        val leBytes = byteArrayOf(0xFF.toByte(), 0xFE.toByte()) +
            "Hello UTF-16LE résumé".toByteArray(StandardCharsets.UTF_16LE)
        val leExtractor = TextDocumentExtractor()
        val lePages = leExtractor.extractFromStream("le") { ByteArrayInputStream(leBytes) }.toList()
        assertEquals("UTF-16LE-BOM", leExtractor.metadata.detectedEncoding)
        assertEquals("Hello UTF-16LE résumé", lePages.single().text)

        val beBytes = byteArrayOf(0xFE.toByte(), 0xFF.toByte()) +
            "Hello UTF-16BE café".toByteArray(StandardCharsets.UTF_16BE)
        val beExtractor = TextDocumentExtractor()
        val bePages = beExtractor.extractFromStream("be") { ByteArrayInputStream(beBytes) }.toList()
        assertEquals("UTF-16BE-BOM", beExtractor.metadata.detectedEncoding)
        assertEquals("Hello UTF-16BE café", bePages.single().text)
    }

    @Test
    fun detectsUtf16HeuristicWithoutBomAndFallsBackToWindows1252() {
        val utf16NoBom = "Invoice total $1,971.50".toByteArray(StandardCharsets.UTF_16LE)
        val u16Extractor = TextDocumentExtractor()
        val u16Pages = u16Extractor.extractFromStream("u16") { ByteArrayInputStream(utf16NoBom) }.toList()
        assertEquals("UTF-16LE", u16Extractor.metadata.detectedEncoding)
        assertEquals("Invoice total $1,971.50", u16Pages.single().text)

        // Windows-1252 smart quotes (0x93, 0x94) and Euro sign (0x80) are invalid UTF-8 bytes
        val win1252Bytes = "Price: \u20AC50 \u201Cquoted\u201D".toByteArray(Charset.forName("windows-1252"))
        val wExtractor = TextDocumentExtractor()
        val wPages = wExtractor.extractFromStream("w1252") { ByteArrayInputStream(win1252Bytes) }.toList()
        assertEquals("windows-1252", wExtractor.metadata.detectedEncoding)
        assertEquals("Price: €50 “quoted”", wPages.single().text)
        assertTrue(wExtractor.warnings.any { it.code == DocumentWarningCode.ENCODING_FALLBACK })
    }

    @Test
    fun splitsLargeTextIntoLogicalSectionsWithGlobalParagraphIndexes() {
        val para = "Sentence about offline document ingestion and FTS5 indexing. ".repeat(15).trim()
        val full = (1..8).joinToString("\n\n") { "Paragraph $it: $para" }
        val extractor = TextDocumentExtractor(maxSectionChars = 2_000)
        val sections = extractor.extractFromStream("big-txt") {
            ByteArrayInputStream(full.toByteArray(StandardCharsets.UTF_8))
        }.toList()

        assertTrue("Expected >= 4 sections, got ${sections.size}", sections.size >= 4)
        assertTrue(sections.all { it.kind == PageKind.SECTION && it.text.length <= 2_000 })
        val index = DocumentParagraphIndex(sections)
        assertEquals(8, index.size)
        assertTrue(index.getParagraph(1)!!.text.startsWith("Paragraph 1:"))
        assertTrue(index.getParagraph(8)!!.text.startsWith("Paragraph 8:"))
        assertEquals(sections.last().pageNum, index.getPageNum(8))
    }

    @Test
    fun enforcesMaxFileSizeCapAndHandlesEmptyFile() {
        val smallCap = TextDocumentExtractor(maxFileBytes = 1024)
        val tooBig = ByteArray(2048) { 'A'.code.toByte() }
        try {
            val unused = smallCap.extractFromStream("big") { ByteArrayInputStream(tooBig) }.toList()
            fail("Expected LIMIT_EXCEEDED (got ${unused.size})")
        } catch (e: DocumentException) {
            assertEquals(DocumentError.LIMIT_EXCEEDED, e.documentError)
        }

        val empty = TextDocumentExtractor()
        assertTrue(empty.extractFromStream("empty") { ByteArrayInputStream(ByteArray(0)) }.toList().isEmpty())
        assertEquals(0, empty.pageCount)
    }
}
