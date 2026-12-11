package io.github.premkumar4701.dailytool.spike4

import android.content.Context
import android.os.Build
import android.util.Log
import io.requery.android.database.sqlite.SQLiteDatabase
import io.requery.android.database.sqlite.SQLiteOpenHelper
import java.io.File
import kotlin.math.roundToLong

data class LatencyStats(
    val label: String,
    val query: String,
    val matchCount: Int,
    val p50Us: Long,
    val p95Us: Long,
    val minUs: Long,
    val maxUs: Long
) {
    val p50Ms: Double get() = p50Us / 1000.0
    val p95Ms: Double get() = p95Us / 1000.0
    val isP50SubMs: Boolean get() = p50Us < 1000L
    val isP95SubMs: Boolean get() = p95Us < 1000L
}

data class AmountCaseResult(
    val query: String,
    val rawUnquotedStatus: String,
    val rawQuotedHits: List<Int>,
    val tokencharsHits: List<Int>,
    val normalizedHits: List<Int>
)

data class RegexComparisonResult(
    val pattern: String,
    val anchorQuery: String,
    val candidatePageCount: Int,
    val matchCount: Int,
    val matchedValues: List<String>,
    val ftsPlusRegexP50Us: Long,
    val ftsPlusRegexP95Us: Long,
    val fullScanRegexP50Us: Long,
    val fullScanRegexP95Us: Long
)

data class CaseDiacriticsResult(
    val caseUpperHits: List<Int>,
    val caseLowerHits: List<Int>,
    val diacriticQueries: Map<String, List<Int>>,
    val noMatchCount: Int,
    val noMatchP50Us: Long,
    val noMatchP95Us: Long
)

