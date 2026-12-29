package io.github.premkumar4701.dailytool.domain.skills.executors

import io.github.premkumar4701.dailytool.core.common.RecoveryAction
import io.github.premkumar4701.dailytool.core.common.SkillExecutionResult
import io.github.premkumar4701.dailytool.core.storage.search.OCR_VERIFICATION_NOTICE
import io.github.premkumar4701.dailytool.core.storage.search.PageKind
import io.github.premkumar4701.dailytool.core.storage.search.SearchResult
import io.github.premkumar4701.dailytool.core.storage.search.SessionSearchStore
import io.github.premkumar4701.dailytool.domain.skills.registry.dispatch.SkillDispatcher
import io.github.premkumar4701.dailytool.domain.skills.registry.dispatch.SkillExecutor
import io.github.premkumar4701.dailytool.domain.skills.registry.model.SearchMode
import io.github.premkumar4701.dailytool.domain.skills.registry.request.SkillExecutionRequest

/**
 * Formatted search output returned by `skill_search_document` executor.
 */
data class DocumentSearchHitOutput(
    val docId: String,
    val unitNumber: Int,
    val kind: PageKind,
    val snippet: String,
    val matchCount: Int,
    val isOcrDerived: Boolean = false,
    val ocrNotice: String? = null,
) {
    val label: String
        get() = if (kind == PageKind.SECTION) "Section $unitNumber" else "Page $unitNumber"
}

data class DocumentSearchSkillOutput(
    val query: String,
    val mode: SearchMode,
    val hits: List<DocumentSearchHitOutput>,
    val truncated: Boolean,
    val elapsedMs: Long,
    val summary: String,
    val containsOcrText: Boolean = false,
    val ocrNotice: String? = null,
)

private val AMOUNT_LIKE_REGEX = Regex("""^[₹$€£]?\s*\d{1,3}(?:,\d{3})*(?:\.\d{1,2})?\.?$""")

class SearchDocumentSkillExecutor(
    private val searchStore: SessionSearchStore,
) : SkillExecutor<SkillExecutionRequest.SearchDocument, DocumentSearchSkillOutput> {

    override suspend fun execute(
        request: SkillExecutionRequest.SearchDocument
    ): SkillExecutionResult<DocumentSearchSkillOutput> {
        val t0 = System.nanoTime()
        val rawResult = when (request.mode) {
            SearchMode.REGEX -> searchStore.searchRegex(request.query)
            SearchMode.EXACT -> {
                val trimmed = request.query.trim()
                if (AMOUNT_LIKE_REGEX.matches(trimmed) && (trimmed.contains(',') || trimmed.any { it in "$€£₹" })) {
                    searchStore.searchAmount(trimmed)
                } else {
                    searchStore.searchPhrase(trimmed)
                }
            }
        }
        val elapsedMs = ((System.nanoTime() - t0) / 1_000_000L).coerceAtLeast(0L)

        return when (rawResult) {
            is SearchResult.Failure -> SkillExecutionResult.PartialFailure(
                rollbackState = null,
                reason = rawResult.reason.message,
                recoveryAction = RecoveryAction.PROMPT_USER_FOR_PARAMS,
            )
            is SearchResult.Success -> {
                val hits = rawResult.hits.map { hit ->
                    val kind = searchStore.getPageKind(hit.docId, hit.pageNum) ?: PageKind.PAGE
                    DocumentSearchHitOutput(
                        docId = hit.docId,
                        unitNumber = hit.pageNum,
                        kind = kind,
                        snippet = hit.snippet,
                        matchCount = hit.matchCount,
                        isOcrDerived = hit.isOcrDerived,
                        ocrNotice = hit.ocrNotice,
                    )
                }
                val anyOcr = hits.any { it.isOcrDerived }
                val notice = if (anyOcr) OCR_VERIFICATION_NOTICE else null
                val ocrSuffix = if (anyOcr) " [$OCR_VERIFICATION_NOTICE]" else ""
                val summary = if (hits.isEmpty()) {
                    "No matches for \"${request.query}\" (${request.mode.wireName}) in ${elapsedMs}ms."
                } else {
                    val truncNote = if (rawResult.truncated) " (truncated)" else ""
                    "${hits.size} match(es)$truncNote for \"${request.query}\" (${request.mode.wireName}) in ${elapsedMs}ms.$ocrSuffix"
                }
                SkillExecutionResult.Success(
                    data = DocumentSearchSkillOutput(
                        query = request.query,
                        mode = request.mode,
                        hits = hits,
                        truncated = rawResult.truncated,
                        elapsedMs = elapsedMs,
                        summary = summary,
                        containsOcrText = anyOcr,
                        ocrNotice = notice,
                    ),
                    summary = summary,
                )
            }
        }
    }
}

/**
 * Creates a [SkillDispatcher] with `skill_search_document` bound to the active
 * session's [SessionSearchStore]. Summarize and Smart Patch remain unbound so
 * they honestly report "not available yet".
 */
fun createDocumentSkillDispatcher(
    searchStore: SessionSearchStore,
): SkillDispatcher = SkillDispatcher.Builder()
    .bindSearchDocument(SearchDocumentSkillExecutor(searchStore))
    .build()
