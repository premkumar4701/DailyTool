package io.github.premkumar4701.dailytool.core.storage.search

/**
 * Whether a [DocumentPage] represents a fixed physical page (PDF) or a logical
 * split section (DOCX, TXT, Markdown).
 */
enum class PageKind {
    PAGE,
    SECTION
}

/**
 * Origin of extracted text so downstream consumers (search, summary, Smart Patch)
 * can distinguish exact digital text from approximate OCR output.
 */
enum class TextProvenance {
    DIGITAL,
    OCR
}

const val OCR_VERIFICATION_NOTICE = "OCR text, verify important numbers"

/**
 * Single paragraph (or table row) inside a [DocumentPage], with a stable
 * 1-based global index across the entire document.
 */
data class DocumentParagraph(
    val index: Int,
    val pageNum: Int,
    val kind: PageKind,
    val text: String,
    val provenance: TextProvenance = TextProvenance.DIGITAL,
    val hasUncertainAmount: Boolean = false
) {
    /** True when extracted by OCR rather than digital text. */
    val isOcrDerived: Boolean
        get() = provenance == TextProvenance.OCR
}

/**
 * Type-system guard enforcing that Smart Patch never silently edits OCR-only text.
 */
sealed interface PatchEligibility {
    data class Allowed(val paragraph: DocumentParagraph) : PatchEligibility
    data class RefusedOcrOnly(
        val paragraph: DocumentParagraph,
        val reason: String = "Edits cannot be applied from OCR-only text. Verify important numbers and edit manually."
    ) : PatchEligibility
}

fun DocumentParagraph.checkPatchEligibility(): PatchEligibility =
    if (isOcrDerived) PatchEligibility.RefusedOcrOnly(this)
    else PatchEligibility.Allowed(this)

/**
 * Single extracted document page or logical section to be indexed into a
 * session's FTS5 database.
 */
data class DocumentPage(
    val docId: String,
    val pageNum: Int,
    val text: String,
    val kind: PageKind = PageKind.PAGE,
    val paragraphs: List<DocumentParagraph> = emptyList(),
    val provenance: TextProvenance = TextProvenance.DIGITAL,
    val hasUncertainAmount: Boolean = false
) {
    val isOcrDerived: Boolean
        get() = provenance == TextProvenance.OCR
}

/**
 * Lookup helper mapping 1-based global paragraph indexes to their owning
 * paragraph and page/section number.
 */
class DocumentParagraphIndex(pages: Iterable<DocumentPage>) {
    private val byIndex: Map<Int, DocumentParagraph> = buildMap {
        for (page in pages) {
            for (para in page.paragraphs) {
                put(para.index, para)
            }
        }
    }

    val size: Int get() = byIndex.size

    fun getParagraph(index: Int): DocumentParagraph? = byIndex[index]

    fun getPageNum(index: Int): Int? = byIndex[index]?.pageNum

    fun getKind(index: Int): PageKind? = byIndex[index]?.kind
}

/**
 * Splits extracted PDF page text into blank-line-separated paragraphs.
 */
object ParagraphSplitter {
    private val BLANK_LINE_REGEX = Regex("""\r?\n[ \t]*\r?\n+""")

    fun splitBlocks(text: String): List<String> {
        if (text.isBlank()) return emptyList()
        return text
            .split(BLANK_LINE_REGEX)
            .map { it.trim() }
            .filter { it.isNotEmpty() }
    }
}

/**
 * Search mode executed by [SessionSearchStore].
 * Note: `amount_range` is intentionally deferred to Phase 2.
 */
enum class SearchMode {
    KEYWORD,
    PHRASE,
    PREFIX,
    AMOUNT,
    REGEX
}

/**
 * Bounded search hit referencing a specific document page.
 */
data class SearchHit(
    val docId: String,
    val pageNum: Int,
    val snippet: String,
    val matchCount: Int = 1,
    val matchedValues: List<String> = emptyList(),
    val isOcrDerived: Boolean = false,
    val ocrNotice: String? = null
)

sealed interface SearchErrorReason {
    val message: String

    data class EmptyQuery(
        override val message: String = "Search query cannot be empty."
    ) : SearchErrorReason

    data class InvalidPattern(
        override val message: String
    ) : SearchErrorReason

    data class UnsafeRegex(
        override val message: String
    ) : SearchErrorReason

    data class TimeoutOrCancelled(
        override val message: String
    ) : SearchErrorReason

    data class QueryFailure(
        override val message: String = "Search failed."
    ) : SearchErrorReason
}

sealed interface SearchResult {
    data class Success(
        val hits: List<SearchHit>,
        val truncated: Boolean,
        val candidatePagesScanned: Int,
        val mode: SearchMode
    ) : SearchResult

    data class Failure(val reason: SearchErrorReason) : SearchResult
}

sealed interface IndexResult {
    data class Success(
        val pageCount: Int,
        val dbSizeBytes: Long
    ) : IndexResult

    data object Cancelled : IndexResult

    data class Failure(val message: String) : IndexResult
}

object SearchDefaults {
    const val MAX_RESULTS = 100
    const val MAX_SNIPPET_CHARS = 200
    const val REGEX_TIMEOUT_MS = 250L
    const val MAX_REGEX_PATTERN_LENGTH = 256
    const val BATCH_SIZE = 20
}
