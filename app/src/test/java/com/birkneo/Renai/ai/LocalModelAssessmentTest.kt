package com.birkneo.Renai.ai

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LocalModelAssessmentTest {
    @Test
    fun exactChecksIgnoreFormattingWhitespaceAndJsonFence() {
        assertTrue(LocalModelAssessment.matches("{\"ready\":true,\"count\":3}", "```json\n{ \"ready\": true, \"count\": 3 }\n```"))
        assertTrue(LocalModelAssessment.matches("birch, cedar, maple", "Birch, Cedar, Maple"))
    }

    @Test
    fun incorrectAnswerDoesNotPass() {
        assertFalse(LocalModelAssessment.matches("56", "54"))
        assertFalse(LocalModelAssessment.matches("birch, cedar, maple", "cedar, birch, maple"))
    }
}