data class Spike4Report(
    val deviceModel: String,
    val androidRelease: String,
    val sdkInt: Int,
    val supportedAbis: String,
    val sqliteVersion: String,
    val fts5CompileOptionsListed: Boolean,
    val fts5VerifiedActive: Boolean,
    val pageCount: Int,
    val totalChars: Int,
    val totalWords: Int,
    val indexTimeMs: Double,
    val dbSizeBytes: Long,
    val keywordLatency: LatencyStats,
    val phraseLatency: LatencyStats,
    val prefixLatency: LatencyStats,
    val amountResults: List<AmountCaseResult>,
    val regexInvoiceResult: RegexComparisonResult,
    val regexAmountResult: RegexComparisonResult,
    val caseDiacriticsResult: CaseDiacriticsResult,
    val roomFts5Result: RoomFts5CheckResult
) {
    fun formatSummary(): String = buildString {
        appendLine("=== SPIKE 4: REQUERY SQLITE FTS5 REPORT ===")
        appendLine("Device: $deviceModel | Android $androidRelease (API $sdkInt) | ABIs: $supportedAbis")
        appendLine("SQLite: $sqliteVersion | FTS5 active=$fts5VerifiedActive (PRAGMA compile_options ENABLE_FTS5=$fts5CompileOptionsListed)")
        appendLine()
        appendLine("[1-2] 100-Page Synthetic Corpus & Benchmark")
        appendLine("Corpus: $pageCount pages, $totalWords words, ${"%.1f".format(totalChars / 1024.0)} KB text")
        appendLine("Index time (100 pages, 1 tx): ${"%.2f".format(indexTimeMs)} ms")
        appendLine("DB file size (FTS5 table): $dbSizeBytes bytes (${"%.1f".format(dbSizeBytes / 1024.0)} KB)")
        listOf(keywordLatency, phraseLatency, prefixLatency).forEach { s ->
            appendLine(
                "${s.label} (${s.query}): hits=${s.matchCount} | " +
                    "p50=${s.p50Us}us (${"%.3f".format(s.p50Ms)}ms, sub-ms=${s.isP50SubMs}) | " +
                    "p95=${s.p95Us}us (${"%.3f".format(s.p95Ms)}ms, sub-ms=${s.isP95SubMs}) | " +
                    "min=${s.minUs}us max=${s.maxUs}us"
            )
        }
        appendLine()
        appendLine("[3a] Amount Search Hard Cases")
        amountResults.forEach { a ->
            appendLine(
                "Query '${a.query}': unquoted=${a.rawUnquotedStatus} | " +
                    "unicode61(quoted)=${a.rawQuotedHits} | " +
                    "tokenchars(\$.,)=${a.tokencharsHits} | " +
                    "pre-normalized=${a.normalizedHits}"
            )
        }
        appendLine()
        appendLine("[3b] Regex Search Fallback (FTS5 candidates -> Kotlin Regex vs Full Scan)")
        appendLine(
            "Invoice '${regexInvoiceResult.pattern}' (anchor='${regexInvoiceResult.anchorQuery}'): " +
                "candidates=${regexInvoiceResult.candidatePageCount}/100, matches=${regexInvoiceResult.matchCount} ${regexInvoiceResult.matchedValues} | " +
                "FTS5+Regex p50=${regexInvoiceResult.ftsPlusRegexP50Us}us p95=${regexInvoiceResult.ftsPlusRegexP95Us}us | " +
                "FullScan p50=${regexInvoiceResult.fullScanRegexP50Us}us p95=${regexInvoiceResult.fullScanRegexP95Us}us"
        )
        appendLine(
            "Currency '${regexAmountResult.pattern}' (anchor='${regexAmountResult.anchorQuery}'): " +
                "candidates=${regexAmountResult.candidatePageCount}/100, matches=${regexAmountResult.matchCount} ${regexAmountResult.matchedValues} | " +
                "FTS5+Regex p50=${regexAmountResult.ftsPlusRegexP50Us}us p95=${regexAmountResult.ftsPlusRegexP95Us}us | " +
                "FullScan p50=${regexAmountResult.fullScanRegexP50Us}us p95=${regexAmountResult.fullScanRegexP95Us}us"
        )
        appendLine()
        appendLine("[3c] Case, Diacritics & No-Match")
        appendLine("Case: INDEMNIFICATION=${caseDiacriticsResult.caseUpperHits} vs indemnification=${caseDiacriticsResult.caseLowerHits}")
        caseDiacriticsResult.diacriticQueries.forEach { (q, hits) ->
            appendLine("Diacritics '$q' -> hits=$hits")
        }
        appendLine(
            "No-match query: hits=${caseDiacriticsResult.noMatchCount} | " +
                "p50=${caseDiacriticsResult.noMatchP50Us}us p95=${caseDiacriticsResult.noMatchP95Us}us"
        )
        appendLine()
        appendLine("[4] Room + Requery Factory + FTS5")
        appendLine(
            "Works=${roomFts5Result.supportedViaRequeryFactory} | " +
                "Room SQLite=${roomFts5Result.sqliteVersionSeenByRoom} | " +
                "pages=${roomFts5Result.indexedPageCount} | " +
                "kwHits=${roomFts5Result.keywordMatchPages} | phraseHits=${roomFts5Result.phraseMatchPages} | " +
                "Room @RawQuery p50=${roomFts5Result.roomRawQueryP50Us}us p95=${roomFts5Result.roomRawQueryP95Us}us" +
                (roomFts5Result.error?.let { " | ERR=$it" } ?: "")
        )
    }
}

private class DirectBenchmarkDbHelper(
    context: Context,
    dbName: String
) : SQLiteOpenHelper(context, dbName, null, 1) {

    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL(
            """
            CREATE VIRTUAL TABLE doc_pages_fts USING fts5(
                page_num UNINDEXED,
                title,
                content,
                tokenize='unicode61'
            )
            """.trimIndent()
        )
    }

    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) = Unit
}

private class HardCaseDbHelper(
    context: Context,
    dbName: String
) : SQLiteOpenHelper(context, dbName, null, 1) {

    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL(
            """
            CREATE VIRTUAL TABLE fts_tokenchars USING fts5(
                page_num UNINDEXED,
                content,
                tokenize='unicode61 tokenchars ''$.,'''
            )
            """.trimIndent()
        )
        db.execSQL(
            """
            CREATE VIRTUAL TABLE fts_normalized USING fts5(
                page_num UNINDEXED,
                content,
                norm_tokens,
                tokenize='unicode61'
            )
            """.trimIndent()
        )
    }

    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) = Unit
}

