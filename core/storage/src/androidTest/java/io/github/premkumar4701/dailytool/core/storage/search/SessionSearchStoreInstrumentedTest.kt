package io.github.premkumar4701.dailytool.core.storage.search

import android.os.Build
import android.os.Bundle
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import io.github.premkumar4701.dailytool.core.storage.session.SessionCacheManager
import io.github.premkumar4701.dailytool.core.storage.session.SessionFileKind
import io.github.premkumar4701.dailytool.core.storage.session.StageResult
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import kotlin.math.roundToLong

@RunWith(AndroidJUnit4::class)
class SessionSearchStoreInstrumentedTest {

    private fun build100PageCorpus(): List<DocumentPage> {
        val filler = "Operational readiness compliance audit trail verification checkpoint. ".repeat(30)
        return (1..100).map { pageNum ->
            val extra = buildString {
                if (pageNum in setOf(3, 14, 27, 41, 55, 68, 82, 95)) {
                    append("Mutual indemnification obligations apply. ")
                }
                if (pageNum in setOf(5, 19, 44, 71, 90)) {
                    append("The force majeure clause suspends delivery deadlines. ")
                }
                if (pageNum % 8 == 0) {
                    append("Dispute resolution relies on binding arbitration proceedings. ")
                }
                when (pageNum) {
                    10 -> append("Retainer is \$10,000 payable upon execution. ")
                    22 -> append("Audit fee discrepancy totals 10,000.50 in local units. ")
                    31 -> append("Deposit is \$5,000 due within ten days. ")
                    45 -> append("Closing escrow release equals \$10,000. ") // sentence-end amount!
                    67 -> append("Reconciled balance equals 10,000.50. ") // sentence-end decimal!
                    12 -> append("Trap: Section 10 code 000 and reference 10.000 are not ten thousand. ")
                    53 -> append("Trap: Building 5 unit 000 reported 10,000.500 and \$10,000. ")
                }
                if (pageNum in setOf(14, 42, 89)) {
                    append("Attached invoice identifier INV-2026-%03d billed at \$2,450.75. ".format(pageNum))
                }
                if (pageNum in setOf(16, 61)) {
                    append("Venue note: Café naïve résumé conference in São Paulo. ")
                }
                append("Common token searchcap on every page.")
            }
            DocumentPage(docId = "doc-1", pageNum = pageNum, text = "Page $pageNum: $filler $extra")
        }
    }

    private fun measureP50Us(iterations: Int = 20, block: () -> Unit): Long {
        repeat(3) { block() }
        val times = LongArray(iterations) {
            val t0 = System.nanoTime()
            block()
            System.nanoTime() - t0
        }
        times.sort()
        return (times[iterations / 2] / 1000.0).roundToLong()
    }

    @Test
    fun spike4HardCasesAndSessionLifecycleWorkOnRequeryFts5() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val tempRoot = File(context.cacheDir, "search_store_test_${System.nanoTime()}").apply { mkdirs() }
        val dbFile = File(tempRoot, SessionSearchStore.DEFAULT_DB_NAME)

