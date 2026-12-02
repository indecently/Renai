package com.birkneo.Renai.debug

import androidx.activity.ComponentActivity
import com.birkneo.Renai.di.GemmaContainer
import com.birkneo.Renai.ui.chat.ChatViewModel

/**
 * Attaches the debug-only host inspector to [DebugRuntimeBridge] so both the in-app overlay
 * and the ADB transport socket can inspect and test every subsystem.
 */
object DebugHostBinder {
    fun attach(
        activity: ComponentActivity,
        viewModel: ChatViewModel,
        navigateToRoute: (String, String?) -> Boolean,
        navigateBack: () -> Boolean,
        currentRouteProvider: () -> String,
        setUnlockedProvider: (Boolean) -> Unit
    ) {
        val bridge = GemmaContainer.getDebugBridge(activity)
        bridge.attachHostInspector(
            AppDebugHostInspector(
                activity = activity,
                viewModel = viewModel,
                navigateToRouteImpl = navigateToRoute,
                navigateBackImpl = navigateBack,
                currentRouteProvider = currentRouteProvider,
                setUnlockedProvider = setUnlockedProvider
            )
        )
    }
}
