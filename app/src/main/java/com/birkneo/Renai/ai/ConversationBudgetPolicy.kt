package com.birkneo.Renai.ai

/** Runtime-token-aware accounting for deciding whether a warm conversation still has KV headroom. */
internal object ConversationBudgetPolicy {
    fun warmTokenCount(runtimeTokenCount: Int?, estimatedTokenCount: Int): Int =
        runtimeTokenCount?.takeIf { it >= 0 } ?: estimatedTokenCount.coerceAtLeast(0)

    fun hasHeadroom(
        currentTokens: Int,
        nextTurnTokens: Int,
        generationReserve: Int,
        contextLimit: Int,
        headroomRatio: Double = 0.82
    ): Boolean {
        if (contextLimit <= 0 || headroomRatio <= 0.0) return false
        val projectedTokens = currentTokens.toLong() + nextTurnTokens + generationReserve
        return projectedTokens <= contextLimit * headroomRatio
    }
}
