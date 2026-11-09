package com.birkneo.Renai.ai

/** Runtime-token-aware accounting for deciding whether a warm conversation still has KV headroom. */
internal object ConversationBudgetPolicy {
    private const val HISTORY_SCAN_BASE_CONTEXT = 4_096
    private const val HISTORY_SCAN_TOKENS_PER_EXTRA_MESSAGE = 64
    private const val MAX_HISTORY_SCAN_MESSAGES = 512

    fun warmTokenCount(runtimeTokenCount: Int?, estimatedTokenCount: Int): Int =
        runtimeTokenCount?.takeIf { it >= 0 } ?: estimatedTokenCount.coerceAtLeast(0)

    fun inputTokenLimit(contextLimit: Int, generationReserve: Int, inputRatio: Double = 0.82): Int {
        if (contextLimit <= 0 || generationReserve < 0 || inputRatio <= 0.0) return 0
        return ((contextLimit * inputRatio).toInt() - generationReserve).coerceAtLeast(0)
    }

    fun generationReserve(
        contextLimit: Int,
        configuredGenerationTokens: Int,
        isGguf: Boolean,
        liteRtReserveRatio: Double = 0.35
    ): Int {
        if (contextLimit <= 0) return 0
        if (isGguf) {
            val ggufLimit = (contextLimit / 2).coerceAtLeast(128)
            return configuredGenerationTokens.coerceAtLeast(128).coerceAtMost(ggufLimit)
        }
        return (contextLimit * liteRtReserveRatio).toInt().coerceAtLeast(512)
    }

    /** Shares cold-start input room between current-turn evidence and transcript history. */
    fun coldTurnTokenBudget(
        inputLimit: Int,
        staticPromptTokens: Int,
        historySectionTokens: Int,
        minimumTurnTokens: Int
    ): Int {
        val remaining = (inputLimit - staticPromptTokens - historySectionTokens).coerceAtLeast(0)
        return maxOf(remaining / 2, minimumTurnTokens.coerceAtLeast(0)).coerceAtMost(remaining)
    }

    fun remainingTurnTokenBudget(inputLimit: Int, occupiedTokens: Int): Int =
        (inputLimit - occupiedTokens).coerceAtLeast(0)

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
