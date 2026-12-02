package com.birkneo.Renai.debug

import kotlinx.serialization.Serializable

/**
 * Structured telemetry event emitted by any Renai subsystem.
 * Kept lightweight so non-blocking `tryEmit()` calls never stall inference or audio threads.
 */
@Serializable
data class DebugEvent(
    val id: Long,
    val timestampMs: Long,
    val subsystem: String,
    val level: String = "INFO",
    val name: String,
    val message: String,
    val attributes: Map<String, String> = emptyMap()
)

@Serializable
data class DebugLockSpan(
    val lockName: String,
    val ownerTag: String,
    val threadName: String,
    val acquiredAtMs: Long,
    val releasedAtMs: Long? = null,
    val durationMs: Long? = null,
    val orderViolation: Boolean = false,
    val violationDetail: String? = null
)

@Serializable
data class DebugPromptWaterfall(
    val sessionId: String,
    val timestampMs: Long,
    val engineType: String,
    val accelerator: String,
    val kvWarm: Boolean,
    val kvResetReason: String,
    val maxTokens: Int,
    val generationReserveTokens: Int,
    val inputContextLimitTokens: Int,
    val staticSystemTokens: Int,
    val digestTokens: Int,
    val seededHistoryTokens: Int,
    val seededHistoryCount: Int,
    val ltmTokens: Int,
    val ltmCount: Int,
    val episodicTokens: Int,
    val episodicCount: Int,
    val workspaceTokens: Int,
    val workspaceChunkCount: Int,
    val attachedDocTokens: Int,
    val userTurnTokens: Int,
    val totalEstimatedInputTokens: Int,
    val warmOccupancyTokens: Int,
    val ragDurationMs: Long,
    val rawPromptPreview: String
)

@Serializable
data class DebugRagCandidateScore(
    val id: String,
    val label: String,
    val denseCosine: Float? = null,
    val lexicalBm25: Float = 0f,
    val ftsScore: Float? = null,
    val rrfScore: Float = 0f,
    val mmrScore: Float = 0f,
    val selected: Boolean = false,
    val rejectionReason: String? = null
)

@Serializable
data class DebugRagBreakdown(
    val source: String,
    val query: String,
    val timestampMs: Long,
    val retrievalMode: String,
    val semanticVerified: Boolean,
    val fts5Available: Boolean,
    val durationMs: Long,
    val candidates: List<DebugRagCandidateScore> = emptyList()
)

@Serializable
data class DebugFaultConfig(
    val simulateFts5Unavailable: Boolean = false,
    val forceSemanticUnverified: Boolean = false,
    val forceColdKvReset: Boolean = false,
    val appLockGracePeriodOverrideMs: Long? = null,
    val appLockThrottleOverrideMs: Long? = null,
    val mockWebSearchJson: String? = null,
    val mockWebPageHtml: String? = null,
    val scriptedAgentResponses: List<String> = emptyList(),
    val syntheticWavPath: String? = null
)

@Serializable
data class DebugBridgeStatus(
    val isDebugBuild: Boolean = false,
    val isServerRunning: Boolean = false,
    val tcpLoopbackPort: Int? = null,
    val abstractSocketName: String? = null,
    val connectedClients: Int = 0,
    val hudVisible: Boolean = false,
    val totalEventsRecorded: Long = 0L,
    val lockViolationsCount: Int = 0
)

@Serializable
data class DebugSqlResult(
    val columns: List<String> = emptyList(),
    val rows: List<List<String>> = emptyList(),
    val rowCount: Int = 0,
    val error: String? = null
)

@Serializable
data class DebugMediaAuditResult(
    val referencedMediaCount: Int = 0,
    val storedMediaCount: Int = 0,
    val orphanFiles: List<String> = emptyList(),
    val missingFiles: List<String> = emptyList(),
    val totalBytes: Long = 0L
)
