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
}
