package com.birkneo.Renai.ai.assistant

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AssistantGenerationGateTest {
    @Test
    fun onlyTheNewestAssistantRequestOwnsCompletion() {
        val gate = AssistantGenerationGate()
        val first = gate.begin()
        val second = gate.begin()

        assertFalse(gate.isCurrent(first))
        assertTrue(gate.isCurrent(second))

        gate.invalidate()

        assertFalse(gate.isCurrent(second))
    }
}
