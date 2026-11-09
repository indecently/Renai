package com.birkneo.Renai.ai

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
}
