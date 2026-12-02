package com.birkneo.Renai.debug

import android.content.Context

/**
 * Debug variant factory creating the active debug runtime bridge and ADB socket server.
 */
object DebugBridgeFactory {
    fun create(context: Context): DebugRuntimeBridge = ActiveDebugRuntimeBridge(context)
}
