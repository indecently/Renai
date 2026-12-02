package com.birkneo.Renai.debug

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import java.util.concurrent.ConcurrentLinkedQueue

/**
 * Holds optional deterministic test/fault overrides for debug builds.
 * In release builds, all properties stay at their neutral defaults and are never mutated.
 */
object DebugFaultHooks {
    private val _config = MutableStateFlow(DebugFaultConfig())
    val config: StateFlow<DebugFaultConfig> = _config

    private val scriptedAgentQueue = ConcurrentLinkedQueue<String>()

    fun current(): DebugFaultConfig = _config.value

    fun update(transform: (DebugFaultConfig) -> DebugFaultConfig) {
        val next = transform(_config.value)
        _config.value = next
        if (next.scriptedAgentResponses.isNotEmpty()) {
            scriptedAgentQueue.clear()
            scriptedAgentQueue.addAll(next.scriptedAgentResponses)
        }
    }

    fun reset() {
        scriptedAgentQueue.clear()
        _config.value = DebugFaultConfig()
    }

    fun pollScriptedAgentResponse(): String? = scriptedAgentQueue.poll()

    fun shouldForceFts5Unavailable(): Boolean = _config.value.simulateFts5Unavailable

    fun shouldForceSemanticUnverified(): Boolean = _config.value.forceSemanticUnverified

    fun shouldForceColdKvReset(): Boolean = _config.value.forceColdKvReset

    fun appLockGracePeriodOverrideMs(): Long? = _config.value.appLockGracePeriodOverrideMs

    fun appLockThrottleOverrideMs(): Long? = _config.value.appLockThrottleOverrideMs

    fun syntheticWavPath(): String? = _config.value.syntheticWavPath
}
