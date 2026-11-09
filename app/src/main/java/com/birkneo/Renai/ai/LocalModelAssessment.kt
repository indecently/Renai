package com.birkneo.Renai.ai

data class LocalModelCheck(
    val name: String,
    val prompt: String,
    val expected: String
)

data class LocalModelCheckResult(
    val name: String,
    val passed: Boolean,
    val responseTimeMs: Long,
    val output: String
)

sealed interface LocalModelAssessmentState {
    data object Idle : LocalModelAssessmentState
    data object Running : LocalModelAssessmentState
    data class Complete(val results: List<LocalModelCheckResult>) : LocalModelAssessmentState
    data class Failed(val message: String) : LocalModelAssessmentState
}

object LocalModelAssessment {
    val checks = listOf(
        LocalModelCheck("Arithmetic", "Calculate 7 × 8. Reply with only the number.", "56"),
        LocalModelCheck(
            "Exact JSON",
            "Reply with exactly this JSON object and no markdown: {\"ready\":true,\"count\":3}",
            "{\"ready\":true,\"count\":3}"
        ),
        LocalModelCheck(
            "Sorting",
            "Sort these words alphabetically. Output only comma-separated words: maple, cedar, birch",
            "birch, cedar, maple"
        )
    )

    fun matches(expected: String, actual: String): Boolean = normalize(expected) == normalize(actual)

    private fun normalize(value: String): String = value
        .replace("```json", "", ignoreCase = true)
        .replace("```", "")
        .filterNot(Char::isWhitespace)
        .trim()
        .lowercase()
}
