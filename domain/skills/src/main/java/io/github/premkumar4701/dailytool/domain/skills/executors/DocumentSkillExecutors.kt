package io.github.premkumar4701.dailytool.domain.skills.executors

import io.github.premkumar4701.dailytool.core.common.RecoveryAction
import io.github.premkumar4701.dailytool.core.common.SkillExecutionResult
import io.github.premkumar4701.dailytool.core.storage.search.OCR_VERIFICATION_NOTICE
import io.github.premkumar4701.dailytool.core.storage.search.PageKind
import io.github.premkumar4701.dailytool.core.storage.search.SearchResult
import io.github.premkumar4701.dailytool.core.storage.search.SessionSearchStore
import io.github.premkumar4701.dailytool.domain.skills.DocumentSummarySkill
import io.github.premkumar4701.dailytool.domain.skills.SmartPatchOutcome
import io.github.premkumar4701.dailytool.domain.skills.SmartPatchSkill
import io.github.premkumar4701.dailytool.domain.skills.SummaryOutcome
import io.github.premkumar4701.dailytool.domain.skills.SummaryProgress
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

class SummarizeDocumentSkillExecutor(
    private val searchStore: SessionSearchStore,
    private val docId: String,
    private val summarySkill: DocumentSummarySkill,
    private val isCancelled: () -> Boolean = { false },
    private val onProgress: (SummaryProgress) -> Unit = {},
) : SkillExecutor<SkillExecutionRequest.SummarizeDocument, SummaryOutcome.Success> {

    override suspend fun execute(
        request: SkillExecutionRequest.SummarizeDocument
    ): SkillExecutionResult<SummaryOutcome.Success> {
        val pages = searchStore.getDocumentPages(
            docId = docId,
            startPage = request.pageRange?.startPage,
            endPage = request.pageRange?.endPage,
        )
        return when (val outcome = summarySkill.summarize(
            pages = pages,
            depth = request.depth,
            focusSection = request.focusSection,
            pageRange = request.pageRange,
            isCancelled = isCancelled,
            onProgress = onProgress,
        )) {
            is SummaryOutcome.Success -> {
                val ocrSuffix = if (outcome.containsOcrText) " [${outcome.ocrNotice}]" else ""
                SkillExecutionResult.Success(
                    data = outcome,
                    summary = "Summarized ${outcome.pageCount} page(s)/section(s) in ${outcome.elapsedMs}ms " +
                        "(${outcome.chunkCount} chunk(s), mapReduce=${outcome.usedMapReduce}).$ocrSuffix"
                )
            }
            is SummaryOutcome.ExceedsCap -> SkillExecutionResult.PartialFailure(
                rollbackState = outcome,
                reason = outcome.message,
                recoveryAction = RecoveryAction.PROMPT_USER_FOR_PARAMS,
            )
            is SummaryOutcome.ModelUnavailable -> SkillExecutionResult.PartialFailure(
                rollbackState = outcome,
                reason = outcome.message,
                recoveryAction = RecoveryAction.MODEL_PACK_UNAVAILABLE,
            )
            is SummaryOutcome.Cancelled -> SkillExecutionResult.PartialFailure(
                rollbackState = outcome,
                reason = outcome.message,
                recoveryAction = RecoveryAction.PROMPT_USER_FOR_PARAMS,
            )
            is SummaryOutcome.EmptyContent -> SkillExecutionResult.PartialFailure(
                rollbackState = outcome,
                reason = outcome.message,
                recoveryAction = RecoveryAction.PROMPT_USER_FOR_PARAMS,
            )
            is SummaryOutcome.Failed -> SkillExecutionResult.Unrecoverable(
                cause = outcome.cause ?: IllegalStateException(outcome.message),
                userMessage = outcome.message,
            )
        }
    }
}

class SmartPatchSkillExecutor(
    private val searchStore: SessionSearchStore,
    private val docId: String,
    private val smartPatchSkill: SmartPatchSkill,
) : SkillExecutor<SkillExecutionRequest.SmartPatch, SmartPatchOutcome.Proposed> {

    override suspend fun execute(
        request: SkillExecutionRequest.SmartPatch
    ): SkillExecutionResult<SmartPatchOutcome.Proposed> {
        val paragraphs = searchStore.getAllParagraphs(docId)
        return when (val outcome = smartPatchSkill.propose(
            paragraphs = paragraphs,
            targetParagraph = request.targetParagraph,
            replacementText = request.replacementText,
            page = request.page,
        )) {
            is SmartPatchOutcome.Proposed -> {
                val p = outcome.proposal
                SkillExecutionResult.Success(
                    data = outcome,
                    summary = "Patch proposed for ${p.locationLabel}. ${p.copyNotice}"
                )
            }
            is SmartPatchOutcome.RefusedOcrOnly -> SkillExecutionResult.PartialFailure(
                rollbackState = outcome,
                reason = outcome.reason,
                recoveryAction = RecoveryAction.PROMPT_USER_FOR_PARAMS,
            )
            is SmartPatchOutcome.Refused -> SkillExecutionResult.PartialFailure(
                rollbackState = outcome,
                reason = outcome.message,
                recoveryAction = RecoveryAction.PROMPT_USER_FOR_PARAMS,
            )
        }
    }
}

/**
 * Creates a [SkillDispatcher] with `skill_search_document` (and optionally
 * `skill_summarize_document` and `skill_create_smart_patch`) bound to the active session's [SessionSearchStore].
 */
fun createDocumentSkillDispatcher(
    searchStore: SessionSearchStore,
    docId: String? = null,
    summarySkill: DocumentSummarySkill? = null,
    smartPatchSkill: SmartPatchSkill? = null,
    isCancelled: () -> Boolean = { false },
    onSummaryProgress: (SummaryProgress) -> Unit = {},
): SkillDispatcher = SkillDispatcher.Builder()
    .bindSearchDocument(SearchDocumentSkillExecutor(searchStore))
    .apply {
        if (docId != null && summarySkill != null) {
            bindSummarizeDocument(
                SummarizeDocumentSkillExecutor(
                    searchStore = searchStore,
                    docId = docId,
                    summarySkill = summarySkill,
                    isCancelled = isCancelled,
                    onProgress = onSummaryProgress,
                )
            )
        }
        if (docId != null && smartPatchSkill != null) {
            bindSmartPatch(
                SmartPatchSkillExecutor(
                    searchStore = searchStore,
                    docId = docId,
                    smartPatchSkill = smartPatchSkill,
                )
            )
        }
    }
    .build()
