package io.github.premkumar4701.dailytool.engine.document.text

import android.os.ParcelFileDescriptor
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
import java.io.BufferedReader
import java.io.File
import java.io.FileInputStream
import java.io.FilterInputStream
import java.io.IOException
import java.io.InputStream
import java.io.InputStreamReader
import java.io.PushbackInputStream
import java.nio.ByteBuffer
import java.nio.charset.Charset
import java.nio.charset.CodingErrorAction
import java.nio.charset.StandardCharsets

/**
 * Streaming TXT and Markdown extractor with:
 * - Encoding detection: BOM -> strict UTF-8 -> UTF-16 heuristic -> Windows-1252 fallback
 * - Hard size cap (default 20 MiB)
 * - Line-ending normalization (`\r\n` and `\r` -> `\n`)
 * - Logical sections (~3,000 chars, [PageKind.SECTION])
 * - Stable 1-based global [DocumentParagraph.index] across all sections
 */
class TextDocumentExtractor(
    private val isMarkdown: Boolean = false,
    private val maxFileBytes: Long = DEFAULT_MAX_FILE_BYTES,
    private val maxSectionChars: Int = DEFAULT_MAX_SECTION_CHARS,
) : DocumentExtractor {

    override val supportedMimeTypes: Set<String> = if (isMarkdown) {
        setOf(DocumentMimeTypes.MARKDOWN, DocumentMimeTypes.X_MARKDOWN)
    } else {
        setOf(DocumentMimeTypes.TXT)
    }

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
        val statSize = fd.statSize
        if (statSize > maxFileBytes) {
            throw DocumentException(
                DocumentError.LIMIT_EXCEEDED,
                "Text document exceeds the maximum allowed size (${maxFileBytes / (1024 * 1024)} MiB)."
            )
        }
        val dup = try {
            fd.dup()
        } catch (e: IOException) {
            throw DocumentException(DocumentError.IO_ERROR, "Unable to duplicate text file descriptor.", e)
        }
        openFd = dup
    }

    @Throws(DocumentException::class)
    fun open(file: File) {
        close()
        if (!file.isFile) {
            throw DocumentException(DocumentError.IO_ERROR, "Text file does not exist or cannot be read.")
        }
        if (file.length() > maxFileBytes) {
            throw DocumentException(
                DocumentError.LIMIT_EXCEEDED,
                "Text document exceeds the maximum allowed size (${maxFileBytes / (1024 * 1024)} MiB)."
            )
        }
        openFile = file
    }

    override fun extractPages(docId: String): Sequence<DocumentPage> {
        val fd = openFd
        val file = openFile
        if (fd == null && file == null) {
            throw DocumentException(DocumentError.IO_ERROR, "Text document is not open.")
        }
        return extractFromStream(docId) {
            when {
                file != null -> file.inputStream()
                fd != null -> {
                    val fis = FileInputStream(fd.fileDescriptor)
                    try {
                        fis.channel.position(0L)
                    } catch (_: IOException) {
                        // Non-seekable stream.
                    }
                    fis
                }
                else -> throw DocumentException(DocumentError.IO_ERROR, "Text document is not open.")
            }
        }
    }

    fun extractFromStream(
        docId: String,
        streamProvider: () -> InputStream,
    ): Sequence<DocumentPage> = sequence {
        mutableWarnings.clear()
        lastSectionCount = -1
        currentMetadata = DocumentMetadata(isLogicalPagination = true)

        val source = try {
            streamProvider()
        } catch (e: IOException) {
            throw DocumentException(DocumentError.IO_ERROR, "Unable to open text document stream.", e)
        }

        val cap = maxSectionChars.coerceAtLeast(100)
        var nextSectionNum = 1
        var nextParaIndex = 1
        var yieldedCount = 0
        val sectionBuf = StringBuilder(cap)
        val sectionParas = ArrayList<DocumentParagraph>()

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

        fun appendParagraph(rawPara: String): List<DocumentPage> {
            val trimmed = rawPara.trim()
            if (trimmed.isEmpty()) return emptyList()
            val flushed = ArrayList<DocumentPage>(1)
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

        try {
            source.use { raw ->
                val limited = SizeLimitedInputStream(raw, maxFileBytes)
                val pushback = PushbackInputStream(limited, SNIFF_BYTES)
                val sample = ByteArray(SNIFF_BYTES)
                val sampleLen = readUpTo(pushback, sample, SNIFF_BYTES)

                val detection = detectCharset(sample, sampleLen)
                val pushOffset = detection.bomLength.coerceAtMost(sampleLen)
                if (sampleLen > pushOffset) {
                    pushback.unread(sample, pushOffset, sampleLen - pushOffset)
                }

                currentMetadata = DocumentMetadata(
                    isLogicalPagination = true,
                    detectedEncoding = detection.label,
                )
                if (detection.usedFallback) {
                    mutableWarnings.add(
                        DocumentWarning(
                            DocumentWarningCode.ENCODING_FALLBACK,
                            "File is not valid UTF-8; decoded using ${detection.label} fallback."
                        )
                    )
                }

                val reader = BufferedReader(InputStreamReader(pushback, detection.charset), 16 * 1024)
                val paraBuf = StringBuilder(512)
                var prevCharWasCr = false

                fun flushParaBuf(): List<DocumentPage> {
                    if (paraBuf.isEmpty()) return emptyList()
                    val text = paraBuf.toString()
                    paraBuf.setLength(0)
                    return appendParagraph(text)
                }

                val lineBuf = StringBuilder(256)
                val charChunk = CharArray(8 * 1024)
                while (true) {
                    val read = reader.read(charChunk)
                    if (read <= 0) break
                    for (i in 0 until read) {
                        val ch = charChunk[i]
                        if (ch == '\r') {
                            prevCharWasCr = true
                            // End of line (normalized to '\n').
                            val line = lineBuf.toString()
                            lineBuf.setLength(0)
                            if (line.isBlank()) {
                                for (p in flushParaBuf()) yield(p)
                            } else {
                                if (paraBuf.isNotEmpty()) paraBuf.append('\n')
                                paraBuf.append(line)
                                if (paraBuf.length >= cap) {
                                    for (p in flushParaBuf()) yield(p)
                                }
                            }
                            continue
                        }
                        if (ch == '\n') {
                            if (prevCharWasCr) {
                                prevCharWasCr = false
                                continue
                            }
                            val line = lineBuf.toString()
                            lineBuf.setLength(0)
                            if (line.isBlank()) {
                                for (p in flushParaBuf()) yield(p)
                            } else {
                                if (paraBuf.isNotEmpty()) paraBuf.append('\n')
                                paraBuf.append(line)
                                if (paraBuf.length >= cap) {
                                    for (p in flushParaBuf()) yield(p)
                                }
                            }
                            continue
                        }
                        prevCharWasCr = false
                        lineBuf.append(ch)
                        if (lineBuf.length >= cap) {
                            if (paraBuf.isNotEmpty()) paraBuf.append('\n')
                            paraBuf.append(lineBuf)
                            lineBuf.setLength(0)
                            for (p in flushParaBuf()) yield(p)
                        }
                    }
                }
                if (lineBuf.isNotEmpty()) {
                    if (paraBuf.isNotEmpty()) paraBuf.append('\n')
                    paraBuf.append(lineBuf)
                    lineBuf.setLength(0)
                }
                for (p in flushParaBuf()) yield(p)
                buildCurrentSection()?.let { yield(it) }

                currentMetadata = currentMetadata.copy(
                    uncompressedBytesRead = limited.bytesRead,
                )
            }
            lastSectionCount = yieldedCount
        } catch (e: DocumentException) {
            throw e
        } catch (e: IOException) {
            throw DocumentException(DocumentError.IO_ERROR, "Failed while reading text document.", e)
        }
    }

    override fun extractPage(docId: String, pageIndex: Int): DocumentPage {
        if (pageIndex < 0) {
            throw DocumentException(DocumentError.IO_ERROR, "Invalid section index: $pageIndex")
        }
        var idx = 0
        for (page in extractPages(docId)) {
            if (idx == pageIndex) return page
            idx++
        }
        throw DocumentException(DocumentError.IO_ERROR, "Section index $pageIndex out of bounds (count=$idx).")
    }

    override fun close() {
        openFile = null
        val fd = openFd
        if (fd != null) {
            openFd = null
            try { fd.close() } catch (_: Throwable) {}
        }
    }

    internal data class EncodingDetection(
        val charset: Charset,
        val label: String,
        val bomLength: Int,
        val usedFallback: Boolean,
    )

    internal fun detectCharset(sample: ByteArray, length: Int): EncodingDetection {
        if (length == 0) {
            return EncodingDetection(StandardCharsets.UTF_8, "UTF-8", 0, usedFallback = false)
        }
        // 1. BOM detection
        if (length >= 3 &&
            sample[0] == 0xEF.toByte() &&
            sample[1] == 0xBB.toByte() &&
            sample[2] == 0xBF.toByte()
        ) {
            return EncodingDetection(StandardCharsets.UTF_8, "UTF-8-BOM", 3, usedFallback = false)
        }
        if (length >= 4 &&
            sample[0] == 0xFF.toByte() &&
            sample[1] == 0xFE.toByte() &&
            sample[2] == 0x00.toByte() &&
            sample[3] == 0x00.toByte()
        ) {
            return EncodingDetection(Charset.forName("UTF-32LE"), "UTF-32LE-BOM", 4, usedFallback = false)
        }
        if (length >= 4 &&
            sample[0] == 0x00.toByte() &&
            sample[1] == 0x00.toByte() &&
            sample[2] == 0xFE.toByte() &&
            sample[3] == 0xFF.toByte()
        ) {
            return EncodingDetection(Charset.forName("UTF-32BE"), "UTF-32BE-BOM", 4, usedFallback = false)
        }
        if (length >= 2 && sample[0] == 0xFF.toByte() && sample[1] == 0xFE.toByte()) {
            return EncodingDetection(StandardCharsets.UTF_16LE, "UTF-16LE-BOM", 2, usedFallback = false)
        }
        if (length >= 2 && sample[0] == 0xFE.toByte() && sample[1] == 0xFF.toByte()) {
            return EncodingDetection(StandardCharsets.UTF_16BE, "UTF-16BE-BOM", 2, usedFallback = false)
        }

        // 2. UTF-16 heuristic (without BOM) — must run before UTF-8 because NUL bytes are valid UTF-8.
        if (length >= 4) {
            var evenNuls = 0
            var oddNuls = 0
            val pairs = length / 2
            for (i in 0 until pairs) {
                if (sample[i * 2].toInt() == 0) evenNuls++
                if (sample[i * 2 + 1].toInt() == 0) oddNuls++
            }
            if (oddNuls > pairs / 4 && evenNuls < pairs / 10) {
                return EncodingDetection(StandardCharsets.UTF_16LE, "UTF-16LE", 0, usedFallback = true)
            }
            if (evenNuls > pairs / 4 && oddNuls < pairs / 10) {
                return EncodingDetection(StandardCharsets.UTF_16BE, "UTF-16BE", 0, usedFallback = true)
            }
        }

        // 3. Strict valid UTF-8 (trim trailing partial sequence if sniff buffer was full)
        val utf8CheckLen = if (length == SNIFF_BYTES) trimTrailingUtf8Continuation(sample, length) else length
        if (isValidUtf8(sample, utf8CheckLen)) {
            return EncodingDetection(StandardCharsets.UTF_8, "UTF-8", 0, usedFallback = false)
        }

        // 4. Windows-1252 fallback
        return EncodingDetection(Charset.forName("windows-1252"), "windows-1252", 0, usedFallback = true)
    }

    private fun trimTrailingUtf8Continuation(bytes: ByteArray, length: Int): Int {
        var end = length
        var back = 0
        while (end > 0 && back < 3 && (bytes[end - 1].toInt() and 0xC0) == 0x80) {
            end--
            back++
        }
        if (end > 0 && (bytes[end - 1].toInt() and 0xC0) == 0xC0) {
            // Leading byte of a multi-byte sequence split at buffer boundary.
            end--
        }
        return end
    }

    private fun isValidUtf8(bytes: ByteArray, length: Int): Boolean {
        return try {
            val decoder = StandardCharsets.UTF_8.newDecoder()
                .onMalformedInput(CodingErrorAction.REPORT)
                .onUnmappableCharacter(CodingErrorAction.REPORT)
            decoder.decode(ByteBuffer.wrap(bytes, 0, length))
            true
        } catch (_: Exception) {
            false
        }
    }

    private fun readUpTo(input: InputStream, dest: ByteArray, maxLen: Int): Int {
        var total = 0
        while (total < maxLen) {
            val n = input.read(dest, total, maxLen - total)
            if (n <= 0) break
            total += n
        }
        return total
    }

    private class SizeLimitedInputStream(
        input: InputStream,
        private val maxBytes: Long,
    ) : FilterInputStream(input) {
        var bytesRead: Long = 0L
            private set

        override fun read(): Int {
            val b = super.read()
            if (b >= 0) {
                bytesRead++
                checkLimit()
            }
            return b
        }

        override fun read(b: ByteArray, off: Int, len: Int): Int {
            val n = super.read(b, off, len)
            if (n > 0) {
                bytesRead += n.toLong()
                checkLimit()
            }
            return n
        }

        private fun checkLimit() {
            if (bytesRead > maxBytes) {
                throw DocumentException(
                    DocumentError.LIMIT_EXCEEDED,
                    "Text document exceeds the maximum allowed size (${maxBytes / (1024 * 1024)} MiB)."
                )
            }
        }
    }

    companion object {
        const val DEFAULT_MAX_FILE_BYTES: Long = 20L * 1024 * 1024
        const val DEFAULT_MAX_SECTION_CHARS: Int = 3_000
        private const val SNIFF_BYTES: Int = 64 * 1024
    }
}