/**
 * Self-contained Spike 4 verification and benchmark runner using com.github.requery:sqlite-android:3.49.0.
 */
object Spike4Fts5Benchmark {

    private const val TAG = "DAILYTOOL_SPIKE4"
    private const val BENCH_DB_NAME = "spike4_bench_fts5.db"
    private const val HARD_DB_NAME = "spike4_hardcases_fts5.db"
    private const val WARMUP_RUNS = 10
    private const val MEASURED_RUNS = 100

    fun runFullSuite(context: Context): Spike4Report {
        val pages = SyntheticDocumentGenerator.generate(100)
        val totalChars = pages.sumOf { it.content.length }
        val totalWords = pages.sumOf { it.content.split(Regex("\\s+")).count { w -> w.isNotBlank() } }

        deleteDbFiles(context, BENCH_DB_NAME)
        deleteDbFiles(context, HARD_DB_NAME)

        val benchHelper = DirectBenchmarkDbHelper(context.applicationContext, BENCH_DB_NAME)
        val benchDb = benchHelper.writableDatabase
        // Use DELETE journal mode so DB file size reflects all indexed FTS5 B-tree pages directly.
        // PRAGMA journal_mode returns a row in SQLite, so execute via rawQuery rather than execSQL.
        scalarString(benchDb, "PRAGMA journal_mode=DELETE")

        val sqliteVersion = scalarString(benchDb, "SELECT sqlite_version()")
        val compileOptions = queryCompileOptions(benchDb)
        val fts5CompileFlag = compileOptions.any { it.contains("ENABLE_FTS5", ignoreCase = true) }

        val indexStartNs = System.nanoTime()
        benchDb.beginTransaction()
        try {
            val stmt = benchDb.compileStatement(
                "INSERT INTO doc_pages_fts(page_num, title, content) VALUES (?, ?, ?)"
            )
            for (page in pages) {
                stmt.clearBindings()
                stmt.bindLong(1, page.pageNum.toLong())
                stmt.bindString(2, page.title)
                stmt.bindString(3, page.content)
                stmt.executeInsert()
            }
            stmt.close()
            benchDb.setTransactionSuccessful()
        } finally {
            benchDb.endTransaction()
        }
        val indexTimeMs = (System.nanoTime() - indexStartNs) / 1_000_000.0

        val keywordStats = measureMatchQuery(
            db = benchDb,
            table = "doc_pages_fts",
            label = "Keyword",
            matchExpr = "indemnification"
        )
        val phraseStats = measureMatchQuery(
            db = benchDb,
            table = "doc_pages_fts",
            label = "Phrase",
            matchExpr = "\"force majeure clause\""
        )
        val prefixStats = measureMatchQuery(
            db = benchDb,
            table = "doc_pages_fts",
            label = "Prefix",
            matchExpr = "arbitra*"
        )
        val noMatchStats = measureMatchQuery(
            db = benchDb,
            table = "doc_pages_fts",
            label = "No-Match",
            matchExpr = "zzzxxyy_nonexistent_999"
        )

        // Hard cases setup
        val hardHelper = HardCaseDbHelper(context.applicationContext, HARD_DB_NAME)
        val hardDb = hardHelper.writableDatabase
        scalarString(hardDb, "PRAGMA journal_mode=DELETE")
        hardDb.beginTransaction()
        try {
            val tokStmt = hardDb.compileStatement(
                "INSERT INTO fts_tokenchars(page_num, content) VALUES (?, ?)"
            )
            val normStmt = hardDb.compileStatement(
                "INSERT INTO fts_normalized(page_num, content, norm_tokens) VALUES (?, ?, ?)"
            )
            for (page in pages) {
                tokStmt.clearBindings()
                tokStmt.bindLong(1, page.pageNum.toLong())
                tokStmt.bindString(2, page.content)
                tokStmt.executeInsert()

                normStmt.clearBindings()
                normStmt.bindLong(1, page.pageNum.toLong())
                normStmt.bindString(2, page.content)
                normStmt.bindString(3, page.normalizedTokens)
                normStmt.executeInsert()
            }
            tokStmt.close()
            normStmt.close()
            hardDb.setTransactionSuccessful()
        } finally {
            hardDb.endTransaction()
        }

        val amountResults = listOf("$10,000", "10,000.50", "$5,000").map { amountQuery ->
            evaluateAmountCase(benchDb, hardDb, amountQuery)
        }

        val regexInvoiceResult = evaluateRegexFallback(
            db = hardDb,
            table = "fts_normalized",
            pages = pages,
            anchorQuery = "invoice",
            pattern = """INV-\d{4}-\d{3}"""
        )
        val regexAmountResult = evaluateRegexFallback(
            db = hardDb,
            table = "fts_normalized",
            pages = pages,
            anchorQuery = "amt_usd_*",
            pattern = """\$\d{1,3}(?:,\d{3})*(?:\.\d{2})?"""
        )

        val upperHits = queryMatchingPages(benchDb, "doc_pages_fts", "INDEMNIFICATION")
        val lowerHits = queryMatchingPages(benchDb, "doc_pages_fts", "indemnification")
        val diacriticMap = linkedMapOf(
            "cafe" to queryMatchingPages(benchDb, "doc_pages_fts", "cafe"),
            "naive" to queryMatchingPages(benchDb, "doc_pages_fts", "naive"),
            "resume" to queryMatchingPages(benchDb, "doc_pages_fts", "resume"),
            "\"sao paulo\"" to queryMatchingPages(benchDb, "doc_pages_fts", "\"sao paulo\"")
        )
        val caseDiacriticsResult = CaseDiacriticsResult(
            caseUpperHits = upperHits,
            caseLowerHits = lowerHits,
            diacriticQueries = diacriticMap,
            noMatchCount = noMatchStats.matchCount,
            noMatchP50Us = noMatchStats.p50Us,
            noMatchP95Us = noMatchStats.p95Us
        )

        // Close benchmark DB before reading file size so all pages are flushed
        benchDb.close()
        benchHelper.close()
        hardDb.close()
        hardHelper.close()

        val benchDbFile: File = context.getDatabasePath(BENCH_DB_NAME)
        val dbSizeBytes = benchDbFile.length()

        val roomResult = Spike4RoomTest.run(context, pages)

        val report = Spike4Report(
            deviceModel = "${Build.MANUFACTURER} ${Build.MODEL}",
            androidRelease = Build.VERSION.RELEASE,
            sdkInt = Build.VERSION.SDK_INT,
            supportedAbis = Build.SUPPORTED_ABIS.joinToString(),
            sqliteVersion = sqliteVersion,
            fts5CompileOptionsListed = fts5CompileFlag,
            fts5VerifiedActive = keywordStats.matchCount > 0 && phraseStats.matchCount > 0,
            pageCount = pages.size,
            totalChars = totalChars,
            totalWords = totalWords,
            indexTimeMs = indexTimeMs,
            dbSizeBytes = dbSizeBytes,
            keywordLatency = keywordStats,
            phraseLatency = phraseStats,
            prefixLatency = prefixStats,
            amountResults = amountResults,
            regexInvoiceResult = regexInvoiceResult,
            regexAmountResult = regexAmountResult,
            caseDiacriticsResult = caseDiacriticsResult,
            roomFts5Result = roomResult
        )

        report.formatSummary().lineSequence().forEach { line ->
            Log.i(TAG, line)
        }
        return report
    }

