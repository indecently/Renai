package com.birkneo.Renai.service

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.service.voice.VoiceInteractionSession
import android.util.Log
import com.birkneo.Renai.MainActivity
import com.birkneo.Renai.di.GemmaContainer

class AssistantTriggerReceiver : BroadcastReceiver() {

    companion object {
        private const val TAG = "AssistantTriggerReceiver"
        const val ACTION_TRIGGER_OVERLAY = "com.birkneo.Renai.TRIGGER_ASSISTANT_OVERLAY"
        const val ACTION_SUBMIT_TEST_PROMPT = "com.birkneo.Renai.SUBMIT_TEST_PROMPT"
        const val EXTRA_PROMPT_TEXT = "extra_prompt_text"
    }

    override fun onReceive(context: Context, intent: Intent?) {
        val action = intent?.action
        Log.i(TAG, "AssistantTriggerReceiver onReceive: $action")

        when (action) {
            ACTION_TRIGGER_OVERLAY -> {
                val activeService = GemmaAssistantService.activeInstance
                if (activeService != null) {
                    Log.i(TAG, "Showing VoiceInteractionSession with ASSIST & SCREENSHOT flags")
                    val shown = runCatching {
                        activeService.showSession(
                            Bundle().apply { putBoolean("force_new_session", false) },
                            VoiceInteractionSession.SHOW_WITH_ASSIST or VoiceInteractionSession.SHOW_WITH_SCREENSHOT
                        )
                    }.isSuccess
                    if (!shown) {
                        Log.w(TAG, "showSession returned false or failed; falling back to in-app overlay")
                        GemmaContainer.getAssistantInferenceManager(context).showInAppOverlay()
                    }
                } else {
                    Log.w(TAG, "activeService is null; starting MainActivity with ASSIST intent")
                    val mainIntent = Intent(context, MainActivity::class.java).apply {
                        this.action = Intent.ACTION_ASSIST
                        putExtra(RenaiAssistantTileService.EXTRA_SHOW_ASSISTANT_OVERLAY, true)
                        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
                    }
                    context.startActivity(mainIntent)
                }
            }
            ACTION_SUBMIT_TEST_PROMPT -> {
                val prompt = intent.getStringExtra(EXTRA_PROMPT_TEXT) ?: "Hello Renai, confirm digital assistant background inference."
                Log.i(TAG, "Direct test prompt received (${prompt.length} characters)")
                val manager = GemmaContainer.getAssistantInferenceManager(context)
                manager.submitPrompt(promptText = prompt, forceIncludeScreenContext = false)
            }
        }
    }
}
