package io.github.premkumar4701.dailytool.engine.document.docx

import android.os.ParcelFileDescriptor
import android.util.Xml
import io.github.premkumar4701.dailytool.core.storage.search.DocumentPage
import io.github.premkumar4701.dailytool.engine.document.DocumentError
import io.github.premkumar4701.dailytool.engine.document.DocumentException
import io.github.premkumar4701.dailytool.engine.document.DocumentExtractor
import io.github.premkumar4701.dailytool.engine.document.DocumentMetadata
import io.github.premkumar4701.dailytool.engine.document.DocumentMimeTypes
import io.github.premkumar4701.dailytool.engine.document.DocumentWarning
import io.github.premkumar4701.dailytool.engine.document.DocumentWarningCode
import org.xmlpull.v1.XmlPullParser
import org.xmlpull.v1.XmlPullParserException
import java.io.File
import java.io.FileInputStream
import java.io.IOException
import java.io.InputStream
import java.util.zip.ZipException
import java.util.zip.ZipInputStream

/**
 * Streaming DOCX extractor backed by [XmlPullParser] (no full DOM).
 *
 * Extracts paragraphs, headings (by style name or `w:outlineLvl`), list items
 * (`w:numPr`), tables (rows and cells as text rows), line breaks, tabs,
 * footnotes, and headers/footers. Tracked changes are handled by taking the
 * accepted text (`w:ins` included, `w:del` excluded) and surfacing a
 * [DocumentWarningCode.TRACKED_CHANGES_PRESENT] warning.
 */
