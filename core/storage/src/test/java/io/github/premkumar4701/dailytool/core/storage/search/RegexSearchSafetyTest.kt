package io.github.premkumar4701.dailytool.core.storage.search

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.util.regex.Pattern

class RegexSearchSafetyTest {

    @Test
    fun `accepts safe invoice and currency patterns`() {
        assertTrue(RegexSearchSafety.validatePattern("""INV-\d{4}-\d{3}""") is RegexValidationResult.Valid)
        assertTrue(
            RegexSearchSafety.validatePattern("""\$\d{1,3}(?:,\d{3})*(?:\.\d{2})?""")
                is RegexValidationResult.Valid
        )
    }

    @Test
    fun `rejects empty, syntax-error, overly long, and catastrophic backtracking patterns`() {
        assertTrue(
            (RegexSearchSafety.validatePattern("") as RegexValidationResult.Invalid).reason
                is SearchErrorReason.EmptyQuery
        )
        assertTrue(
            (RegexSearchSafety.validatePattern("[unclosed") as RegexValidationResult.Invalid).reason
                is SearchErrorReason.InvalidPattern
        )
        assertTrue(
            (RegexSearchSafety.validatePattern("a".repeat(300)) as RegexValidationResult.Invalid).reason
                is SearchErrorReason.UnsafeRegex
        )

        val dangerous = listOf(
            """(a+)+""",
            """(a*)*""",
            """([a-zA-Z]+)+""",
            """(a|aa)+""",
            """(.*a){5,}""",
            """.*.*.*foo""",
            """(\w+)\s+\1"""
        )
        for (p in dangerous) {
            val result = RegexSearchSafety.validatePattern(p)
            assertTrue("Expected UnsafeRegex for '$p', got $result", result is RegexValidationResult.Invalid)
            val reason = (result as RegexValidationResult.Invalid).reason
            assertTrue("Expected UnsafeRegex reason for '$p', got $reason", reason is SearchErrorReason.UnsafeRegex)
        }
    }

    @Test
    fun `extracts guaranteed literal anchors and skips optional or alternating fragments`() {
        assertEquals(listOf("INV"), RegexSearchSafety.extractLiteralAnchors("""INV-\d{4}-\d{3}"""))
        assertEquals(listOf("invoice"), RegexSearchSafety.extractLiteralAnchors("""invoice\s+#?\d+"""))
        assertEquals(emptyList<String>(), RegexSearchSafety.extractLiteralAnchors("""\$\d{1,3}(?:,\d{3})*(?:\.\d{2})?"""))
        assertEquals(emptyList<String>(), RegexSearchSafety.extractLiteralAnchors("""(foo|bar)\d+"""))
        assertEquals(listOf("def"), RegexSearchSafety.extractLiteralAnchors("""abc?def"""))
    }

    @Test
    fun `CancellableCharSequence aborts on cancellation and timeout`() {
        val text = "a".repeat(10_000)
        var cancelled = true
        val csCancel = CancellableCharSequence(
            delegate = text,
            deadlineNs = Long.MAX_VALUE,
            isCancelled = { cancelled },
            checkIntervalMask = 0
        )
        try {
            csCancel[0]
            fail("Expected RegexAbortException on cancellation")
        } catch (e: RegexAbortException) {
            assertTrue(!e.timedOut)
        }

        val csTimeout = CancellableCharSequence(
            delegate = text,
            deadlineNs = 5L,
            isCancelled = { false },
            checkIntervalMask = 0,
            nowNs = { 10L }
        )
        try {
            csTimeout[0]
            fail("Expected RegexAbortException on timeout")
        } catch (e: RegexAbortException) {
            assertTrue(e.timedOut)
        }
    }

    @Test
    fun `findSafeMatches collects bounded match values and first match offsets`() {
        val pattern = Pattern.compile("""INV-\d{4}-\d{3}""")
        val text = "First INV-2026-001 then INV-2026-002 and INV-2026-003."
        val matches = RegexSearchSafety.findSafeMatches(
            pattern = pattern,
            text = text,
            deadlineNs = System.nanoTime() + 1_000_000_000L,
            isCancelled = { false },
            maxValuesPerPage = 2
        )
        assertEquals(3, matches.matchCount)
        assertEquals(listOf("INV-2026-001", "INV-2026-002"), matches.matchedValues)
        assertEquals(6, matches.firstMatchStart)
        assertEquals(18, matches.firstMatchEnd)
    }
}