    /**
     * Runs an ad-hoc FTS5 MATCH query against the already-indexed 100-page DB
     * (supporting raw FTS5 syntax or normalized amount queries).
     */
    fun runInteractiveQuery(context: Context, userQuery: String, useNormalizedAmounts: Boolean): String {
        val dbFile = context.getDatabasePath(HARD_DB_NAME)
        if (!dbFile.exists()) {
            return "Index DB not built yet. Run the Spike 4 Suite first."
        }
        val db = SQLiteDatabase.openDatabase(dbFile.absolutePath, null, SQLiteDatabase.OPEN_READONLY)
        return try {
            val normalizedToken = if (useNormalizedAmounts) {
                AmountQueryNormalizer.normalizeAmountQuery(userQuery)
            } else {
                null
            }
            val effectiveMatch = normalizedToken ?: userQuery
            val t0 = System.nanoTime()
            val hits = mutableListOf<String>()
            db.rawQuery(
                "SELECT page_num, snippet(fts_normalized, 1, '[', ']', '...', 10) " +
                    "FROM fts_normalized WHERE fts_normalized MATCH ? ORDER BY rank LIMIT 20",
                arrayOf(effectiveMatch)
            ).use { cursor ->
                while (cursor.moveToNext()) {
                    hits += "p.${cursor.getInt(0)}: ${cursor.getString(1)}"
                }
            }
            val elapsedUs = ((System.nanoTime() - t0) / 1000.0).roundToLong()
            buildString {
                appendLine("Query='$userQuery' -> MATCH='$effectiveMatch' (${hits.size} hits in ${elapsedUs}us)")
                if (hits.isEmpty()) {
                    appendLine("(no matches)")
                } else {
                    hits.take(10).forEach { appendLine(it) }
                }
            }
        } catch (t: Throwable) {
            "FTS5 query error: ${t.message}"
        } finally {
            db.close()
        }
    }

