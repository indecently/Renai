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
        extendedChunks: List<CodeChunk> = emptyList(),
        extendedChunkLimit: Int = 2,
        extendedChunkMaxChars: Int = 900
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
            extendedChunks.take(extendedChunkLimit.coerceAtLeast(0)).forEach { chunk ->
                val section = chunk.toPromptSection(extendedChunkMaxChars)
                if (section.isNotEmpty()) append(section).append("\n")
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

    /** Joins the task and newest tool turns within both character and runtime-token limits. */
    fun buildBudgetedPrompt(
        basePrompt: String,
        turnHistory: List<String>,
        maxChars: Int,
        maxTokens: Int = Int.MAX_VALUE,
        estimateTokens: ((String) -> Int)? = null
    ): String {
        if (maxChars <= 0) return ""
        var fittingBase = fitBasePrompt(basePrompt, maxChars)
        val selectedTurns = mutableListOf<String>()

        val separator = "\n"
        val footer = "\nNext <thought> and <action>:\n"
        if (turnHistory.isNotEmpty() && fittingBase.length < maxChars) {
            val availableWithHistory = maxChars - fittingBase.length - separator.length - footer.length
            if (availableWithHistory > 0) {
                var remaining = availableWithHistory
                for (turn in turnHistory.asReversed()) {
                    val delimiterCost = if (selectedTurns.isEmpty()) 0 else 1
                    val turnBudget = remaining - delimiterCost
                    if (turn.length <= turnBudget) {
                        selectedTurns.add(0, turn)
                        remaining -= turn.length + delimiterCost
                    } else {
                        if (selectedTurns.isEmpty() && turnBudget > 0) {
                            selectedTurns.add(fitObservationTurn(turn, turnBudget))
                        }
                        break
                    }
                }
            }
        }

        fun assemble(): String = if (selectedTurns.isEmpty()) {
            fittingBase
        } else {
            buildString {
                append(fittingBase).append(separator)
                append(selectedTurns.joinToString("\n"))
                append(footer)
            }.take(maxChars)
        }

        var result = assemble()
        val tokenEstimator = estimateTokens ?: return result
        val tokenLimit = maxTokens.coerceAtLeast(0)
        while (selectedTurns.isNotEmpty() && tokenEstimator(result) > tokenLimit) {
            selectedTurns.removeAt(0)
            result = assemble()
        }
        if (tokenEstimator(result) > tokenLimit) {
            fittingBase = fitBasePromptToTokenBudget(fittingBase, tokenLimit, tokenEstimator)
            result = fittingBase.take(maxChars)
        }
        return result
    }

    private fun fitObservationTurn(turn: String, maxChars: Int): String {
        if (turn.length <= maxChars) return turn
        val openingTag = "<observation>"
        val closingTag = "</observation>"
        val observationStart = turn.indexOf(openingTag)
        val observationEnd = turn.lastIndexOf(closingTag)
        if (observationStart < 0 || observationEnd < observationStart) return turn.take(maxChars)

        val contentStart = observationStart + openingTag.length
        val prefix = turn.substring(0, contentStart)
        val suffix = turn.substring(observationEnd)
        val marker = "\n[observation clipped to fit agent context]\n"
        val contentBudget = maxChars - prefix.length - suffix.length - marker.length
        if (contentBudget <= 0) return turn.take(maxChars)

        return prefix + turn.substring(contentStart, observationEnd).take(contentBudget) + marker + suffix
    }

    private fun fitBasePrompt(basePrompt: String, maxChars: Int): String {
        if (basePrompt.length <= maxChars) return basePrompt
        val taskMarker = "\nUSER TASK: "
        val taskStart = basePrompt.lastIndexOf(taskMarker)
        if (taskStart < 0) return basePrompt.take(maxChars)

        val taskAndInstructions = basePrompt.substring(taskStart)
        if (taskAndInstructions.length >= maxChars) return basePrompt.take(maxChars)

        return basePrompt.take(maxChars - taskAndInstructions.length) + taskAndInstructions
    }

    private fun fitBasePromptToTokenBudget(
        basePrompt: String,
        maxTokens: Int,
        estimateTokens: (String) -> Int
    ): String {
        if (estimateTokens(basePrompt) <= maxTokens) return basePrompt
        val taskMarker = "\nUSER TASK: "
        val taskStart = basePrompt.lastIndexOf(taskMarker)
        if (taskStart < 0) return fitPrefixToTokenBudget(basePrompt, maxTokens, estimateTokens)

        val taskAndInstructions = basePrompt.substring(taskStart)
        if (estimateTokens(taskAndInstructions) <= maxTokens) {
            val prefix = basePrompt.substring(0, taskStart)
            var low = 0
            var high = prefix.length
            var best = ""
            while (low <= high) {
                val length = low + (high - low) / 2
                val candidate = prefix.take(length) + taskAndInstructions
                if (estimateTokens(candidate) <= maxTokens) {
                    best = candidate
                    low = length + 1
                } else {
                    high = length - 1
                }
            }
            return best
        }

        val responseStart = basePrompt.indexOf("\n\nRespond with a brief", taskStart)
        if (responseStart >= 0) {
            val taskHeader = basePrompt.substring(taskStart, taskStart + taskMarker.length)
            val taskText = basePrompt.substring(taskStart + taskMarker.length, responseStart)
            val instructions = basePrompt.substring(responseStart)
            var low = 0
            var high = taskText.length
            var best = ""
            while (low <= high) {
                val length = low + (high - low) / 2
                val candidate = taskHeader + taskText.take(length) + "\n[task clipped to fit context]" + instructions
                if (estimateTokens(candidate) <= maxTokens) {
                    best = candidate
                    low = length + 1
                } else {
                    high = length - 1
                }
            }
            if (best.isNotEmpty()) return best
        }
        return fitPrefixToTokenBudget(basePrompt, maxTokens, estimateTokens)
    }

    private fun fitPrefixToTokenBudget(
        text: String,
        maxTokens: Int,
        estimateTokens: (String) -> Int
    ): String {
        var low = 0
        var high = text.length
        var best = ""
        while (low <= high) {
            val length = low + (high - low) / 2
            val candidate = text.take(length)
            if (estimateTokens(candidate) <= maxTokens) {
                best = candidate
                low = length + 1
            } else {
                high = length - 1
            }
        }
        return best
    }

    // Retained for backward-compatibility if referenced elsewhere
    fun buildAgentPrompt(
        project: WorkspaceProject,
        activeFile: WorkspaceFile?,
        allFiles: List<WorkspaceFile>,
        userTask: String
    ): String = buildInitialPrompt(project, activeFile, allFiles, userTask)
}
