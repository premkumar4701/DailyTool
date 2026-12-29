package io.github.premkumar4701.dailytool.engine.document.docx

import io.github.premkumar4701.dailytool.core.storage.search.DocumentParagraphIndex
import io.github.premkumar4701.dailytool.core.storage.search.PageKind
import io.github.premkumar4701.dailytool.engine.document.DocumentError
import io.github.premkumar4701.dailytool.engine.document.DocumentException
import io.github.premkumar4701.dailytool.engine.document.DocumentWarningCode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import org.kxml2.io.KXmlParser
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.nio.charset.StandardCharsets
import java.util.zip.Deflater
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

class SaxDocxExtractorTest {

    private fun newExtractor(
        limits: DocxSafetyLimits = DocxSafetyLimits(),
        clockNanos: () -> Long = { System.nanoTime() },
    ) = SaxDocxExtractor(
        limits = limits,
        parserFactory = { KXmlParser() },
        clockNanos = clockNanos,
    )

    private fun buildDocx(
        documentXml: String,
        extraEntries: Map<String, ByteArray> = emptyMap(),
        compressionLevel: Int = Deflater.DEFAULT_COMPRESSION,
    ): ByteArray {
        val baos = ByteArrayOutputStream()
        ZipOutputStream(baos).use { zos ->
            zos.setLevel(compressionLevel)
            writeEntry(
                zos,
                "[Content_Types].xml",
                """<?xml version="1.0" encoding="UTF-8" standalone="yes"?>
                <Types xmlns="http://schemas.openxmlformats.org/package/2006/content-types">
                  <Default Extension="xml" ContentType="application/xml"/>
                </Types>""".toByteArray(StandardCharsets.UTF_8)
            )
            writeEntry(zos, "word/document.xml", documentXml.toByteArray(StandardCharsets.UTF_8))
            for ((name, bytes) in extraEntries) {
                writeEntry(zos, name, bytes)
            }
        }
        return baos.toByteArray()
    }

    private fun writeEntry(zos: ZipOutputStream, name: String, data: ByteArray) {
        val entry = ZipEntry(name)
        zos.putNextEntry(entry)
        zos.write(data)
        zos.closeEntry()
    }

    private fun wrapDocBody(bodyContent: String): String =
        "<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?>\n" +
            "<w:document xmlns:w=\"http://schemas.openxmlformats.org/wordprocessingml/2006/main\">\n" +
            "<w:body>\n$bodyContent\n<w:sectPr/>\n</w:body>\n</w:document>"

