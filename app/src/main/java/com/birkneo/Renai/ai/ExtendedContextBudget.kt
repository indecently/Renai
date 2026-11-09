package com.birkneo.Renai.ai

/** Retrieval allowance for the active engine's usable context window. */
data class ExtendedContextBudget(
    val ltmFactTopK: Int,
    val episodicTopK: Int,
    val workspaceTopK: Int,
    val workspaceMaxChars: Int,
    val voiceWorkspaceMaxChars: Int
) {
    companion object {
        /**
         * Grows retrieved context only when the active engine can afford it. The low-memory
         * baseline retains the current limits; larger context windows can carry more evidence.
         */
        fun forTokenCapacity(maxTokens: Int): ExtendedContextBudget = when {
            maxTokens >= 4_096 -> ExtendedContextBudget(
                ltmFactTopK = 8,
                episodicTopK = 4,
                workspaceTopK = 4,
                workspaceMaxChars = 2_200,
                voiceWorkspaceMaxChars = 2_000
            )
            maxTokens >= 3_072 -> ExtendedContextBudget(
                ltmFactTopK = 6,
                episodicTopK = 3,
                workspaceTopK = 3,
                workspaceMaxChars = 1_600,
                voiceWorkspaceMaxChars = 1_400
            )
            else -> ExtendedContextBudget(
                ltmFactTopK = 5,
                episodicTopK = 2,
                workspaceTopK = 2,
                workspaceMaxChars = 1_100,
                voiceWorkspaceMaxChars = 900
            )
        }
    }
}
