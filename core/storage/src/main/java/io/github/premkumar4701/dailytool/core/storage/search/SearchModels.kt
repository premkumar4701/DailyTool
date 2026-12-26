package io.github.premkumar4701.dailytool.core.storage.search

/**
 * Single extracted document page to be indexed into a session's FTS5 database.
 */
data class DocumentPage(
    val docId: String,
    val pageNum: Int,
    val text: String
)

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
    val matchedValues: List<String> = emptyList()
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
