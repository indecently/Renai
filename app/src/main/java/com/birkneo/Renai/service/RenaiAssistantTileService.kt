package com.birkneo.Renai.service

import android.app.PendingIntent
import android.content.Intent
import android.os.Bundle
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService
import android.service.voice.VoiceInteractionSession
import com.birkneo.Renai.MainActivity
import com.birkneo.Renai.di.GemmaContainer

/**
 * Android Quick Settings Tile that invokes the Renai Digital Assistant Overlay from anywhere in the OS.
 *
 * - If Renai is currently active as the system `VoiceInteractionService`, triggers `showSession()`
 *   to float the non-blocking system overlay directly over the current app.
 * - Otherwise launches `MainActivity` with `EXTRA_SHOW_ASSISTANT_OVERLAY = true` so the floating
 *   assistant overlay opens immediately.
 */
class RenaiAssistantTileService : TileService() {

    companion object {
        const val EXTRA_SHOW_ASSISTANT_OVERLAY = "extra_show_assistant_overlay"
    }

    override fun onStartListening() {
        super.onStartListening()
        qsTile?.apply {
            val manager = GemmaContainer.getAssistantInferenceManager(applicationContext)
            val isGenerating = manager.uiState.value.isGenerating
            state = Tile.STATE_ACTIVE
            label = "Renai Assistant"
            subtitle = if (isGenerating) "Generating..." else "Tap to invoke"
            updateTile()
        }
    }

    override fun onClick() {
        super.onClick()
        val activeVoiceService = GemmaAssistantService.activeInstance
        if (activeVoiceService != null) {
            runCatching {
                activeVoiceService.showSession(
                    Bundle(),
                    VoiceInteractionSession.SHOW_WITH_ASSIST or VoiceInteractionSession.SHOW_WITH_SCREENSHOT
                )
                return
            }
        }

        val intent = Intent(this, MainActivity::class.java).apply {
            action = Intent.ACTION_ASSIST
            putExtra(EXTRA_SHOW_ASSISTANT_OVERLAY, true)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
        }
        val pendingIntent = PendingIntent.getActivity(
            this,
            2002,
            intent,
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        startActivityAndCollapse(pendingIntent)
    }
}
