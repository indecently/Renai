package com.birkneo.Renai.ai

/** Capacity-aware prompt allowance for the multi-step coding agent. */
data class AgentContextBudget(
    val promptMaxChars: Int,
    val promptMaxTokens: Int,
    val ragChunkCount: Int,
    val ragChunkMaxChars: Int,
    val toolObservationMaxChars: Int = 1_800,
    val ragParentSpanLines: Int = 55
) {
    companion object {
        private const val BASE_CONTEXT_TOKENS = 4_096
        private const val BASE_PROMPT_CHARS = 6_600
        private const val MAX_PROMPT_CHARS = 32_768

        fun forTokenCapacity(maxTokens: Int, generationReserveTokens: Int? = null): AgentContextBudget {
            val safeCapacity = maxTokens.coerceAtLeast(1)
            val extraCapacity = (safeCapacity - BASE_CONTEXT_TOKENS).coerceAtLeast(0)
            val generationReserve = generationReserveTokens
                ?: (safeCapacity * 0.35).toInt().coerceAtLeast(512)
            val inputLimit = (safeCapacity * 0.82).toInt()
            return AgentContextBudget(
                promptMaxChars = (BASE_PROMPT_CHARS.toLong() + extraCapacity.toLong() * 2)
                    .coerceAtMost(MAX_PROMPT_CHARS.toLong()).toInt(),
                promptMaxTokens = (inputLimit - generationReserve).coerceAtLeast(1),
                ragChunkCount = (2 + extraCapacity / 2_048).coerceAtMost(8),
                ragChunkMaxChars = (900 + extraCapacity / 8).coerceAtMost(2_600),
                ragParentSpanLines = (55 + extraCapacity / 256).coerceAtMost(180)
            )
        }
    }
}
