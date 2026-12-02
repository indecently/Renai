package com.birkneo.Renai.ai.agent

import com.birkneo.Renai.ui.workspace.models.AgentStep
import com.birkneo.Renai.ui.workspace.models.StepStatus
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

/**
 * Represents a live, reactive trace event in the agentic execution pipeline.
 */
sealed class TraceEvent(val timestamp: Long = System.currentTimeMillis()) {
    data class Thought(val thought: String) : TraceEvent()
    data class ToolExecution(val toolName: String, val input: String) : TraceEvent()
    data class Observation(val result: String) : TraceEvent()
    data class CodeDiffGenerated(val file: String, val lineCount: Int = 0) : TraceEvent()
    data class Completed(val message: String) : TraceEvent()
    data class Error(val error: String) : TraceEvent()
}

/**
 * Manages live reactive trace events for the Workspace Agent Hub.
 */
class AgentExecutionTrace {
    private val _events = MutableStateFlow<List<TraceEvent>>(emptyList())
    val events: StateFlow<List<TraceEvent>> = _events.asStateFlow()

    private val _steps = MutableStateFlow<List<AgentStep>>(emptyList())
    val steps: StateFlow<List<AgentStep>> = _steps.asStateFlow()

    fun reset() {
        _events.value = emptyList()
        _steps.value = emptyList()
    }

    fun addEvent(event: TraceEvent) {
        _events.update { it + event }
        syncStepsFromEvents()
        val bridge = com.birkneo.Renai.di.GemmaContainer.getDebugBridgeOrNull()
        when (event) {
            is TraceEvent.Thought -> bridge?.emit("agent", "thought", event.thought.take(200))
            is TraceEvent.ToolExecution -> bridge?.emit("agent", "tool_exec", "${event.toolName}: ${event.input}")
            is TraceEvent.Observation -> bridge?.emit("agent", "observation", event.result.take(200))
            is TraceEvent.CodeDiffGenerated -> bridge?.emit("agent", "diff_generated", "${event.file} (${event.lineCount} lines)")
            is TraceEvent.Completed -> bridge?.emit("agent", "completed", event.message.take(200))
            is TraceEvent.Error -> bridge?.emit("agent", "error", event.error, level = "ERROR")
        }
    }

    fun updateOrAddCurrentThought(thought: String) {
        _events.update { list ->
            if (list.isNotEmpty() && list.last() is TraceEvent.Thought) {
                val updated = list.toMutableList()
                updated[list.lastIndex] = TraceEvent.Thought(thought)
                updated
            } else {
                list + TraceEvent.Thought(thought)
            }
        }
        syncStepsFromEvents()
    }

    fun addStep(title: String, description: String, status: StepStatus = StepStatus.PENDING) {
        val newStep = AgentStep(title = title, description = description, status = status)
        _steps.update { it + newStep }
    }

    fun updateLastStepStatus(status: StepStatus) {
        _steps.update { list ->
            if (list.isEmpty()) return@update list
            val updatedList = list.toMutableList()
            updatedList[list.lastIndex] = list.last().copy(status = status)
            updatedList
        }
    }

    fun updateLastStepDescription(description: String) {
        _steps.update { list ->
            if (list.isEmpty()) return@update list
            val updatedList = list.toMutableList()
            updatedList[list.lastIndex] = list.last().copy(description = description)
            updatedList
        }
    }

    private fun syncStepsFromEvents() {
        val currentEvents = _events.value
        val mappedSteps = currentEvents.map { event ->
            when (event) {
                is TraceEvent.Thought -> AgentStep(
                    title = "Reasoning",
                    description = event.thought.take(80) + if (event.thought.length > 80) "..." else "",
                    status = StepStatus.COMPLETED
                )
                is TraceEvent.ToolExecution -> AgentStep(
                    title = "Tool: ${event.toolName}",
                    description = "Target: ${event.input}",
                    status = StepStatus.IN_PROGRESS
                )
                is TraceEvent.Observation -> AgentStep(
                    title = "Observation",
                    description = event.result,
                    status = StepStatus.COMPLETED
                )
                is TraceEvent.CodeDiffGenerated -> AgentStep(
                    title = "Generated Diff",
                    description = "${event.file} (${event.lineCount} lines)",
                    status = StepStatus.COMPLETED
                )
                is TraceEvent.Completed -> AgentStep(
                    title = "Task Complete",
                    description = event.message,
                    status = StepStatus.COMPLETED
                )
                is TraceEvent.Error -> AgentStep(
                    title = "Error",
                    description = event.error,
                    status = StepStatus.FAILED
                )
            }
        }
        if (mappedSteps.isNotEmpty()) {
            _steps.value = mappedSteps
        }
    }
}
