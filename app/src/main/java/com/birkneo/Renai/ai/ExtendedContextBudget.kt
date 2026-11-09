package com.birkneo.Renai.ai

/** Retrieval allowance for the active engine's usable context window. */
data class ExtendedContextBudget(
    val ltmFactTopK: Int,
    val episodicTopK: Int,
    val workspaceTopK: Int,
    val workspaceMaxChars: Int,
    val voiceWorkspaceMaxChars: Int,
    val episodicMaxSnippetChars: Int = 360,
    val workspaceParentSpanLines: Int = 55,
    val assistantScreenContextMaxChars: Int = 1_600
) {
    companion object {
        /**
         * Grows retrieved context only when the active engine can afford it. The low-memory
         * baseline retains the current limits; larger context windows can carry more evidence.
         */
        fun forTokenCapacity(maxTokens: Int): ExtendedContextBudget = when {
            maxTokens >= 4_096 -> {
                // Keep retrieved evidence proportional to available context on larger engines.
                // Caps prevent retrieval from consuming an unbounded share of very large windows.
                val extraCapacity = (maxTokens - 4_096).coerceAtLeast(0)
                val extraTier = extraCapacity / 1_024
                ExtendedContextBudget(
                    ltmFactTopK = (8 + extraTier).coerceAtMost(20),
                    episodicTopK = (4 + extraTier / 2).coerceAtMost(10),
                    workspaceTopK = (4 + extraTier).coerceAtMost(12),
                    workspaceMaxChars = (2_200 + extraCapacity / 2).coerceAtMost(8_000),
                    voiceWorkspaceMaxChars = (2_000 + extraCapacity / 4).coerceAtMost(5_000),
                    episodicMaxSnippetChars = (360 + extraCapacity / 32).coerceAtMost(1_024),
                    workspaceParentSpanLines = (55 + extraCapacity / 256).coerceAtMost(180),
                    assistantScreenContextMaxChars = (1_600 + extraCapacity / 4).coerceAtMost(6_000)
                )
            }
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
