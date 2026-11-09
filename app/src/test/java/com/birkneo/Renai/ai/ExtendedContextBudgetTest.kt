package com.birkneo.Renai.ai

import org.junit.Assert.assertEquals
import org.junit.Test

class ExtendedContextBudgetTest {
    @Test
    fun preservesConservativeRetrievalOnLowContextEngines() {
        assertEquals(
            ExtendedContextBudget(5, 2, 2, 1_100, 900),
            ExtendedContextBudget.forTokenCapacity(2_048)
        )
    }

    @Test
    fun increasesEachRetrievalTierForMidAndHighContextEngines() {
        assertEquals(
            ExtendedContextBudget(6, 3, 3, 1_600, 1_400),
            ExtendedContextBudget.forTokenCapacity(3_072)
        )
        assertEquals(
            ExtendedContextBudget(8, 4, 4, 2_200, 2_000),
            ExtendedContextBudget.forTokenCapacity(4_096)
        )
    }

    @Test
    fun continuesScalingRetrievalForEnginesAboveFourThousandTokens() {
        assertEquals(
            ExtendedContextBudget(12, 6, 8, 4_248, 3_024, 488, 71, 2_624),
            ExtendedContextBudget.forTokenCapacity(8_192)
        )
    }

    @Test
    fun capsLargeContextRetrievalAllowances() {
        assertEquals(
            ExtendedContextBudget(20, 10, 12, 8_000, 5_000, 744, 103, 4_672),
            ExtendedContextBudget.forTokenCapacity(16_384)
        )
        assertEquals(6_000, ExtendedContextBudget.forTokenCapacity(Int.MAX_VALUE).assistantScreenContextMaxChars)
    }
}
