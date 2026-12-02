package com.birkneo.Renai.debug

import android.app.ActivityManager
import android.content.ComponentCallbacks2
import android.content.Context
import android.os.Build
import android.os.Debug
import com.birkneo.Renai.data.database.ChatDatabase
import com.birkneo.Renai.di.GemmaContainer
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.encodeToJsonElement
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put
import java.lang.ref.WeakReference

/**
 * Dispatches JSON-RPC 2.0 requests from both the in-app Debug Console and the ADB-forwarded
 * dev-side companion workbench / CLI across every Renai subsystem.
 */
class DebugCommandDispatcher(
    private val context: Context,
    private val eventStore: DebugEventStore,
    private val statusProvider: () -> DebugBridgeStatus,
    private val hudToggle: (Boolean) -> Unit
) {
    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
        prettyPrint = false
    }

    @Volatile
    private var hostInspectorRef: WeakReference<DebugHostInspector>? = null

    fun attachInspector(inspector: DebugHostInspector) {
        hostInspectorRef = WeakReference(inspector)
    }

    fun detachInspector(inspector: DebugHostInspector) {
        if (hostInspectorRef?.get() === inspector) {
            hostInspectorRef = null
        }
    }

    private fun requireInspector(): DebugHostInspector {
        return hostInspectorRef?.get()
            ?: throw IllegalStateException("MainActivity / ChatViewModel inspector is not currently attached")
    }

    fun dispatch(method: String, params: JsonObject?): JsonElement {
        return when (method) {
            "system.ping" -> buildJsonObject {
                put("pong", true)
                put("timestampMs", System.currentTimeMillis())
                put("packageName", context.packageName)
            }

            "system.snapshot" -> buildSystemSnapshot()

            "bridge.hud" -> {
                val visible = params?.get("visible")?.jsonPrimitive?.booleanOrNull ?: true
                hudToggle(visible)
                json.encodeToJsonElement(statusProvider())
            }

            "events.list" -> {
                val subsystem = params?.get("subsystem")?.jsonPrimitive?.content
                val level = params?.get("level")?.jsonPrimitive?.content
                val sinceId = params?.get("sinceId")?.jsonPrimitive?.longOrNull ?: 0L
                val limit = (params?.get("limit")?.jsonPrimitive?.intOrNull ?: 250).coerceIn(1, 2000)
                val filtered = eventStore.events.value
                    .asSequence()
                    .filter { it.id > sinceId }
                    .filter { subsystem.isNullOrBlank() || it.subsystem.equals(subsystem, ignoreCase = true) }
                    .filter { level.isNullOrBlank() || it.level.equals(level, ignoreCase = true) }
                    .toList()
                    .takeLast(limit)
                json.encodeToJsonElement(filtered)
            }

            "events.clear" -> {
                eventStore.clearEvents()
                buildJsonObject { put("cleared", true) }
            }

            "locks.status" -> buildJsonObject {
                put("active", json.encodeToJsonElement(eventStore.activeLocks.value))
                put("violationsCount", eventStore.lockViolations())
                put("recentSpans", json.encodeToJsonElement(eventStore.lockSpans.value.takeLast(100)))
            }

            "faults.get" -> json.encodeToJsonElement(DebugFaultHooks.current())

            "faults.set" -> {
                val p = params ?: JsonObject(emptyMap())
                DebugFaultHooks.update { current ->
                    current.copy(
                        simulateFts5Unavailable = p["simulateFts5Unavailable"]?.jsonPrimitive?.booleanOrNull
                            ?: current.simulateFts5Unavailable,
                        forceSemanticUnverified = p["forceSemanticUnverified"]?.jsonPrimitive?.booleanOrNull
                            ?: current.forceSemanticUnverified,
                        forceColdKvReset = p["forceColdKvReset"]?.jsonPrimitive?.booleanOrNull
                            ?: current.forceColdKvReset,
                        appLockGracePeriodOverrideMs = if (p.containsKey("appLockGracePeriodOverrideMs")) {
                            p["appLockGracePeriodOverrideMs"]?.jsonPrimitive?.longOrNull
                        } else {
                            current.appLockGracePeriodOverrideMs
                        },
                        appLockThrottleOverrideMs = if (p.containsKey("appLockThrottleOverrideMs")) {
                            p["appLockThrottleOverrideMs"]?.jsonPrimitive?.longOrNull
                        } else {
                            current.appLockThrottleOverrideMs
                        },
                        mockWebSearchJson = if (p.containsKey("mockWebSearchJson")) {
                            (p["mockWebSearchJson"] as? JsonPrimitive)?.takeUnless { it is JsonNull }?.content
                        } else {
                            current.mockWebSearchJson
                        },
                        mockWebPageHtml = if (p.containsKey("mockWebPageHtml")) {
                            (p["mockWebPageHtml"] as? JsonPrimitive)?.takeUnless { it is JsonNull }?.content
                        } else {
                            current.mockWebPageHtml
                        },
                        scriptedAgentResponses = if (p.containsKey("scriptedAgentResponses")) {
                            p["scriptedAgentResponses"]?.jsonArray?.map { it.jsonPrimitive.content } ?: emptyList()
                        } else {
                            current.scriptedAgentResponses
                        },
                        syntheticWavPath = if (p.containsKey("syntheticWavPath")) {
                            (p["syntheticWavPath"] as? JsonPrimitive)?.takeUnless { it is JsonNull }?.content
                        } else {
                            current.syntheticWavPath
                        }
                    )
                }
                eventStore.emit("faults", "updated", "DebugFaultConfig updated via RPC")
                json.encodeToJsonElement(DebugFaultHooks.current())
            }

            "faults.reset" -> {
                DebugFaultHooks.reset()
                eventStore.emit("faults", "reset", "DebugFaultConfig reset to defaults")
                json.encodeToJsonElement(DebugFaultHooks.current())
            }

            "nav.state" -> mapToJson(requireInspector().getNavigationSnapshot())
            "nav.navigate" -> {
                val route = params?.get("route")?.jsonPrimitive?.content
                    ?: throw IllegalArgumentException("Missing 'route'")
                val sessionId = params["sessionId"]?.jsonPrimitive?.content
                val ok = requireInspector().navigateToRoute(route, sessionId)
                buildJsonObject { put("navigated", ok); put("route", route) }
            }
            "nav.back" -> buildJsonObject { put("popped", requireInspector().navigateBack()) }

            "ui.screenshot" -> buildJsonObject {
                val pngBase64 = requireInspector().captureScreenshotPngBase64()
                put("available", pngBase64 != null)
                if (pngBase64 != null) put("pngBase64", pngBase64)
            }

            "lifecycle.trim_memory" -> {
                val level = params?.get("level")?.jsonPrimitive?.intOrNull
                    ?: ComponentCallbacks2.TRIM_MEMORY_RUNNING_CRITICAL
                requireInspector().triggerTrimMemory(level)
                buildJsonObject { put("triggered", true); put("level", level) }
            }

            "engine.status" -> buildEngineSnapshot()
            "engine.assessment" -> buildJsonObject {
                put("started", requireInspector().runLocalModelAssessment())
            }
            "engine.stateless_prompt" -> {
                val prompt = params?.get("prompt")?.jsonPrimitive?.content
                    ?: throw IllegalArgumentException("Missing 'prompt'")
                val result = requireInspector().runStatelessPrompt(
                    prompt = prompt,
                    temperature = params["temperature"]?.jsonPrimitive?.doubleOrNull,
                    topK = params["topK"]?.jsonPrimitive?.intOrNull,
                    topP = params["topP"]?.jsonPrimitive?.doubleOrNull,
                    minP = params["minP"]?.jsonPrimitive?.doubleOrNull,
                    repeatPenalty = params["repeatPenalty"]?.jsonPrimitive?.doubleOrNull,
                    maxOutputTokens = params["maxOutputTokens"]?.jsonPrimitive?.intOrNull
                )
                mapToJson(result)
            }
            "engine.unload" -> buildJsonObject { put("unloaded", requireInspector().unloadModel()) }

            "prompt.last_waterfall" -> {
                eventStore.lastPromptWaterfall.value?.let { json.encodeToJsonElement(it) } ?: JsonNull
            }
            "prompt.trigger_compaction" -> {
                val sessionId = params?.get("sessionId")?.jsonPrimitive?.content
                    ?: throw IllegalArgumentException("Missing 'sessionId'")
                buildJsonObject { put("triggered", requireInspector().triggerContextCompaction(sessionId)) }
            }

            "chat.state" -> mapToJson(requireInspector().getChatViewModelSnapshot())
            "chat.sessions" -> listOfMapsToJson(requireInspector().listSessionsSummary())
            "chat.session_open" -> {
                val sid = requireInspector().selectOrCreateSession(
                    sessionId = params?.get("sessionId")?.jsonPrimitive?.content,
                    incognito = params?.get("incognito")?.jsonPrimitive?.booleanOrNull ?: false,
                    title = params?.get("title")?.jsonPrimitive?.content
                )
                buildJsonObject { put("sessionId", sid ?: "") }
            }
            "chat.send" -> {
                val text = params?.get("text")?.jsonPrimitive?.content
                    ?: throw IllegalArgumentException("Missing 'text'")
                buildJsonObject { put("sent", requireInspector().sendChatMessage(text)) }
            }
            "chat.stop" -> buildJsonObject { put("stopped", requireInspector().stopChatGeneration()) }
            "chat.messages" -> {
                val sessionId = params?.get("sessionId")?.jsonPrimitive?.content
                    ?: throw IllegalArgumentException("Missing 'sessionId'")
                val limit = (params["limit"]?.jsonPrimitive?.intOrNull ?: 50).coerceIn(1, 500)
                listOfMapsToJson(requireInspector().getSessionMessages(sessionId, limit))
            }
            "chat.branch" -> {
                val sessionId = params?.get("sessionId")?.jsonPrimitive?.content
                    ?: throw IllegalArgumentException("Missing 'sessionId'")
                val messageId = params["messageId"]?.jsonPrimitive?.content
                    ?: throw IllegalArgumentException("Missing 'messageId'")
                val branchedId = requireInspector().branchSession(sessionId, messageId)
                buildJsonObject { put("branchedSessionId", branchedId ?: "") }
            }

            "ltm.facts" -> {
                val sessionId = params?.get("sessionId")?.jsonPrimitive?.content
                    ?: throw IllegalArgumentException("Missing 'sessionId'")
                val includeInvalidated = params["includeInvalidated"]?.jsonPrimitive?.booleanOrNull ?: true
                listOfMapsToJson(requireInspector().getActiveLtmFacts(sessionId, includeInvalidated))
            }
            "ltm.consolidate" -> {
                val sessionId = params?.get("sessionId")?.jsonPrimitive?.content
                    ?: throw IllegalArgumentException("Missing 'sessionId'")
                buildJsonObject { put("triggered", requireInspector().triggerLtmConsolidation(sessionId)) }
            }
            "rag.last_breakdown" -> {
                eventStore.lastRagBreakdown.value?.let { json.encodeToJsonElement(it) } ?: JsonNull
            }
            "rag.explain" -> {
                val sessionId = params?.get("sessionId")?.jsonPrimitive?.content
                    ?: throw IllegalArgumentException("Missing 'sessionId'")
                val query = params["query"]?.jsonPrimitive?.content
                    ?: throw IllegalArgumentException("Missing 'query'")
                requireInspector().explainLtmAndEpisodicRag(sessionId, query)
                    ?.let { json.encodeToJsonElement(it) } ?: JsonNull
            }

            "workspace.snapshot" -> mapToJson(requireInspector().getWorkspaceSnapshot())
            "workspace.files" -> listOfMapsToJson(requireInspector().listWorkspaceFiles())
            "workspace.rag_explain" -> {
                val query = params?.get("query")?.jsonPrimitive?.content
                    ?: throw IllegalArgumentException("Missing 'query'")
                requireInspector().explainWorkspaceRag(query)?.let { json.encodeToJsonElement(it) } ?: JsonNull
            }
            "workspace.run_agent" -> {
                val prompt = params?.get("prompt")?.jsonPrimitive?.content
                    ?: throw IllegalArgumentException("Missing 'prompt'")
                buildJsonObject { put("started", requireInspector().runWorkspaceAgent(prompt)) }
            }
            "workspace.accept_all" -> buildJsonObject { put("acceptedCount", requireInspector().acceptAllWorkspaceDiffs()) }
            "workspace.discard_all" -> buildJsonObject { put("discardedCount", requireInspector().discardAllWorkspaceDiffs()) }

            "voice.status" -> mapToJson(requireInspector().getVoiceSnapshot())
            "voice.start_call" -> {
                val sessionId = params?.get("sessionId")?.jsonPrimitive?.content
                    ?: throw IllegalArgumentException("Missing 'sessionId'")
                buildJsonObject { put("started", requireInspector().startVoiceCall(sessionId)) }
            }
            "voice.end_call" -> buildJsonObject { put("ended", requireInspector().endVoiceCall()) }
            "voice.inject_wav" -> {
                val wavPath = params?.get("wavPath")?.jsonPrimitive?.content
                    ?: throw IllegalArgumentException("Missing 'wavPath'")
                val mode = params["mode"]?.jsonPrimitive?.content ?: "transcriber"
                mapToJson(requireInspector().injectSyntheticAudio(wavPath, mode))
            }
            "tts.test_synthesize" -> {
                val text = params?.get("text")?.jsonPrimitive?.content
                    ?: throw IllegalArgumentException("Missing 'text'")
                mapToJson(requireInspector().testTtsSynthesis(text))
            }

            "assistant.status" -> mapToJson(requireInspector().getAssistantSnapshot())
            "assistant.trigger_overlay" -> buildJsonObject { put("triggered", requireInspector().triggerAssistantOverlay()) }
            "assistant.submit_prompt" -> {
                val prompt = params?.get("prompt")?.jsonPrimitive?.content
                    ?: throw IllegalArgumentException("Missing 'prompt'")
                val includeScreen = params["includeScreenContext"]?.jsonPrimitive?.booleanOrNull ?: false
                buildJsonObject {
                    put("submitted", requireInspector().submitAssistantTestPrompt(prompt, includeScreen))
                }
            }
            "assistant.test_privacy" -> {
                val sampleText = params?.get("sampleText")?.jsonPrimitive?.content ?: ""
                val sampleUrl = params?.get("sampleUrl")?.jsonPrimitive?.content ?: ""
                mapToJson(requireInspector().testAssistantPrivacyRedaction(sampleText, sampleUrl))
            }

            "image_gen.status" -> mapToJson(requireInspector().getImageGenerationSnapshot())
            "image_gen.generate" -> {
                val prompt = params?.get("prompt")?.jsonPrimitive?.content
                    ?: throw IllegalArgumentException("Missing 'prompt'")
                val seed = params["seed"]?.jsonPrimitive?.intOrNull
                buildJsonObject { put("started", requireInspector().triggerTestImageGeneration(prompt, seed)) }
            }

            "web.status" -> mapToJson(requireInspector().getWebBrowsingSnapshot())
            "web.test_policy" -> {
                val url = params?.get("url")?.jsonPrimitive?.content
                    ?: throw IllegalArgumentException("Missing 'url'")
                mapToJson(requireInspector().probeWebPolicy(url))
            }
            "web.clear_cache" -> buildJsonObject { put("cleared", requireInspector().clearWebCaches()) }

            "db.tables" -> buildJsonArray {
                requireInspector().listDatabaseTables().forEach { add(JsonPrimitive(it)) }
            }
            "db.query" -> {
                val sql = params?.get("sql")?.jsonPrimitive?.content
                    ?: throw IllegalArgumentException("Missing 'sql'")
                json.encodeToJsonElement(requireInspector().executeReadOnlySql(sql))
            }
            "db.incognito_inspect" -> mapToJson(requireInspector().getIncognitoRamSnapshot())
            "db.media_audit" -> json.encodeToJsonElement(requireInspector().auditMediaOrphans())

            "settings.get_all" -> mapToJson(requireInspector().getAllSettings())
            "settings.set" -> {
                val key = params?.get("key")?.jsonPrimitive?.content
                    ?: throw IllegalArgumentException("Missing 'key'")
                val value = params["value"]?.jsonPrimitive?.content
                    ?: throw IllegalArgumentException("Missing 'value'")
                buildJsonObject { put("updated", requireInspector().updateSetting(key, value)) }
            }

            "lock.status" -> mapToJson(requireInspector().getLockStatus())
            "lock.set_unlocked" -> {
                val unlocked = params?.get("unlocked")?.jsonPrimitive?.booleanOrNull ?: true
                buildJsonObject { put("unlocked", requireInspector().setUnlockedForDebug(unlocked)) }
            }
            "lock.reset_throttle" -> buildJsonObject { put("reset", requireInspector().resetAppLockThrottle()) }

            else -> throw IllegalArgumentException("Unknown RPC method: $method")
        }
    }

    private fun buildEngineSnapshot(): JsonObject {
        val gemma = GemmaContainer.getGemmaInference(context)
        val embedding = GemmaContainer.getEmbeddingInference(context)
        return buildJsonObject {
            put("activeEngineType", gemma.getActiveEngineType().name)
            put("runtimeBridgeSummary", gemma.getRuntimeBridgeSummary())
            put("currentMaxTokens", gemma.currentMaxTokens)
            put("isConversationActive", gemma.isConversationActive())
            put("currentConversationTokens", gemma.currentConversationTokenCount())
            put("isNpuSupported", gemma.isNpuSupported())
            put("ggufSummary", gemma.lastInspectedGgufMetadata?.summaryLine() ?: "N/A")
            put("transpilerDiagnostics", gemma.lastTranspilationResult?.diagnostics ?: "N/A")
            put("retrievalMode", embedding.getRetrievalModeDescription())
            put("isSemanticVerified", embedding.isSemanticVerified)
            put("isTensorSignatureVerified", embedding.isTensorSignatureVerified)
            put("isFts5Available", ChatDatabase.isFts5Available)
        }
    }

    private fun buildSystemSnapshot(): JsonObject {
        val am = context.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager
        val memInfo = ActivityManager.MemoryInfo()
        am?.getMemoryInfo(memInfo)
        val runtime = Runtime.getRuntime()
        val host = hostInspectorRef?.get()

        return buildJsonObject {
            put("bridge", json.encodeToJsonElement(statusProvider()))
            put("device", buildJsonObject {
                put("manufacturer", Build.MANUFACTURER)
                put("model", Build.MODEL)
                put("sdkInt", Build.VERSION.SDK_INT)
                put("release", Build.VERSION.RELEASE)
                put("abis", Build.SUPPORTED_ABIS.joinToString(","))
                put("processors", runtime.availableProcessors())
            })
            put("memory", buildJsonObject {
                put("availMemMb", memInfo.availMem / (1024 * 1024))
                put("totalMemMb", memInfo.totalMem / (1024 * 1024))
                put("lowMemory", memInfo.lowMemory)
                put("jvmUsedMb", (runtime.totalMemory() - runtime.freeMemory()) / (1024 * 1024))
                put("jvmMaxMb", runtime.maxMemory() / (1024 * 1024))
                put("nativeHeapAllocatedMb", Debug.getNativeHeapAllocatedSize() / (1024 * 1024))
            })
            put("engine", buildEngineSnapshot())
            put("faults", json.encodeToJsonElement(DebugFaultHooks.current()))
            put("activeLocks", json.encodeToJsonElement(eventStore.activeLocks.value))
            put("lockViolationsCount", eventStore.lockViolations())
            if (host != null) {
                put("navigation", mapToJson(host.getNavigationSnapshot()))
                put("chat", mapToJson(host.getChatViewModelSnapshot()))
                put("workspace", mapToJson(host.getWorkspaceSnapshot()))
                put("voice", mapToJson(host.getVoiceSnapshot()))
                put("assistant", mapToJson(host.getAssistantSnapshot()))
                put("imageGen", mapToJson(host.getImageGenerationSnapshot()))
                put("web", mapToJson(host.getWebBrowsingSnapshot()))
                put("lock", mapToJson(host.getLockStatus()))
            } else {
                put("hostAttached", false)
            }
        }
    }

    private fun mapToJson(map: Map<String, String>): JsonObject = buildJsonObject {
        map.forEach { (k, v) -> put(k, v) }
    }

    private fun listOfMapsToJson(list: List<Map<String, String>>): JsonArray = buildJsonArray {
        list.forEach { add(mapToJson(it)) }
    }
}
