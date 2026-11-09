package com.birkneo.Renai.data.search

internal object MessageSearchSnippet {
    const val MAX_CHARS = 120
    private const val CONTEXT_BEFORE_MATCH = 42

    fun excerpt(text: String, query: String): String? {
        val term = query.trim()
        if (term.length < 2) return null
        val matchIndex = text.indexOf(term, ignoreCase = true)
        if (matchIndex < 0) return null

        val start = (matchIndex - CONTEXT_BEFORE_MATCH).coerceAtLeast(0)
        val end = (start + MAX_CHARS).coerceAtMost(text.length)
        return decorate(text.substring(start, end), hasPrefix = start > 0, hasSuffix = end < text.length)
    }

    fun fromDatabaseSnippet(snippet: String): String {
        val clean = snippet.trim()
        return decorate(
            clean.take(MAX_CHARS),
            hasPrefix = clean.length >= MAX_CHARS,
            hasSuffix = clean.length >= MAX_CHARS
        )
    }

    private fun decorate(text: String, hasPrefix: Boolean, hasSuffix: Boolean): String = buildString {
        if (hasPrefix) append('…')
        append(text.replace(Regex("\\s+"), " ").trim())
        if (hasSuffix) append('…')
    }
}
