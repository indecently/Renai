package com.birkneo.Renai.debug

import androidx.compose.runtime.Composable
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * Acquires [this] mutex while reporting lock ownership and hierarchy order to [DebugRuntimeBridge].
 * Zero-overhead pass-through in release builds.
 */
suspend inline fun <T> Mutex.withDebugLock(
    lockName: String,
    ownerTag: String,
    block: () -> T
): T {
    val bridge = com.birkneo.Renai.di.GemmaContainer.getDebugBridgeOrNull()
    return withLock {
        bridge?.onLockAcquired(lockName, ownerTag)
        try {
            block()
        } finally {
            bridge?.onLockReleased(lockName, ownerTag)
        }
    }
}

/**
 * Host bindings supplied by [com.birkneo.Renai.MainActivity] / [com.birkneo.Renai.ui.chat.ChatViewModel]
 * so the debug runtime bridge can inspect live app state and trigger test actions across every subsystem.
 */
interface DebugHostInspector {
    fun getNavigationSnapshot(): Map<String, String>
    fun navigateToRoute(route: String, sessionId: String? = null): Boolean
    fun navigateBack(): Boolean
    fun captureScreenshotPngBase64(): String?
    fun triggerTrimMemory(level: Int)
    fun getChatViewModelSnapshot(): Map<String, String>
    fun listSessionsSummary(): List<Map<String, String>>
    fun selectOrCreateSession(sessionId: String?, incognito: Boolean, title: String?): String?
    fun sendChatMessage(text: String): Boolean
    fun stopChatGeneration(): Boolean
    fun getSessionMessages(sessionId: String, limit: Int = 50): List<Map<String, String>>
    fun branchSession(sessionId: String, messageId: String): String?
    fun triggerContextCompaction(sessionId: String): Boolean
    fun runLocalModelAssessment(): Boolean
    fun runStatelessPrompt(
        prompt: String,
        temperature: Double?,
        topK: Int?,
        topP: Double?,
        minP: Double?,
        repeatPenalty: Double?,
        maxOutputTokens: Int?
    ): Map<String, String>
    fun unloadModel(): Boolean
    fun getActiveLtmFacts(sessionId: String, includeInvalidated: Boolean = true): List<Map<String, String>>
    fun triggerLtmConsolidation(sessionId: String): Boolean
    fun explainLtmAndEpisodicRag(sessionId: String, query: String): DebugRagBreakdown?
    fun getWorkspaceSnapshot(): Map<String, String>
    fun listWorkspaceFiles(): List<Map<String, String>>
    fun explainWorkspaceRag(query: String): DebugRagBreakdown?
    fun runWorkspaceAgent(prompt: String): Boolean
    fun acceptAllWorkspaceDiffs(): Int
    fun discardAllWorkspaceDiffs(): Int
    fun getVoiceSnapshot(): Map<String, String>
    fun startVoiceCall(sessionId: String): Boolean
    fun endVoiceCall(): Boolean
    fun injectSyntheticAudio(wavPath: String, mode: String): Map<String, String>
    fun testTtsSynthesis(text: String): Map<String, String>
    fun getAssistantSnapshot(): Map<String, String>
    fun triggerAssistantOverlay(): Boolean
    fun submitAssistantTestPrompt(prompt: String, includeScreenContext: Boolean): Boolean
    fun testAssistantPrivacyRedaction(sampleText: String, sampleUrl: String): Map<String, String>
    fun getImageGenerationSnapshot(): Map<String, String>
    fun triggerTestImageGeneration(prompt: String, seed: Int?): Boolean
    fun getWebBrowsingSnapshot(): Map<String, String>
    fun probeWebPolicy(url: String): Map<String, String>
    fun clearWebCaches(): Boolean
    fun executeReadOnlySql(sql: String): DebugSqlResult
    fun listDatabaseTables(): List<String>
    fun auditMediaOrphans(): DebugMediaAuditResult
    fun getIncognitoRamSnapshot(): Map<String, String>
    fun getAllSettings(): Map<String, String>
    fun updateSetting(key: String, value: String): Boolean
    fun getLockStatus(): Map<String, String>
    fun setUnlockedForDebug(unlocked: Boolean): Boolean
    fun resetAppLockThrottle(): Boolean
}

/**
 * Contract between `src/main` and variant-specific implementations (`src/debug` vs `src/release`).
 */
interface DebugRuntimeBridge {
    val isEnabled: Boolean
    val bridgeStatus: StateFlow<DebugBridgeStatus>
    val events: StateFlow<List<DebugEvent>>
    val lockSpans: StateFlow<List<DebugLockSpan>>
    val activeLocks: StateFlow<Map<String, String>>
    val lastPromptWaterfall: StateFlow<DebugPromptWaterfall?>
    val lastRagBreakdown: StateFlow<DebugRagBreakdown?>

    fun emit(
        subsystem: String,
        name: String,
        message: String,
        level: String = "INFO",
        attributes: Map<String, String> = emptyMap()
    )

    fun recordPromptWaterfall(waterfall: DebugPromptWaterfall)
    fun recordRagBreakdown(breakdown: DebugRagBreakdown)
    fun onLockAcquired(lockName: String, ownerTag: String)
    fun onLockReleased(lockName: String, ownerTag: String)
    fun clearEvents()
    fun setHudVisible(visible: Boolean)
    fun attachHostInspector(inspector: DebugHostInspector)
    fun detachHostInspector(inspector: DebugHostInspector)
    fun shutdown()

    @Composable
    fun OverlayHost(currentRoute: String)

    @Composable
    fun DeveloperScreenSection()
}
