package io.github.premkumar4701.dailytool.engine.document.docx

import android.os.ParcelFileDescriptor
import android.util.Xml
import io.github.premkumar4701.dailytool.core.storage.search.DocumentPage
import io.github.premkumar4701.dailytool.core.storage.search.DocumentParagraph
import io.github.premkumar4701.dailytool.core.storage.search.PageKind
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
 * (`w:numPr` or `ListBullet`/`ListNumber`/`ListParagraph` styles), tables
 * (rows and cells as text rows; nested tables & merged cells preserved),
 * hyperlinks, SDTs, simple/complex fields (instruction skipped, result kept),
 * smart tags, `mc:AlternateContent` (extracted once), text boxes
 * (`w:txbxContent`), line breaks, tabs, hyphens, `w:sym` glyphs, footnotes,
 * and headers/footers.
 *
 * Tracked changes are handled by taking accepted text (`w:ins` included,
 * `w:del`/`w:moveFrom` excluded) and surfacing a
 * [DocumentWarningCode.TRACKED_CHANGES_PRESENT] warning.
 *
 * Emits [DocumentPage] instances with [PageKind.SECTION] and stable 1-based
 * global [DocumentParagraph.index] values across the entire document.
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

        var nextSectionNum = 1
        var nextParaIndex = 1
        var yieldedCount = 0
        val sectionBuf = StringBuilder(limits.maxSectionChars.coerceAtLeast(256))
        val sectionParas = ArrayList<DocumentParagraph>()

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

        fun buildCurrentSection(): DocumentPage? {
            if (sectionBuf.isBlank()) return null
            val page = DocumentPage(
                docId = docId,
                pageNum = nextSectionNum++,
                text = sectionBuf.toString().trimEnd(),
                kind = PageKind.SECTION,
                paragraphs = sectionParas.toList(),
            )
            sectionBuf.setLength(0)
            sectionParas.clear()
            yieldedCount++
            return page
        }

        fun appendParagraphToSection(line: String): List<DocumentPage> {
            val cap = limits.maxSectionChars.coerceAtLeast(100)
            val flushed = ArrayList<DocumentPage>(1)
            val trimmed = line.trimEnd()
            if (trimmed.isBlank()) return flushed

            if (sectionBuf.isNotEmpty() && sectionBuf.length + 1 + trimmed.length > cap) {
                buildCurrentSection()?.let(flushed::add)
            }

            if (trimmed.length <= cap) {
                if (sectionBuf.isNotEmpty()) sectionBuf.append('\n')
                sectionBuf.append(trimmed)
                sectionParas.add(
                    DocumentParagraph(
                        index = nextParaIndex++,
                        pageNum = nextSectionNum,
                        kind = PageKind.SECTION,
                        text = trimmed,
                    )
                )
                return flushed
            }

            // Split oversized single paragraph/line cleanly at word boundaries.
            var start = 0
            while (start < trimmed.length) {
                val end = (start + cap).coerceAtMost(trimmed.length)
                var splitAt = end
                if (end < trimmed.length) {
                    val lastSpace = trimmed.lastIndexOf(' ', startIndex = end - 1)
                    if (lastSpace > start + cap / 2) splitAt = lastSpace
                }
                val part = trimmed.substring(start, splitAt).trim()
                if (part.isNotEmpty()) {
                    if (sectionBuf.isNotEmpty()) sectionBuf.append('\n')
                    sectionBuf.append(part)
                    sectionParas.add(
                        DocumentParagraph(
                            index = nextParaIndex++,
                            pageNum = nextSectionNum,
                            kind = PageKind.SECTION,
                            text = part,
                        )
                    )
                    if (splitAt < trimmed.length) {
                        buildCurrentSection()?.let(flushed::add)
                    }
                }
                start = splitAt
                while (start < trimmed.length && trimmed[start] == ' ') start++
            }
            return flushed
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
                                for (event in parseBodyEvents(guarded, deadlineNs) { hasTrackedChanges = true }) {
                                    when (event) {
                                        is BodyEvent.Paragraph -> {
                                            for (page in appendParagraphToSection(event.text)) {
                                                yield(page)
                                            }
                                        }
                                        BodyEvent.PageBreak -> {
                                            buildCurrentSection()?.let { yield(it) }
                                        }
                                    }
                                }
                                totalUncompressed += guarded.entryBytesRead
                            }

                            normalizedName == "word/footnotes.xml" -> {
                                val extracted = parseSmallPart(guarded, isFootnotePart = true, deadlineNs = deadlineNs)
                                if (extracted.hasTrackedChanges) hasTrackedChanges = true
                                for (note in extracted.items) addExtra(footnotes, note)
                                totalUncompressed += guarded.entryBytesRead
                            }

                            HEADER_ENTRY_REGEX.matches(normalizedName) -> {
                                val extracted = parseSmallPart(guarded, isFootnotePart = false, deadlineNs = deadlineNs)
                                if (extracted.hasTrackedChanges) hasTrackedChanges = true
                                for (line in extracted.items) addExtra(headers, line)
                                totalUncompressed += guarded.entryBytesRead
                            }

                            FOOTER_ENTRY_REGEX.matches(normalizedName) -> {
                                val extracted = parseSmallPart(guarded, isFootnotePart = false, deadlineNs = deadlineNs)
                                if (extracted.hasTrackedChanges) hasTrackedChanges = true
                                for (line in extracted.items) addExtra(footers, line)
                                totalUncompressed += guarded.entryBytesRead
                            }

                            else -> {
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
            buildCurrentSection()?.let { yield(it) }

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
                    for (page in appendParagraphToSection(line)) {
                        yield(page)
                    }
                }
                buildCurrentSection()?.let { yield(it) }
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

    private sealed interface BodyEvent {
        data class Paragraph(val text: String) : BodyEvent
        data object PageBreak : BodyEvent
    }

    private enum class FieldState {
        IN_INSTR,
        IN_RESULT,
    }

    private class AltContentState(
        var choiceTaken: Boolean = false,
        var inChoice: Boolean = false,
        var inFallback: Boolean = false,
    )

    private class ParagraphState(
        val tableDepthAtStart: Int,
        val buf: StringBuilder = StringBuilder(128),
        var inPPr: Boolean = false,
        var inNumPr: Boolean = false,
        var inRun: Boolean = false,
        var inText: Boolean = false,
        var inInstrText: Boolean = false,
        var headingLevel: Int = 0,
        var isListItem: Boolean = false,
        var listLevel: Int = 0,
        var pageBreakBefore: Boolean = false,
    ) {
        fun format(text: String): String {
            val cleaned = text.trim()
            if (cleaned.isEmpty()) return ""
            return when {
                headingLevel in 1..6 -> "${"#".repeat(headingLevel)} $cleaned"
                isListItem -> "${"  ".repeat(listLevel.coerceIn(0, 4))}- $cleaned"
                else -> cleaned
            }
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

    private fun parseBodyEvents(
        input: InputStream,
        deadlineNs: Long,
        onTrackedChanges: () -> Unit,
    ): Sequence<BodyEvent> = sequence {
        val parser = createConfiguredParser(input)
        val tableStack = ArrayDeque<TableState>()
        val paraStack = ArrayDeque<ParagraphState>()
        val fieldStack = ArrayDeque<FieldState>()
        val altStack = ArrayDeque<AltContentState>()
        var altSkipDepth = 0
        var delDepth = 0
        var entityRefCount = 0

        fun isInsideInstrField(): Boolean = fieldStack.any { it == FieldState.IN_INSTR }

        fun shouldEmitText(p: ParagraphState): Boolean =
            p.inText && delDepth == 0 && !p.inInstrText && !isInsideInstrField()

        fun emitParagraphText(p: ParagraphState, text: String): BodyEvent? {
            val formatted = p.format(text)
            if (formatted.isEmpty()) return null
            val activeTable = tableStack.lastOrNull()
            return if (activeTable != null && activeTable.inCell && p.tableDepthAtStart == tableStack.size) {
                activeTable.cellParagraphs.add(formatted)
                null
            } else {
                BodyEvent.Paragraph(formatted)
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

                    // Markup Compatibility: mc:AlternateContent -> take Choice once, skip Fallback.
                    if (isMarkupCompatNs(ns)) {
                        when (local) {
                            "AlternateContent" -> {
                                if (altSkipDepth > 0) {
                                    altSkipDepth++
                                } else {
                                    altStack.addLast(AltContentState())
                                }
                            }
                            "Choice" -> {
                                if (altSkipDepth > 0) {
                                    altSkipDepth++
                                } else {
                                    val top = altStack.lastOrNull()
                                    if (top != null && !top.choiceTaken) {
                                        top.choiceTaken = true
                                        top.inChoice = true
                                    } else {
                                        altSkipDepth++
                                    }
                                }
                            }
                            "Fallback" -> {
                                if (altSkipDepth > 0) {
                                    altSkipDepth++
                                } else {
                                    val top = altStack.lastOrNull()
                                    if (top != null && top.choiceTaken) {
                                        altSkipDepth++
                                    } else if (top != null) {
                                        top.choiceTaken = true
                                        top.inFallback = true
                                    }
                                }
                            }
                        }
                        event = parser.next()
                        continue
                    }

                    if (altSkipDepth > 0) {
                        event = parser.next()
                        continue
                    }

                    if (isWordNs(ns)) {
                        when (local) {
                            "del", "moveFrom" -> {
                                onTrackedChanges()
                                delDepth++
                            }
                            "ins", "moveTo", "rPrChange", "pPrChange", "tblPrChange", "sectPrChange", "trPrChange", "tcPrChange" -> {
                                onTrackedChanges()
                            }
                            "fldChar" -> {
                                if (delDepth == 0) {
                                    when (getWordAttr(parser, "fldCharType")?.lowercase()) {
                                        "begin" -> fieldStack.addLast(FieldState.IN_INSTR)
                                        "separate" -> if (fieldStack.isNotEmpty()) {
                                            fieldStack.removeLast()
                                            fieldStack.addLast(FieldState.IN_RESULT)
                                        }
                                        "end" -> if (fieldStack.isNotEmpty()) {
                                            fieldStack.removeLast()
                                        }
                                    }
                                }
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
                            "tr" -> if (delDepth == 0) {
                                tableStack.lastOrNull()?.rowCells?.clear()
                            }
                            "tc" -> if (delDepth == 0) {
                                tableStack.lastOrNull()?.let { ts ->
                                    ts.inCell = true
                                    ts.cellParagraphs.clear()
                                }
                            }
                            "p" -> if (delDepth == 0) {
                                if (paraStack.size >= limits.maxNestedTableDepth + 8) {
                                    throw DocumentException(
                                        DocumentError.LIMIT_EXCEEDED,
                                        "DOCX exceeded maximum nested paragraph depth."
                                    )
                                }
                                paraStack.addLast(ParagraphState(tableDepthAtStart = tableStack.size))
                            }
                            "pPr" -> if (delDepth == 0) {
                                paraStack.lastOrNull()?.inPPr = true
                            }
                            "numPr" -> if (delDepth == 0) {
                                paraStack.lastOrNull()?.let { p ->
                                    if (p.inPPr) {
                                        p.inNumPr = true
                                        p.isListItem = true
                                    }
                                }
                            }
                            "ilvl" -> if (delDepth == 0) {
                                paraStack.lastOrNull()?.let { p ->
                                    if (p.inNumPr) {
                                        p.listLevel = (getWordAttr(parser, "val")?.toIntOrNull() ?: 0).coerceIn(0, 4)
                                    }
                                }
                            }
                            "pStyle" -> if (delDepth == 0) {
                                paraStack.lastOrNull()?.let { p ->
                                    if (p.inPPr) {
                                        val styleVal = getWordAttr(parser, "val").orEmpty()
                                        val level = parseHeadingLevelFromStyle(styleVal)
                                        if (level > 0) {
                                            p.headingLevel = level
                                        } else if (isListStyle(styleVal)) {
                                            p.isListItem = true
                                        }
                                    }
                                }
                            }
                            "outlineLvl" -> if (delDepth == 0) {
                                paraStack.lastOrNull()?.let { p ->
                                    if (p.inPPr && p.headingLevel == 0) {
                                        val lvl = getWordAttr(parser, "val")?.toIntOrNull()
                                        if (lvl != null && lvl in 0..5) {
                                            p.headingLevel = lvl + 1
                                        }
                                    }
                                }
                            }
                            "pageBreakBefore" -> if (delDepth == 0) {
                                paraStack.lastOrNull()?.let { p ->
                                    if (p.inPPr) {
                                        val v = getWordAttr(parser, "val")
                                        if (v == null || (!v.equals("false", true) && v != "0")) {
                                            p.pageBreakBefore = true
                                        }
                                    }
                                }
                            }
                            "r" -> if (delDepth == 0) {
                                paraStack.lastOrNull()?.inRun = true
                            }
                            "t" -> if (delDepth == 0) {
                                paraStack.lastOrNull()?.let { p ->
                                    if (p.inRun && !p.inInstrText) p.inText = true
                                }
                            }
                            "instrText" -> paraStack.lastOrNull()?.let { p ->
                                if (p.inRun) p.inInstrText = true
                            }
                            "tab" -> if (delDepth == 0 && !isInsideInstrField()) {
                                paraStack.lastOrNull()?.buf?.append('\t')
                            }
                            "cr" -> if (delDepth == 0 && !isInsideInstrField()) {
                                paraStack.lastOrNull()?.buf?.append('\n')
                            }
                            "noBreakHyphen" -> if (delDepth == 0 && !isInsideInstrField()) {
                                paraStack.lastOrNull()?.buf?.append('-')
                            }
                            "softHyphen" -> Unit // Intentionally omitted so words remain searchable.
                            "sym" -> if (delDepth == 0 && !isInsideInstrField()) {
                                val sym = decodeWordSymbol(
                                    font = getWordAttr(parser, "font").orEmpty(),
                                    charHex = getWordAttr(parser, "char").orEmpty(),
                                )
                                if (sym.isNotEmpty()) {
                                    paraStack.lastOrNull()?.buf?.append(sym)
                                }
                            }
                            "br" -> if (delDepth == 0 && !isInsideInstrField()) {
                                val p = paraStack.lastOrNull()
                                val type = getWordAttr(parser, "type")
                                if (type.equals("page", ignoreCase = true) && tableStack.isEmpty()) {
                                    if (p != null && p.buf.isNotEmpty()) {
                                        emitParagraphText(p, p.buf.toString())?.let { yield(it) }
                                        p.buf.setLength(0)
                                    }
                                    yield(BodyEvent.PageBreak)
                                } else {
                                    p?.buf?.append('\n')
                                }
                            }
                        }
                    }
                }

                XmlPullParser.TEXT -> {
                    if (altSkipDepth == 0) {
                        val p = paraStack.lastOrNull()
                        if (p != null && shouldEmitText(p)) {
                            val txt = parser.text
                            if (!txt.isNullOrEmpty()) {
                                p.buf.append(txt)
                                // Guard against giant single non-table paragraphs exhausting memory.
                                if (tableStack.isEmpty() && p.tableDepthAtStart == 0 && p.buf.length >= limits.maxSectionChars) {
                                    val flushed = splitAndDrainParagraph(p.buf, limits.maxSectionChars)
                                    for (piece in flushed) {
                                        emitParagraphText(p, piece)?.let { yield(it) }
                                    }
                                }
                            }
                        }
                    }
                }

                XmlPullParser.END_TAG -> {
                    val ns = parser.namespace
                    val local = parser.name

                    if (isMarkupCompatNs(ns)) {
                        when (local) {
                            "Choice", "Fallback" -> {
                                if (altSkipDepth > 0) {
                                    altSkipDepth--
                                } else {
                                    altStack.lastOrNull()?.let { top ->
                                        top.inChoice = false
                                        top.inFallback = false
                                    }
                                }
                            }
                            "AlternateContent" -> {
                                if (altSkipDepth > 0) {
                                    altSkipDepth--
                                } else if (altStack.isNotEmpty()) {
                                    altStack.removeLast()
                                }
                            }
                        }
                        event = parser.next()
                        continue
                    }

                    if (altSkipDepth > 0) {
                        event = parser.next()
                        continue
                    }

                    if (isWordNs(ns)) {
                        when (local) {
                            "del", "moveFrom" -> if (delDepth > 0) delDepth--
                            "t" -> paraStack.lastOrNull()?.inText = false
                            "instrText" -> paraStack.lastOrNull()?.inInstrText = false
                            "r" -> paraStack.lastOrNull()?.let { p ->
                                p.inRun = false
                                p.inText = false
                                p.inInstrText = false
                            }
                            "numPr" -> paraStack.lastOrNull()?.inNumPr = false
                            "pPr" -> paraStack.lastOrNull()?.let { p ->
                                p.inPPr = false
                                p.inNumPr = false
                                if (p.pageBreakBefore && tableStack.isEmpty() && delDepth == 0) {
                                    yield(BodyEvent.PageBreak)
                                    p.pageBreakBefore = false
                                }
                            }
                            "p" -> if (delDepth == 0 && paraStack.isNotEmpty()) {
                                val finished = paraStack.removeLast()
                                emitParagraphText(finished, finished.buf.toString())?.let { yield(it) }
                            }
                            "tc" -> if (delDepth == 0) {
                                tableStack.lastOrNull()?.let { ts ->
                                    val cellText = ts.cellParagraphs.joinToString("; ").trim()
                                    ts.rowCells.add(cellText)
                                    ts.cellParagraphs.clear()
                                    ts.inCell = false
                                }
                            }
                            "tr" -> if (delDepth == 0) {
                                val ts = tableStack.lastOrNull()
                                if (ts != null && ts.rowCells.any { it.isNotBlank() }) {
                                    val rowText = ts.rowCells.joinToString(" | ")
                                    ts.rowCells.clear()
                                    if (tableStack.size >= 2) {
                                        val parent = tableStack[tableStack.size - 2]
                                        parent.cellParagraphs.add(rowText)
                                    } else {
                                        yield(BodyEvent.Paragraph(rowText))
                                    }
                                }
                            }
                            "tbl" -> if (delDepth == 0 && tableStack.isNotEmpty()) {
                                tableStack.removeLast()
                            }
                        }
                    }
                }
            }
            event = parser.next()
        }
    }

    private fun parseSmallPart(
        input: InputStream,
        isFootnotePart: Boolean,
        deadlineNs: Long,
    ): ParseResult {
        val parser = createConfiguredParser(input)
        val items = ArrayList<String>()
        var hasTracked = false
        var delDepth = 0
        var altSkipDepth = 0
        val altStack = ArrayDeque<AltContentState>()
        val fieldStack = ArrayDeque<FieldState>()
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

        fun isInsideInstrField(): Boolean = fieldStack.any { it == FieldState.IN_INSTR }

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
                    val ns = parser.namespace
                    val local = parser.name
                    if (isMarkupCompatNs(ns)) {
                        when (local) {
                            "AlternateContent" -> if (altSkipDepth > 0) altSkipDepth++ else altStack.addLast(AltContentState())
                            "Choice" -> if (altSkipDepth > 0) altSkipDepth++ else {
                                val top = altStack.lastOrNull()
                                if (top != null && !top.choiceTaken) {
                                    top.choiceTaken = true
                                    top.inChoice = true
                                } else {
                                    altSkipDepth++
                                }
                            }
                            "Fallback" -> if (altSkipDepth > 0) altSkipDepth++ else {
                                val top = altStack.lastOrNull()
                                if (top != null && top.choiceTaken) altSkipDepth++
                                else if (top != null) {
                                    top.choiceTaken = true
                                    top.inFallback = true
                                }
                            }
                        }
                        event = parser.next()
                        continue
                    }
                    if (altSkipDepth > 0) {
                        event = parser.next()
                        continue
                    }
                    if (isWordNs(ns)) {
                        when (local) {
                            "del", "moveFrom" -> {
                                hasTracked = true
                                delDepth++
                            }
                            "ins", "moveTo", "rPrChange", "pPrChange" -> hasTracked = true
                            "fldChar" -> if (delDepth == 0) {
                                when (getWordAttr(parser, "fldCharType")?.lowercase()) {
                                    "begin" -> fieldStack.addLast(FieldState.IN_INSTR)
                                    "separate" -> if (fieldStack.isNotEmpty()) {
                                        fieldStack.removeLast()
                                        fieldStack.addLast(FieldState.IN_RESULT)
                                    }
                                    "end" -> if (fieldStack.isNotEmpty()) fieldStack.removeLast()
                                }
                            }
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
                            "tab" -> if (inParagraph && delDepth == 0 && !skipFootnote && !isInsideInstrField()) paraBuf.append('\t')
                            "br", "cr" -> if (inParagraph && delDepth == 0 && !skipFootnote && !isInsideInstrField()) paraBuf.append(' ')
                            "noBreakHyphen" -> if (inParagraph && delDepth == 0 && !skipFootnote && !isInsideInstrField()) paraBuf.append('-')
                            "sym" -> if (inParagraph && delDepth == 0 && !skipFootnote && !isInsideInstrField()) {
                                val sym = decodeWordSymbol(getWordAttr(parser, "font").orEmpty(), getWordAttr(parser, "char").orEmpty())
                                if (sym.isNotEmpty()) paraBuf.append(sym)
                            }
                        }
                    }
                }
                XmlPullParser.TEXT -> {
                    if (altSkipDepth == 0 && inText && delDepth == 0 && !inInstrText && !skipFootnote && !isInsideInstrField()) {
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
                    val ns = parser.namespace
                    val local = parser.name
                    if (isMarkupCompatNs(ns)) {
                        when (local) {
                            "Choice", "Fallback" -> if (altSkipDepth > 0) altSkipDepth-- else altStack.lastOrNull()?.let {
                                it.inChoice = false
                                it.inFallback = false
                            }
                            "AlternateContent" -> if (altSkipDepth > 0) altSkipDepth-- else if (altStack.isNotEmpty()) altStack.removeLast()
                        }
                        event = parser.next()
                        continue
                    }
                    if (altSkipDepth > 0) {
                        event = parser.next()
                        continue
                    }
                    if (isWordNs(ns)) {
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
            // Not supported by this implementation.
        }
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

    private fun isMarkupCompatNs(namespace: String?): Boolean =
        namespace == MC_NS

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
            if (digit != null && digit in 1..9) return digit.coerceIn(1, 6)
        }
        return 0
    }

    private fun isListStyle(styleVal: String): Boolean {
        val s = styleVal.trim().lowercase().replace(" ", "").replace("-", "").replace("_", "")
        return s.startsWith("listbullet") || s.startsWith("listnumber") || s == "listparagraph"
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

    internal fun decodeWordSymbol(font: String, charHex: String): String {
        val code = charHex.trim().removePrefix("0x").removePrefix("0X").toIntOrNull(16) ?: return ""
        val f = font.trim().lowercase()
        val mapped = when {
            f.contains("wingdings") -> WINGDINGS_MAP[code]
            f.contains("symbol") -> SYMBOL_MAP[code]
            else -> SYMBOL_MAP[code] ?: WINGDINGS_MAP[code]
        }
        if (mapped != null) return mapped
        return when {
            code in 0x20..0x7E -> code.toChar().toString()
            code in 0x00A0..0xD7FF -> code.toChar().toString()
            else -> ""
        }
    }

    private companion object {
        const val WORD_NS_TRANSITIONAL = "http://schemas.openxmlformats.org/wordprocessingml/2006/main"
        const val WORD_NS_STRICT = "http://purl.oclc.org/ooxml/wordprocessingml/main"
        const val MC_NS = "http://schemas.openxmlformats.org/markup-compatibility/2006"
        val HEADER_ENTRY_REGEX = Regex("""word/header\d*\.xml""")
        val FOOTER_ENTRY_REGEX = Regex("""word/footer\d*\.xml""")
        val STANDARD_XML_ENTITIES = setOf("lt", "gt", "amp", "quot", "apos")

        val SYMBOL_MAP = mapOf(
            0xF020 to " ",
            0xF02D to "−",
            0xF0A3 to "≤",
            0xF0A5 to "∞",
            0xF0AB to "↔",
            0xF0AC to "←",
            0xF0AD to "↑",
            0xF0AE to "→",
            0xF0AF to "↓",
            0xF0B0 to "°",
            0xF0B1 to "±",
            0xF0B3 to "≥",
            0xF0B4 to "×",
            0xF0B7 to "•",
            0xF0B8 to "÷",
            0xF0B9 to "≠",
            0xF0D2 to "®",
            0xF0D3 to "©",
            0xF0D4 to "™",
            0xF0E2 to "®",
            0xF0E3 to "©",
            0xF0E4 to "™",
        )

        val WINGDINGS_MAP = mapOf(
            0xF06C to "•",
            0xF06E to "■",
            0xF06F to "□",
            0xF071 to "□",
            0xF076 to "❖",
            0xF0A7 to "▪",
            0xF0A8 to "□",
            0xF0D8 to "➤",
            0xF0E0 to "→",
            0xF0E8 to "→",
            0xF0FB to "✗",
            0xF0FC to "✓",
            0xF0FD to "☒",
            0xF0FE to "☑",
        )
    }
}
