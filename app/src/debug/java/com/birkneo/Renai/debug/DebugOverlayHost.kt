package com.birkneo.Renai.debug

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.BugReport
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.DeleteSweep
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material3.Button
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.ScrollableTabRow
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Tab
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.roundToInt

/**
 * In-app debug HUD pill and full multi-tabbed console overlay (present ONLY in `debug` builds).
 * Hidden by default so normal application UX is completely unaffected until toggled on.
 */
@Composable
fun DebugOverlayHost(
    bridge: ActiveDebugRuntimeBridge,
    currentRoute: String
) {
    val status by bridge.bridgeStatus.collectAsState()
    val consoleExpanded by bridge.consoleExpanded.collectAsState()

    if (!status.hudVisible && !consoleExpanded) return

    val activeLocks by bridge.activeLocks.collectAsState()
    val waterfall by bridge.lastPromptWaterfall.collectAsState()

    Box(
        modifier = Modifier
            .fillMaxSize()
            .zIndex(999f)
    ) {
        if (status.hudVisible && !consoleExpanded) {
            var offsetX by remember { mutableFloatStateOf(24f) }
            var offsetY by remember { mutableFloatStateOf(160f) }

            Surface(
                shape = RoundedCornerShape(24.dp),
                color = MaterialTheme.colorScheme.inverseSurface.copy(alpha = 0.92f),
                contentColor = MaterialTheme.colorScheme.inverseOnSurface,
                shadowElevation = 8.dp,
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.45f)),
                modifier = Modifier
                    .offset { IntOffset(offsetX.roundToInt(), offsetY.roundToInt()) }
                    .pointerInput(Unit) {
                        detectDragGestures { change, dragAmount ->
                            change.consume()
                            offsetX += dragAmount.x
                            offsetY += dragAmount.y
                        }
                    }
                    .clickable { bridge.setConsoleExpanded(true) }
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Box(
                        modifier = Modifier
                            .size(8.dp)
                            .background(
                                color = when {
                                    status.lockViolationsCount > 0 -> Color(0xFFEF5350)
                                    activeLocks.isNotEmpty() -> Color(0xFFFFCA28)
                                    status.connectedClients > 0 -> Color(0xFF66BB6A)
                                    else -> MaterialTheme.colorScheme.primary
                                },
                                shape = CircleShape
                            )
                    )
                    Text(
                        text = buildString {
                            append("DBG")
                            waterfall?.let {
                                append(" · ${if (it.kvWarm) "KV:W" else "KV:C"} ${it.totalEstimatedInputTokens}/${it.maxTokens}")
                            }
                            if (activeLocks.isNotEmpty()) {
                                append(" · L:${activeLocks.size}")
                            }
                        },
                        style = MaterialTheme.typography.labelSmall,
                        fontFamily = FontFamily.Monospace,
                        fontWeight = FontWeight.Bold
                    )
                }
            }
        }

        if (consoleExpanded) {
            DebugConsoleModal(
                bridge = bridge,
                currentRoute = currentRoute,
                onDismiss = { bridge.setConsoleExpanded(false) }
            )
        }
    }
}