        val pages = build100PageCorpus()
        val store = SessionSearchStore(context, dbFile, batchSize = 20)
        try {
            val progressEvents = mutableListOf<Int>()
            val idxStart = System.nanoTime()
            val idx = store.indexPages(pages) { done, _ -> progressEvents += done }
            val idxMs = (System.nanoTime() - idxStart) / 1_000_000.0
            assertTrue("Expected IndexResult.Success, got $idx", idx is IndexResult.Success)
            assertEquals(100, (idx as IndexResult.Success).pageCount)
            assertEquals(listOf(20, 40, 60, 80, 100), progressEvents)
            assertEquals(100, store.getPageCount())

            // Keyword, phrase, prefix
            val kw = store.searchKeywords("indemnification") as SearchResult.Success
            assertEquals(listOf(3, 14, 27, 41, 55, 68, 82, 95), kw.hits.map { it.pageNum }.sorted())
            val kwP50Us = measureP50Us { store.searchKeywords("indemnification") }

            val phrase = store.searchPhrase("force majeure clause") as SearchResult.Success
            assertEquals(listOf(5, 19, 44, 71, 90), phrase.hits.map { it.pageNum }.sorted())
            val phraseP50Us = measureP50Us { store.searchPhrase("force majeure clause") }

            val prefix = store.searchPrefix("arbitra*") as SearchResult.Success
            assertEquals((8..96 step 8).toList(), prefix.hits.map { it.pageNum }.sorted())
            val prefixP50Us = measureP50Us { store.searchPrefix("arbitra*") }

            // Amount hard cases (including sentence-end punctuation & traps!)
            val amt10k = store.searchAmount("\$10,000") as SearchResult.Success
            assertEquals(listOf(10, 45, 53), amt10k.hits.map { it.pageNum }.sorted())
            val amt10kSentenceEnd = store.searchAmount("\$10,000.") as SearchResult.Success
            assertEquals(listOf(10, 45, 53), amt10kSentenceEnd.hits.map { it.pageNum }.sorted())
            val amtDec = store.searchAmount("10,000.50") as SearchResult.Success
            assertEquals(listOf(22, 67), amtDec.hits.map { it.pageNum }.sorted())
            val amtP50Us = measureP50Us { store.searchAmount("\$10,000") }

            // Diacritics
            assertEquals(listOf(16, 61), (store.searchKeywords("cafe") as SearchResult.Success).hits.map { it.pageNum }.sorted())
            assertEquals(listOf(16, 61), (store.searchKeywords("naive") as SearchResult.Success).hits.map { it.pageNum }.sorted())
            assertEquals(listOf(16, 61), (store.searchKeywords("resume") as SearchResult.Success).hits.map { it.pageNum }.sorted())
            assertEquals(listOf(16, 61), (store.searchPhrase("sao paulo") as SearchResult.Success).hits.map { it.pageNum }.sorted())

            // No-match
            val noMatch = store.searchKeywords("zzzxxyy_nonexistent_999") as SearchResult.Success
            assertTrue(noMatch.hits.isEmpty())
            assertFalse(noMatch.truncated)

            // Special characters must NEVER throw FTS5 syntax errors
            val specialInputs = listOf("$", ",", "\"", "*", "-", ":", "\"unclosed", "a***b", "foo:bar", "AND OR NOT NEAR", "(unbalanced")
            for (input in specialInputs) {
                val res = store.searchKeywords(input)
                assertTrue("Expected Success (no syntax error) for '$input', got $res", res is SearchResult.Success)
            }

            // Result capping (100 pages match, cap at 50) & snippet capping (200 chars)
            val capped = store.searchKeywords("searchcap", maxResults = 50, snippetMaxChars = 200) as SearchResult.Success
            assertEquals(50, capped.hits.size)
            assertTrue(capped.truncated)
            assertTrue(capped.hits.all { it.snippet.length <= 200 })

            // Regex anchored (INV-2026-NNN) + unanchored ($X,XXX.XX) + ReDoS rejection
            val rxInv = store.searchRegex("""INV-\d{4}-\d{3}""") as SearchResult.Success
            assertEquals(listOf(14, 42, 89), rxInv.hits.map { it.pageNum }.sorted())
            assertEquals(3, rxInv.candidatePagesScanned)
            val rxInvP50Us = measureP50Us { store.searchRegex("""INV-\d{4}-\d{3}""") }

            val rxAmt = store.searchRegex("""\$\d{1,3}(?:,\d{3})*(?:\.\d{2})?""") as SearchResult.Success
            assertTrue(rxAmt.hits.map { it.pageNum }.containsAll(listOf(10, 14, 31, 42, 45, 53, 89)))
            assertEquals(100, rxAmt.candidatePagesScanned)

            val rxUnsafe = store.searchRegex("""(a+)+""")
            assertTrue(rxUnsafe is SearchResult.Failure)
            assertTrue((rxUnsafe as SearchResult.Failure).reason is SearchErrorReason.UnsafeRegex)

            val status = Bundle().apply {
                putString(
                    "search_metrics",
                    "API=${Build.VERSION.SDK_INT} SQLite=${store.getSqliteVersion()} " +
                        "indexMs=${"%.1f".format(idxMs)} dbBytes=${idx.dbSizeBytes} " +
                        "kwP50Us=$kwP50Us phraseP50Us=$phraseP50Us prefixP50Us=$prefixP50Us " +
                        "amtP50Us=$amtP50Us rxInvP50Us=$rxInvP50Us"
                )
            }
            InstrumentationRegistry.getInstrumentation().sendStatus(0, status)
        } finally {
            store.close()
            tempRoot.deleteRecursively()
        }
    }

    @Test
    fun indexCancelStopsCleanlyAndSessionCloseDeletesSearchDb() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val cacheMgr = SessionCacheManager(context)
        val inputFile = File(context.cacheDir, "tmp_doc_${System.nanoTime()}.txt").apply {
            writeText("Sample document content.")
        }
        try {
            val staged = cacheMgr.startSessionFromUri(
                uriString = android.net.Uri.fromFile(inputFile).toString(),
                fileKind = SessionFileKind.DOCUMENT
            ) as StageResult.Success
            val sid = staged.snapshot.sessionId
            val dbFile = cacheMgr.getSessionSearchDbFile(sid)
            val store = SessionSearchStore(context, dbFile, batchSize = 5)
            try {
                var count = 0
                val cancelled = store.indexPages(
                    pages = (1..50).map { DocumentPage("d", it, "hello world $it") },
                    isCancelled = { ++count > 10 }
                )
                assertEquals(IndexResult.Cancelled, cancelled)
                assertTrue(dbFile.exists())
            } finally {
                store.close()
            }

            cacheMgr.closeSession(sid)
            assertFalse("Session close must delete search.db", dbFile.exists())
        } finally {
            inputFile.delete()
        }
    }
}
