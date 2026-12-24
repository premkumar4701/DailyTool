package io.github.premkumar4701.dailytool.domain.skills.registry.model

data class RequestValidationError(
    val field: String,
    val message: String
)

data class ResolvedBox(
    val x1: Int,
    val y1: Int,
    val x2: Int,
    val y2: Int
)

data class PageRange(
    val startPage: Int,
    val endPage: Int
)

enum class SummaryDepth(val wireName: String) {
    BRIEF("brief"),
    DETAILED("detailed")
}

enum class SearchMode(val wireName: String) {
    EXACT("exact"),
    REGEX("regex")
}
