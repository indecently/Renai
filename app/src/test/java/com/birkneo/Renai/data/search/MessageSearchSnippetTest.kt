package com.birkneo.Renai.data.search

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class MessageSearchSnippetTest {
    @Test
    fun excerptFindsCaseInsensitiveMatchesAndKeepsNearbyContext() {
        val source = "Earlier context. ${"x".repeat(60)} The Archived Planetarium project uses a local engine. ${"y".repeat(80)}"

        val excerpt = MessageSearchSnippet.excerpt(source, "ARCHIVED PLANETARIUM")

        assertTrue(excerpt!!.contains("ARCHIVED PLANETARIUM", ignoreCase = true))
        assertTrue(excerpt.startsWith("…"))
        assertTrue(excerpt.endsWith("…"))
        assertTrue(excerpt.length <= MessageSearchSnippet.MAX_CHARS + 2)
    }

    @Test
    fun excerptRejectsShortQueriesAndMissingTerms() {
        assertNull(MessageSearchSnippet.excerpt("Stored conversation", "x"))
        assertNull(MessageSearchSnippet.excerpt("Stored conversation", "unknown"))
    }

    @Test
    fun databaseExcerptIsBoundedAndMarksClippedText() {
        val excerpt = MessageSearchSnippet.fromDatabaseSnippet("a".repeat(MessageSearchSnippet.MAX_CHARS))

        assertEquals("…${"a".repeat(MessageSearchSnippet.MAX_CHARS)}…", excerpt)
    }
}
