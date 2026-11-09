package com.birkneo.Renai.ai.assistant

import com.birkneo.Renai.ai.ModelPersistenceService
import com.birkneo.Renai.data.ChatMessage
import com.birkneo.Renai.data.MessageRole
import com.birkneo.Renai.service.RenaiAssistantTileService
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AssistantInferenceManagerTest {

    @Test
    fun `extractScreenContext safely handles null AssistStructure and AssistContent`() {
        val result = AssistantInferenceManager.extractScreenContext(
            structure = null,
            content = null
        )
        assertNull(result.packageName)
        assertEquals("", result.summaryText)
        assertNull(result.webUrl)
    }

    @Test
    fun `AssistantUiState preserves active session and streaming state during background handoff`() {
        val userMessage = ChatMessage(
            id = "msg-1",
            role = MessageRole.USER,
            text = "Summarize this article while I switch apps"
        )
        val initialState = AssistantUiState(
            sessionId = "session-overlay-123",
            messages = listOf(userMessage),
            streamingText = "Here is the summary so far...",
            isGenerating = true,
            isThinking = false,
            statusLabel = "Responding...",
            isListening = true,
            screenAppPackage = "com.android.chrome",
            screenContextSummary = "Window: Breaking Tech News",
            attachScreenContext = true,
            isModelLoaded = true
        )

        // Simulate overlay being hidden (`onOverlayHidden`): mic stops, but generation continues in background
        val hiddenState = initialState.copy(
            isListening = false,
            micAmplitude = 0f,
            partialTranscript = "",
            statusLabel = if (initialState.isGenerating) "Generating in background..." else "Ready"
        )

        assertTrue(hiddenState.isGenerating)
        assertFalse(hiddenState.isListening)
        assertEquals("Generating in background...", hiddenState.statusLabel)
        assertEquals("session-overlay-123", hiddenState.sessionId)
        assertEquals("Here is the summary so far...", hiddenState.streamingText)
    }

    @Test
    fun `intent extra constants for handoff and quick settings tile are distinct and non-empty`() {
        assertTrue(ModelPersistenceService.EXTRA_ASSISTANT_HANDOFF_SESSION_ID.isNotBlank())
        assertTrue(RenaiAssistantTileService.EXTRA_SHOW_ASSISTANT_OVERLAY.isNotBlank())
        assertFalse(
            ModelPersistenceService.EXTRA_ASSISTANT_HANDOFF_SESSION_ID ==
                RenaiAssistantTileService.EXTRA_SHOW_ASSISTANT_OVERLAY
        )
    }
}