@Composable
private fun DebugConsoleModal(
    bridge: ActiveDebugRuntimeBridge,
    currentRoute: String,
    onDismiss: () -> Unit
) {
    var selectedTab by remember { mutableIntStateOf(0) }
    val tabs = listOf("Events", "Prompt & KV", "LTM & RAG", "Locks & Vitals", "DB & Storage", "Faults & ADB")

    Surface(
        color = MaterialTheme.colorScheme.surface.copy(alpha = 0.98f),
        modifier = Modifier
            .fillMaxSize()
            .statusBarsPadding()
    ) {
        Column(modifier = Modifier.fillMaxSize()) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Icon(Icons.Rounded.BugReport, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                    Column {
                        Text("Renai In-App Debug Console", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                        Text("Route: $currentRoute", style = MaterialTheme.typography.labelSmall, fontFamily = FontFamily.Monospace)
                    }
                }
                IconButton(onClick = onDismiss) {
                    Icon(Icons.Rounded.Close, contentDescription = "Close Debug Console")
                }
            }

            ScrollableTabRow(selectedTabIndex = selectedTab, edgePadding = 12.dp) {
                tabs.forEachIndexed { index, title ->
                    Tab(
                        selected = selectedTab == index,
                        onClick = { selectedTab = index },
                        text = { Text(title, maxLines = 1) }
                    )
                }
            }

            Box(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .padding(14.dp)
            ) {
                when (selectedTab) {
                    0 -> EventsTab(bridge)
                    1 -> PromptKvTab(bridge)
                    2 -> LtmRagTab(bridge)
                    3 -> LocksVitalsTab(bridge)
                    4 -> DbStorageTab(bridge)
                    5 -> FaultsBridgeTab(bridge)
                }
            }
        }
    }
}

@Composable
private fun EventsTab(bridge: ActiveDebugRuntimeBridge) {
    val events by bridge.events.collectAsState()
    var filterSubsystem by remember { mutableStateOf("ALL") }
    val timeFmt = remember { SimpleDateFormat("HH:mm:ss.SSS", Locale.US) }
    val subsystems = remember(events) {
        listOf("ALL") + events.map { it.subsystem }.distinct().sorted()
    }
    val filtered = remember(events, filterSubsystem) {
        events.asReversed().filter { filterSubsystem == "ALL" || it.subsystem == filterSubsystem }.take(250)
    }

    Column(modifier = Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Row(
                modifier = Modifier
                    .weight(1f)
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                subsystems.forEach { sub ->
                    val selected = sub == filterSubsystem
                    Surface(
                        shape = RoundedCornerShape(16.dp),
                        color = if (selected) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceVariant,
                        modifier = Modifier.clickable { filterSubsystem = sub }
                    ) {
                        Text(
                            text = sub,
                            style = MaterialTheme.typography.labelSmall,
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp)
                        )
                    }
                }
            }
            IconButton(onClick = { bridge.clearEvents() }) {
                Icon(Icons.Rounded.DeleteSweep, contentDescription = "Clear Events")
            }
        }

        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            items(filtered, key = { it.id }) { ev ->
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(modifier = Modifier.padding(10.dp)) {
                        Text(
                            text = "${timeFmt.format(Date(ev.timestampMs))} [${ev.level}] ${ev.subsystem}.${ev.name}",
                            style = MaterialTheme.typography.labelSmall,
                            fontFamily = FontFamily.Monospace,
                            color = if (ev.level == "ERROR") MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary
                        )
                        Text(
                            text = ev.message,
                            style = MaterialTheme.typography.bodySmall,
                            fontFamily = FontFamily.Monospace
                        )
                        if (ev.attributes.isNotEmpty()) {
                            Text(
                                text = ev.attributes.entries.joinToString(" | ") { "${it.key}=${it.value}" },
                                style = MaterialTheme.typography.labelSmall,
                                fontFamily = FontFamily.Monospace,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun PromptKvTab(bridge: ActiveDebugRuntimeBridge) {
    val waterfall by bridge.lastPromptWaterfall.collectAsState()
    val w = waterfall
    if (w == null) {
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            Text("No prompt turn recorded yet. Send a chat message or run an assessment.")
        }
        return
    }
    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Text("KV Status: ${if (w.kvWarm) "WARM" else "COLD"} (${w.kvResetReason})", fontWeight = FontWeight.Bold)
        Text("Engine: ${w.engineType} (${w.accelerator}) · RAG Pre-pass: ${w.ragDurationMs} ms", style = MaterialTheme.typography.bodySmall)
        Surface(
            shape = RoundedCornerShape(14.dp),
            color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.4f),
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                val rows = listOf(
                    "Max Context Window" to "${w.maxTokens}",
                    "Generation Reserve" to "${w.generationReserveTokens}",
                    "Input Context Limit" to "${w.inputContextLimitTokens}",
                    "Static System Prompt" to "${w.staticSystemTokens}",
                    "Continuity Digest" to "${w.digestTokens}",
                    "Seeded History (${w.seededHistoryCount} msgs)" to "${w.seededHistoryTokens}",
                    "LTM Facts (${w.ltmCount})" to "${w.ltmTokens}",
                    "Episodic Recall (${w.episodicCount})" to "${w.episodicTokens}",
                    "Workspace RAG (${w.workspaceChunkCount} chunks)" to "${w.workspaceTokens}",
                    "Attached Document" to "${w.attachedDocTokens}",
                    "Active User Turn" to "${w.userTurnTokens}",
                    "Warm KV Occupancy" to "${w.warmOccupancyTokens}",
                    "Total Estimated Input" to "${w.totalEstimatedInputTokens}"
                )
                rows.forEach { (k, v) ->
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                        Text(k, style = MaterialTheme.typography.bodySmall)
                        Text(v, style = MaterialTheme.typography.bodySmall, fontFamily = FontFamily.Monospace, fontWeight = FontWeight.Bold)
                    }
                }
            }
        }
        Text("Raw Prompt Preview", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary)
        Surface(
            shape = RoundedCornerShape(12.dp),
            color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.3f),
            modifier = Modifier.fillMaxWidth()
        ) {
            Text(
                text = w.rawPromptPreview,
                style = MaterialTheme.typography.bodySmall,
                fontFamily = FontFamily.Monospace,
                modifier = Modifier.padding(10.dp)
            )
        }
    }
}

