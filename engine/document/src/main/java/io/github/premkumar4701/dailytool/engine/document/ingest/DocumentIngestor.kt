package io.github.premkumar4701.dailytool.engine.document.ingest

import android.content.Context
import android.net.Uri
import io.github.premkumar4701.dailytool.core.storage.search.DocumentPage
import io.github.premkumar4701.dailytool.core.storage.search.IndexResult
import io.github.premkumar4701.dailytool.core.storage.search.PageKind
import io.github.premkumar4701.dailytool.core.storage.search.SessionSearchStore
import io.github.premkumar4701.dailytool.engine.document.DocumentError
import io.github.premkumar4701.dailytool.engine.document.DocumentException
import io.github.premkumar4701.dailytool.engine.document.DocumentExtractor
import io.github.premkumar4701.dailytool.engine.document.DocumentExtractorFactory
import io.github.premkumar4701.dailytool.engine.document.DocumentMimeTypes
import io.github.premkumar4701.dailytool.engine.document.DocumentType
import io.github.premkumar4701.dailytool.engine.document.DocumentWarning
import io.github.premkumar4701.dailytool.engine.document.DocumentWarningCode
import java.io.IOException

/**
 * Summary metadata returned after successfully ingesting a document into a
 * session's FTS5 search index.
 */
data class DocumentInfo(
    val docId: String,
    val type: DocumentType,
    val pageKind: PageKind,
    val unitCount: Int,
    val paragraphCount: Int,
    val characterCount: Long,
    val pagesNeedingOcr: List<Int>,
    val warnings: List<DocumentWarning>,
    val hasTrackedChanges: Boolean = false,
    val detectedEncoding: String? = null,
    val dbSizeBytes: Long = 0L,
    val elapsedMs: Long = 0L,
) {
    /** Human-readable unit label (`"page"`/`"pages"` for PDF; `"section"`/`"sections"` for DOCX/TXT/MD). */
    val unitLabel: String
        get() = when (pageKind) {
            PageKind.PAGE -> if (unitCount == 1) "page" else "pages"
            PageKind.SECTION -> if (unitCount == 1) "section" else "sections"
        }
}

sealed interface DocumentIngestResult {
    data class Success(val info: DocumentInfo) : DocumentIngestResult
    data class PasswordRequired(val message: String) : DocumentIngestResult
    data class WrongPassword(val message: String) : DocumentIngestResult
    data object Cancelled : DocumentIngestResult
    data class Error(
        val error: DocumentError,
        val message: String,
        val cause: Throwable? = null,
    ) : DocumentIngestResult
}

/**
 * Thin indexing abstraction over [SessionSearchStore] so [DocumentIngestor]
 * can be unit-tested on the JVM with pure fakes.
 */
interface DocumentIndexSink {
    fun indexPages(
        pages: Sequence<DocumentPage>,
        totalPagesHint: Int,
        isCancelled: () -> Boolean,
        onProgress: (indexedUnits: Int, totalUnits: Int) -> Unit,
    ): IndexResult

    fun deleteDocument(docId: String)
}

class SessionSearchStoreIndexSink(
    private val store: SessionSearchStore,
) : DocumentIndexSink {
    override fun indexPages(
        pages: Sequence<DocumentPage>,
        totalPagesHint: Int,
        isCancelled: () -> Boolean,
        onProgress: (indexedUnits: Int, totalUnits: Int) -> Unit,
    ): IndexResult = store.indexPages(
        pages = pages,
        totalPagesHint = totalPagesHint,
        isCancelled = isCancelled,
        onProgress = onProgress,
    )

    override fun deleteDocument(docId: String) {
        store.deleteDocument(docId)
    }
}

