package com.birkneo.Renai.ai

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class WorkspaceContextQueryPolicyTest {
    private val files = listOf(
        "src/chat/SessionOperations.kt",
        "app/src/main/VoiceCallOperations.kt"
    )

    @Test
    fun recognizesEngineeringQuestionsWithoutRequiringTheWordCode() {
        assertTrue(WorkspaceContextQueryPolicy.shouldRetrieve("How do sessions persist?", files))
        assertTrue(WorkspaceContextQueryPolicy.shouldRetrieve("Walk me through model loading", files))
        assertTrue(WorkspaceContextQueryPolicy.shouldRetrieve("What changed in this app's backup?", files))
    }

    @Test
    fun recognizesActiveWorkspaceFileReferencesCaseInsensitively() {
        assertTrue(WorkspaceContextQueryPolicy.shouldRetrieve("Explain sessionoperations", files))
        assertTrue(WorkspaceContextQueryPolicy.shouldRetrieve("What happens in voicecalloperations.kt?", files))
    }

    @Test
    fun skipsShortAndUnrelatedQuestions() {
        assertFalse(WorkspaceContextQueryPolicy.shouldRetrieve("hello", files))
        assertFalse(WorkspaceContextQueryPolicy.shouldRetrieve("What is the weather today?", files))
        assertFalse(WorkspaceContextQueryPolicy.shouldRetrieve("How was your weekend?", emptyList()))
    }

    @Test
    fun contextualFollowUpsReuseWorkspaceIntentWithoutLeakingIntoUnrelatedTurns() {
        val recentContext = "What does SessionOperations do? Assistant: SessionOperations manages session persistence."

        assertTrue(
            WorkspaceContextQueryPolicy.shouldRetrieveForTurn(
                currentQuery = "What about that?",
                contextualRetrievalQuery = "What about that? $recentContext",
                filePaths = files
            )
        )
        assertFalse(
            WorkspaceContextQueryPolicy.shouldRetrieveForTurn(
                currentQuery = "What is the weather today?",
                contextualRetrievalQuery = "What is the weather today? $recentContext",
                filePaths = files
            )
        )
    }
}
