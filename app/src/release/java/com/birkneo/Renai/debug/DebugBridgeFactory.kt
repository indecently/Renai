package com.birkneo.Renai.debug

import android.content.Context
import androidx.compose.runtime.Composable
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Release variant factory returning a zero-overhead no-op implementation.
 * Ensures zero extra sockets, overlays, or runtime side effects in release builds.
 */
object DebugBridgeFactory {
    fun create(context: Context): DebugRuntimeBridge = NoOpDebugRuntimeBridge
}

private object NoOpDebugRuntimeBridge : DebugRuntimeBridge {
    private val emptyStatus = MutableStateFlow(DebugBridgeStatus(isDebugBuild = false)).asStateFlow()
    private val emptyEvents = MutableStateFlow<List<DebugEvent>>(emptyList()).asStateFlow()
    private val emptyLocks = MutableStateFlow<List<DebugLockSpan>>(emptyList()).asStateFlow()
    private val emptyActiveLocks = MutableStateFlow<Map<String, String>>(emptyMap()).asStateFlow()
    private val emptyWaterfall = MutableStateFlow<DebugPromptWaterfall?>(null).asStateFlow()
    private val emptyRag = MutableStateFlow<DebugRagBreakdown?>(null).asStateFlow()

    override val isEnabled: Boolean = false
    override val bridgeStatus: StateFlow<DebugBridgeStatus> = emptyStatus
    override val events: StateFlow<List<DebugEvent>> = emptyEvents
    override val lockSpans: StateFlow<List<DebugLockSpan>> = emptyLocks
    override val activeLocks: StateFlow<Map<String, String>> = emptyActiveLocks
    override val lastPromptWaterfall: StateFlow<DebugPromptWaterfall?> = emptyWaterfall
    override val lastRagBreakdown: StateFlow<DebugRagBreakdown?> = emptyRag

    override fun emit(
        subsystem: String,
        name: String,
        message: String,
        level: String,
        attributes: Map<String, String>
    ) = Unit

    override fun recordPromptWaterfall(waterfall: DebugPromptWaterfall) = Unit
    override fun recordRagBreakdown(breakdown: DebugRagBreakdown) = Unit
    override fun onLockAcquired(lockName: String, ownerTag: String) = Unit
    override fun onLockReleased(lockName: String, ownerTag: String) = Unit
    override fun clearEvents() = Unit
    override fun setHudVisible(visible: Boolean) = Unit
    override fun attachHostInspector(inspector: DebugHostInspector) = Unit
    override fun detachHostInspector(inspector: DebugHostInspector) = Unit
    override fun shutdown() = Unit

    @Composable
    override fun OverlayHost(currentRoute: String) = Unit

    @Composable
    override fun DeveloperScreenSection() = Unit
}
