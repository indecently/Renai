package com.birkneo.Renai.ui.chat.components

import org.junit.Assert.assertEquals
import org.junit.Test

class ChatInputActionModeTest {

    @Test
    fun blankComposerWithoutAttachmentShowsVoiceActions() {
        assertEquals(
            RightActionMode.VOICE_AND_MIC,
            resolveRightActionMode(isGenerating = false, text = "", hasAttachment = false)
        )
    }

    @Test
    fun audioOnlyAttachmentShowsSendAction() {
        assertEquals(
            RightActionMode.SEND,
            resolveRightActionMode(isGenerating = false, text = "", hasAttachment = true)
        )
    }

    @Test
    fun textShowsSendAction() {
        assertEquals(
            RightActionMode.SEND,
            resolveRightActionMode(isGenerating = false, text = "hello", hasAttachment = false)
        )
    }

    @Test
    fun generationShowsStopEvenWithPendingAttachment() {
        assertEquals(
            RightActionMode.STOP,
            resolveRightActionMode(isGenerating = true, text = "", hasAttachment = true)
        )
    }

    @Test
    fun pendingAttachmentPersistenceShowsSendingStateInsteadOfAnotherSendAction() {
        assertEquals(
            RightActionMode.SENDING,
            resolveRightActionMode(
                isGenerating = false,
                text = "hello",
                hasAttachment = true,
                isSending = true
            )
        )
    }

    @Test
    fun stopActionStillWinsAfterInferenceStarts() {
        assertEquals(
            RightActionMode.STOP,
            resolveRightActionMode(
                isGenerating = true,
                text = "draft",
                hasAttachment = false,
                isSending = true
            )
        )
    }
}
