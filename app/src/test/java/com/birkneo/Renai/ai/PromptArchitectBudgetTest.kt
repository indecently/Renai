package com.birkneo.Renai.ai

import com.birkneo.Renai.data.workspace.CodeChunk
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PromptArchitectBudgetTest {
    @Test
    fun promptBudgetPreservesTheUserAndPrefersCurrentEvidenceToEpisodicRecall() {
        val userInput = "Where is request validation implemented?"
        val workspace = "EXTENDED WORKSPACE CONTEXT\n" + "fun validateRequest() { /* relevant */ }\n".repeat(3)
        val web = "Current API documentation confirms the validation contract."
        val budget = PromptArchitect.constructUserTurnPrompt(
            userInput = userInput,
            extendedWorkspaceContext = workspace,
            webObservation = web,
            isReasoningMode = false
        ).length

        val prompt = PromptArchitect.constructUserTurnPrompt(
            userInput = userInput,
            relevantLtmFragments = listOf("[PREF] User prefers Kotlin examples."),
            episodicRecallFragments = listOf("A long prior discussion. ".repeat(12)),
            extendedWorkspaceContext = workspace,
            webObservation = web,
            isReasoningMode = false,
            maxTokens = budget,
            estimateTokens = String::length
        )

        assertTrue(prompt.length <= budget)
        assertTrue(prompt.contains("[USER MESSAGE]\n$userInput"))
        assertTrue(prompt.contains("validateRequest"))
        assertTrue(prompt.contains(web))
        assertFalse(prompt.contains("EPISODIC PAST CHAT RECALL"))
    }

    @Test
    fun noTokenEstimatorRetainsTheExistingUnboundedPromptFormat() {
        val expected = PromptArchitect.constructUserTurnPrompt(
            userInput = "What changed?",
            relevantLtmFragments = listOf("[FACT] Uses Room."),
            episodicRecallFragments = listOf("Previous migration notes."),
            extendedWorkspaceContext = "EXTENDED WORKSPACE CONTEXT\nMigration code",
            isReasoningMode = false
        )
        val actual = PromptArchitect.constructUserTurnPrompt(
            userInput = "What changed?",
            relevantLtmFragments = listOf("[FACT] Uses Room."),
            episodicRecallFragments = listOf("Previous migration notes."),
            extendedWorkspaceContext = "EXTENDED WORKSPACE CONTEXT\nMigration code",
            isReasoningMode = false,
            maxTokens = 1
        )

        assertEquals(expected, actual)
    }

    @Test
    fun workspaceRagUsesRemainingTokenRoomForAMatchCenteredPartialChunk() {
        val userInput = "Where is request validation implemented?"
        val chunk = CodeChunk(
            filePath = "src/RequestValidator.kt",
            startLine = 1,
            endLine = 100,
            content = (1..100).joinToString("\n") { line ->
                if (line == 84) "fun validateRequestPayload(payload: Request) = validate(payload)"
                else "val unrelatedValue$line = $line"
            },
            headerHint = "class RequestValidator",
            matchStartLine = 84,
            matchEndLine = 84
        )
        val basePrompt = PromptArchitect.constructUserTurnPrompt(
            userInput = userInput,
            isReasoningMode = false
        )
        val tokenBudget = basePrompt.length + 350

        val prompt = PromptArchitect.constructUserTurnPrompt(
            userInput = userInput,
            isReasoningMode = false,
            maxTokens = tokenBudget,
            estimateTokens = String::length,
            extendedWorkspaceChunks = listOf(chunk)
        )

        assertTrue(prompt.length <= tokenBudget)
        assertTrue(prompt.contains("[USER MESSAGE]\n$userInput"))
        assertTrue(prompt.contains("validateRequestPayload"))
        assertTrue(prompt.contains("earlier source lines omitted"))
        assertFalse(prompt.contains("unrelatedValue1 ="))
    }
}
