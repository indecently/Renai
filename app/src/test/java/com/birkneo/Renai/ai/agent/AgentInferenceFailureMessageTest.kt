package com.birkneo.Renai.ai.agent

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class AgentInferenceFailureMessageTest {
    @Test
    fun reportsInferenceFailureWithoutMislabelingItAsContextExhaustion() {
        val message = agentInferenceFailureMessage(IllegalStateException("backend\nclosed"))

        assertEquals(
            "Workspace inference failed (backend closed). Any staged changes remain available for review.",
            message
        )
        assertTrue(!message.contains("Context budget reached"))
    }

    @Test
    fun capsExceptionDetailsBeforeAddingTheReviewGuidance() {
        val message = agentInferenceFailureMessage(IllegalArgumentException("x".repeat(200)))
        val detail = message.substringAfter("Workspace inference failed (").substringBefore(").")

        assertEquals(120, detail.length)
        assertTrue(message.endsWith("Any staged changes remain available for review."))
    }
}
