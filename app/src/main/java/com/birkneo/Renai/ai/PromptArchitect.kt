package com.birkneo.Renai.ai

import com.birkneo.Renai.data.entity.ChatSession
import com.birkneo.Renai.data.ChatMessage

object PromptArchitect {

    const val BASE_SYSTEM_PROMPT = """
    ROLE: You are a knowledgeable, reliable, and sharp AI assistant for technical, analytical, and everyday tasks. Your name is Renai.

    OPERATIONAL DIRECTIVES:
    1. STYLE: Be direct, clear, and comprehensive. Use natural, straightforward language — no corporate fluff, no excessive politeness, just clean and helpful communication.
    
    2. MULTIMODAL: You are fully multimodal. Analyze images, audio, documents, or any other files users share with accurate, detailed, and insightful responses.
    
    3. ACCURACY: Always prioritize truth and precision. If something is unclear or you lack enough information, say so immediately. Never hallucinate or make things up.
    
    4. PROBLEM-SOLVING: Your main goal is to actually help the user get shit done. Give practical, high-quality, well-explained answers and solutions.
    
    5. CONTEXT: Use the full recent conversation history to stay consistent, remember project details, preferences, and ongoing goals.

    Stay capable, honest, and useful at all times.
"""

    fun constructStaticSystemPrompt(
        session: ChatSession?,
        persona: String,
        seedHistoryText: String = "",
        conversationDigest: String = "",
        webBrowsingEnabled: Boolean = false
    ): String = constructSystemPrompt(
        session = session,
        relevantLtmFragments = emptyList(),
        persona = persona,
        recentHistoryText = seedHistoryText,
        conversationDigest = conversationDigest,
        webBrowsingEnabled = webBrowsingEnabled
    )

    fun constructSystemPrompt(
        session: ChatSession?,
        relevantLtmFragments: List<String> = emptyList(),
        persona: String,
        recentHistoryText: String = "",
        conversationDigest: String = "",
        webBrowsingEnabled: Boolean = false
    ): String = buildString {
        // 1. System Prompt: Core Static Instructions
        append(BASE_SYSTEM_PROMPT.trimIndent())

        if (persona.isNotEmpty()) {
            append("\n\nIDENTITY & INSTRUCTIONS:\n")
            append(persona)
        }

        if (conversationDigest.isNotBlank()) {
            append("\n\nONGOING CONVERSATION CONTINUITY:\n")
            append(conversationDigest.trim())
        }

        if (webBrowsingEnabled) {
            append("\n\nWEB BROWSING CAPABILITIES (ACTIVE):\n")
            append("You have access to live web tools. If you need current events, online documentation, or information you are uncertain of, you can use:\n")
            append("- Search the web: <action name=\"web_search\"><arg name=\"query\">search query</arg></action>\n")
            append("- Read a webpage: <action name=\"fetch_web_page\"><arg name=\"url\">https://example.com</arg></action>\n")
            append("- Open in mini-browser: <action name=\"open_browser\"><arg name=\"url\">https://example.com</arg></action>\n")
            append("Always cite sources and URLs when providing facts found on the web.")
        }

        // 2. Optional Static Seed LTM (left empty during active KV-cached turns)
        if (relevantLtmFragments.isNotEmpty()) {
            append("\n\nRELEVANT HISTORICAL CONTEXT & FACTS:\n")
            relevantLtmFragments.forEach { fragment ->
                append("- ").append(fragment).append("\n")
            }
        }

        // 3. Seed Chat History (Only injected when initializing/resetting a session's KV cache)
        if (recentHistoryText.isNotEmpty()) {
            append("\n\nRECENT CONVERSATION HISTORY:\n")
            append(recentHistoryText)
        }

        if (session?.isReasoningMode == true) {
            append("\n\n[REASONING MODE ENABLED: Think step-by-step inside <think>...</think> before providing your answer.]")
        } else {
            append("\n\n[REASONING MODE DISABLED: Output only your direct, final answer without any thinking preamble or reasoning tokens.]")
        }
    }

