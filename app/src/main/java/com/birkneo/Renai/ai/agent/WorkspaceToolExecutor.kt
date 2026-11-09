package com.birkneo.Renai.ai.agent

import com.birkneo.Renai.data.workspace.WorkspaceRagPipeline
import com.birkneo.Renai.ui.workspace.models.WorkspaceFile
import com.birkneo.Renai.ui.workspace.models.WorkspaceProject

/**
 * Executes structured tool actions against the Workspace environment
 * and produces informative observations for the ReAct loop.
 */
class WorkspaceToolExecutor(
    private val project: WorkspaceProject,
    private val filesProvider: () -> List<WorkspaceFile>,
    private val onStageDiff: (path: String, content: String) -> Unit,
    private val onCreateFile: (path: String, content: String) -> Unit,
    private val onDeleteFile: (path: String) -> Unit,
    private val workspaceRagPipeline: WorkspaceRagPipeline? = null,
    private val observationMaxChars: Int = 1_800
) {

    suspend fun execute(action: AgentAction): String {
        return when (action) {
            is AgentAction.ListFiles -> executeListFiles()
            is AgentAction.ReadFile -> executeReadFile(action.path, action.startLine, action.endLine)
            is AgentAction.CreateFile -> executeCreateFile(action.path, action.content)
            is AgentAction.StageEdit -> executeStageEdit(action.path, action.proposedContent)
            is AgentAction.DeleteFile -> executeDeleteFile(action.path)
            is AgentAction.SemanticSearch -> executeSemanticSearch(action.query)
            is AgentAction.WebSearch,
            is AgentAction.FetchWebPage,
            is AgentAction.OpenBrowser -> "Tool Error: Web tools are only available in Main Chat."
            is AgentAction.FinalAnswer -> "Task concluded with final answer: ${action.summary}"
            is AgentAction.Malformed -> "Syntax Error: ${action.reason}. Please format your response with <thought>...</thought> and <action name=\"...\">...</action>."
            is AgentAction.Error -> "Execution Error: ${action.message}"
        }
    }

    private fun executeListFiles(): String {
        val files = filesProvider()
        if (files.isEmpty()) {
            return "Workspace is empty. No files found."
        }
        val sb = StringBuilder("Project '${project.name}' contains ${files.size} file(s):\n")
        files.forEach { file ->
            val lines = file.content.lines().size
            sb.append("- ").append(file.path).append(" (").append(lines).append(" lines, ").append(file.language).append(")\n")
        }
        return sb.toString().trimEnd()
    }

    private fun executeReadFile(path: String, startLine: Int?, endLine: Int?): String {
        val files = filesProvider()
        val file = files.find { it.path.equals(path, ignoreCase = true) || it.path.endsWith("/$path") || path.endsWith("/${it.path}") }
            ?: return "Error: File '$path' not found. Use list_files to view available files."

        val lines = file.content.lines()
        if (lines.isEmpty()) {
            return "File '$path' is empty (0 lines)."
        }

        val start = (startLine ?: 1).coerceIn(1, lines.size)
        val end = (endLine ?: lines.size).coerceIn(start, lines.size)

        val sb = StringBuilder("File '$path' (lines $start to $end of ${lines.size}):\n")
        for (i in start..end) {
            sb.append(i).append(": ").append(lines[i - 1]).append("\n")
        }
        return sb.toString().trimEnd()
    }

    private fun executeCreateFile(path: String, content: String): String {
        val files = filesProvider()
        val existing = files.find { it.path.equals(path, ignoreCase = true) }
        if (existing != null) {
            return "Error: File '$path' already exists. Use stage_edit to propose modifications to existing files."
        }

        onCreateFile(path, content)
        val lineCount = content.lines().size
        return "Success: Staged new file creation for '$path' ($lineCount lines). Proposal is ready in Diff Viewer for user review and confirmation."
    }

    private fun executeStageEdit(path: String, proposedContent: String): String {
        val files = filesProvider()
        val existing = files.find { it.path.equals(path, ignoreCase = true) || it.path.endsWith("/$path") }

        onStageDiff(existing?.path ?: path, proposedContent)
        val lineCount = proposedContent.lines().size
        return if (existing != null) {
            "Success: Staged proposed edit for existing file '${existing.path}' ($lineCount lines). Changes are ready in Diff Viewer for user confirmation."
        } else {
            "Success: File '$path' did not exist; staged new file proposal ($lineCount lines) for user review and confirmation."
        }
    }

    private fun executeDeleteFile(path: String): String {
        val files = filesProvider()
        val existing = files.find { it.path.equals(path, ignoreCase = true) || it.path.endsWith("/$path") }
            ?: return "Error: File '$path' not found in workspace."

        onDeleteFile(existing.path)
        return "Success: Staged deletion proposal for '${existing.path}'. Changes are ready in Diff Viewer for user confirmation."
    }

    private suspend fun executeSemanticSearch(query: String): String {
        val rag = workspaceRagPipeline ?: return "Error: Workspace RAG pipeline is not available."
        val files = filesProvider()
        if (files.isEmpty()) return "Workspace is empty. No code to search."

        val chunks = rag.retrieveExtendedContext(query = query, files = files, topK = 3)
        if (chunks.isEmpty()) return "No relevant code found for query '$query'."

        val maxChars = observationMaxChars.coerceAtLeast(0)
        if (maxChars == 0) return ""

        val modeLabel = if (rag.isDenseRetrievalVerified()) {
            "Hybrid (Verified Dense + FTS5 Lexical)"
        } else {
            "Lexical FTS5/BM25 (Dense retrieval unverified)"
        }
        val sb = StringBuilder("Found ${chunks.size} relevant result(s) [$modeLabel].\n")
        for ((index, chunk) in chunks.withIndex()) {
            val remainingChars = maxChars - sb.length
            if (remainingChars <= 0) break
            val remainingResults = chunks.size - index
            val excerptBudget = (remainingChars / remainingResults).coerceAtLeast(1)
            val excerpt = chunk.toPromptSection(excerptBudget)
            if (excerpt.isNotEmpty()) {
                sb.append(excerpt)
            }
        }
        return sb.toString().take(maxChars).trimEnd()
    }
}
