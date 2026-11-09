package com.birkneo.Renai.ai.agent

/**
 * Represents structured tool actions that the ReAct agent can execute
 * in the Workspace environment.
 */
sealed class AgentAction {
    /**
     * Lists all files in the current workspace with line count metadata.
     */
    data class ListFiles(val directory: String = "") : AgentAction()

    /**
     * Reads contents of a file, with optional line range pagination.
     */
    data class ReadFile(
        val path: String,
        val startLine: Int? = null,
        val endLine: Int? = null
    ) : AgentAction()

    /**
     * Creates a new file in the workspace with initial content.
     */
    data class CreateFile(val path: String, val content: String) : AgentAction()

    /**
     * Stages a surgical or updated content edit for user review in the Diff Viewer.
     */
    data class StageEdit(val path: String, val proposedContent: String) : AgentAction()

    /**
     * Deletes a file from the workspace.
     */
    data class DeleteFile(val path: String) : AgentAction()

    /**
     * Semantically searches the codebase using the Workspace RAG pipeline.
     */
    data class SemanticSearch(val query: String) : AgentAction()

    /**
     * Searches DuckDuckGo for live web information and citations.
     */
    data class WebSearch(val query: String) : AgentAction()

    /**
     * Fetches and distills a web page into markdown text within a token budget.
     */
    data class FetchWebPage(val url: String) : AgentAction()

    /**
     * Prompts the app to open a URL in the integrated miniature web browser.
     */
    data class OpenBrowser(val url: String) : AgentAction()

    /**
     * Terminates the ReAct loop and provides the final explanation/summary to the user.
     */
    data class FinalAnswer(val summary: String) : AgentAction()

    /**
     * Represents unparseable or malformed action output from the model.
     */
    data class Malformed(val rawText: String, val reason: String) : AgentAction()

    /**
     * Represents an internal error encountered during execution.
     */
    data class Error(val message: String) : AgentAction()
}

data class ParsedAgentTurn(
    val thought: String?,
    val action: AgentAction,
    val rawText: String
)