    private fun evaluateAmountCase(
        rawDb: SQLiteDatabase,
        hardDb: SQLiteDatabase,
        amountQuery: String
    ): AmountCaseResult {
        val unquotedStatus = try {
            val hits = queryMatchingPages(rawDb, "doc_pages_fts", amountQuery)
            "OK(${hits.size}: $hits)"
        } catch (t: Throwable) {
            "ERROR(${t.message?.lineSequence()?.firstOrNull() ?: t::class.simpleName})"
        }
        val quotedExpr = "\"${amountQuery.replace("\"", "\"\"")}\""
        val rawQuotedHits = runCatching {
            queryMatchingPages(rawDb, "doc_pages_fts", quotedExpr)
        }.getOrDefault(emptyList())

        val tokencharsHits = runCatching {
            queryMatchingPages(hardDb, "fts_tokenchars", quotedExpr)
        }.getOrDefault(emptyList())

        val normToken = AmountQueryNormalizer.normalizeAmountQuery(amountQuery) ?: amountQuery
        val normalizedHits = runCatching {
            queryMatchingPages(hardDb, "fts_normalized", "norm_tokens : $normToken")
        }.getOrDefault(emptyList())

        return AmountCaseResult(
            query = amountQuery,
            rawUnquotedStatus = unquotedStatus,
            rawQuotedHits = rawQuotedHits,
            tokencharsHits = tokencharsHits,
            normalizedHits = normalizedHits
        )
    }

    private fun evaluateRegexFallback(
        db: SQLiteDatabase,
        table: String,
        pages: List<SyntheticDocumentGenerator.SyntheticPage>,
        anchorQuery: String,
        pattern: String
    ): RegexComparisonResult {
        val regex = Regex(pattern)
        val sql = "SELECT page_num, content FROM $table WHERE $table MATCH ?"

        val executeFtsPlusRegex: () -> Pair<Int, List<String>> = {
            var candidates = 0
            val matches = ArrayList<String>()
            db.rawQuery(sql, arrayOf(anchorQuery)).use { cursor ->
                while (cursor.moveToNext()) {
                    candidates++
                    val pageNum = cursor.getInt(0)
                    val content = cursor.getString(1)
                    regex.findAll(content).forEach { m ->
                        matches += "p$pageNum:${m.value}"
                    }
                }
            }
            candidates to matches
        }

        val (candidateCount, matchedValues) = executeFtsPlusRegex()

        repeat(WARMUP_RUNS) { executeFtsPlusRegex() }
        val ftsNanos = LongArray(MEASURED_RUNS)
        for (i in 0 until MEASURED_RUNS) {
            val t0 = System.nanoTime()
            executeFtsPlusRegex()
            ftsNanos[i] = System.nanoTime() - t0
        }
        ftsNanos.sort()

        val executeFullScan: () -> List<String> = {
            val matches = ArrayList<String>()
            for (page in pages) {
                regex.findAll(page.content).forEach { m ->
                    matches += "p${page.pageNum}:${m.value}"
                }
            }
            matches
        }
        repeat(WARMUP_RUNS) { executeFullScan() }
        val fullNanos = LongArray(MEASURED_RUNS)
        for (i in 0 until MEASURED_RUNS) {
            val t0 = System.nanoTime()
            executeFullScan()
            fullNanos[i] = System.nanoTime() - t0
        }
        fullNanos.sort()

        return RegexComparisonResult(
            pattern = pattern,
            anchorQuery = anchorQuery,
            candidatePageCount = candidateCount,
            matchCount = matchedValues.size,
            matchedValues = matchedValues,
            ftsPlusRegexP50Us = (ftsNanos[49] / 1000.0).roundToLong(),
            ftsPlusRegexP95Us = (ftsNanos[94] / 1000.0).roundToLong(),
            fullScanRegexP50Us = (fullNanos[49] / 1000.0).roundToLong(),
            fullScanRegexP95Us = (fullNanos[94] / 1000.0).roundToLong()
        )
    }

    private fun measureMatchQuery(
        db: SQLiteDatabase,
        table: String,
        label: String,
        matchExpr: String
    ): LatencyStats {
        val sql = "SELECT page_num FROM $table WHERE $table MATCH ? ORDER BY rank"
        val args = arrayOf(matchExpr)

        var lastCount = 0
        repeat(WARMUP_RUNS) {
            db.rawQuery(sql, args).use { c -> lastCount = c.count }
        }

        val nanos = LongArray(MEASURED_RUNS)
        for (i in 0 until MEASURED_RUNS) {
            val t0 = System.nanoTime()
            db.rawQuery(sql, args).use { c ->
                var rows = 0
                while (c.moveToNext()) {
                    c.getInt(0)
                    rows++
                }
                lastCount = rows
            }
            nanos[i] = System.nanoTime() - t0
        }
        nanos.sort()
        return LatencyStats(
            label = label,
            query = matchExpr,
            matchCount = lastCount,
            p50Us = (nanos[49] / 1000.0).roundToLong(),
            p95Us = (nanos[94] / 1000.0).roundToLong(),
            minUs = (nanos[0] / 1000.0).roundToLong(),
            maxUs = (nanos[MEASURED_RUNS - 1] / 1000.0).roundToLong()
        )
    }

    private fun queryMatchingPages(db: SQLiteDatabase, table: String, matchExpr: String): List<Int> {
        val pages = ArrayList<Int>()
        db.rawQuery(
            "SELECT page_num FROM $table WHERE $table MATCH ? ORDER BY page_num",
            arrayOf(matchExpr)
        ).use { c ->
            while (c.moveToNext()) {
                pages += c.getInt(0)
            }
        }
        return pages
    }

    private fun scalarString(db: SQLiteDatabase, sql: String): String {
        db.rawQuery(sql, null).use { c ->
            return if (c.moveToFirst()) c.getString(0) else ""
        }
    }

    private fun queryCompileOptions(db: SQLiteDatabase): List<String> {
        val options = ArrayList<String>()
        db.rawQuery("PRAGMA compile_options", null).use { c ->
            while (c.moveToNext()) {
                options += c.getString(0)
            }
        }
        return options
    }

    private fun deleteDbFiles(context: Context, dbName: String) {
        context.getDatabasePath(dbName).delete()
        context.getDatabasePath("$dbName-wal").delete()
        context.getDatabasePath("$dbName-shm").delete()
        context.getDatabasePath("$dbName-journal").delete()
    }
}
