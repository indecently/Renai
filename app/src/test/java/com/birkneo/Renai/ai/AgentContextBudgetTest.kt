package com.birkneo.Renai.ai

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AgentContextBudgetTest {
    @Test
    fun keepsExistingPromptAllowanceAtAndBelowFourThousandTokens() {
        assertEquals(AgentContextBudget(6_600, 963, 2, 900), AgentContextBudget.forTokenCapacity(2_048))
        assertEquals(AgentContextBudget(6_600, 1_925, 2, 900), AgentContextBudget.forTokenCapacity(4_096))
    }

    @Test
    fun expandsRagAndPromptAllowancesForLargerEnginesWithCaps() {
        assertEquals(AgentContextBudget(14_792, 3_850, 4, 1_412, 1_800, 71), AgentContextBudget.forTokenCapacity(8_192))
        assertEquals(AgentContextBudget(31_176, 7_700, 8, 2_436, 1_800, 103), AgentContextBudget.forTokenCapacity(16_384))
        val huge = AgentContextBudget.forTokenCapacity(Int.MAX_VALUE)
        assertEquals(32_768, huge.promptMaxChars)
        assertEquals(8, huge.ragChunkCount)
        assertEquals(2_600, huge.ragChunkMaxChars)
        assertEquals(180, huge.ragParentSpanLines)
        assertTrue(huge.promptMaxTokens > 0)
    }

    @Test
    fun promptTokenAllowanceAccountsForEngineSpecificGenerationReserve() {
        assertEquals(
            655,
            AgentContextBudget.forTokenCapacity(2_048, generationReserveTokens = 1_024).promptMaxTokens
        )
        assertEquals(
            1_310,
            AgentContextBudget.forTokenCapacity(4_096, generationReserveTokens = 2_048).promptMaxTokens
        )
    }

    @Test
    fun budgetedPromptNeverExceedsCapAndKeepsTheNewestObservationWellFormed() {
        val oldTurn = "old tool result that should be dropped"
        val newestTurn = "<action name=\"read_file\" path=\"Newest.kt\"/>\n" +
            "<observation>" + "important source line ".repeat(30) + "</observation>"
        val maxChars = 180

        val prompt = AgentPromptArchitect.buildBudgetedPrompt(
            basePrompt = "base task and instructions",
            turnHistory = listOf(oldTurn, newestTurn),
            maxChars = maxChars
        )

        assertTrue(prompt.length <= maxChars)
        assertTrue(prompt.contains("Newest.kt"))
        assertTrue(prompt.contains("<observation>"))
        assertTrue(prompt.contains("</observation>"))
        assertTrue(prompt.contains("observation clipped to fit agent context"))
        assertFalse(prompt.contains(oldTurn))
    }

    @Test
    fun shortPromptKeepsCompleteRecentToolTurns() {
        val latest = "<action name=\"list_files\"/>\n<observation>src/A.kt</observation>"
        val prompt = AgentPromptArchitect.buildBudgetedPrompt("task", listOf("older", latest), maxChars = 100)

        assertTrue(prompt.contains(latest))
        assertFalse(prompt.contains("older"))
        assertTrue(prompt.length <= 100)
    }

    @Test
    fun oversizedInitialContextPreservesTheUserTaskAtTheEnd() {
        val userTaskAndInstructions = "\nUSER TASK: Fix the parser regression\nRespond with an action."
        val oversizedBase = "RAG CONTEXT:\n" + "x".repeat(2_000) + userTaskAndInstructions
        val maxChars = 500

        val prompt = AgentPromptArchitect.buildBudgetedPrompt(oversizedBase, emptyList(), maxChars)

        assertEquals(maxChars, prompt.length)
        assertTrue(prompt.endsWith(userTaskAndInstructions))
    }

    @Test
    fun promptUsesRuntimeTokenEstimatorWhenCharacterAllowanceIsTooLarge() {
        val basePrompt = "Instructions and retrieved code.\n" + "RAG ".repeat(200) +
            "\nUSER TASK: Finish the cache fix\n\nRespond with a brief action."
        val prompt = AgentPromptArchitect.buildBudgetedPrompt(
            basePrompt = basePrompt,
            turnHistory = listOf("<observation>${"old context ".repeat(100)}</observation>"),
            maxChars = 1_000,
            maxTokens = 140,
            estimateTokens = String::length
        )

        assertTrue(prompt.length <= 140)
        assertTrue(prompt.contains("USER TASK: Finish the cache fix"))
        assertTrue(prompt.endsWith("Respond with a brief action."))
    }
}
