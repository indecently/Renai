package com.birkneo.Renai.debug

import android.content.Context
import androidx.compose.runtime.Composable
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import java.lang.ref.WeakReference

/**
 * Debug-only implementation of [DebugRuntimeBridge].
 * Starts the loopback + abstract UNIX ADB transport socket server and exposes the optional HUD.
 */
class ActiveDebugRuntimeBridge(context: Context) : DebugRuntimeBridge {
    private val appContext = context.applicationContext
    private val eventStore = DebugEventStore()

    private val _bridgeStatus = MutableStateFlow(DebugBridgeStatus(isDebugBuild = true))
    override val bridgeStatus: StateFlow<DebugBridgeStatus> = _bridgeStatus.asStateFlow()

    private val _consoleExpanded = MutableStateFlow(false)
    val consoleExpanded: StateFlow<Boolean> = _consoleExpanded.asStateFlow()

    override val isEnabled: Boolean = true
    override val events: StateFlow<List<DebugEvent>> = eventStore.events
    override val lockSpans: StateFlow<List<DebugLockSpan>> = eventStore.lockSpans
    override val activeLocks: StateFlow<Map<String, String>> = eventStore.activeLocks
    override val lastPromptWaterfall: StateFlow<DebugPromptWaterfall?> = eventStore.lastPromptWaterfall
    override val lastRagBreakdown: StateFlow<DebugRagBreakdown?> = eventStore.lastRagBreakdown

    @Volatile
    private var inspectorRef: WeakReference<DebugHostInspector>? = null

    val dispatcher = DebugCommandDispatcher(
        context = appContext,
        eventStore = eventStore,
        statusProvider = { _bridgeStatus.value },
        hudToggle = { visible -> setHudVisible(visible) }
    )

    private val rpcServer = DebugRpcServer(
        context = appContext,
        eventStore = eventStore,
        dispatcher = dispatcher,
        onStatusChanged = { tcpPort, abstractSocket, connectedClients, running ->
            _bridgeStatus.update {
                it.copy(
                    isDebugBuild = true,
                    isServerRunning = running,
                    tcpLoopbackPort = tcpPort,
                    abstractSocketName = abstractSocket,
                    connectedClients = connectedClients,
                    totalEventsRecorded = eventStore.totalEventsRecorded(),
                    lockViolationsCount = eventStore.lockViolations()
                )
            }
        }
    )

    init {
        rpcServer.start()
        eventStore.emit(
            subsystem = "bridge",
            name = "initialized",
            message = "Renai debug bridge started (ADB socket active)"
        )
    }

    fun currentInspector(): DebugHostInspector? = inspectorRef?.get()

    fun setConsoleExpanded(expanded: Boolean) {
        _consoleExpanded.value = expanded
    }

    override fun emit(
        subsystem: String,
        name: String,
        message: String,
        level: String,
        attributes: Map<String, String>
    ) {
        eventStore.emit(subsystem, name, message, level, attributes)
        _bridgeStatus.update {
            it.copy(
                totalEventsRecorded = eventStore.totalEventsRecorded(),
                lockViolationsCount = eventStore.lockViolations()
            )
        }
    }

    override fun recordPromptWaterfall(waterfall: DebugPromptWaterfall) {
        eventStore.recordPromptWaterfall(waterfall)
    }

    override fun recordRagBreakdown(breakdown: DebugRagBreakdown) {
        eventStore.recordRagBreakdown(breakdown)
    }

    override fun onLockAcquired(lockName: String, ownerTag: String) {
        eventStore.onLockAcquired(lockName, ownerTag)
    }

    override fun onLockReleased(lockName: String, ownerTag: String) {
        eventStore.onLockReleased(lockName, ownerTag)
        _bridgeStatus.update { it.copy(lockViolationsCount = eventStore.lockViolations()) }
    }

    override fun clearEvents() {
        eventStore.clearEvents()
    }

    override fun setHudVisible(visible: Boolean) {
        _bridgeStatus.update { it.copy(hudVisible = visible) }
    }

    override fun attachHostInspector(inspector: DebugHostInspector) {
        inspectorRef = WeakReference(inspector)
        dispatcher.attachInspector(inspector)
        eventStore.emit("bridge", "inspector_attached", "MainActivity/ChatViewModel debug inspector attached")
    }

    override fun detachHostInspector(inspector: DebugHostInspector) {
        if (inspectorRef?.get() === inspector) {
            inspectorRef = null
        }
        dispatcher.detachInspector(inspector)
    }

    override fun shutdown() {
        rpcServer.stop()
    }

    @Composable
    override fun OverlayHost(currentRoute: String) {
        DebugOverlayHost(bridge = this, currentRoute = currentRoute)
    }

    @Composable
    override fun DeveloperScreenSection() {
        DebugDeveloperScreenCard(bridge = this)
    }
}