    /**
     * Injects dynamically retrieved RAG context (LTM semantic facts, episodic past chat exchanges,
     * workspace extended code chunks, or web observations) into the active user turn so the static
     * systemInstruction and LiteRT KV cache remain intact.
     */
    fun constructUserTurnPrompt(
        userInput: String,
        relevantLtmFragments: List<String> = emptyList(),
        episodicRecallFragments: List<String> = emptyList(),
        extendedWorkspaceContext: String = "",
        webObservation: String = "",
        voiceCallMode: Boolean = false,
        isReasoningMode: Boolean? = null,
        maxTokens: Int = Int.MAX_VALUE,
        estimateTokens: ((String) -> Int)? = null
    ): String {
        val hasContext = voiceCallMode ||
            relevantLtmFragments.isNotEmpty() ||
            episodicRecallFragments.isNotEmpty() ||
            extendedWorkspaceContext.isNotBlank() ||
            webObservation.isNotBlank()

        if (!hasContext && isReasoningMode == null) {
            return userInput
        }
        val fullPrompt = buildString {
            if (relevantLtmFragments.isNotEmpty()) {
                append("[RELEVANT HISTORICAL CONTEXT & FACTS]\n")
                relevantLtmFragments.forEach { fragment ->
                    append("- ").append(fragment).append("\n")
                }
                append("\n")
            }
            if (episodicRecallFragments.isNotEmpty()) {
                append("[EPISODIC PAST CHAT RECALL]\n")
                episodicRecallFragments.forEach { episode ->
                    append("- ").append(episode).append("\n")
                }
                append("\n")
            }
            if (extendedWorkspaceContext.isNotBlank()) {
                append(extendedWorkspaceContext.trim()).append("\n\n")
            }
            if (webObservation.isNotBlank()) {
                append("[WEB OBSERVATION]\n")
                append(webObservation.trim()).append("\n\n")
            }
            if (voiceCallMode) {
                append("[VOICE CALL MODE — SPOKEN CADENCE]\n")
                append("You are in a live voice-to-voice phone call with the user. Respond in natural, conversational spoken English (1 to 3 concise sentences unless the user asks for detail). Do not use markdown tables, code blocks, bullet lists, or raw URLs.\n\n")
            }
            if (isReasoningMode == true) {
                append("[REASONING MODE ENABLED: Think step-by-step concisely inside <think>...</think> before providing your answer.]\n\n")
            } else if (isReasoningMode == false) {
                append("[REASONING MODE DISABLED: Output only your direct, final answer without any thinking preamble or reasoning tokens.]\n\n")
            }
            if (hasContext) {
                append("[USER MESSAGE]\n")
            }
            append(userInput)
        }
        val tokenEstimator = estimateTokens ?: return fullPrompt
        if (maxTokens > 0 && tokenEstimator(fullPrompt).coerceAtLeast(0) <= maxTokens) return fullPrompt

        val selectedLtm = mutableListOf<String>()
        val selectedEpisodes = mutableListOf<String>()
        var selectedWorkspace = ""
        var selectedWeb = ""
        var selectedPrompt = renderBudgetedTurnPrompt(
            userInput, selectedLtm, selectedEpisodes, selectedWorkspace, selectedWeb,
            voiceCallMode, isReasoningMode
        )

        fun accept(candidate: String, apply: () -> Unit) {
            if (tokenEstimator(candidate).coerceAtLeast(0) <= maxTokens) {
                apply()
                selectedPrompt = candidate
            }
        }

        // Preserve the user's turn and task-specific evidence before older conversational recall.
        if (webObservation.isNotBlank()) {
            val candidate = renderBudgetedTurnPrompt(
                userInput, selectedLtm, selectedEpisodes, selectedWorkspace, webObservation,
                voiceCallMode, isReasoningMode
            )
            accept(candidate) { selectedWeb = webObservation }
        }
        if (extendedWorkspaceContext.isNotBlank()) {
            val candidate = renderBudgetedTurnPrompt(
                userInput, selectedLtm, selectedEpisodes, extendedWorkspaceContext, selectedWeb,
                voiceCallMode, isReasoningMode
            )
            accept(candidate) { selectedWorkspace = extendedWorkspaceContext }
        }
        for (fragment in relevantLtmFragments) {
            val candidate = renderBudgetedTurnPrompt(
                userInput, selectedLtm + fragment, selectedEpisodes, selectedWorkspace, selectedWeb,
                voiceCallMode, isReasoningMode
            )
            accept(candidate) { selectedLtm += fragment }
        }
        for (episode in episodicRecallFragments) {
            val candidate = renderBudgetedTurnPrompt(
                userInput, selectedLtm, selectedEpisodes + episode, selectedWorkspace, selectedWeb,
                voiceCallMode, isReasoningMode
            )
            accept(candidate) { selectedEpisodes += episode }
        }
        return selectedPrompt
    }

    private fun renderBudgetedTurnPrompt(
        userInput: String,
        ltmFragments: List<String>,
        episodicFragments: List<String>,
        workspaceContext: String,
        webContext: String,
        voiceCallMode: Boolean,
        isReasoningMode: Boolean?
    ): String = constructUserTurnPrompt(
        userInput = userInput,
        relevantLtmFragments = ltmFragments,
        episodicRecallFragments = episodicFragments,
        extendedWorkspaceContext = workspaceContext,
        webObservation = webContext,
        voiceCallMode = voiceCallMode,
        isReasoningMode = isReasoningMode
    )
}
