package com.birkneo.Renai.debug

import androidx.activity.ComponentActivity
import com.birkneo.Renai.ui.chat.ChatViewModel

/**
 * Release compile-time no-op binder for MainActivity.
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
        // Intentional no-op in release builds.
    }
}