    @Test
    fun extractsHeadingsListsTableLineBreaksTabsFootnotesAndHeadersFooters() {
        val docXml = wrapDocBody(
            """
            <w:p>
              <w:pPr><w:pStyle w:val="Heading1"/></w:pPr>
              <w:r><w:t>Project Charter</w:t></w:r>
            </w:p>
            <w:p>
              <w:pPr><w:outlineLvl w:val="1"/></w:pPr>
              <w:r><w:t>Scope Overview</w:t></w:r>
            </w:p>
            <w:p>
              <w:r><w:t>Line one</w:t><w:br/><w:t>Line two</w:t><w:tab/><w:t>After tab</w:t></w:r>
            </w:p>
            <w:p>
              <w:pPr><w:numPr><w:ilvl w:val="0"/><w:numId w:val="1"/></w:numPr></w:pPr>
              <w:r><w:t>First item</w:t></w:r>
            </w:p>
            <w:p>
              <w:pPr><w:numPr><w:ilvl w:val="1"/><w:numId w:val="1"/></w:numPr></w:pPr>
              <w:r><w:t>Nested item</w:t></w:r>
            </w:p>
            <w:tbl>
              <w:tr>
                <w:tc><w:p><w:r><w:t>Item</w:t></w:r></w:p></w:tc>
                <w:tc><w:p><w:r><w:t>Amount</w:t></w:r></w:p></w:tc>
              </w:tr>
              <w:tr>
                <w:tc><w:p><w:r><w:t>Consulting</w:t></w:r></w:p></w:tc>
                <w:tc>
                  <w:p><w:r><w:t>$10,000.00</w:t></w:r></w:p>
                  <w:p><w:r><w:t>Net 30</w:t></w:r></w:p>
                </w:tc>
              </w:tr>
            </w:tbl>
            """.trimIndent()
        )

        val headerXml = "<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n" +
            "<w:hdr xmlns:w=\"http://schemas.openxmlformats.org/wordprocessingml/2006/main\">" +
            "<w:p><w:r><w:t>Confidential Header</w:t></w:r></w:p></w:hdr>"

        val footerXml = "<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n" +
            "<w:ftr xmlns:w=\"http://schemas.openxmlformats.org/wordprocessingml/2006/main\">" +
            "<w:p><w:r><w:t>Page Footer Note</w:t></w:r></w:p></w:ftr>"

        val footnotesXml = "<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n" +
            "<w:footnotes xmlns:w=\"http://schemas.openxmlformats.org/wordprocessingml/2006/main\">" +
            "<w:footnote w:type=\"separator\" w:id=\"-1\"><w:p><w:r><w:separator/></w:r></w:p></w:footnote>" +
            "<w:footnote w:id=\"1\"><w:p><w:r><w:t>See Appendix A for terms.</w:t></w:r></w:p></w:footnote>" +
            "</w:footnotes>"

        val docx = buildDocx(
            docXml,
            extraEntries = mapOf(
                "word/header1.xml" to headerXml.toByteArray(StandardCharsets.UTF_8),
                "word/header2.xml" to headerXml.toByteArray(StandardCharsets.UTF_8), // duplicate deduped
                "word/footer1.xml" to footerXml.toByteArray(StandardCharsets.UTF_8),
                "word/footnotes.xml" to footnotesXml.toByteArray(StandardCharsets.UTF_8),
            )
        )

        val extractor = newExtractor()
        val pages = extractor.extractFromStream("doc-1") { ByteArrayInputStream(docx) }.toList()
        val fullText = pages.joinToString("\n") { it.text }

        assertEquals(1, pages.first().pageNum)
        assertEquals("doc-1", pages.first().docId)
        assertTrue(fullText.contains("# Project Charter"))
        assertTrue(fullText.contains("## Scope Overview"))
        assertTrue(fullText.contains("Line one\nLine two\tAfter tab"))
        assertTrue(fullText.contains("- First item"))
        assertTrue(fullText.contains("  - Nested item"))
        assertTrue(fullText.contains("Item | Amount"))
        assertTrue(fullText.contains("Consulting | \$10,000.00; Net 30"))
        assertTrue(fullText.contains("[Headers]\nConfidential Header"))
        assertTrue(fullText.contains("[Footers]\nPage Footer Note"))
        assertTrue(fullText.contains("[Footnotes]\n[1] See Appendix A for terms."))
        assertFalse(extractor.metadata.hasTrackedChanges)
        assertEquals(1, extractor.metadata.headerCount)
        assertEquals(1, extractor.metadata.footerCount)
        assertEquals(1, extractor.metadata.footnoteCount)
    }

