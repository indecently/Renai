package com.birkneo.Renai.ui.chat

import androidx.lifecycle.viewModelScope
import com.birkneo.Renai.ai.ConversationContextCompactor
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Periodically folds older transcript turns into a compact per-session continuity note. */
internal fun ChatViewModel.compactConversationContext(sessionId: String) {
    viewModelScope.launch(Dispatchers.Default) {
        // LTM consolidation and user turns share the same inference engine. Let current work finish.
        for (attempt in 0 until 20) {
            if (!isGenerating.value && !isRecording.value && !_isCompressingContext.value) break
            delay(500)
        }
        if (isGenerating.value || isRecording.value || _isCompressingContext.value) return@launch

        val session = repository.getSessionById(sessionId) ?: return@launch
        val digest = repository.getConversationDigest(sessionId)
        val messages = repository.getMessagesForContextCompaction(sessionId, digest)
        if (!ConversationContextCompactor.canCompact(messages)) return@launch

        _isCompressingContext.value = true
        try {
            val prompt = ConversationContextCompactor.buildPrompt(digest.text, messages)
            val compacted = gemmaInference.summarizeConversationContext(prompt) ?: return@launch
            val lastCompactedMessage = messages.lastOrNull() ?: return@launch
            repository.saveConversationDigest(sessionId, compacted, lastCompactedMessage)
            android.util.Log.i(
                "ConversationContext",
                "Updated continuity digest for session=$sessionId through=${lastCompactedMessage.timestamp}/${lastCompactedMessage.id}"
            )
        } catch (error: Exception) {
            android.util.Log.w("ConversationContext", "Unable to compact older conversation turns", error)
        } finally {
            _isCompressingContext.value = false
        }
    }
}
