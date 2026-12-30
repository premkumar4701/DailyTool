package io.github.premkumar4701.dailytool.core.storage.search

import android.content.Context
import io.github.premkumar4701.dailytool.core.storage.AmountQueryNormalizer
import io.requery.android.database.sqlite.SQLiteDatabase
import io.requery.android.database.sqlite.SQLiteOpenHelper
import java.io.Closeable
import java.io.File

/**
 * Per-session SQLite FTS5 document search store using direct `com.github.requery:sqlite-android`
 * (`SQLiteOpenHelper`, no Room).
 *
 * Design guarantees:
 * - Stored strictly inside the session's staging directory (`<sessionDir>/search.db`) and deleted
 *   when the session closes (no cross-session persistence, no migrations).
 * - User input is NEVER concatenated into SQL or FTS5 `MATCH` expressions; all queries use
 *   parameterized `MATCH ?` bindings and quoted/escaped tokens via [Fts5QueryBuilder].
 * - `amount_range` is intentionally deferred to Phase 2.
 * - Never logs file names, queries, or page contents.
 */
class SessionSearchStore(
    context: Context,
    private val dbFile: File,
    private val batchSize: Int = SearchDefaults.BATCH_SIZE
) : Closeable {

    init {
        require(batchSize >= 1) { "batchSize must be >= 1" }
        dbFile.parentFile?.let { parent ->
            if (!parent.exists()) parent.mkdirs()
        }
    }

    private val helper = SearchDbHelper(context.applicationContext, dbFile.absolutePath)

    @Volatile
    private var closed = false

    private val db: SQLiteDatabase
        get() {
            check(!closed) { "SessionSearchStore is closed." }
            return helper.writableDatabase.also { database ->
                // DELETE journal mode keeps all data cleanly in search.db inside the session dir.
                ensureDeleteJournalMode(database)
            }
        }

    @Volatile
    private var journalConfigured = false

    private fun ensureDeleteJournalMode(database: SQLiteDatabase) {
        if (!journalConfigured) {
            database.rawQuery("PRAGMA journal_mode=DELETE", null).use { it.moveToFirst() }
            journalConfigured = true
        }
    }

    /**
     * Streams and indexes pages in bounded transactions with progress and cancellation support.
     * Uses `Sequence<DocumentPage>` so large (100+ page) documents need not stay in memory at once.
     */
    fun indexPages(
        pages: Sequence<DocumentPage>,
        totalPagesHint: Int = -1,
        isCancelled: () -> Boolean = { false },
        onProgress: (indexedPages: Int, totalPages: Int) -> Unit = { _, _ -> }
    ): IndexResult {
        val database = try {
            db
        } catch (t: Throwable) {
            return IndexResult.Failure("Could not open session search database.")
        }

        var indexedCount = 0
        var inTx = false
        val batchBuffer = ArrayList<DocumentPage>(batchSize)
        val touchedDocIds = LinkedHashSet<String>()

        fun cleanupPartialRows() {
            if (touchedDocIds.isEmpty()) return
            try {
                database.beginTransaction()
                try {
                    for (docId in touchedDocIds) {
                        database.delete("pages", "doc_id = ?", arrayOf(docId))
                        database.delete("pages_fts", "doc_id = ?", arrayOf(docId))
                        database.delete("paragraphs", "doc_id = ?", arrayOf(docId))
                    }
                    database.setTransactionSuccessful()
                } finally {
                    database.endTransaction()
                }
            } catch (_: Throwable) {
                // Best-effort cleanup of partial index rows.
            }
        }

        fun flushBatch() {
            if (batchBuffer.isEmpty()) return
            database.beginTransaction()
            inTx = true
            try {
                val pageStmt = database.compileStatement(
                    "INSERT OR REPLACE INTO pages(doc_id, page_num, text, kind, provenance, has_uncertain_amount) VALUES (?, ?, ?, ?, ?, ?)"
                )
                val deleteFtsStmt = database.compileStatement(
                    "DELETE FROM pages_fts WHERE doc_id = ? AND page_num = ?"
                )
                val ftsStmt = database.compileStatement(
                    "INSERT INTO pages_fts(doc_id, page_num, text, norm_tokens) VALUES (?, ?, ?, ?)"
                )
                val deleteParaStmt = database.compileStatement(
                    "DELETE FROM paragraphs WHERE doc_id = ? AND page_num = ?"
                )
                val paraStmt = database.compileStatement(
                    "INSERT OR REPLACE INTO paragraphs(doc_id, para_idx, page_num, kind, text, provenance, has_uncertain_amount) VALUES (?, ?, ?, ?, ?, ?, ?)"
                )
                try {
                    for (page in batchBuffer) {
                        touchedDocIds.add(page.docId)
                        val normTokens = AmountQueryNormalizer.extractNormalizedTokens(page.text)

                        pageStmt.clearBindings()
                        pageStmt.bindString(1, page.docId)
                        pageStmt.bindLong(2, page.pageNum.toLong())
                        pageStmt.bindString(3, page.text)
                        pageStmt.bindString(4, page.kind.name)
                        pageStmt.bindString(5, page.provenance.name)
                        pageStmt.bindLong(6, if (page.hasUncertainAmount) 1L else 0L)
                        pageStmt.executeInsert()

                        deleteFtsStmt.clearBindings()
                        deleteFtsStmt.bindString(1, page.docId)
                        deleteFtsStmt.bindLong(2, page.pageNum.toLong())
                        deleteFtsStmt.executeUpdateDelete()

                        ftsStmt.clearBindings()
                        ftsStmt.bindString(1, page.docId)
                        ftsStmt.bindLong(2, page.pageNum.toLong())
                        ftsStmt.bindString(3, page.text)
                        ftsStmt.bindString(4, normTokens)
                        ftsStmt.executeInsert()

                        deleteParaStmt.clearBindings()
                        deleteParaStmt.bindString(1, page.docId)
                        deleteParaStmt.bindLong(2, page.pageNum.toLong())
                        deleteParaStmt.executeUpdateDelete()

                        for (para in page.paragraphs) {
                            paraStmt.clearBindings()
                            paraStmt.bindString(1, page.docId)
                            paraStmt.bindLong(2, para.index.toLong())
                            paraStmt.bindLong(3, para.pageNum.toLong())
                            paraStmt.bindString(4, para.kind.name)
                            paraStmt.bindString(5, para.text)
                            paraStmt.bindString(6, para.provenance.name)
                            paraStmt.bindLong(7, if (para.hasUncertainAmount) 1L else 0L)
                            paraStmt.executeInsert()
                        }
                    }
                } finally {
                    pageStmt.close()
                    deleteFtsStmt.close()
                    ftsStmt.close()
                    deleteParaStmt.close()
                    paraStmt.close()
                }
                database.setTransactionSuccessful()
                indexedCount += batchBuffer.size
                batchBuffer.clear()
            } finally {
                if (inTx) {
                    database.endTransaction()
                    inTx = false
                }
            }
        }

        return try {
            for (page in pages) {
                if (isCancelled()) {
                    cleanupPartialRows()
                    return IndexResult.Cancelled
                }
                batchBuffer.add(page)
                onProgress(indexedCount + batchBuffer.size, totalPagesHint)
                if (batchBuffer.size >= batchSize) {
                    flushBatch()
                }
            }
            if (isCancelled()) {
                cleanupPartialRows()
                return IndexResult.Cancelled
            }
            flushBatch()
            IndexResult.Success(
                pageCount = indexedCount,
                dbSizeBytes = dbFile.length()
            )
        } catch (_: Throwable) {
            cleanupPartialRows()
            IndexResult.Failure("Failed while indexing document pages.")
        }
    }

    fun indexPages(
        pages: List<DocumentPage>,
        isCancelled: () -> Boolean = { false },
        onProgress: (indexedPages: Int, totalPages: Int) -> Unit = { _, _ -> }
    ): IndexResult = indexPages(
        pages = pages.asSequence(),
        totalPagesHint = pages.size,
        isCancelled = isCancelled,
        onProgress = onProgress
    )

    fun searchKeywords(
        query: String,
        maxResults: Int = SearchDefaults.MAX_RESULTS,
        snippetMaxChars: Int = SearchDefaults.MAX_SNIPPET_CHARS
    ): SearchResult {
        val matchExpr = Fts5QueryBuilder.buildKeywordMatch(query)
            ?: return SearchResult.Success(emptyList(), truncated = false, candidatePagesScanned = 0, mode = SearchMode.KEYWORD)
        return runFtsSearch(SearchMode.KEYWORD, matchExpr, maxResults, snippetMaxChars)
    }

    fun searchPhrase(
        phrase: String,
        maxResults: Int = SearchDefaults.MAX_RESULTS,
        snippetMaxChars: Int = SearchDefaults.MAX_SNIPPET_CHARS
    ): SearchResult {
        val matchExpr = Fts5QueryBuilder.buildPhraseMatch(phrase)
            ?: return SearchResult.Success(emptyList(), truncated = false, candidatePagesScanned = 0, mode = SearchMode.PHRASE)
        return runFtsSearch(SearchMode.PHRASE, matchExpr, maxResults, snippetMaxChars)
    }

    fun searchPrefix(
        query: String,
        maxResults: Int = SearchDefaults.MAX_RESULTS,
        snippetMaxChars: Int = SearchDefaults.MAX_SNIPPET_CHARS
    ): SearchResult {
        val matchExpr = Fts5QueryBuilder.buildPrefixMatch(query)
            ?: return SearchResult.Success(emptyList(), truncated = false, candidatePagesScanned = 0, mode = SearchMode.PREFIX)
        return runFtsSearch(SearchMode.PREFIX, matchExpr, maxResults, snippetMaxChars)
    }

    /**
     * Searches normalized amount tokens via [AmountQueryNormalizer] (e.g. `$10,000`, `10,000.50`,
     * `$10,000.`). Range queries (`amount_range`) are deferred to Phase 2.
     */
    fun searchAmount(
        amountQuery: String,
        maxResults: Int = SearchDefaults.MAX_RESULTS,
        snippetMaxChars: Int = SearchDefaults.MAX_SNIPPET_CHARS
    ): SearchResult {
        val matchExpr = Fts5QueryBuilder.buildAmountMatch(amountQuery)
            ?: return SearchResult.Success(emptyList(), truncated = false, candidatePagesScanned = 0, mode = SearchMode.AMOUNT)
        return runFtsSearch(SearchMode.AMOUNT, matchExpr, maxResults, snippetMaxChars)
    }

    /**
     * Searches indexed pages using a validated Kotlin regex guarded against catastrophic
     * backtracking and bounded by [timeoutMs] + [isCancelled]. Uses guaranteed literal anchors
     * from the pattern as parameterized FTS5 candidate filters when available; otherwise scans
     * pages sequentially.
     */
    fun searchRegex(
        rawPattern: String,
        maxResults: Int = SearchDefaults.MAX_RESULTS,
        snippetMaxChars: Int = SearchDefaults.MAX_SNIPPET_CHARS,
        timeoutMs: Long = SearchDefaults.REGEX_TIMEOUT_MS,
        isCancelled: () -> Boolean = { false }
    ): SearchResult {
        val limit = maxResults.coerceAtLeast(1)
        val compiled = when (val validated = RegexSearchSafety.validatePattern(rawPattern)) {
            is RegexValidationResult.Valid -> validated.pattern
            is RegexValidationResult.Invalid -> return SearchResult.Failure(validated.reason)
        }

        val anchors = RegexSearchSafety.extractLiteralAnchors(rawPattern)
        val anchorMatch = anchors.takeIf { it.isNotEmpty() }
            ?.joinToString(" ") { Fts5QueryBuilder.escapeQuotedToken(it) }

        val deadlineNs = System.nanoTime() + (timeoutMs.coerceAtLeast(1L) * 1_000_000L)
        val hits = ArrayList<SearchHit>()
        var scanned = 0
        var truncated = false

        val sql: String
        val args: Array<String>?
        if (anchorMatch != null) {
            sql = "SELECT doc_id, page_num, text FROM pages_fts WHERE pages_fts MATCH ? ORDER BY page_num"
            args = arrayOf(anchorMatch)
        } else {
            sql = "SELECT doc_id, page_num, text FROM pages ORDER BY doc_id, page_num"
            args = null
        }

        return try {
            db.rawQuery(sql, args).use { cursor ->
                while (cursor.moveToNext()) {
                    if (isCancelled()) {
                        return SearchResult.Failure(SearchErrorReason.TimeoutOrCancelled("Regex search was cancelled."))
                    }
                    if (System.nanoTime() > deadlineNs) {
                        return SearchResult.Failure(SearchErrorReason.TimeoutOrCancelled("Regex search timed out."))
                    }
                    scanned++
                    val docId = cursor.getString(0)
                    val pageNum = cursor.getInt(1)
                    val text = cursor.getString(2)

                    val pageMatches = RegexSearchSafety.findSafeMatches(
                        pattern = compiled,
                        text = text,
                        deadlineNs = deadlineNs,
                        isCancelled = isCancelled
                    )
                    if (pageMatches.matchCount > 0) {
                        if (hits.size >= limit) {
                            truncated = true
                            break
                        }
                        val snippet = Fts5QueryBuilder.buildCenteredSnippet(
                            text = text,
                            matchStart = pageMatches.firstMatchStart,
                            matchEnd = pageMatches.firstMatchEnd,
                            maxChars = snippetMaxChars
                        )
                        val isOcr = getPageProvenance(docId, pageNum) == TextProvenance.OCR
                        hits += SearchHit(
                            docId = docId,
                            pageNum = pageNum,
                            snippet = snippet,
                            matchCount = pageMatches.matchCount,
                            matchedValues = pageMatches.matchedValues,
                            isOcrDerived = isOcr,
                            ocrNotice = if (isOcr) OCR_VERIFICATION_NOTICE else null
                        )
                    }
                }
            }
            SearchResult.Success(
                hits = hits,
                truncated = truncated,
                candidatePagesScanned = scanned,
                mode = SearchMode.REGEX
            )
        } catch (e: RegexAbortException) {
            SearchResult.Failure(
                SearchErrorReason.TimeoutOrCancelled(
                    if (e.timedOut) "Regex search timed out." else "Regex search was cancelled."
                )
            )
        } catch (_: Throwable) {
            SearchResult.Failure(SearchErrorReason.QueryFailure("Regex search failed."))
        }
    }

    fun getPageCount(): Int {
        return try {
            db.rawQuery("SELECT COUNT(*) FROM pages", null).use { c ->
                if (c.moveToFirst()) c.getInt(0) else 0
            }
        } catch (_: Throwable) {
            0
        }
    }

    fun getParagraphCount(docId: String): Int {
        return try {
            db.rawQuery("SELECT COUNT(*) FROM paragraphs WHERE doc_id = ?", arrayOf(docId)).use { c ->
                if (c.moveToFirst()) c.getInt(0) else 0
            }
        } catch (_: Throwable) {
            0
        }
    }

    fun getPageParagraphs(docId: String, pageNum: Int): List<DocumentParagraph> =
        queryParagraphs(
            "SELECT para_idx, page_num, kind, text, provenance, has_uncertain_amount FROM paragraphs WHERE doc_id = ? AND page_num = ? ORDER BY para_idx",
            arrayOf(docId, pageNum.toString())
        )

    fun getAllParagraphs(docId: String): List<DocumentParagraph> =
        queryParagraphs(
            "SELECT para_idx, page_num, kind, text, provenance, has_uncertain_amount FROM paragraphs WHERE doc_id = ? ORDER BY para_idx",
            arrayOf(docId)
        )

    private fun queryParagraphs(sql: String, args: Array<String>): List<DocumentParagraph> {
        val out = ArrayList<DocumentParagraph>()
        return try {
            db.rawQuery(sql, args).use { c ->
                while (c.moveToNext()) {
                    val kindName = c.getString(2)
                    val kind = if (kindName == PageKind.SECTION.name) PageKind.SECTION else PageKind.PAGE
                    val provName = c.getString(4)
                    val prov = if (provName == TextProvenance.OCR.name) TextProvenance.OCR else TextProvenance.DIGITAL
                    out.add(
                        DocumentParagraph(
                            index = c.getInt(0),
                            pageNum = c.getInt(1),
                            kind = kind,
                            text = c.getString(3),
                            provenance = prov,
                            hasUncertainAmount = c.getInt(5) != 0,
                        )
                    )
                }
            }
            out
        } catch (_: Throwable) {
            emptyList()
        }
    }

    fun getParagraph(docId: String, paragraphIndex: Int): DocumentParagraph? {
        return try {
            db.rawQuery(
                "SELECT para_idx, page_num, kind, text, provenance, has_uncertain_amount FROM paragraphs WHERE doc_id = ? AND para_idx = ?",
                arrayOf(docId, paragraphIndex.toString())
            ).use { c ->
                if (c.moveToFirst()) {
                    val kindName = c.getString(2)
                    val kind = if (kindName == PageKind.SECTION.name) PageKind.SECTION else PageKind.PAGE
                    val provName = c.getString(4)
                    val prov = if (provName == TextProvenance.OCR.name) TextProvenance.OCR else TextProvenance.DIGITAL
                    DocumentParagraph(
                        index = c.getInt(0),
                        pageNum = c.getInt(1),
                        kind = kind,
                        text = c.getString(3),
                        provenance = prov,
                        hasUncertainAmount = c.getInt(5) != 0,
                    )
                } else {
                    null
                }
            }
        } catch (_: Throwable) {
            null
        }
    }

    fun getPageProvenance(docId: String, pageNum: Int): TextProvenance {
        return try {
            db.rawQuery(
                "SELECT provenance FROM pages WHERE doc_id = ? AND page_num = ?",
                arrayOf(docId, pageNum.toString())
            ).use { c ->
                if (c.moveToFirst() && c.getString(0) == TextProvenance.OCR.name) {
                    TextProvenance.OCR
                } else {
                    TextProvenance.DIGITAL
                }
            }
        } catch (_: Throwable) {
            TextProvenance.DIGITAL
        }
    }

    fun getPageKind(docId: String, pageNum: Int): PageKind? {
        return try {
            db.rawQuery(
                "SELECT kind FROM pages WHERE doc_id = ? AND page_num = ?",
                arrayOf(docId, pageNum.toString())
            ).use { c ->
                if (c.moveToFirst()) {
                    if (c.getString(0) == PageKind.SECTION.name) PageKind.SECTION else PageKind.PAGE
                } else {
                    null
                }
            }
        } catch (_: Throwable) {
            null
        }
    }

    fun deleteDocument(docId: String) {
        try {
            db.beginTransaction()
            try {
                db.delete("pages", "doc_id = ?", arrayOf(docId))
                db.delete("pages_fts", "doc_id = ?", arrayOf(docId))
                db.delete("paragraphs", "doc_id = ?", arrayOf(docId))
                db.setTransactionSuccessful()
            } finally {
                db.endTransaction()
            }
        } catch (_: Throwable) {
            // Best effort.
        }
    }

    fun getPageText(docId: String, pageNum: Int): String? {
        return try {
            db.rawQuery(
                "SELECT text FROM pages WHERE doc_id = ? AND page_num = ?",
                arrayOf(docId, pageNum.toString())
            ).use { c ->
                if (c.moveToFirst()) c.getString(0) else null
            }
        } catch (_: Throwable) {
            null
        }
    }

    /**
     * Reads stored pages/sections for [docId] (optionally bounded by 1-based inclusive
     * [startPage]..[endPage]), ordered by `page_num`.
     */
    fun getDocumentPages(
        docId: String,
        startPage: Int? = null,
        endPage: Int? = null,
    ): List<DocumentPage> {
        val clauses = mutableListOf("doc_id = ?")
        val args = mutableListOf(docId)
        if (startPage != null) {
            clauses.add("page_num >= ?")
            args.add(startPage.toString())
        }
        if (endPage != null) {
            clauses.add("page_num <= ?")
            args.add(endPage.toString())
        }
        val sql = "SELECT page_num, text, kind, provenance, has_uncertain_amount " +
            "FROM pages WHERE ${clauses.joinToString(" AND ")} ORDER BY page_num"
        val out = ArrayList<DocumentPage>()
        return try {
            db.rawQuery(sql, args.toTypedArray()).use { c ->
                while (c.moveToNext()) {
                    val kind = if (c.getString(2) == PageKind.SECTION.name) PageKind.SECTION else PageKind.PAGE
                    val prov = if (c.getString(3) == TextProvenance.OCR.name) TextProvenance.OCR else TextProvenance.DIGITAL
                    out.add(
                        DocumentPage(
                            docId = docId,
                            pageNum = c.getInt(0),
                            text = c.getString(1),
                            kind = kind,
                            provenance = prov,
                            hasUncertainAmount = c.getInt(4) != 0,
                        )
                    )
                }
            }
            out
        } catch (_: Throwable) {
            emptyList()
        }
    }

    fun getSqliteVersion(): String {
        return try {
            db.rawQuery("SELECT sqlite_version()", null).use { c ->
                if (c.moveToFirst()) c.getString(0) else ""
            }
        } catch (_: Throwable) {
            ""
        }
    }

    private fun runFtsSearch(
        mode: SearchMode,
        matchExpr: String,
        maxResults: Int,
        snippetMaxChars: Int
    ): SearchResult {
        val limit = maxResults.coerceAtLeast(1)
        val fetchLimit = limit + 1
        val hits = ArrayList<SearchHit>()
        return try {
            db.rawQuery(
                "SELECT doc_id, page_num, snippet(pages_fts, 2, '[', ']', '…', 18) " +
                    "FROM pages_fts WHERE pages_fts MATCH ? ORDER BY rank LIMIT ?",
                arrayOf(matchExpr, fetchLimit.toString())
            ).use { cursor ->
                while (cursor.moveToNext()) {
                    if (hits.size >= limit) {
                        return SearchResult.Success(
                            hits = hits,
                            truncated = true,
                            candidatePagesScanned = hits.size,
                            mode = mode
                        )
                    }
                    val hitDocId = cursor.getString(0)
                    val hitPageNum = cursor.getInt(1)
                    val isOcr = getPageProvenance(hitDocId, hitPageNum) == TextProvenance.OCR
                    hits += SearchHit(
                        docId = hitDocId,
                        pageNum = hitPageNum,
                        snippet = Fts5QueryBuilder.boundSnippet(cursor.getString(2).orEmpty(), snippetMaxChars),
                        isOcrDerived = isOcr,
                        ocrNotice = if (isOcr) OCR_VERIFICATION_NOTICE else null
                    )
                }
            }
            SearchResult.Success(
                hits = hits,
                truncated = false,
                candidatePagesScanned = hits.size,
                mode = mode
            )
        } catch (_: Throwable) {
            SearchResult.Failure(SearchErrorReason.QueryFailure("Search query failed."))
        }
    }

    override fun close() {
        if (!closed) {
            closed = true
            runCatching { helper.close() }
        }
    }

    fun deleteDatabaseFiles() {
        close()
        dbFile.delete()
        File("${dbFile.absolutePath}-wal").delete()
        File("${dbFile.absolutePath}-shm").delete()
        File("${dbFile.absolutePath}-journal").delete()
    }

    private class SearchDbHelper(
        context: Context,
        dbPath: String
    ) : SQLiteOpenHelper(context, dbPath, null, SCHEMA_VERSION) {

        override fun onCreate(db: SQLiteDatabase) {
            db.execSQL(
                """
                CREATE TABLE pages (
                    doc_id TEXT NOT NULL,
                    page_num INTEGER NOT NULL,
                    text TEXT NOT NULL,
                    kind TEXT NOT NULL DEFAULT 'PAGE',
                    provenance TEXT NOT NULL DEFAULT 'DIGITAL',
                    has_uncertain_amount INTEGER NOT NULL DEFAULT 0,
                    PRIMARY KEY (doc_id, page_num)
                )
                """.trimIndent()
            )
            db.execSQL(
                """
                CREATE TABLE paragraphs (
                    doc_id TEXT NOT NULL,
                    para_idx INTEGER NOT NULL,
                    page_num INTEGER NOT NULL,
                    kind TEXT NOT NULL DEFAULT 'PAGE',
                    text TEXT NOT NULL,
                    provenance TEXT NOT NULL DEFAULT 'DIGITAL',
                    has_uncertain_amount INTEGER NOT NULL DEFAULT 0,
                    PRIMARY KEY (doc_id, para_idx)
                )
                """.trimIndent()
            )
            db.execSQL(
                """
                CREATE VIRTUAL TABLE pages_fts USING fts5(
                    doc_id UNINDEXED,
                    page_num UNINDEXED,
                    text,
                    norm_tokens,
                    tokenize='unicode61'
                )
                """.trimIndent()
            )
        }

        // Ephemeral per-session database — no cross-session persistence or migrations.
        override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) = Unit
    }

    companion object {
        const val DEFAULT_DB_NAME = "search.db"
        const val SCHEMA_VERSION = 1
    }
}
