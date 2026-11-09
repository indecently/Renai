package com.birkneo.Renai.ai

/** Decides when an active workspace is likely to provide useful grounding for a chat turn. */
object WorkspaceContextQueryPolicy {
    private val engineeringTerms = setOf(
        "agent", "api", "architecture", "assistant", "build", "class", "code", "component",
        "context", "crash", "database", "debug", "embedding", "engine", "error", "file",
        "function", "implementation", "inference", "issue", "logic", "memory", "method",
        "migration", "model", "network", "persist", "persistence", "problem", "prompt",
        "refactor", "repository", "screen", "service", "session", "setting", "storage",
        "test", "token", "tool", "ui", "voice", "workspace", "agents", "classes",
        "components", "databases", "errors", "files", "functions", "models", "sessions",
        "settings", "tests", "tokens", "tools"
    )

    private val projectPhrases = listOf(
        "this app", "our app", "this project", "our project", "this codebase", "in the repo"
    )

    fun shouldRetrieve(query: String, filePaths: Collection<String>): Boolean {
        val normalized = query.trim().lowercase()
        if (normalized.length < 6) return false

        if (filePaths.any { path ->
                val fileName = path.substringAfterLast('/').substringAfterLast('\\').lowercase()
                if (fileName.isBlank()) return@any false
                val extensionlessName = fileName.substringBeforeLast('.', fileName)
                normalized.contains(fileName) ||
                    (extensionlessName.length >= 3 && normalized.contains(extensionlessName))
            }
        ) return true

        if (projectPhrases.any(normalized::contains)) return true

        val words = normalized.split(Regex("[^a-z0-9_]+"))
        return words.any { it in engineeringTerms }
    }

    fun shouldRetrieveForTurn(
        currentQuery: String,
        contextualRetrievalQuery: String,
        filePaths: Collection<String>
    ): Boolean {
        if (shouldRetrieve(currentQuery, filePaths)) return true
        if (!isLikelyFollowUp(currentQuery)) return false
        return shouldRetrieve(contextualRetrievalQuery, filePaths)
    }

    private fun isLikelyFollowUp(query: String): Boolean {
        val normalized = query.trim().lowercase()
        if (normalized.length !in 2..120) return false
        val words = normalized.split(Regex("[^a-z0-9_]+")).filter(String::isNotBlank)
        if (words.size > 14) return false

        val anaphoricReferences = setOf("it", "this", "that", "these", "those", "them", "same", "above", "earlier")
        if (words.any { it in anaphoricReferences }) return true

        return words.size <= 2 && words.firstOrNull() in setOf("why", "how", "what", "and", "also")
    }
}
