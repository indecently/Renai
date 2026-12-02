package com.birkneo.Renai.debug

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.util.Log
import com.birkneo.Renai.di.GemmaContainer

/**
 * Debug-only BroadcastReceiver allowing quick ADB shell triggers, e.g.:
 * `adb shell am broadcast -a com.birkneo.Renai.DEBUG_HUD --ez visible true`
 */
class DebugCommandReceiver : BroadcastReceiver() {
    companion object {
        private const val TAG = "RenaiDebugReceiver"
        const val ACTION_DEBUG_HUD = "com.birkneo.Renai.DEBUG_HUD"
        const val ACTION_DEBUG_BRIDGE_INFO = "com.birkneo.Renai.DEBUG_BRIDGE_INFO"
    }

    override fun onReceive(context: Context, intent: Intent?) {
        val bridge = GemmaContainer.getDebugBridge(context)
        when (intent?.action) {
            ACTION_DEBUG_HUD -> {
                val visible = intent.getBooleanExtra("visible", true)
                bridge.setHudVisible(visible)
                Log.i(TAG, "Debug HUD visibility set to $visible via ADB broadcast")
            }
            ACTION_DEBUG_BRIDGE_INFO -> {
                val status = bridge.bridgeStatus.value
                Log.i(
                    TAG,
                    "Bridge running=${status.isServerRunning}, tcpPort=${status.tcpLoopbackPort}, " +
                        "abstractSocket=${status.abstractSocketName}, clients=${status.connectedClients}"
                )
            }
        }
    }
}
