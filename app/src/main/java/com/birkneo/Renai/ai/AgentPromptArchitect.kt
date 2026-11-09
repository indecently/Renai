package com.birkneo.Renai.ai

import com.birkneo.Renai.data.workspace.CodeChunk
import com.birkneo.Renai.ui.workspace.models.WorkspaceFile
import com.birkneo.Renai.ui.workspace.models.WorkspaceProject

object AgentPromptArchitect {

    const val REACT_SYSTEM_PROMPT = """ROLE: You are an autonomous Mobile AI Coding Agent in an Android workspace.
TOOLS (emit ONE <action> per turn after a brief <thought>):
1. <action name="list_files"/>
2. <action name="read_file" path="file.kt" start_line="1" end_line="80"/>
3. <action name="stage_edit" path="file.kt">
// Complete updated file content (no markdown fences)
</action>
4. <action name="create_file" path="file.kt">
// New file content (no markdown fences)
</action>
5. <action name="delete_file" path="file.kt"/>
6. <action name="semantic_search" query="search terms"/>
7. <action name="final_answer">
Concise markdown summary of changes made.
</action>

RULES:
- Keep <thought>...</thought> very brief (1-3 short sentences max). Never paste full code inside <thought>.
- The CURRENT ACTIVE FILE is already shown below—do NOT call `read_file` on it; call `stage_edit` or `final_answer` directly!
- Once you call `stage_edit` or `create_file` and receive an <observation> confirming it succeeded, immediately call `final_answer` on your next turn."""

    fun buildInitialPrompt(
        project: WorkspaceProject,
        activeFile: WorkspaceFile?,
        allFiles: List<WorkspaceFile>,
        userTask: String,
        extendedChunks: List<CodeChunk> = emptyList()
    ): String = buildString {
        append(REACT_SYSTEM_PROMPT.trimIndent())
        append("\n\nPROJECT: ").append(project.name).append(" (").append(project.template.displayName).append(")\n")
        append("FILES (").append(allFiles.size).append("): ")
        append(allFiles.joinToString(", ") { file ->
            val tag = if (file.id == activeFile?.id) " [ACTIVE]" else ""
            "${file.path} (${file.content.lines().size}L)$tag"
        })
        append("\n")

        // Context Budgeting: Only inject content of the currently focused file (capped to fit mobile token budget)
        if (activeFile != null) {
            val cappedContent = if (activeFile.content.length > 3200) {
                activeFile.content.take(3200) + "\n// ... [truncated, use read_file with start_line/end_line for remaining lines]"
            } else {
                activeFile.content
            }
            append("\nCURRENT ACTIVE FILE (").append(activeFile.path).append(" — ALREADY LOADED, DO NOT CALL read_file ON THIS):\n")
            append("```").append(activeFile.language).append("\n")
            append(cappedContent)
            append("\n```\n")
        }

        // Workspace RAG Extended Context Injection
        if (extendedChunks.isNotEmpty()) {
            append("\nRAG CONTEXT:\n")
            extendedChunks.take(2).forEach { chunk ->
                append(chunk.toPromptSection().take(900)).append("\n")
            }
        }

        append("\nUSER TASK: ").append(userTask).append("\n")
        append("\nRespond with a brief <thought> followed by <action>:\n")
    }

    fun formatObservation(observation: String): String = buildString {
        append("<observation>\n")
        append(observation.trim())
        append("\n</observation>\n")
    }

    // Retained for backward-compatibility if referenced elsewhere
    fun buildAgentPrompt(
        project: WorkspaceProject,
        activeFile: WorkspaceFile?,
        allFiles: List<WorkspaceFile>,
        userTask: String
    ): String = buildInitialPrompt(project, activeFile, allFiles, userTask)
}
