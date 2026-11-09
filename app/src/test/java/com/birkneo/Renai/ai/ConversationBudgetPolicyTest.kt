package com.birkneo.Renai.ai

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ConversationBudgetPolicyTest {
    @Test
    fun runtimeCountReplacesApproximateLedgerWhenAvailable() {
        assertEquals(137, ConversationBudgetPolicy.warmTokenCount(runtimeTokenCount = 137, estimatedTokenCount = 200))
        assertEquals(200, ConversationBudgetPolicy.warmTokenCount(runtimeTokenCount = null, estimatedTokenCount = 200))
        assertEquals(0, ConversationBudgetPolicy.warmTokenCount(runtimeTokenCount = -1, estimatedTokenCount = -8))
    }

    @Test
    fun headroomIncludesExistingPromptNextTurnAndGenerationReserve() {
        assertTrue(ConversationBudgetPolicy.hasHeadroom(500, 150, 170, 1_000))
        assertFalse(ConversationBudgetPolicy.hasHeadroom(501, 150, 170, 1_000))
        assertFalse(ConversationBudgetPolicy.hasHeadroom(0, 0, 0, 0))
    }
}
