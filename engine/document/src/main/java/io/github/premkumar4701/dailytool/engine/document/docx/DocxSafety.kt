package io.github.premkumar4701.dailytool.engine.document.docx

import io.github.premkumar4701.dailytool.engine.document.DocumentError
import io.github.premkumar4701.dailytool.engine.document.DocumentException
import java.io.FilterInputStream
import java.io.InputStream
import java.io.PushbackInputStream
import java.nio.charset.StandardCharsets

/**
 * Hard safety bounds applied while streaming untrusted DOCX archives.
 */
data class DocxSafetyLimits(
    val maxUncompressedTotalBytes: Long = 50L * 1024 * 1024,
    val maxSingleEntryBytes: Long = 25L * 1024 * 1024,
    val maxEntryCount: Int = 2_000,
    val maxCompressionRatio: Int = 100,
    val minBytesForRatioCheck: Long = 64L * 1024,
    val maxWallTimeMs: Long = 15_000L,
    val maxExtraPartBytes: Int = 512 * 1024,
    val maxSectionChars: Int = 3_000,
    val maxNestedTableDepth: Int = 8,
    val maxEntityRefs: Int = 10_000,
)

/**
 * Classifies container magic bytes before opening a DOCX zip stream.
 */
internal object DocxContainerSniffer {
    const val MAX_SNIFF_BYTES = 64 * 1024
    const val MAX_OLE_SCAN_BYTES = 512 * 1024

    private val ZIP_LOCAL_HEADER = byteArrayOf(0x50, 0x4B, 0x03, 0x04)
    private val ZIP_EMPTY_ARCHIVE = byteArrayOf(0x50, 0x4B, 0x05, 0x06)
    private val ZIP_SPANNED_ARCHIVE = byteArrayOf(0x50, 0x4B, 0x07, 0x08)
    private val OLE2_MAGIC = byteArrayOf(
        0xD0.toByte(), 0xCF.toByte(), 0x11, 0xE0.toByte(),
        0xA1.toByte(), 0xB1.toByte(), 0x1A, 0xE1.toByte()
    )

    private val UTF16_ENCRYPTED_PACKAGE = "EncryptedPackage".toByteArray(StandardCharsets.UTF_16LE)
    private val UTF16_ENCRYPTION_INFO = "EncryptionInfo".toByteArray(StandardCharsets.UTF_16LE)
    private val UTF16_WORD_DOCUMENT = "WordDocument".toByteArray(StandardCharsets.UTF_16LE)

    private val ASCII_ENCRYPTED_PACKAGE = "EncryptedPackage".toByteArray(StandardCharsets.US_ASCII)
    private val ASCII_ENCRYPTION_INFO = "EncryptionInfo".toByteArray(StandardCharsets.US_ASCII)

    @Throws(DocumentException::class)
    fun validateAndPrepare(input: InputStream): PushbackInputStream {
        val pushback = PushbackInputStream(input, MAX_SNIFF_BYTES)
        val header = ByteArray(8)
        val read = readUpTo(pushback, header, 0, header.size)
        if (read == 0) {
            throw DocumentException(
                DocumentError.CORRUPTED,
                "File is empty or not a valid DOCX archive."
            )
        }

        if (startsWith(header, read, OLE2_MAGIC)) {
            classifyOle2(pushback, header, read)
        }

        val isZip = startsWith(header, read, ZIP_LOCAL_HEADER) ||
            startsWith(header, read, ZIP_EMPTY_ARCHIVE) ||
            startsWith(header, read, ZIP_SPANNED_ARCHIVE)
        if (!isZip) {
            throw DocumentException(
                DocumentError.CORRUPTED,
                "File is not a valid DOCX archive (corrupted header or wrong file type)."
            )
        }

        pushback.unread(header, 0, read)
        return pushback
    }

