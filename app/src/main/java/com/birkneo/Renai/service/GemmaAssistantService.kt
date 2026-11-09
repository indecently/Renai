package com.birkneo.Renai.service

import android.service.voice.VoiceInteractionService
import android.util.Log

class GemmaAssistantService : VoiceInteractionService() {

    companion object {
        private const val TAG = "GemmaAssistantService"

        @Volatile
        var activeInstance: GemmaAssistantService? = null
            private set
    }

    override fun onReady() {
        super.onReady()
        activeInstance = this
        Log.i(TAG, "GemmaAssistantService onReady() called! activeInstance is now registered.")
    }

    override fun onShutdown() {
        Log.i(TAG, "GemmaAssistantService onShutdown() called.")
        if (activeInstance === this) {
            activeInstance = null
        }
        super.onShutdown()
    }
}
