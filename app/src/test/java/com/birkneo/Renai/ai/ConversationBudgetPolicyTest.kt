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
    fun transcriptScanWindowScalesAboveBaselineContextAndIsBounded() {
        assertEquals(60, ConversationBudgetPolicy.historyScanLimit(2_048, baselineLimit = 60))
        assertEquals(60, ConversationBudgetPolicy.historyScanLimit(4_096, baselineLimit = 60))
        assertEquals(124, ConversationBudgetPolicy.historyScanLimit(8_192, baselineLimit = 60))
        assertEquals(144, ConversationBudgetPolicy.historyScanLimit(8_192, baselineLimit = 80))
        assertEquals(512, ConversationBudgetPolicy.historyScanLimit(Int.MAX_VALUE, baselineLimit = 80))
    }

    @Test
    fun headroomIncludesExistingPromptNextTurnAndGenerationReserve() {
        assertTrue(ConversationBudgetPolicy.hasHeadroom(500, 150, 170, 1_000))
        assertFalse(ConversationBudgetPolicy.hasHeadroom(501, 150, 170, 1_000))
        assertFalse(ConversationBudgetPolicy.hasHeadroom(0, 0, 0, 0))
    }
}