    @Throws(DocumentException::class)
    fun validateHeaderBytes(bytes: ByteArray, length: Int) {
        if (length == 0) {
            throw DocumentException(
                DocumentError.CORRUPTED,
                "File is empty or not a valid DOCX archive."
            )
        }
        if (startsWith(bytes, length, OLE2_MAGIC)) {
            if (containsBytes(bytes, length, UTF16_ENCRYPTED_PACKAGE) ||
                containsBytes(bytes, length, UTF16_ENCRYPTION_INFO) ||
                containsBytes(bytes, length, ASCII_ENCRYPTED_PACKAGE) ||
                containsBytes(bytes, length, ASCII_ENCRYPTION_INFO)
            ) {
                throw DocumentException(
                    DocumentError.PASSWORD_REQUIRED,
                    "This DOCX file is password-protected or encrypted and cannot be opened."
                )
            }
            if (containsBytes(bytes, length, UTF16_WORD_DOCUMENT)) {
                throw DocumentException(
                    DocumentError.UNSUPPORTED_FORMAT,
                    "Legacy .doc format is not supported. Please convert or save the file as .docx or PDF."
                )
            }
            throw DocumentException(
                DocumentError.CORRUPTED,
                "Unexpected compound file format; expected a valid .docx archive."
            )
        }

        val isZip = startsWith(bytes, length, ZIP_LOCAL_HEADER) ||
            startsWith(bytes, length, ZIP_EMPTY_ARCHIVE) ||
            startsWith(bytes, length, ZIP_SPANNED_ARCHIVE)
        if (!isZip) {
            throw DocumentException(
                DocumentError.CORRUPTED,
                "File is not a valid DOCX archive (corrupted header or wrong file type)."
            )
        }
    }

    private fun classifyOle2(input: InputStream, prefix: ByteArray, prefixLen: Int): Nothing {
        val buf = ByteArray(MAX_OLE_SCAN_BYTES)
        System.arraycopy(prefix, 0, buf, 0, prefixLen)
        val extra = readUpTo(input, buf, prefixLen, buf.size - prefixLen)
        val total = prefixLen + extra
        validateHeaderBytes(buf, total)
        throw DocumentException(
            DocumentError.CORRUPTED,
            "Unexpected compound file format; expected a valid .docx archive."
        )
    }

    private fun readUpTo(input: InputStream, dest: ByteArray, offset: Int, len: Int): Int {
        var total = 0
        while (total < len) {
            val n = input.read(dest, offset + total, len - total)
            if (n <= 0) break
            total += n
        }
        return total
    }

    private fun startsWith(data: ByteArray, length: Int, prefix: ByteArray): Boolean {
        if (length < prefix.size) return false
        for (i in prefix.indices) {
            if (data[i] != prefix[i]) return false
        }
        return true
    }

    private fun containsBytes(haystack: ByteArray, haystackLen: Int, needle: ByteArray): Boolean {
        if (needle.isEmpty() || haystackLen < needle.size) return false
        val limit = haystackLen - needle.size
        outer@ for (i in 0..limit) {
            for (j in needle.indices) {
                if (haystack[i + j] != needle[j]) continue@outer
            }
            return true
        }
        return false
    }
}

/**
 * Counts raw compressed bytes pulled from the underlying DOCX stream and checks
 * the wall-clock deadline.
 */
internal class RawCountingInputStream(
    input: InputStream,
    private val deadlineNs: Long,
    private val clockNanos: () -> Long = { System.nanoTime() },
) : FilterInputStream(input) {
    var bytesRead: Long = 0L
        private set

    override fun read(): Int {
        checkDeadline()
        val b = super.read()
        if (b >= 0) bytesRead++
        return b
    }

    override fun read(b: ByteArray, off: Int, len: Int): Int {
        checkDeadline()
        val n = super.read(b, off, len)
        if (n > 0) bytesRead += n.toLong()
        return n
    }

    override fun skip(n: Long): Long {
        checkDeadline()
        val skipped = super.skip(n)
        if (skipped > 0) bytesRead += skipped
        return skipped
    }

    private fun checkDeadline() {
        if (clockNanos() > deadlineNs) {
            throw DocumentException(
                DocumentError.TIMEOUT,
                "DOCX extraction exceeded the allowed time limit."
            )
        }
    }
}

