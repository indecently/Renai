package com.birkneo.Renai.ai.agent

import com.birkneo.Renai.ai.AgentPromptArchitect
import com.birkneo.Renai.ai.AgentContextBudget
import com.birkneo.Renai.ai.GemmaInference
import com.birkneo.Renai.ui.workspace.models.WorkspaceFile
import com.birkneo.Renai.ui.workspace.models.WorkspaceProject
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.isActive

internal fun agentInferenceFailureMessage(error: Exception): String {
    val detail = error.message
        ?.replace(Regex("\\s+"), " ")
        ?.trim()
        ?.take(120)
        ?.ifBlank { null }
        ?: error.javaClass.simpleName.ifBlank { "unknown error" }
    return "Workspace inference failed ($detail). Any staged changes remain available for review."
}

class AgentLoopOrchestrator(
    private val gemmaInference: GemmaInference,
    val executionTrace: AgentExecutionTrace = AgentExecutionTrace()
) {

    suspend fun executeTask(
        project: WorkspaceProject,
        activeFile: WorkspaceFile?,
        allFiles: List<WorkspaceFile>,
        userTask: String,
        onOutputToken: (String) -> Unit,
        onPendingDiff: (fileName: String, code: String) -> Unit,
        onCreateFile: ((fileName: String, code: String) -> Unit)? = null,
        onDeleteFile: ((fileName: String) -> Unit)? = null,
        filesProvider: (() -> List<WorkspaceFile>)? = null,
        workspaceRagPipeline: com.birkneo.Renai.data.workspace.WorkspaceRagPipeline? = null,
        onMetrics: ((ttftMs: Long, speedTokensPerSec: Float) -> Unit)? = null,
        maxSteps: Int = 6
    ) {
        executionTrace.reset()

        val getFiles = filesProvider ?: { allFiles }
        val maxContextTokens = gemmaInference.currentMaxTokens
        val generationReserve = when (gemmaInference.getActiveEngineType()) {
            com.birkneo.Renai.ai.engine.EngineType.GGUF -> (maxContextTokens / 2).coerceIn(128, 2_048)
            com.birkneo.Renai.ai.engine.EngineType.LITERT -> (maxContextTokens * 0.35).toInt().coerceAtLeast(512)
        }
        val contextBudget = AgentContextBudget.forTokenCapacity(maxContextTokens, generationReserve)

        val toolExecutor = WorkspaceToolExecutor(
            project = project,
            filesProvider = getFiles,
            onStageDiff = { path, code -> onPendingDiff(path, code) },
            onCreateFile = { path, code ->
                if (onCreateFile != null) {
                    onCreateFile(path, code)
                } else {
                    onPendingDiff(path, code)
                }
            },
            onDeleteFile = { path ->
                onDeleteFile?.invoke(path)
            },
            workspaceRagPipeline = workspaceRagPipeline,
            observationMaxChars = contextBudget.toolObservationMaxChars
        )

        // Workspace RAG Extended Context Pre-pass
        val extendedChunks = if (workspaceRagPipeline != null) {
            val excluded = setOfNotNull(activeFile?.path)
            val chunks = workspaceRagPipeline.retrieveExtendedContext(
                query = userTask,
                files = getFiles(),
                topK = contextBudget.ragChunkCount,
                excludedFilePaths = excluded,
                maxParentSpanLines = contextBudget.ragParentSpanLines
            )
            if (chunks.isNotEmpty()) {
                executionTrace.addEvent(
                    TraceEvent.Observation("Workspace RAG: Retrieved ${chunks.size} relevant code chunk(s) as extended context.")
                )
            }
            chunks
        } else {
            emptyList()
        }

        val basePrompt = AgentPromptArchitect.buildInitialPrompt(
            project = project,
            activeFile = activeFile,
            allFiles = getFiles(),
            userTask = userTask,
            extendedChunks = extendedChunks,
            extendedChunkLimit = contextBudget.ragChunkCount,
            extendedChunkMaxChars = contextBudget.ragChunkMaxChars
        )

        val turnHistory = mutableListOf<String>()
        val stagedFilePaths = mutableSetOf<String>()

        var step = 1
        var isFinished = false

        while (step <= maxSteps && !isFinished && currentCoroutineContext().isActive) {
            // Initial placeholder thought card for the current turn
            executionTrace.addEvent(TraceEvent.Thought("Turn $step/$maxSteps: Formulating action plan..."))

            var turnOutput = ""
            val fullPrompt = AgentPromptArchitect.buildBudgetedPrompt(
                basePrompt = basePrompt,
                turnHistory = turnHistory,
                maxChars = contextBudget.promptMaxChars,
                maxTokens = contextBudget.promptMaxTokens,
                estimateTokens = gemmaInference::estimateTokens
            )

            val turnStartMs = System.currentTimeMillis()
            var firstTokenMs = 0L
            var tokenCount = 0

            var inferenceFailed = false
            try {
                val flow = gemmaInference.sendAgenticMessage(
                    fullPrompt = fullPrompt,
                    temperature = 0.2,
                    topK = 1
                ) ?: gemmaInference.sendMessage(fullPrompt)

                if (flow == null) {
                    inferenceFailed = true
                    val error = "Workspace inference did not start. Any staged changes remain available for review."
                    executionTrace.addEvent(TraceEvent.Error(error))
                    onOutputToken(error)
                    isFinished = true
                } else {
                    flow.collect { token ->
                        val now = System.currentTimeMillis()
                        if (firstTokenMs == 0L) {
                            firstTokenMs = (now - turnStartMs).coerceAtLeast(1L)
                        }
                        tokenCount++
                        val elapsedSec = ((now - turnStartMs).coerceAtLeast(1L)) / 1000f
                        val approxTokens = (turnOutput.length + token.length) / 3.8f
                        onMetrics?.invoke(firstTokenMs, (approxTokens / elapsedSec).coerceAtLeast(0.1f))

                        turnOutput += token

                        // Real-time live thought interception directly into the active thought bubble
                        val inThought = (turnOutput.contains("<thought>", ignoreCase = true) && !turnOutput.contains("</thought>", ignoreCase = true)) ||
                                        (turnOutput.contains("<think>", ignoreCase = true) && !turnOutput.contains("</think>", ignoreCase = true))
                        if (inThought) {
                            val liveThought = when {
                                turnOutput.contains("<thought>", ignoreCase = true) -> {
                                    val idx = turnOutput.indexOf("<thought>", ignoreCase = true)
                                    if (idx >= 0) turnOutput.substring(idx + 9) else ""
                                }
                                else -> {
                                    val idx = turnOutput.indexOf("<think>", ignoreCase = true)
                                    if (idx >= 0) turnOutput.substring(idx + 7) else ""
                                }
                            }.trim()
                            if (liveThought.isNotEmpty()) {
                                executionTrace.updateOrAddCurrentThought(liveThought)
                            }
                        }
                    }
                    if (turnOutput.isBlank()) {
                        inferenceFailed = true
                        val error = "Workspace inference returned no output. Any staged changes remain available for review."
                        executionTrace.addEvent(TraceEvent.Error(error))
                        onOutputToken(error)
                        isFinished = true
                    }
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                inferenceFailed = true
                val errMsg = agentInferenceFailureMessage(error)
                executionTrace.addEvent(TraceEvent.Error(errMsg))
                onOutputToken(errMsg)
                isFinished = true
            }

            if (inferenceFailed || !currentCoroutineContext().isActive) break

            // Parse turn output into Thought and Structured Action
            val parsedTurn = AgentActionParser.parse(turnOutput, defaultFilePath = activeFile?.path)

            // Update the turn's thought card with the complete finalized thought
            if (!parsedTurn.thought.isNullOrBlank()) {
                executionTrace.updateOrAddCurrentThought(parsedTurn.thought)
            }

            val compactThought = (parsedTurn.thought ?: "").replace(Regex("\\s+"), " ").take(260)

            when (val action = parsedTurn.action) {
                is AgentAction.FinalAnswer -> {
                    val finalMsg = action.summary.ifBlank { "Task successfully completed." }
                    executionTrace.addEvent(TraceEvent.Completed(finalMsg))
                    onOutputToken(finalMsg)
                    isFinished = true
                }

                is AgentAction.StageEdit -> {
                    val normalizedPath = action.path.trim().lowercase()
                    if (normalizedPath in stagedFilePaths) {
                        // Model attempted to re-stage the exact same file after already staging it; conclude cleanly
                        val autoSummary = parsedTurn.thought?.takeIf { it.isNotBlank() }
                            ?: "Staged proposed updates for `${action.path}`. Tap **Review Diff** above to inspect and accept the changes."
                        executionTrace.addEvent(TraceEvent.Completed(autoSummary))
                        onOutputToken(autoSummary)
                        isFinished = true
                    } else {
                        stagedFilePaths.add(normalizedPath)
                        executionTrace.addEvent(TraceEvent.ToolExecution("stage_edit", action.path))
                        executionTrace.addEvent(TraceEvent.CodeDiffGenerated(action.path, action.proposedContent.lines().size))
                        val observation = toolExecutor.execute(action)
                        executionTrace.addEvent(TraceEvent.Observation(observation))
                        turnHistory.add(
                            "<thought>$compactThought</thought>\n" +
                            "<action name=\"stage_edit\" path=\"${action.path}\">[Staged ${action.proposedContent.lines().size} lines]</action>\n" +
                            AgentPromptArchitect.formatObservation("$observation Task edit for '${action.path}' is now staged. Do NOT call stage_edit on '${action.path}' again; call <action name=\"final_answer\"> now.")
                        )
                        step++
                    }
                }

                is AgentAction.CreateFile -> {
                    executionTrace.addEvent(TraceEvent.ToolExecution("create_file", action.path))
                    executionTrace.addEvent(TraceEvent.CodeDiffGenerated(action.path, action.content.lines().size))
                    val observation = toolExecutor.execute(action)
                    executionTrace.addEvent(TraceEvent.Observation(observation))
                    turnHistory.add(
                        "<thought>$compactThought</thought>\n" +
                        "<action name=\"create_file\" path=\"${action.path}\">[Created ${action.content.lines().size} lines]</action>\n" +
                        AgentPromptArchitect.formatObservation("$observation Now call <action name=\"final_answer\"> with a concise summary.")
                    )
                    step++
                }

                is AgentAction.DeleteFile -> {
                    executionTrace.addEvent(TraceEvent.ToolExecution("delete_file", action.path))
                    val observation = toolExecutor.execute(action)
                    executionTrace.addEvent(TraceEvent.Observation(observation))
                    turnHistory.add(
                        "<thought>$compactThought</thought>\n<action name=\"delete_file\" path=\"${action.path}\"/>\n" +
                        AgentPromptArchitect.formatObservation(observation)
                    )
                    step++
                }

                is AgentAction.ReadFile -> {
                    val rangeLabel = action.startLine?.let { " L$it-${action.endLine}" } ?: ""
                    executionTrace.addEvent(TraceEvent.ToolExecution("read_file", action.path + rangeLabel))
                    val isAlreadyActive = activeFile != null &&
                        (activeFile.path.equals(action.path, ignoreCase = true) ||
                         activeFile.path.endsWith("/${action.path}", ignoreCase = true))
                    val observation = if (isAlreadyActive) {
                        "File '${action.path}' is already shown in CURRENT ACTIVE FILE above. Proceed directly with <action name=\"stage_edit\" path=\"${action.path}\"> or <action name=\"final_answer\">."
                    } else {
                        toolExecutor.execute(action).take(contextBudget.toolObservationMaxChars)
                    }
                    val displayObs = if (observation.length > 250) observation.take(250) + "..." else observation
                    executionTrace.addEvent(TraceEvent.Observation(displayObs))
                    turnHistory.add(
                        "<thought>$compactThought</thought>\n<action name=\"read_file\" path=\"${action.path}\"/>\n" +
                        AgentPromptArchitect.formatObservation(observation)
                    )
                    step++
                }

                is AgentAction.ListFiles -> {
                    executionTrace.addEvent(TraceEvent.ToolExecution("list_files", project.name))
                    val observation = toolExecutor.execute(action).take(contextBudget.toolObservationMaxChars)
                    executionTrace.addEvent(TraceEvent.Observation(observation))
                    turnHistory.add(
                        "<thought>$compactThought</thought>\n<action name=\"list_files\"/>\n" +
                        AgentPromptArchitect.formatObservation(observation)
                    )
                    step++
                }

                is AgentAction.SemanticSearch -> {
                    executionTrace.addEvent(TraceEvent.ToolExecution("semantic_search", action.query))
                    val observation = toolExecutor.execute(action).take(contextBudget.toolObservationMaxChars)
                    val displayObs = if (observation.length > 250) observation.take(250) + "..." else observation
                    executionTrace.addEvent(TraceEvent.Observation(displayObs))
                    turnHistory.add(
                        "<thought>$compactThought</thought>\n<action name=\"semantic_search\" query=\"${action.query}\"/>\n" +
                        AgentPromptArchitect.formatObservation(observation)
                    )
                    step++
                }

                is AgentAction.WebSearch,
                is AgentAction.FetchWebPage,
                is AgentAction.OpenBrowser -> {
                    executionTrace.addEvent(TraceEvent.ToolExecution("web_tool", "Web tools restricted to Main Chat"))
                    val observation = toolExecutor.execute(action).take(contextBudget.toolObservationMaxChars)
                    executionTrace.addEvent(TraceEvent.Observation(observation))
                    turnHistory.add(
                        "<thought>$compactThought</thought>\n" +
                        AgentPromptArchitect.formatObservation(observation)
                    )
                    step++
                }

                is AgentAction.Malformed -> {
                    executionTrace.addEvent(TraceEvent.Error(action.reason))
                    val observation = "Error: Invalid action syntax. Output <thought>...</thought> followed by <action name=\"...\">...</action> or <action name=\"final_answer\">summary</action>."
                    executionTrace.addEvent(TraceEvent.Observation(observation))
                    turnHistory.add(
                        "<thought>$compactThought</thought>\n" +
                        AgentPromptArchitect.formatObservation(observation)
                    )
                    step++
                }

                is AgentAction.Error -> {
                    executionTrace.addEvent(TraceEvent.Error(action.message))
                    isFinished = true
                }
            }
        }

        if (!isFinished && step > maxSteps) {
            val haltMsg = "Reached maximum ReAct step limit ($maxSteps turns). Workspace task paused."
            executionTrace.addEvent(TraceEvent.Completed(haltMsg))
            onOutputToken(haltMsg)
        }
    }

}