@Composable
private fun LtmRagTab(bridge: ActiveDebugRuntimeBridge) {
    val breakdown by bridge.lastRagBreakdown.collectAsState()
    val scope = rememberCoroutineScope()
    var query by remember { mutableStateOf("") }
    var explained by remember { mutableStateOf<DebugRagBreakdown?>(null) }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedTextField(
                value = query,
                onValueChange = { query = it },
                label = { Text("Probe Workspace / Session RAG Query") },
                singleLine = true,
                modifier = Modifier.weight(1f)
            )
            Button(onClick = {
                scope.launch {
                    explained = withContext(Dispatchers.IO) {
                        val inspector = bridge.currentInspector() ?: return@withContext null
                        val chatState = inspector.getChatViewModelSnapshot()
                        val sid = chatState["currentSessionId"].orEmpty()
                        if (sid.isNotBlank()) inspector.explainLtmAndEpisodicRag(sid, query)
                        else inspector.explainWorkspaceRag(query)
                    }
                }
            }) {
                Icon(Icons.Rounded.PlayArrow, contentDescription = null)
            }
        }

        val active = explained ?: breakdown
        if (active == null) {
            Text("No RAG breakdown captured yet.", style = MaterialTheme.typography.bodySmall)
        } else {
            Text("${active.source} · ${active.retrievalMode} · ${active.durationMs}ms", fontWeight = FontWeight.Bold)
            Text("semanticVerified=${active.semanticVerified}, fts5=${active.fts5Available}", style = MaterialTheme.typography.labelSmall, fontFamily = FontFamily.Monospace)
            active.candidates.forEach { c ->
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = if (c.selected) MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.45f)
                    else MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.3f),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(modifier = Modifier.padding(10.dp)) {
                        Text(
                            text = "${if (c.selected) "[SELECTED]" else "[CANDIDATE]"} ${c.label}",
                            style = MaterialTheme.typography.bodySmall,
                            fontWeight = FontWeight.SemiBold
                        )
                        Text(
                            text = "dense=${c.denseCosine ?: "n/a"} | bm25=${"%.3f".format(c.lexicalBm25)} | fts=${c.ftsScore ?: "n/a"} | rrf=${"%.4f".format(c.rrfScore)} | mmr=${"%.4f".format(c.mmrScore)}",
                            style = MaterialTheme.typography.labelSmall,
                            fontFamily = FontFamily.Monospace
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun LocksVitalsTab(bridge: ActiveDebugRuntimeBridge) {
    val status by bridge.bridgeStatus.collectAsState()
    val activeLocks by bridge.activeLocks.collectAsState()
    val lockSpans by bridge.lockSpans.collectAsState()

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Text("Lock Violations: ${status.lockViolationsCount}", fontWeight = FontWeight.Bold,
            color = if (status.lockViolationsCount > 0) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary)
        Text("Currently Held Locks (${activeLocks.size})", style = MaterialTheme.typography.titleSmall)
        if (activeLocks.isEmpty()) {
            Text("None held", style = MaterialTheme.typography.bodySmall)
        } else {
            activeLocks.forEach { (lockName, owner) ->
                Text("• $lockName -> $owner", fontFamily = FontFamily.Monospace, style = MaterialTheme.typography.bodySmall)
            }
        }
        HorizontalDivider()
        Text("Recent Lock Spans", style = MaterialTheme.typography.titleSmall)
        lockSpans.asReversed().take(30).forEach { span ->
            Text(
                text = "${span.lockName} [${span.ownerTag}] ${span.durationMs ?: 0}ms (${span.threadName})${if (span.orderViolation) " !! VIOLATION" else ""}",
                fontFamily = FontFamily.Monospace,
                style = MaterialTheme.typography.labelSmall,
                color = if (span.orderViolation) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface
            )
        }
    }
}

@Composable
private fun DbStorageTab(bridge: ActiveDebugRuntimeBridge) {
    val scope = rememberCoroutineScope()
    var sql by remember { mutableStateOf("SELECT id, title, isIncognito, timestamp FROM chat_sessions ORDER BY timestamp DESC LIMIT 10") }
    var sqlOutput by remember { mutableStateOf("") }
    var auditOutput by remember { mutableStateOf("") }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        OutlinedTextField(
            value = sql,
            onValueChange = { sql = it },
            label = { Text("Read-only SQL (SELECT / PRAGMA)") },
            modifier = Modifier.fillMaxWidth()
        )
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(onClick = {
                scope.launch {
                    val res = withContext(Dispatchers.IO) {
                        bridge.currentInspector()?.executeReadOnlySql(sql)
                    }
                    sqlOutput = if (res == null) {
                        "Host inspector unavailable"
                    } else if (res.error != null) {
                        "ERROR: ${res.error}"
                    } else {
                        buildString {
                            appendLine(res.columns.joinToString(" | "))
                            appendLine("-".repeat(40))
                            res.rows.forEach { row -> appendLine(row.joinToString(" | ")) }
                            appendLine("(${res.rowCount} rows)")
                        }
                    }
                }
            }) {
                Text("Run Query")
            }
            OutlinedButton(onClick = {
                scope.launch {
                    val audit = withContext(Dispatchers.IO) {
                        bridge.currentInspector()?.auditMediaOrphans()
                    }
                    auditOutput = if (audit == null) "Unavailable" else {
                        "Referenced=${audit.referencedMediaCount}, Stored=${audit.storedMediaCount}, Orphans=${audit.orphanFiles.size}, Missing=${audit.missingFiles.size}, Bytes=${audit.totalBytes}\nOrphans: ${audit.orphanFiles.joinToString()}"
                    }
                }
            }) {
                Text("Audit Media Orphans")
            }
        }
        if (sqlOutput.isNotBlank()) {
            Surface(shape = RoundedCornerShape(12.dp), color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.35f), modifier = Modifier.fillMaxWidth()) {
                Text(sqlOutput, fontFamily = FontFamily.Monospace, style = MaterialTheme.typography.labelSmall, modifier = Modifier.padding(10.dp))
            }
        }
        if (auditOutput.isNotBlank()) {
            Surface(shape = RoundedCornerShape(12.dp), color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.35f), modifier = Modifier.fillMaxWidth()) {
                Text(auditOutput, fontFamily = FontFamily.Monospace, style = MaterialTheme.typography.labelSmall, modifier = Modifier.padding(10.dp))
            }
        }
    }
}

