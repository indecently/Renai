package com.birkneo.Renai.ui.navigation

import androidx.navigation3.runtime.NavKey
import kotlinx.serialization.Serializable

@Serializable
sealed interface Screen : NavKey {
    @Serializable
    data object Isolates : Screen

    @Serializable
    data class Chat(
        val sessionId: String,
        val respondToMessageId: String? = null
    ) : Screen

    @Serializable
    data object Settings : Screen

    @Serializable
    data class ChatSettings(val sessionId: String) : Screen

    @Serializable
    data object Onboarding : Screen

    @Serializable
    data object Developer : Screen

    @Serializable
    data object Workspace : Screen

    @Serializable
    data object ImageGeneration : Screen

    @Serializable
    data class VoiceCall(val sessionId: String) : Screen
}

