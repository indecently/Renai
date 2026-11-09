package com.birkneo.Renai.ai

/** Runtime-token-aware accounting for deciding whether a warm conversation still has KV headroom. */
internal object ConversationBudgetPolicy {
    private const val HISTORY_SCAN_BASE_CONTEXT = 4_096
    private const val HISTORY_SCAN_TOKENS_PER_EXTRA_MESSAGE = 64
    private const val MAX_HISTORY_SCAN_MESSAGES = 512

    fun warmTokenCount(runtimeTokenCount: Int?, estimatedTokenCount: Int): Int =
        runtimeTokenCount?.takeIf { it >= 0 } ?: estimatedTokenCount.coerceAtLeast(0)

    /** Expands the candidate transcript window on larger engines without unbounded DB reads. */
    fun historyScanLimit(
        contextLimit: Int,
        baselineLimit: Int,
        maxLimit: Int = MAX_HISTORY_SCAN_MESSAGES
    ): Int {
        val safeMax = maxLimit.coerceAtLeast(0)
        val safeBaseline = baselineLimit.coerceIn(0, safeMax)
        if (contextLimit <= HISTORY_SCAN_BASE_CONTEXT || safeBaseline == safeMax) return safeBaseline

        val additionalMessages = (contextLimit - HISTORY_SCAN_BASE_CONTEXT) / HISTORY_SCAN_TOKENS_PER_EXTRA_MESSAGE
        return (safeBaseline + additionalMessages).coerceAtMost(safeMax)
    }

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