class SaxDocxExtractor(
    private val limits: DocxSafetyLimits = DocxSafetyLimits(),
    private val parserFactory: () -> XmlPullParser = { Xml.newPullParser() },
    private val clockNanos: () -> Long = { System.nanoTime() },
) : DocumentExtractor {

    override val supportedMimeTypes: Set<String> = setOf(DocumentMimeTypes.DOCX)

    override val isLogicalPagination: Boolean = true

    private var openFd: ParcelFileDescriptor? = null
    private var openFile: File? = null
    private var lastSectionCount: Int = -1
    private val mutableWarnings = mutableListOf<DocumentWarning>()
    private var currentMetadata = DocumentMetadata(isLogicalPagination = true)

    override val pageCount: Int
        get() = lastSectionCount

    override val warnings: List<DocumentWarning>
        get() = mutableWarnings.toList()

    override val metadata: DocumentMetadata
        get() = currentMetadata

    override fun open(fd: ParcelFileDescriptor, password: String?) {
        close()
        val dup = try {
            fd.dup()
        } catch (e: IOException) {
            throw DocumentException(DocumentError.IO_ERROR, "Unable to duplicate DOCX file descriptor.", e)
        }
        try {
            sniffFileDescriptor(dup)
            openFd = dup
        } catch (e: Throwable) {
            try { dup.close() } catch (_: Throwable) {}
            throw e
        }
    }

    /**
     * Convenience opener for direct file access (e.g., debug runners or tests).
     */
    @Throws(DocumentException::class)
    fun open(file: File) {
        close()
        if (!file.isFile) {
            throw DocumentException(DocumentError.IO_ERROR, "DOCX file does not exist or cannot be read.")
        }
        try {
            file.inputStream().use { input ->
                val buf = ByteArray(DocxContainerSniffer.MAX_OLE_SCAN_BYTES)
                var total = 0
                while (total < buf.size) {
                    val n = input.read(buf, total, buf.size - total)
                    if (n <= 0) break
                    total += n
                }
                DocxContainerSniffer.validateHeaderBytes(buf, total)
            }
            openFile = file
        } catch (e: DocumentException) {
            throw e
        } catch (e: IOException) {
            throw DocumentException(DocumentError.IO_ERROR, "Unable to read DOCX file.", e)
        }
    }

    override fun extractPages(docId: String): Sequence<DocumentPage> {
        val fd = openFd
        val file = openFile
        if (fd == null && file == null) {
            throw DocumentException(DocumentError.IO_ERROR, "DOCX document is not open.")
        }
        return extractFromStream(docId) {
            when {
                file != null -> file.inputStream()
                fd != null -> {
                    val fis = FileInputStream(fd.fileDescriptor)
                    try {
                        fis.channel.position(0L)
                    } catch (_: IOException) {
                        // Non-seekable stream; read from current position.
                    }
                    fis
                }
                else -> throw DocumentException(DocumentError.IO_ERROR, "DOCX document is not open.")
            }
        }
    }

    /**
     * Streams logical [DocumentPage] sections directly from any [InputStream] provider.
     * Safe for JVM unit tests without Android framework [ParcelFileDescriptor].
     */
    @Throws(DocumentException::class)
    fun extractFromStream(
        docId: String,
        streamProvider: () -> InputStream,
    ): Sequence<DocumentPage> = sequence {
        mutableWarnings.clear()
        currentMetadata = DocumentMetadata(isLogicalPagination = true)
        lastSectionCount = -1

        val deadlineNs = clockNanos() + (limits.maxWallTimeMs.coerceAtLeast(1L) * 1_000_000L)
        var entryCount = 0
        var totalUncompressed = 0L
        var sawDocumentXml = false
        var hasTrackedChanges = false
        var extraBytesUsed = 0
        var extraTruncated = false

        val headers = LinkedHashSet<String>()
        val footers = LinkedHashSet<String>()
        val footnotes = ArrayList<String>()

        var nextPageNum = 1
        var yieldedCount = 0
        val sectionBuf = StringBuilder(limits.maxSectionChars.coerceAtLeast(256))

        fun checkDeadline() {
            if (clockNanos() > deadlineNs) {
                throw DocumentException(
                    DocumentError.TIMEOUT,
                    "DOCX extraction exceeded the allowed time limit."
                )
            }
        }

        fun updateMetadata() {
            currentMetadata = DocumentMetadata(
                hasTrackedChanges = hasTrackedChanges,
                isLogicalPagination = true,
                entryCount = entryCount,
                uncompressedBytesRead = totalUncompressed,
                headerCount = headers.size,
                footerCount = footers.size,
                footnoteCount = footnotes.size,
            )
            mutableWarnings.clear()
            if (hasTrackedChanges) {
                mutableWarnings.add(
                    DocumentWarning(
                        DocumentWarningCode.TRACKED_CHANGES_PRESENT,
                        "Tracked changes present; extracted accepted text only."
                    )
                )
            }
            if (extraTruncated) {
                mutableWarnings.add(
                    DocumentWarning(
                        DocumentWarningCode.EXTRA_PARTS_TRUNCATED,
                        "Some header, footer, or footnote content was truncated to stay within memory limits."
                    )
                )
            }
        }

        fun addExtra(dest: MutableCollection<String>, rawText: String) {
            val cleaned = rawText.trim()
            if (cleaned.isEmpty()) return
            val cost = cleaned.length * 2
            if (extraBytesUsed + cost > limits.maxExtraPartBytes) {
                extraTruncated = true
                return
            }
            if (dest.add(cleaned)) {
                extraBytesUsed += cost
            }
        }

        val rawStream = try {
            streamProvider()
        } catch (e: IOException) {
            throw DocumentException(DocumentError.IO_ERROR, "Unable to open DOCX stream.", e)
        }

        try {
            rawStream.use { source ->
                val sniffed = DocxContainerSniffer.validateAndPrepare(source)
                val rawCounter = RawCountingInputStream(sniffed, deadlineNs, clockNanos)
                ZipInputStream(rawCounter).use { zis ->
                    while (true) {
                        checkDeadline()
                        val entry = try {
                            zis.nextEntry
                        } catch (e: DocumentException) {
                            throw e
                        } catch (e: ZipException) {
                            throw DocumentException(
                                DocumentError.CORRUPTED,
                                "DOCX archive is corrupted: ${e.message}",
                                e
                            )
                        } catch (e: IOException) {
                            throw DocumentException(
                                DocumentError.CORRUPTED,
                                "Unable to read DOCX archive entry.",
                                e
                            )
                        } ?: break

                        entryCount++
                        if (entryCount > limits.maxEntryCount) {
                            throw DocumentException(
                                DocumentError.LIMIT_EXCEEDED,
                                "DOCX archive exceeded maximum allowed entry count (${limits.maxEntryCount})."
                            )
                        }

                        val normalizedName = normalizeEntryName(entry.name)
                        if (normalizedName == "encryptedpackage" || normalizedName == "encryptioninfo") {
                            throw DocumentException(
                                DocumentError.PASSWORD_REQUIRED,
                                "This DOCX file is password-protected or encrypted and cannot be opened."
                            )
                        }

                        val entryCompressedStart = rawCounter.bytesRead
                        val guarded = GuardedEntryInputStream(
                            input = zis,
                            limits = limits,
                            deadlineNs = deadlineNs,
                            rawCounter = rawCounter,
                            entryCompressedStart = entryCompressedStart,
                            totalBytesBeforeEntry = totalUncompressed,
                            clockNanos = clockNanos,
                        )

                        when {
                            normalizedName == "word/document.xml" -> {
                                sawDocumentXml = true
                                for (pageText in parseBodySections(
                                    input = guarded,
                                    deadlineNs = deadlineNs,
                                    sectionBuf = sectionBuf,
                                    onTrackedChanges = { hasTrackedChanges = true },
                                )) {
                                    yield(DocumentPage(docId, nextPageNum++, pageText))
                                    yieldedCount++
                                }
                                totalUncompressed += guarded.entryBytesRead
                            }

                            normalizedName == "word/footnotes.xml" -> {
                                val extracted = parseSmallPart(guarded, isFootnotePart = true, deadlineNs = deadlineNs)
                                if (extracted.hasTrackedChanges) hasTrackedChanges = true
                                for (note in extracted.items) {
                                    addExtra(footnotes, note)
                                }
                                totalUncompressed += guarded.entryBytesRead
                            }

                            HEADER_ENTRY_REGEX.matches(normalizedName) -> {
                                val extracted = parseSmallPart(guarded, isFootnotePart = false, deadlineNs = deadlineNs)
                                if (extracted.hasTrackedChanges) hasTrackedChanges = true
                                for (line in extracted.items) {
                                    addExtra(headers, line)
                                }
                                totalUncompressed += guarded.entryBytesRead
                            }

                            FOOTER_ENTRY_REGEX.matches(normalizedName) -> {
                                val extracted = parseSmallPart(guarded, isFootnotePart = false, deadlineNs = deadlineNs)
                                if (extracted.hasTrackedChanges) hasTrackedChanges = true
                                for (line in extracted.items) {
                                    addExtra(footers, line)
                                }
                                totalUncompressed += guarded.entryBytesRead
                            }

                            else -> {
                                // Drain unread entry safely to enforce bomb/time limits on skipped entries too.
                                drainSkippedEntry(guarded, checkDeadline = ::checkDeadline)
                                totalUncompressed += guarded.entryBytesRead
                            }
                        }
                        zis.closeEntry()
                    }
                }
            }

            if (!sawDocumentXml) {
                throw DocumentException(
                    DocumentError.CORRUPTED,
                    "Invalid DOCX archive: missing word/document.xml."
                )
            }

            // Flush remaining body section before emitting trailing headers/footers/footnotes.
            if (sectionBuf.isNotBlank()) {
                yield(DocumentPage(docId, nextPageNum++, sectionBuf.toString().trimEnd()))
                yieldedCount++
                sectionBuf.setLength(0)
            }

            if (headers.isNotEmpty() || footers.isNotEmpty() || footnotes.isNotEmpty()) {
                val extraLines = ArrayList<String>(headers.size + footers.size + footnotes.size + 3)
                if (headers.isNotEmpty()) {
                    extraLines.add("[Headers]")
                    extraLines.addAll(headers)
                }
                if (footers.isNotEmpty()) {
                    extraLines.add("[Footers]")
                    extraLines.addAll(footers)
                }
                if (footnotes.isNotEmpty()) {
                    extraLines.add("[Footnotes]")
                    extraLines.addAll(footnotes)
                }
                for (line in extraLines) {
                    val flushed = appendLineToSection(sectionBuf, line, limits.maxSectionChars)
                    for (chunk in flushed) {
                        yield(DocumentPage(docId, nextPageNum++, chunk))
                        yieldedCount++
                    }
                }
                if (sectionBuf.isNotBlank()) {
                    yield(DocumentPage(docId, nextPageNum++, sectionBuf.toString().trimEnd()))
                    yieldedCount++
                    sectionBuf.setLength(0)
                }
            }

            lastSectionCount = yieldedCount
            updateMetadata()
        } catch (e: DocumentException) {
            updateMetadata()
            throw e
        } catch (e: XmlPullParserException) {
            updateMetadata()
            throw DocumentException(
                DocumentError.CORRUPTED,
                "DOCX XML is malformed: ${e.message}",
                e
            )
        } catch (e: ZipException) {
            updateMetadata()
            throw DocumentException(
                DocumentError.CORRUPTED,
                "DOCX archive is corrupted: ${e.message}",
                e
            )
        } catch (e: IOException) {
            updateMetadata()
            throw DocumentException(
                DocumentError.IO_ERROR,
                "Failed while reading DOCX archive.",
                e
            )
        }
    }

    override fun extractPage(docId: String, pageIndex: Int): DocumentPage {
        if (pageIndex < 0) {
            throw DocumentException(DocumentError.IO_ERROR, "Invalid section index: $pageIndex")
        }
        var current = 0
        for (page in extractPages(docId)) {
            if (current == pageIndex) return page
            current++
        }
        throw DocumentException(DocumentError.IO_ERROR, "Section index $pageIndex out of bounds (count=$current).")
    }

    override fun close() {
        openFile = null
        val fd = openFd
        if (fd != null) {
            openFd = null
            try { fd.close() } catch (_: Throwable) {}
        }
    }

    private fun sniffFileDescriptor(fd: ParcelFileDescriptor) {
        val fis = FileInputStream(fd.fileDescriptor)
        val channel = fis.channel
        val startPos = try {
            channel.position()
        } catch (_: IOException) {
            0L
        }
        val buf = ByteArray(DocxContainerSniffer.MAX_OLE_SCAN_BYTES)
        var total = 0
        while (total < buf.size) {
            val n = fis.read(buf, total, buf.size - total)
            if (n <= 0) break
            total += n
        }
        try {
            channel.position(startPos)
        } catch (_: IOException) {
            // Best-effort rewind.
        }
        DocxContainerSniffer.validateHeaderBytes(buf, total)
    }

    private fun createConfiguredParser(input: InputStream): XmlPullParser {
        val parser = parserFactory()
        trySetFeature(parser, XmlPullParser.FEATURE_PROCESS_NAMESPACES, true)
        trySetFeature(parser, XmlPullParser.FEATURE_PROCESS_DOCDECL, false)
        trySetFeature(parser, XmlPullParser.FEATURE_VALIDATION, false)
        trySetFeature(parser, "http://xmlpull.org/v1/doc/features.html#expand-entity-ref", false)
        parser.setInput(input, null)
        return parser
    }

    private fun trySetFeature(parser: XmlPullParser, name: String, state: Boolean) {
        try {
            parser.setFeature(name, state)
        } catch (_: Throwable) {
            // Feature not supported by this XmlPullParser implementation.
        }
    }

    private class TableState {
        val rowCells = ArrayList<String>()
        val cellParagraphs = ArrayList<String>()
        var inCell = false
    }

    private data class ParseResult(
        val hasTrackedChanges: Boolean,
        val items: List<String> = emptyList(),
    )

    private fun parseBodySections(
        input: InputStream,
        deadlineNs: Long,
        sectionBuf: StringBuilder,
        onTrackedChanges: () -> Unit,
    ): Sequence<String> = sequence {
        val parser = createConfiguredParser(input)

        val tableStack = ArrayDeque<TableState>()
        val paraBuf = StringBuilder(256)
        var inParagraph = false
        var inPPr = false
        var inNumPr = false
        var inRun = false
        var inText = false
        var inInstrText = false
        var delDepth = 0
        var headingLevel = 0
        var isListItem = false
        var listLevel = 0
        var pageBreakBefore = false
        var entityRefCount = 0

        fun formatParagraph(text: String): String {
            val cleaned = text.trim()
            if (cleaned.isEmpty()) return ""
            return when {
                headingLevel in 1..6 -> "${"#".repeat(headingLevel)} $cleaned"
                isListItem -> "${"  ".repeat(listLevel.coerceIn(0, 4))}- $cleaned"
                else -> cleaned
            }
        }

        fun consumeParagraph(): List<String> {
            val formatted = formatParagraph(paraBuf.toString())
            paraBuf.setLength(0)
            if (formatted.isEmpty()) return emptyList()
            val activeTable = tableStack.lastOrNull()
            return if (activeTable != null && activeTable.inCell) {
                activeTable.cellParagraphs.add(formatted)
                emptyList()
            } else {
                appendLineToSection(sectionBuf, formatted, limits.maxSectionChars)
            }
        }

        var event = parser.eventType
        while (event != XmlPullParser.END_DOCUMENT) {
            if (clockNanos() > deadlineNs) {
                throw DocumentException(
                    DocumentError.TIMEOUT,
                    "DOCX extraction exceeded the allowed time limit."
                )
            }
            when (event) {
                XmlPullParser.DOCDECL -> throw DocumentException(
                    DocumentError.LIMIT_EXCEEDED,
                    "DOCTYPE declarations are not allowed in DOCX XML."
                )

                XmlPullParser.ENTITY_REF -> {
                    entityRefCount++
                    if (entityRefCount > limits.maxEntityRefs) {
                        throw DocumentException(
                            DocumentError.LIMIT_EXCEEDED,
                            "DOCX XML exceeded safe entity reference limit."
                        )
                    }
                    val entityName = parser.name
                    if (entityName !in STANDARD_XML_ENTITIES) {
                        throw DocumentException(
                            DocumentError.LIMIT_EXCEEDED,
                            "Unsupported custom XML entity '&$entityName;' in DOCX."
                        )
                    }
                }

                XmlPullParser.START_TAG -> {
                    val ns = parser.namespace
                    val local = parser.name
                    if (isWordNs(ns)) {
                        when (local) {
                            "del", "moveFrom" -> {
                                onTrackedChanges()
                                delDepth++
                            }
                            "ins", "moveTo", "rPrChange", "pPrChange", "tblPrChange", "sectPrChange", "trPrChange", "tcPrChange" -> {
                                onTrackedChanges()
                            }
                            "tbl" -> {
                                if (delDepth == 0) {
                                    if (tableStack.size >= limits.maxNestedTableDepth) {
                                        throw DocumentException(
                                            DocumentError.LIMIT_EXCEEDED,
                                            "DOCX exceeded maximum nested table depth (${limits.maxNestedTableDepth})."
                                        )
                                    }
                                    tableStack.addLast(TableState())
                                }
                            }
                            "tr" -> {
                                if (delDepth == 0) {
                                    tableStack.lastOrNull()?.rowCells?.clear()
                                }
                            }
                            "tc" -> {
                                if (delDepth == 0) {
                                    tableStack.lastOrNull()?.let { ts ->
                                        ts.inCell = true
                                        ts.cellParagraphs.clear()
                                    }
                                }
                            }
                            "p" -> {
                                if (delDepth == 0) {
                                    inParagraph = true
                                    paraBuf.setLength(0)
                                    headingLevel = 0
                                    isListItem = false
                                    listLevel = 0
                                    pageBreakBefore = false
                                }
                            }
                            "pPr" -> if (inParagraph && delDepth == 0) inPPr = true
                            "numPr" -> if (inPPr && delDepth == 0) {
                                inNumPr = true
                                isListItem = true
                            }
                            "ilvl" -> if (inNumPr && delDepth == 0) {
                                val v = getWordAttr(parser, "val")?.toIntOrNull() ?: 0
                                listLevel = v.coerceIn(0, 4)
                            }
                            "pStyle" -> if (inPPr && delDepth == 0) {
                                val styleVal = getWordAttr(parser, "val").orEmpty()
                                val level = parseHeadingLevelFromStyle(styleVal)
                                if (level > 0) headingLevel = level
                            }
                            "outlineLvl" -> if (inPPr && delDepth == 0 && headingLevel == 0) {
                                val lvl = getWordAttr(parser, "val")?.toIntOrNull()
                                if (lvl != null && lvl in 0..5) {
                                    headingLevel = lvl + 1
                                }
                            }
                            "pageBreakBefore" -> if (inPPr && delDepth == 0) {
                                val v = getWordAttr(parser, "val")
                                if (v == null || (!v.equals("false", true) && v != "0")) {
                                    pageBreakBefore = true
                                }
                            }
                            "r" -> if (inParagraph && delDepth == 0) inRun = true
                            "t" -> if (inRun && delDepth == 0 && !inInstrText) inText = true
                            "instrText" -> if (inRun) inInstrText = true
                            "tab" -> if (inParagraph && delDepth == 0) paraBuf.append('\t')
                            "cr" -> if (inParagraph && delDepth == 0) paraBuf.append('\n')
                            "noBreakHyphen" -> if (inParagraph && delDepth == 0) paraBuf.append('-')
                            "br" -> if (inParagraph && delDepth == 0) {
                                val type = getWordAttr(parser, "type")
                                if (type.equals("page", ignoreCase = true) && tableStack.isEmpty()) {
                                    yieldAll(consumeParagraph())
                                    if (sectionBuf.isNotBlank()) {
                                        yield(sectionBuf.toString().trimEnd())
                                        sectionBuf.setLength(0)
                                    }
                                } else {
                                    paraBuf.append('\n')
                                }
                            }
                        }
                    }
                }

                XmlPullParser.TEXT -> {
                    if (inText && delDepth == 0 && !inInstrText) {
                        val txt = parser.text
                        if (!txt.isNullOrEmpty()) {
                            paraBuf.append(txt)
                            // Guard against giant single non-table paragraphs exhausting memory.
                            if (tableStack.isEmpty() && paraBuf.length >= limits.maxSectionChars) {
                                val flushed = splitAndDrainParagraph(paraBuf, limits.maxSectionChars)
                                for (piece in flushed) {
                                    val formatted = formatParagraph(piece)
                                    if (formatted.isNotEmpty()) {
                                        yieldAll(appendLineToSection(sectionBuf, formatted, limits.maxSectionChars))
                                    }
                                }
                            }
                        }
                    }
                }

                XmlPullParser.END_TAG -> {
                    val ns = parser.namespace
                    val local = parser.name
                    if (isWordNs(ns)) {
                        when (local) {
                            "del", "moveFrom" -> {
                                if (delDepth > 0) delDepth--
                            }
                            "t" -> inText = false
                            "instrText" -> inInstrText = false
                            "r" -> {
                                inRun = false
                                inText = false
                                inInstrText = false
                            }
                            "numPr" -> inNumPr = false
                            "pPr" -> {
                                inPPr = false
                                inNumPr = false
                                if (pageBreakBefore && tableStack.isEmpty() && delDepth == 0) {
                                    if (sectionBuf.isNotBlank()) {
                                        yield(sectionBuf.toString().trimEnd())
                                        sectionBuf.setLength(0)
                                    }
                                    pageBreakBefore = false
                                }
                            }
                            "p" -> {
                                if (delDepth == 0) {
                                    yieldAll(consumeParagraph())
                                    inParagraph = false
                                    headingLevel = 0
                                    isListItem = false
                                    listLevel = 0
                                }
                            }
                            "tc" -> {
                                if (delDepth == 0) {
                                    tableStack.lastOrNull()?.let { ts ->
                                        val cellText = ts.cellParagraphs.joinToString("; ").trim()
                                        ts.rowCells.add(cellText)
                                        ts.cellParagraphs.clear()
                                        ts.inCell = false
                                    }
                                }
                            }
                            "tr" -> {
                                if (delDepth == 0) {
                                    val ts = tableStack.lastOrNull()
                                    if (ts != null && ts.rowCells.any { it.isNotBlank() }) {
                                        val rowText = ts.rowCells.joinToString(" | ")
                                        ts.rowCells.clear()
                                        if (tableStack.size >= 2) {
                                            val parent = tableStack[tableStack.size - 2]
                                            parent.cellParagraphs.add(rowText)
                                        } else {
                                            yieldAll(appendLineToSection(sectionBuf, rowText, limits.maxSectionChars))
                                        }
                                    }
                                }
                            }
                            "tbl" -> {
                                if (delDepth == 0 && tableStack.isNotEmpty()) {
                                    tableStack.removeLast()
                                }
                            }
                        }
                    }
                }
            }
            event = parser.next()
        }
    }

    /**
     * Parses small auxiliary XML parts (`word/header*.xml`, `word/footer*.xml`, `word/footnotes.xml`)
     * into bounded text lines.
     */
    private fun parseSmallPart(
        input: InputStream,
        isFootnotePart: Boolean,
        deadlineNs: Long,
    ): ParseResult {
        val parser = createConfiguredParser(input)
        val items = ArrayList<String>()
        var hasTracked = false
        var delDepth = 0
        var inParagraph = false
        var inRun = false
        var inText = false
        var inInstrText = false
        var skipFootnote = false
        var currentFootnoteId = ""
        val footnoteBuf = StringBuilder()
        val paraBuf = StringBuilder()
        var totalChars = 0
        var entityRefCount = 0

        var event = parser.eventType
        while (event != XmlPullParser.END_DOCUMENT) {
            if (clockNanos() > deadlineNs) {
                throw DocumentException(
                    DocumentError.TIMEOUT,
                    "DOCX extraction exceeded the allowed time limit."
                )
            }
            when (event) {
                XmlPullParser.DOCDECL -> throw DocumentException(
                    DocumentError.LIMIT_EXCEEDED,
                    "DOCTYPE declarations are not allowed in DOCX XML."
                )
                XmlPullParser.ENTITY_REF -> {
                    entityRefCount++
                    if (entityRefCount > limits.maxEntityRefs || parser.name !in STANDARD_XML_ENTITIES) {
                        throw DocumentException(
                            DocumentError.LIMIT_EXCEEDED,
                            "Unsupported or excessive XML entity in DOCX auxiliary part."
                        )
                    }
                }
                XmlPullParser.START_TAG -> {
                    val local = parser.name
                    if (isWordNs(parser.namespace)) {
                        when (local) {
                            "del", "moveFrom" -> {
                                hasTracked = true
                                delDepth++
                            }
                            "ins", "moveTo", "rPrChange", "pPrChange" -> hasTracked = true
                            "footnote" -> if (isFootnotePart) {
                                val type = getWordAttr(parser, "type")
                                val id = getWordAttr(parser, "id").orEmpty()
                                skipFootnote = type.equals("separator", true) ||
                                    type.equals("continuationSeparator", true) ||
                                    id == "-1" || id == "0"
                                currentFootnoteId = id
                                footnoteBuf.setLength(0)
                            }
                            "p" -> if (delDepth == 0 && !skipFootnote) {
                                inParagraph = true
                                paraBuf.setLength(0)
                            }
                            "r" -> if (inParagraph && delDepth == 0 && !skipFootnote) inRun = true
                            "t" -> if (inRun && delDepth == 0 && !inInstrText) inText = true
                            "instrText" -> if (inRun) inInstrText = true
                            "tab" -> if (inParagraph && delDepth == 0 && !skipFootnote) paraBuf.append('\t')
                            "br", "cr" -> if (inParagraph && delDepth == 0 && !skipFootnote) paraBuf.append(' ')
                        }
                    }
                }
                XmlPullParser.TEXT -> {
                    if (inText && delDepth == 0 && !inInstrText && !skipFootnote) {
                        val txt = parser.text
                        if (!txt.isNullOrEmpty() && totalChars < limits.maxExtraPartBytes) {
                            val allowed = (limits.maxExtraPartBytes - totalChars).coerceAtLeast(0)
                            val chunk = if (txt.length > allowed) txt.substring(0, allowed) else txt
                            paraBuf.append(chunk)
                            totalChars += chunk.length
                        }
                    }
                }
                XmlPullParser.END_TAG -> {
                    val local = parser.name
                    if (isWordNs(parser.namespace)) {
                        when (local) {
                            "del", "moveFrom" -> if (delDepth > 0) delDepth--
                            "t" -> inText = false
                            "instrText" -> inInstrText = false
                            "r" -> {
                                inRun = false
                                inText = false
                                inInstrText = false
                            }
                            "p" -> if (inParagraph && delDepth == 0 && !skipFootnote) {
                                val text = paraBuf.toString().trim()
                                paraBuf.setLength(0)
                                inParagraph = false
                                if (text.isNotEmpty()) {
                                    if (isFootnotePart) {
                                        if (footnoteBuf.isNotEmpty()) footnoteBuf.append(' ')
                                        footnoteBuf.append(text)
                                    } else {
                                        items.add(text)
                                    }
                                }
                            }
                            "footnote" -> if (isFootnotePart) {
                                if (!skipFootnote && footnoteBuf.isNotBlank()) {
                                    val prefix = if (currentFootnoteId.isNotEmpty()) "[$currentFootnoteId] " else ""
                                    items.add("$prefix${footnoteBuf.toString().trim()}")
                                }
                                footnoteBuf.setLength(0)
                                skipFootnote = false
                                currentFootnoteId = ""
                            }
                        }
                    }
                }
            }
            event = parser.next()
        }
        return ParseResult(hasTrackedChanges = hasTracked, items = items)
    }

    private fun drainSkippedEntry(input: InputStream, checkDeadline: () -> Unit) {
        val buf = ByteArray(8 * 1024)
        while (true) {
            checkDeadline()
            if (input.read(buf) <= 0) break
        }
    }

    private fun normalizeEntryName(raw: String): String =
        raw.replace('\\', '/').trimStart('/').lowercase()

    private fun isWordNs(namespace: String?): Boolean =
        namespace.isNullOrEmpty() || namespace == WORD_NS_TRANSITIONAL || namespace == WORD_NS_STRICT

    private fun getWordAttr(parser: XmlPullParser, localName: String): String? {
        return parser.getAttributeValue(WORD_NS_TRANSITIONAL, localName)
            ?: parser.getAttributeValue(WORD_NS_STRICT, localName)
            ?: parser.getAttributeValue(null, localName)
            ?: parser.getAttributeValue("", localName)
    }

    private fun parseHeadingLevelFromStyle(styleVal: String): Int {
        val s = styleVal.trim().lowercase().replace(" ", "").replace("-", "").replace("_", "")
        if (s == "title") return 1
        if (s == "subtitle") return 2
        if (s.startsWith("heading")) {
            val digit = s.removePrefix("heading").toIntOrNull()
            if (digit != null && digit in 1..9) {
                return digit.coerceIn(1, 6)
            }
        }
        return 0
    }

    private fun appendLineToSection(
        sectionBuf: StringBuilder,
        line: String,
        maxSectionChars: Int,
    ): List<String> {
        val cap = maxSectionChars.coerceAtLeast(100)
        val flushed = ArrayList<String>(2)

        if (sectionBuf.isNotEmpty() && sectionBuf.length + 1 + line.length > cap) {
            flushed.add(sectionBuf.toString().trimEnd())
            sectionBuf.setLength(0)
        }

        if (line.length <= cap) {
            if (sectionBuf.isNotEmpty()) sectionBuf.append('\n')
            sectionBuf.append(line)
            return flushed
        }

        // Split oversized single line cleanly at word boundaries.
        var start = 0
        while (start < line.length) {
            val end = (start + cap).coerceAtMost(line.length)
            var splitAt = end
            if (end < line.length) {
                val lastSpace = line.lastIndexOf(' ', startIndex = end - 1)
                if (lastSpace > start + cap / 2) {
                    splitAt = lastSpace
                }
            }
            val part = line.substring(start, splitAt).trim()
            if (part.isNotEmpty()) {
                if (splitAt < line.length) {
                    flushed.add(part)
                } else {
                    sectionBuf.append(part)
                }
            }
            start = splitAt
            while (start < line.length && line[start] == ' ') start++
        }
        return flushed
    }

    private fun splitAndDrainParagraph(paraBuf: StringBuilder, maxSectionChars: Int): List<String> {
        val cap = maxSectionChars.coerceAtLeast(100)
        val out = ArrayList<String>(1)
        while (paraBuf.length >= cap) {
            var splitAt = paraBuf.lastIndexOf(" ", startIndex = cap - 1)
            if (splitAt < cap / 2) splitAt = cap
            out.add(paraBuf.substring(0, splitAt).trimEnd())
            var nextStart = splitAt
            while (nextStart < paraBuf.length && paraBuf[nextStart] == ' ') nextStart++
            paraBuf.delete(0, nextStart)
        }
        return out
    }

    private companion object {
        const val WORD_NS_TRANSITIONAL = "http://schemas.openxmlformats.org/wordprocessingml/2006/main"
        const val WORD_NS_STRICT = "http://purl.oclc.org/ooxml/wordprocessingml/main"
        val HEADER_ENTRY_REGEX = Regex("""word/header\d*\.xml""")
        val FOOTER_ENTRY_REGEX = Regex("""word/footer\d*\.xml""")
        val STANDARD_XML_ENTITIES = setOf("lt", "gt", "amp", "quot", "apos")
    }
}