    @Test
    fun handlesTrackedChangesByKeepingInsertionsAndIgnoringDeletions() {
        val docXml = wrapDocBody(
            """
            <w:p>
              <w:r><w:t>Payment is due within </w:t></w:r>
              <w:del w:id="1" w:author="Reviewer">
                <w:r><w:delText>fifteen</w:delText></w:r>
              </w:del>
              <w:ins w:id="2" w:author="Author">
                <w:r><w:t>thirty</w:t></w:r>
              </w:ins>
              <w:r><w:t> days.</w:t></w:r>
            </w:p>
            <w:p>
              <w:r><w:t>Keep </w:t></w:r>
              <w:del w:id="3" w:author="Reviewer">
                <w:r><w:t>legacy clause text</w:t></w:r>
              </w:del>
              <w:r><w:t>this clause.</w:t></w:r>
            </w:p>
            """.trimIndent()
        )

        val extractor = newExtractor()
        val pages = extractor.extractFromStream("doc-tc") {
            ByteArrayInputStream(buildDocx(docXml))
        }.toList()
        val fullText = pages.joinToString("\n") { it.text }

        assertTrue(fullText.contains("Payment is due within thirty days."))
        assertFalse(fullText.contains("fifteen"))
        assertTrue(fullText.contains("Keep this clause."))
        assertFalse(fullText.contains("legacy clause text"))
        assertTrue(extractor.metadata.hasTrackedChanges)
        assertTrue(
            extractor.warnings.any {
                it.code == DocumentWarningCode.TRACKED_CHANGES_PRESENT &&
                    it.message.contains("tracked changes present", ignoreCase = true)
            }
        )
    }

    @Test
    fun splitsIntoLogicalSectionsBySizeAndExplicitPageBreak() {
        val paragraphText = "Lorem ipsum dolor sit amet, consectetur adipiscing elit. ".repeat(15).trim()
        val body = buildString {
            repeat(6) { idx ->
                append("<w:p><w:r><w:t>Para $idx: $paragraphText</w:t></w:r></w:p>")
            }
            append("<w:p><w:r><w:br w:type=\"page\"/></w:r></w:p>")
            append("<w:p><w:r><w:t>After explicit page break.</w:t></w:r></w:p>")
        }
        val docx = buildDocx(wrapDocBody(body))

        val extractor = newExtractor()
        val pages = extractor.extractFromStream("doc-sec") { ByteArrayInputStream(docx) }.toList()

        assertTrue("Expected at least 3 sections, got ${pages.size}", pages.size >= 3)
        assertEquals((1..pages.size).toList(), pages.map { it.pageNum })
        assertTrue(pages.last().text.contains("After explicit page break."))
        assertTrue(pages.dropLast(1).all { it.text.length <= 3_000 })
        assertEquals(pages.size, extractor.pageCount)
    }

    @Test
    fun rejectsEmptyFileAndHandlesEmptyDocBody() {
        val extractor = newExtractor()
        try {
            val unused = extractor.extractFromStream("empty") { ByteArrayInputStream(ByteArray(0)) }.toList()
            fail("Expected CORRUPTED error on 0-byte file (got ${unused.size})")
        } catch (e: DocumentException) {
            assertEquals(DocumentError.CORRUPTED, e.documentError)
        }

        val emptyBodyDocx = buildDocx(wrapDocBody(""))
        val pages = extractor.extractFromStream("empty-body") {
            ByteArrayInputStream(emptyBodyDocx)
        }.toList()
        assertTrue(pages.isEmpty())
        assertEquals(0, extractor.pageCount)
    }

    @Test
    fun rejectsMalformedXmlWithCorruptedError() {
        val malformed = """
            <?xml version="1.0" encoding="UTF-8"?>
            <w:document xmlns:w="http://schemas.openxmlformats.org/wordprocessingml/2006/main">
              <w:body><w:p><w:r><w:t>Unclosed tag</w:body>
            </w:document>
        """.trimIndent()
        val docx = buildDocx(malformed)

        val extractor = newExtractor()
        try {
            val unused = extractor.extractFromStream("bad-xml") { ByteArrayInputStream(docx) }.toList()
            fail("Expected CORRUPTED error on malformed XML (got ${unused.size})")
        } catch (e: DocumentException) {
            assertEquals(DocumentError.CORRUPTED, e.documentError)
        }
    }