/**
 * Non-closing wrapper around a single zip entry stream that enforces:
 * - max uncompressed bytes per entry
 * - max cumulative uncompressed bytes across entries
 * - max compression ratio against actual compressed bytes read
 * - wall-clock deadline
 * - blocking `<!DOCTYPE` and `<!ENTITY` declarations (ASCII or UTF-16 interleaved NULs)
 */
internal class GuardedEntryInputStream(
    input: InputStream,
    private val limits: DocxSafetyLimits,
    private val deadlineNs: Long,
    private val rawCounter: RawCountingInputStream,
    private val entryCompressedStart: Long,
    private val totalBytesBeforeEntry: Long,
    private val clockNanos: () -> Long = { System.nanoTime() },
) : FilterInputStream(input) {

    var entryBytesRead: Long = 0L
        private set

    // Sliding window of upper-cased non-NUL ASCII bytes to catch <!DOCTYPE and <!ENTITY
    // before the XML parser can begin DTD/entity processing.
    private val window = ByteArray(10)
    private var windowCount = 0

    override fun read(): Int {
        val b = super.read()
        if (b >= 0) {
            accountBytes(1)
            scanByte(b)
        }
        return b
    }

    override fun read(b: ByteArray, off: Int, len: Int): Int {
        val n = super.read(b, off, len)
        if (n > 0) {
            accountBytes(n.toLong())
            for (i in off until off + n) {
                scanByte(b[i].toInt() and 0xFF)
            }
        }
        return n
    }

    override fun close() {
        // Intentionally do not close the underlying ZipInputStream.
    }

    private fun accountBytes(delta: Long) {
        if (clockNanos() > deadlineNs) {
            throw DocumentException(
                DocumentError.TIMEOUT,
                "DOCX extraction exceeded the allowed time limit."
            )
        }
        entryBytesRead += delta
        if (entryBytesRead > limits.maxSingleEntryBytes) {
            throw DocumentException(
                DocumentError.LIMIT_EXCEEDED,
                "DOCX XML entry exceeded maximum allowed uncompressed size."
            )
        }
        val total = totalBytesBeforeEntry + entryBytesRead
        if (total > limits.maxUncompressedTotalBytes) {
            throw DocumentException(
                DocumentError.LIMIT_EXCEEDED,
                "DOCX archive exceeded maximum allowed total uncompressed size."
            )
        }
        if (entryBytesRead >= limits.minBytesForRatioCheck) {
            val compressedDelta = (rawCounter.bytesRead - entryCompressedStart).coerceAtLeast(1L)
            if (entryBytesRead / compressedDelta > limits.maxCompressionRatio.toLong()) {
                throw DocumentException(
                    DocumentError.LIMIT_EXCEEDED,
                    "DOCX entry exceeded safe compression ratio (possible zip bomb)."
                )
            }
        }
    }

    private fun scanByte(raw: Int) {
        if (raw == 0) return // Catch UTF-16LE/BE interleaved NUL bytes.
        val upper = if (raw in 'a'.code..'z'.code) (raw - 32) else raw
        val b = upper.toByte()
        if (windowCount < window.size) {
            window[windowCount++] = b
        } else {
            System.arraycopy(window, 1, window, 0, window.size - 1)
            window[window.size - 1] = b
        }
        if (b == 'E'.code.toByte() && endsWith(DOCTYPE_BYTES)) {
            throw DocumentException(
                DocumentError.LIMIT_EXCEEDED,
                "DOCTYPE declarations are not allowed in DOCX XML."
            )
        }
        if (b == 'Y'.code.toByte() && endsWith(ENTITY_BYTES)) {
            throw DocumentException(
                DocumentError.LIMIT_EXCEEDED,
                "ENTITY declarations are not allowed in DOCX XML."
            )
        }
    }

    private fun endsWith(pattern: ByteArray): Boolean {
        if (windowCount < pattern.size) return false
        val start = windowCount - pattern.size
        for (i in pattern.indices) {
            if (window[start + i] != pattern[i]) return false
        }
        return true
    }

    private companion object {
        val DOCTYPE_BYTES = "<!DOCTYPE".toByteArray(StandardCharsets.US_ASCII)
        val ENTITY_BYTES = "<!ENTITY".toByteArray(StandardCharsets.US_ASCII)
    }
}