@Composable
private fun FaultsBridgeTab(bridge: ActiveDebugRuntimeBridge) {
    val status by bridge.bridgeStatus.collectAsState()
    val faults by DebugFaultHooks.config.collectAsState()
    val scope = rememberCoroutineScope()

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Surface(shape = RoundedCornerShape(14.dp), color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.4f), modifier = Modifier.fillMaxWidth()) {
            Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text("ADB Transport Socket", fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.primary)
                Text("UNIX Abstract: localabstract:${status.abstractSocketName ?: "unavailable"}", fontFamily = FontFamily.Monospace, style = MaterialTheme.typography.labelSmall)
                Text("TCP Loopback: 127.0.0.1:${status.tcpLoopbackPort ?: "unavailable"}", fontFamily = FontFamily.Monospace, style = MaterialTheme.typography.labelSmall)
                Text("Forward Cmd: adb forward tcp:19876 localabstract:${status.abstractSocketName ?: "renai_debug_v1"}", fontFamily = FontFamily.Monospace, style = MaterialTheme.typography.labelSmall)
                Text("Connected Clients: ${status.connectedClients}", fontFamily = FontFamily.Monospace, style = MaterialTheme.typography.labelSmall)
            }
        }

        FaultSwitchRow("Simulate FTS5 Unavailable (test FTS4 fallback)", faults.simulateFts5Unavailable) { v ->
            DebugFaultHooks.update { it.copy(simulateFts5Unavailable = v) }
        }
        FaultSwitchRow("Force Semantic Unverified (test Lexical BM25 fallback)", faults.forceSemanticUnverified) { v ->
            DebugFaultHooks.update { it.copy(forceSemanticUnverified = v) }
        }
        FaultSwitchRow("Force Cold KV Cache Reset on Every Turn", faults.forceColdKvReset) { v ->
            DebugFaultHooks.update { it.copy(forceColdKvReset = v) }
        }

        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(onClick = {
                scope.launch(Dispatchers.IO) {
                    bridge.currentInspector()?.triggerTrimMemory(android.content.ComponentCallbacks2.TRIM_MEMORY_RUNNING_CRITICAL)
                }
            }) {
                Text("Simulate Low Memory")
            }
            OutlinedButton(onClick = { DebugFaultHooks.reset() }) {
                Icon(Icons.Rounded.Refresh, contentDescription = null)
                Spacer(Modifier.width(6.dp))
                Text("Reset Faults")
            }
        }
    }
}