    @Test
    fun rejectsZipBombByCompressionRatioAndEntryCountAndSize() {
        // 1. High compression ratio bomb (~2 MB of zeros compresses to ~2 KB)
        val bombBody = wrapDocBody("<w:p><w:r><w:t>${"A".repeat(2 * 1024 * 1024)}</w:t></w:r></w:p>")
        val bombDocx = buildDocx(bombBody, compressionLevel = Deflater.BEST_COMPRESSION)
        val ratioExtractor = newExtractor(
            DocxSafetyLimits(
                maxCompressionRatio = 20,
                minBytesForRatioCheck = 32L * 1024,
            )
        )
        try {
            val unused = ratioExtractor.extractFromStream("bomb-ratio") { ByteArrayInputStream(bombDocx) }.toList()
            fail("Expected LIMIT_EXCEEDED for zip bomb ratio (got ${unused.size})")
        } catch (e: DocumentException) {
            assertEquals(DocumentError.LIMIT_EXCEEDED, e.documentError)
        }

        // 2. Too many entries
        val manyExtras = (1..15).associate { "word/extra_$it.xml" to "<x/>".toByteArray() }
        val manyEntriesDocx = buildDocx(wrapDocBody("<w:p><w:r><w:t>ok</w:t></w:r></w:p>"), manyExtras)
        val entryExtractor = newExtractor(DocxSafetyLimits(maxEntryCount = 10))
        try {
            val unused = entryExtractor.extractFromStream("bomb-entries") { ByteArrayInputStream(manyEntriesDocx) }.toList()
            fail("Expected LIMIT_EXCEEDED for too many entries (got ${unused.size})")
        } catch (e: DocumentException) {
            assertEquals(DocumentError.LIMIT_EXCEEDED, e.documentError)
        }

        // 3. Single entry uncompressed size limit
        val sizeExtractor = newExtractor(DocxSafetyLimits(maxSingleEntryBytes = 1024))
        val bigDocx = buildDocx(wrapDocBody("<w:p><w:r><w:t>${"x".repeat(4096)}</w:t></w:r></w:p>"))
        try {
            val unused = sizeExtractor.extractFromStream("bomb-size") { ByteArrayInputStream(bigDocx) }.toList()
            fail("Expected LIMIT_EXCEEDED for single entry size (got ${unused.size})")
        } catch (e: DocumentException) {
            assertEquals(DocumentError.LIMIT_EXCEEDED, e.documentError)
        }
    }

    @Test
    fun blocksDoctypeAndEntityExpansion() {
        val xxeXml = """
            <?xml version="1.0" encoding="UTF-8"?>
            <!DOCTYPE foo [
              <!ENTITY lol "lol">
              <!ENTITY lol1 "&lol;&lol;&lol;&lol;">
            ]>
            <w:document xmlns:w="http://schemas.openxmlformats.org/wordprocessingml/2006/main">
              <w:body><w:p><w:r><w:t>&lol1;</w:t></w:r></w:p></w:body>
            </w:document>
        """.trimIndent()
        val docx = buildDocx(xxeXml)

        val extractor = newExtractor()
        try {
            val unused = extractor.extractFromStream("xxe") { ByteArrayInputStream(docx) }.toList()
            fail("Expected LIMIT_EXCEEDED for DOCTYPE/ENTITY (got ${unused.size})")
        } catch (e: DocumentException) {
            assertEquals(DocumentError.LIMIT_EXCEEDED, e.documentError)
        }
    }

