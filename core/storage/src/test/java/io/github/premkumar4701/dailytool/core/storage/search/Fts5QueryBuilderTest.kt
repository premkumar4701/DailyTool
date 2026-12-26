package io.github.premkumar4701.dailytool.core.storage.search

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class Fts5QueryBuilderTest {

    @Test
    fun `escapes double quotes and special FTS5 characters in keyword queries`() {
        assertEquals("\"hello\" \"world\"", Fts5QueryBuilder.buildKeywordMatch("hello   world"))
        assertEquals("\"a\"\"b\"", Fts5QueryBuilder.buildKeywordMatch("a\"b"))
        assertEquals("\"foo:bar\" \"baz-qux\"", Fts5QueryBuilder.buildKeywordMatch("foo:bar baz-qux"))
        assertEquals("\"AND\" \"NOT\" \"NEAR\"", Fts5QueryBuilder.buildKeywordMatch("AND NOT NEAR"))
        assertEquals("\"\$10,000\"", Fts5QueryBuilder.buildKeywordMatch("\$10,000"))
    }

    @Test
    fun `returns null for blank or punctuation-only queries`() {
        assertNull(Fts5QueryBuilder.buildKeywordMatch(""))
        assertNull(Fts5QueryBuilder.buildKeywordMatch("   "))
        assertNull(Fts5QueryBuilder.buildKeywordMatch("\$ , \" * - :"))
        assertNull(Fts5QueryBuilder.buildPhraseMatch("*** ---"))
        assertNull(Fts5QueryBuilder.buildPrefixMatch("***"))
    }

    @Test
    fun `builds safe phrase queries with internal quotes doubled`() {
        assertEquals("\"force majeure clause\"", Fts5QueryBuilder.buildPhraseMatch("  force majeure clause  "))
        assertEquals("\"say \"\"hello\"\" now\"", Fts5QueryBuilder.buildPhraseMatch("say \"hello\" now"))
    }

    @Test
    fun `builds safe prefix queries stripping wildcards`() {
        assertEquals("\"arbitra\"*", Fts5QueryBuilder.buildPrefixMatch("arbitra*"))
        assertEquals("\"arbitra\"*", Fts5QueryBuilder.buildPrefixMatch("arbitra***"))
        assertEquals("\"force\" \"maj\"*", Fts5QueryBuilder.buildPrefixMatch("force maj*"))
    }

    @Test
    fun `builds normalized amount queries including sentence-end punctuation`() {
        assertEquals("norm_tokens : \"amt_usd_10000\"", Fts5QueryBuilder.buildAmountMatch("\$10,000"))
        assertEquals("norm_tokens : \"amt_usd_10000\"", Fts5QueryBuilder.buildAmountMatch("\$10,000."))
        assertEquals("norm_tokens : \"amt_usd_5000\"", Fts5QueryBuilder.buildAmountMatch("(\$5,000)"))
        assertEquals("norm_tokens : \"amt_num_10000_50\"", Fts5QueryBuilder.buildAmountMatch("10,000.50"))
        assertEquals("norm_tokens : \"amt_num_10000_50\"", Fts5QueryBuilder.buildAmountMatch("10,000.50,"))
        assertNull(Fts5QueryBuilder.buildAmountMatch("not an amount"))
    }

    @Test
    fun `bounds snippets cleanly and centers around match`() {
        val longText = "a ".repeat(200) + "TARGET_WORD " + "b ".repeat(200)
        val start = longText.indexOf("TARGET_WORD")
        val snippet = Fts5QueryBuilder.buildCenteredSnippet(
            text = longText,
            matchStart = start,
            matchEnd = start + "TARGET_WORD".length,
            maxChars = 200
        )
        assertTrue(snippet.length <= 200)
        assertTrue(snippet.contains("TARGET_WORD"))

        val capped = Fts5QueryBuilder.boundSnippet("x".repeat(500), maxChars = 200)
        assertEquals(200, capped.length)
        assertTrue(capped.endsWith("…"))
    }
}