/**
 * End-to-end streaming document ingestion pipeline:
 * `Uri + MIME -> DocumentExtractor (PDF/DOCX/TXT/MD) -> DocumentPage/Paragraph -> SessionSearchStore`.
 *
 * Guarantees:
 * - Bounded memory: streams pages/sections via `Sequence<DocumentPage>`.
 * - Honest OCR signaling: PDF pages with `< ocrCharThreshold` trimmed chars are marked in
 *   [DocumentInfo.pagesNeedingOcr] (OCR itself is Task 4.3).
 * - Typed password handling: returns [DocumentIngestResult.PasswordRequired] /
 *   [DocumentIngestResult.WrongPassword] so the caller can prompt and retry.
 * - Clean cancellation: deletes any partial index rows for `docId` on cancel or error.
 */
class DocumentIngestor(
    private val ocrCharThreshold: Int = DEFAULT_OCR_CHAR_THRESHOLD,
    private val extractorFactory: (mimeType: String?, fileName: String?) -> DocumentExtractor = { mime, name ->
        DocumentExtractorFactory.createForMimeType(mime, name)
    },
    private val clockNanos: () -> Long = { System.nanoTime() },
) {
    /**
     * Convenience entry point resolving a SAF [Uri] via [Context.getContentResolver].
     */
    fun ingestUri(
        context: Context,
        uri: Uri,
        mimeType: String?,
        fileName: String?,
        docId: String,
        searchStore: SessionSearchStore,
        password: String? = null,
        isCancelled: () -> Boolean = { false },
        onProgress: (indexedUnits: Int, totalUnits: Int) -> Unit = { _, _ -> },
    ): DocumentIngestResult {
        val resolvedMime = mimeType ?: runCatching { context.contentResolver.getType(uri) }.getOrNull()
        val pfd = try {
            context.contentResolver.openFileDescriptor(uri, "r")
        } catch (e: IOException) {
            return DocumentIngestResult.Error(DocumentError.IO_ERROR, "Unable to open document URI.", e)
        } catch (e: SecurityException) {
            return DocumentIngestResult.Error(DocumentError.IO_ERROR, "Permission denied while opening document.", e)
        } ?: return DocumentIngestResult.Error(DocumentError.IO_ERROR, "Unable to open document file descriptor.")

        return pfd.use { fd ->
            ingest(
                docId = docId,
                mimeType = resolvedMime,
                fileName = fileName,
                sink = SessionSearchStoreIndexSink(searchStore),
                openExtractor = { extractor -> extractor.open(fd, password) },
                isCancelled = isCancelled,
                onProgress = onProgress,
            )
        }
    }

    /**
     * Core ingestion method testable on the JVM with fake [DocumentExtractor]
     * and [DocumentIndexSink] implementations.
     */
    fun ingest(
        docId: String,
        mimeType: String?,
        fileName: String?,
        sink: DocumentIndexSink,
        openExtractor: (DocumentExtractor) -> Unit,
        isCancelled: () -> Boolean = { false },
        onProgress: (indexedUnits: Int, totalUnits: Int) -> Unit = { _, _ -> },
    ): DocumentIngestResult {
        if (isCancelled()) return DocumentIngestResult.Cancelled

        val docType = DocumentExtractorFactory.resolveDocumentType(mimeType, fileName)
        val extractor = try {
            extractorFactory(mimeType, fileName)
        } catch (e: DocumentException) {
            return mapDocumentException(e)
        } catch (t: Throwable) {
            return DocumentIngestResult.Error(DocumentError.IO_ERROR, t.message ?: "Failed to create extractor.", t)
        }

        val resolvedType = docType ?: inferTypeFromExtractor(extractor)
        val startNs = clockNanos()

        return try {
            openExtractor(extractor)
            if (isCancelled()) return DocumentIngestResult.Cancelled

            val totalHint = extractor.pageCount
            val pageKind = if (extractor.isLogicalPagination) PageKind.SECTION else PageKind.PAGE
            var unitCount = 0
            var paragraphCount = 0
            var charCount = 0L
            val ocrPages = ArrayList<Int>()
            var streamError: DocumentException? = null

            val countedSequence = sequence {
                try {
                    for (page in extractor.extractPages(docId)) {
                        if (isCancelled()) {
                            return@sequence
                        }
                        unitCount++
                        paragraphCount += page.paragraphs.size
                        charCount += page.text.length.toLong()
                        if (page.kind == PageKind.PAGE && page.text.trim().length < ocrCharThreshold) {
                            ocrPages.add(page.pageNum)
                        }
                        yield(page)
                    }
                } catch (e: DocumentException) {
                    streamError = e
                    throw e
                }
            }

            val indexResult = sink.indexPages(
                pages = countedSequence,
                totalPagesHint = totalHint,
                isCancelled = isCancelled,
                onProgress = onProgress,
            )

            // Check if a streaming extraction exception occurred inside indexPages' catch-all.
            streamError?.let { err ->
                sink.deleteDocument(docId)
                return mapDocumentException(err)
            }

            when (indexResult) {
                IndexResult.Cancelled -> {
                    sink.deleteDocument(docId)
                    DocumentIngestResult.Cancelled
                }
                is IndexResult.Failure -> {
                    sink.deleteDocument(docId)
                    DocumentIngestResult.Error(DocumentError.IO_ERROR, indexResult.message)
                }
                is IndexResult.Success -> {
                    val elapsedMs = ((clockNanos() - startNs) / 1_000_000L).coerceAtLeast(0L)
                    val warnings = ArrayList<DocumentWarning>(extractor.warnings.size + 1)
                    warnings.addAll(extractor.warnings)
                    if (ocrPages.isNotEmpty()) {
                        warnings.add(
                            DocumentWarning(
                                DocumentWarningCode.PAGES_NEED_OCR,
                                "${ocrPages.size} page(s) have < $ocrCharThreshold characters and need OCR (Task 4.3)."
                            )
                        )
                    }
                    val meta = extractor.metadata
                    DocumentIngestResult.Success(
                        DocumentInfo(
                            docId = docId,
                            type = resolvedType,
                            pageKind = pageKind,
                            unitCount = unitCount,
                            paragraphCount = paragraphCount,
                            characterCount = charCount,
                            pagesNeedingOcr = ocrPages,
                            warnings = warnings,
                            hasTrackedChanges = meta.hasTrackedChanges,
                            detectedEncoding = meta.detectedEncoding,
                            dbSizeBytes = indexResult.dbSizeBytes,
                            elapsedMs = elapsedMs,
                        )
                    )
                }
            }
        } catch (e: DocumentException) {
            sink.deleteDocument(docId)
            mapDocumentException(e)
        } catch (t: Throwable) {
            sink.deleteDocument(docId)
            DocumentIngestResult.Error(DocumentError.IO_ERROR, t.message ?: "Unexpected ingestion error.", t)
        } finally {
            try {
                extractor.close()
            } catch (_: Throwable) {
                // Best effort.
            }
        }
    }

    private fun mapDocumentException(e: DocumentException): DocumentIngestResult = when (e.documentError) {
        DocumentError.PASSWORD_REQUIRED -> DocumentIngestResult.PasswordRequired(e.message ?: "Password required.")
        DocumentError.WRONG_PASSWORD -> DocumentIngestResult.WrongPassword(e.message ?: "Incorrect password.")
        else -> DocumentIngestResult.Error(e.documentError, e.message ?: "Document error.", e)
    }

    private fun inferTypeFromExtractor(extractor: DocumentExtractor): DocumentType = when {
        DocumentMimeTypes.PDF in extractor.supportedMimeTypes -> DocumentType.PDF
        DocumentMimeTypes.DOCX in extractor.supportedMimeTypes -> DocumentType.DOCX
        DocumentMimeTypes.MARKDOWN in extractor.supportedMimeTypes -> DocumentType.MARKDOWN
        else -> DocumentType.TXT
    }

    companion object {
        const val DEFAULT_OCR_CHAR_THRESHOLD = 30
    }
}