    @Test
    fun detectsEncryptedPackageMarkerInOle2AndZip() {
        // OLE2 magic + UTF-16LE "EncryptedPackage"
        val ole2 = ByteArrayOutputStream().apply {
            write(byteArrayOf(0xD0.toByte(), 0xCF.toByte(), 0x11, 0xE0.toByte(), 0xA1.toByte(), 0xB1.toByte(), 0x1A, 0xE1.toByte()))
            write(ByteArray(64))
            write("EncryptedPackage".toByteArray(StandardCharsets.UTF_16LE))
        }.toByteArray()

        val extractor = newExtractor()
        try {
            val unused = extractor.extractFromStream("enc-ole2") { ByteArrayInputStream(ole2) }.toList()
            fail("Expected PASSWORD_REQUIRED for OLE2 EncryptedPackage (got ${unused.size})")
        } catch (e: DocumentException) {
            assertEquals(DocumentError.PASSWORD_REQUIRED, e.documentError)
        }

        // ZIP containing EncryptedPackage marker entry
        val zipEnc = buildDocx(
            wrapDocBody("<w:p><w:r><w:t>x</w:t></w:r></w:p>"),
            extraEntries = mapOf("EncryptedPackage" to byteArrayOf(1, 2, 3, 4))
        )
        try {
            val unused = extractor.extractFromStream("enc-zip") { ByteArrayInputStream(zipEnc) }.toList()
            fail("Expected PASSWORD_REQUIRED for ZIP EncryptedPackage entry (got ${unused.size})")
        } catch (e: DocumentException) {
            assertEquals(DocumentError.PASSWORD_REQUIRED, e.documentError)
        }
    }

    @Test
    fun rejectsLegacyDocOle2MarkerWithUnsupportedFormatError() {
        val legacyDoc = ByteArrayOutputStream().apply {
            write(byteArrayOf(0xD0.toByte(), 0xCF.toByte(), 0x11, 0xE0.toByte(), 0xA1.toByte(), 0xB1.toByte(), 0x1A, 0xE1.toByte()))
            write(ByteArray(64))
            write("WordDocument".toByteArray(StandardCharsets.UTF_16LE))
        }.toByteArray()

        val extractor = newExtractor()
        try {
            val unused = extractor.extractFromStream("legacy-doc") { ByteArrayInputStream(legacyDoc) }.toList()
            fail("Expected UNSUPPORTED_FORMAT for legacy .doc OLE2 (got ${unused.size})")
        } catch (e: DocumentException) {
            assertEquals(DocumentError.UNSUPPORTED_FORMAT, e.documentError)
            assertTrue(e.message.orEmpty().contains(".doc", ignoreCase = true))
        }
    }

    @Test
    fun assignsSectionKindAndGlobalOneBasedParagraphIndexesIncludingTableRows() {
        val docXml = wrapDocBody(
            """
            <w:p><w:pPr><w:pStyle w:val="Heading1"/></w:pPr><w:r><w:t>Intro</w:t></w:r></w:p>
            <w:p><w:r><w:t>Body paragraph one.</w:t></w:r></w:p>
            <w:tbl>
              <w:tr>
                <w:tc><w:p><w:r><w:t>Col A</w:t></w:r></w:p></w:tc>
                <w:tc><w:p><w:r><w:t>Col B</w:t></w:r></w:p></w:tc>
              </w:tr>
              <w:tr>
                <w:tc><w:p><w:r><w:t>Row 1A</w:t></w:r></w:p></w:tc>
                <w:tc><w:p><w:r><w:t>Row 1B</w:t></w:r></w:p></w:tc>
              </w:tr>
            </w:tbl>
            <w:p><w:r><w:br w:type="page"/></w:r></w:p>
            <w:p><w:r><w:t>Second section paragraph.</w:t></w:r></w:p>
            """.trimIndent()
        )
        val extractor = newExtractor()
        val sections = extractor.extractFromStream("doc-idx") {
            ByteArrayInputStream(buildDocx(docXml))
        }.toList()

        assertEquals(2, sections.size)
        assertTrue(sections.all { it.kind == PageKind.SECTION })

        val index = DocumentParagraphIndex(sections)
        assertEquals(5, index.size)
        assertEquals("# Intro", index.getParagraph(1)?.text)
        assertEquals(1, index.getPageNum(1))
        assertEquals("Body paragraph one.", index.getParagraph(2)?.text)
        assertEquals("Col A | Col B", index.getParagraph(3)?.text)
        assertEquals("Row 1A | Row 1B", index.getParagraph(4)?.text)
        assertEquals("Second section paragraph.", index.getParagraph(5)?.text)
        assertEquals(2, index.getPageNum(5))
        assertEquals(PageKind.SECTION, index.getKind(5))
        assertEquals(null, index.getParagraph(6))
    }