@Composable
private fun FaultSwitchRow(label: String, checked: Boolean, onCheckedChange: (Boolean) -> Unit) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Text(label, style = MaterialTheme.typography.bodySmall, modifier = Modifier.weight(1f).padding(end = 12.dp))
        Switch(checked = checked, onCheckedChange = onCheckedChange)
    }
}

@Composable
fun DebugDeveloperScreenCard(bridge: ActiveDebugRuntimeBridge) {
    val status by bridge.bridgeStatus.collectAsState()

    Surface(
        shape = RoundedCornerShape(28.dp),
        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.35f),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.3f)),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(modifier = Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Icon(Icons.Rounded.BugReport, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                Text("Renai Debug Bridge & Console", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.primary)
            }
            Text(
                text = "ADB Socket: localabstract:${status.abstractSocketName ?: "off"} | TCP 127.0.0.1:${status.tcpLoopbackPort ?: "off"} | Clients: ${status.connectedClients}",
                style = MaterialTheme.typography.labelSmall,
                fontFamily = FontFamily.Monospace
            )
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text("Show Floating In-App Debug HUD", style = MaterialTheme.typography.bodyMedium)
                Switch(checked = status.hudVisible, onCheckedChange = { bridge.setHudVisible(it) })
            }
            Button(
                onClick = { bridge.setConsoleExpanded(true) },
                modifier = Modifier.align(Alignment.End)
            ) {
                Text("Open Full Debug Console")
            }
        }
    }
}