    @Test
    fun preservesTextAcrossRichOoxmlConstructsWithoutLossOrDuplication() {
        val docXml =
            "<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?>\n" +
                "<w:document xmlns:w=\"http://schemas.openxmlformats.org/wordprocessingml/2006/main\" " +
                "xmlns:mc=\"http://schemas.openxmlformats.org/markup-compatibility/2006\" " +
                "xmlns:r=\"http://schemas.openxmlformats.org/officeDocument/2006/relationships\">\n" +
                "<w:body>\n" +
                // Hyperlink
                "<w:p><w:r><w:t xml:space=\"preserve\">Visit </w:t></w:r>" +
                "<w:hyperlink r:id=\"rId1\"><w:r><w:t>Example Portal</w:t></w:r></w:hyperlink>" +
                "<w:r><w:t xml:space=\"preserve\"> today.</w:t></w:r></w:p>\n" +
                // SDT / sdtContent
                "<w:sdt><w:sdtContent><w:p><w:r><w:t>Structured Control Text</w:t></w:r></w:p></w:sdtContent></w:sdt>\n" +
                // fldSimple & complex field (fldChar begin/separate/end + instrText skipped + result kept)
                "<w:p><w:fldSimple w:instr=\"AUTHOR\"><w:r><w:t>Alice Smith</w:t></w:r></w:fldSimple></w:p>\n" +
                "<w:p><w:r><w:t xml:space=\"preserve\">Ref: </w:t></w:r>" +
                "<w:r><w:fldChar w:fldCharType=\"begin\"/></w:r>" +
                "<w:r><w:instrText> HYPERLINK \"https://example.org\" </w:instrText></w:r>" +
                "<w:r><w:t>IGNORED_INSTR_TEXT</w:t></w:r>" +
                "<w:r><w:fldChar w:fldCharType=\"separate\"/></w:r>" +
                "<w:r><w:t>KEPT_FIELD_RESULT</w:t></w:r>" +
                "<w:r><w:fldChar w:fldCharType=\"end\"/></w:r></w:p>\n" +
                // SmartTag
                "<w:p><w:smartTag w:element=\"stock\"><w:r><w:t>ACME Corp</w:t></w:r></w:smartTag></w:p>\n" +
                // mc:AlternateContent with text box in BOTH Choice and Fallback -> MUST appear ONCE!
                "<w:p><w:r><w:t>Outer before </w:t></w:r>" +
                "<mc:AlternateContent>" +
                "<mc:Choice Requires=\"wps\"><w:txbxContent><w:p><w:r><w:t>TextBoxOnce</w:t></w:r></w:p></w:txbxContent></mc:Choice>" +
                "<mc:Fallback><w:txbxContent><w:p><w:r><w:t>TextBoxOnce</w:t></w:r></w:p></w:txbxContent></mc:Fallback>" +
                "</mc:AlternateContent>" +
                "<w:r><w:t>Outer after</w:t></w:r></w:p>\n" +
                // Hyphens & w:sym
                "<w:p><w:r><w:t>well</w:t><w:noBreakHyphen/><w:t>known doc</w:t><w:softHyphen/><w:t>ument </w:t>" +
                "<w:sym w:font=\"Symbol\" w:char=\"F0B7\"/><w:t> item </w:t><w:sym w:font=\"Wingdings\" w:char=\"F0FC\"/></w:r></w:p>\n" +
                // Runs split mid-word + xml:space="preserve"
                "<w:p><w:r><w:t>Hel</w:t></w:r><w:r><w:t>lo</w:t></w:r>" +
                "<w:r><w:t xml:space=\"preserve\">   </w:t></w:r><w:r><w:t>Wor</w:t></w:r><w:r><w:t>ld</w:t></w:r></w:p>\n" +
                // List styles without numPr (as in sample-simple.docx)
                "<w:p><w:pPr><w:pStyle w:val=\"ListBullet\"/></w:pPr><w:r><w:t>Bullet style item</w:t></w:r></w:p>\n" +
                // Merged cells (gridSpan / vMerge) & nested table
                "<w:tbl>" +
                "<w:tr><w:tc><w:tcPr><w:gridSpan w:val=\"2\"/></w:tcPr><w:p><w:r><w:t>MergedHeader</w:t></w:r></w:p></w:tc></w:tr>" +
                "<w:tr>" +
                "<w:tc><w:tcPr><w:vMerge w:val=\"restart\"/></w:tcPr><w:p><w:r><w:t>VMergeStart</w:t></w:r></w:p></w:tc>" +
                "<w:tc><w:p><w:r><w:t>OuterCell</w:t></w:r></w:p>" +
                "<w:tbl><w:tr><w:tc><w:p><w:r><w:t>NestedCellA</w:t></w:r></w:p></w:tc>" +
                "<w:tc><w:p><w:r><w:t>NestedCellB</w:t></w:r></w:p></w:tc></w:tr></w:tbl></w:tc>" +
                "</w:tr>" +
                "<w:tr>" +
                "<w:tc><w:tcPr><w:vMerge/></w:tcPr><w:p/></w:tc>" +
                "<w:tc><w:p><w:r><w:t>SecondRowRight</w:t></w:r></w:p></w:tc>" +
                "</w:tr>" +
                "</w:tbl>\n" +
                "<w:sectPr/></w:body></w:document>"

        val extractor = newExtractor()
        val sections = extractor.extractFromStream("rich-ooxml") {
            ByteArrayInputStream(buildDocx(docXml))
        }.toList()
        val text = sections.joinToString("\n") { it.text }

        assertTrue(text, text.contains("Visit Example Portal today."))
        assertTrue(text, text.contains("Structured Control Text"))
        assertTrue(text, text.contains("Alice Smith"))
        assertTrue(text, text.contains("Ref: KEPT_FIELD_RESULT"))
        assertFalse(text, text.contains("HYPERLINK"))
        assertFalse(text, text.contains("IGNORED_INSTR_TEXT"))
        assertTrue(text, text.contains("ACME Corp"))
        // mc:AlternateContent text box extracted EXACTLY once, and outer paragraph preserved!
        val boxOccurrences = Regex("TextBoxOnce").findAll(text).count()
        assertEquals("Expected TextBoxOnce exactly once in:\n$text", 1, boxOccurrences)
        assertTrue(text, text.contains("Outer before Outer after"))
        assertTrue(text, text.contains("well-known document • item ✓"))
        assertTrue(text, text.contains("Hello   World"))
        assertTrue(text, text.contains("- Bullet style item"))
        assertTrue(text, text.contains("MergedHeader"))
        assertTrue(text, text.contains("VMergeStart"))
        assertTrue(text, text.contains("OuterCell"))
        assertTrue(text, text.contains("NestedCellA | NestedCellB"))
        assertTrue(text, text.contains("SecondRowRight"))
    }

    @Test
    fun enforcesWallClockTimeoutLimit() {
        var fakeTimeNs = 0L
        val extractor = newExtractor(
            limits = DocxSafetyLimits(maxWallTimeMs = 10L),
            clockNanos = {
                fakeTimeNs += 20_000_000L // jump 20 ms per check
                fakeTimeNs
            }
        )
        val docx = buildDocx(wrapDocBody("<w:p><w:r><w:t>Hello timeout</w:t></w:r></w:p>"))
        try {
            val unused = extractor.extractFromStream("timeout") { ByteArrayInputStream(docx) }.toList()
            fail("Expected TIMEOUT (got ${unused.size})")
        } catch (e: DocumentException) {
            assertEquals(DocumentError.TIMEOUT, e.documentError)
        }
    }
}
