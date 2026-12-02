package com.birkneo.Renai.debug

import android.app.ActivityManager
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.os.Handler
import android.os.Looper
import android.text.InputType
import android.util.Base64
import androidx.activity.ComponentActivity
import com.birkneo.Renai.ai.EmbeddingInference
import com.birkneo.Renai.ai.assistant.AssistantScreenPrivacy
import com.birkneo.Renai.data.database.ChatDatabase
import com.birkneo.Renai.data.web.WebAddressPolicy
import com.birkneo.Renai.di.GemmaContainer
import com.birkneo.Renai.ui.chat.AGENT_PROPOSED_DELETE_SENTINEL
import com.birkneo.Renai.ui.chat.ChatViewModel
import com.birkneo.Renai.ui.chat.acceptAgentDiff
import com.birkneo.Renai.ui.chat.activeProject
import com.birkneo.Renai.ui.chat.activeProjectFiles
import com.birkneo.Renai.ui.chat.activeWorkspaceFileId
import com.birkneo.Renai.ui.chat.branchConversationAt
import com.birkneo.Renai.ui.chat.compactConversationContext
import com.birkneo.Renai.ui.chat.createNewSession
import com.birkneo.Renai.ui.chat.discardAgentDiff
import com.birkneo.Renai.ui.chat.endVoiceCall
import com.birkneo.Renai.ui.chat.generateLongTermMemory
import com.birkneo.Renai.ui.chat.isWorkspaceAgentGenerating
import com.birkneo.Renai.ui.chat.runWorkspaceAgentPrompt
import com.birkneo.Renai.ui.chat.selectSession
import com.birkneo.Renai.ui.chat.sendMessage
import com.birkneo.Renai.ui.chat.startVoiceCall
import com.birkneo.Renai.ui.chat.workspaceAgentOutputText
import com.birkneo.Renai.ui.chat.workspacePendingAgentDiffs
import com.birkneo.Renai.ui.chat.workspacePendingNewFileIds
import com.birkneo.Renai.ui.chat.workspacePersistenceError
import com.birkneo.Renai.ui.chat.workspaceProjects
import com.birkneo.Renai.ui.images.generateLocalImage
import com.birkneo.Renai.util.AppLockLifecyclePolicy
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import java.io.ByteArrayOutputStream
import java.io.File
import java.lang.ref.WeakReference
import java.util.Locale
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.math.min

/**
 * Debug-only implementation of [DebugHostInspector] exposing read/write test & inspection hooks
 * across all Renai subsystems without modifying production behavior.
 */
internal class AppDebugHostInspector(
    activity: ComponentActivity,
    private val viewModel: ChatViewModel,
    private val navigateToRouteImpl: (String, String?) -> Boolean,
    private val navigateBackImpl: () -> Boolean,
    private val currentRouteProvider: () -> String,
    private val setUnlockedProvider: (Boolean) -> Unit
) : DebugHostInspector {

    private val appContext = activity.applicationContext
    private val activityRef = WeakReference(activity)
    private val mainHandler = Handler(Looper.getMainLooper())

    override fun getNavigationSnapshot(): Map<String, String> = mapOf(
        "currentRoute" to currentRouteProvider(),
        "currentSessionId" to (viewModel.currentSessionId ?: ""),
        "isUnlocked" to viewModel.isUnlocked.value.toString(),
        "isTransientUnlock" to viewModel.isTransientUnlock.value.toString()
    )

    override fun navigateToRoute(route: String, sessionId: String?): Boolean {
        var result = false
        val latch = CountDownLatch(1)
        mainHandler.post {
            try {
                result = navigateToRouteImpl(route, sessionId)
            } finally {
                latch.countDown()
            }
        }
        latch.await(3, TimeUnit.SECONDS)
        return result
    }

    override fun navigateBack(): Boolean {
        var result = false
        val latch = CountDownLatch(1)
        mainHandler.post {
            try {
                result = navigateBackImpl()
            } finally {
                latch.countDown()
            }
        }
        latch.await(3, TimeUnit.SECONDS)
        return result
    }

    override fun captureScreenshotPngBase64(): String? {
        val activity = activityRef.get() ?: return null
        var encoded: String? = null
        val latch = CountDownLatch(1)
        mainHandler.post {
            try {
                val root = activity.window?.decorView ?: return@post
                val width = root.width
                val height = root.height
                if (width <= 0 || height <= 0) return@post
                val scale = min(1f, 720f / width.toFloat())
                val outW = (width * scale).toInt().coerceAtLeast(1)
                val outH = (height * scale).toInt().coerceAtLeast(1)
                val bitmap = Bitmap.createBitmap(outW, outH, Bitmap.Config.ARGB_8888)
                try {
                    val canvas = Canvas(bitmap)
                    canvas.scale(scale, scale)
                    root.draw(canvas)
                    val baos = ByteArrayOutputStream()
                    if (bitmap.compress(Bitmap.CompressFormat.PNG, 90, baos)) {
                        encoded = Base64.encodeToString(baos.toByteArray(), Base64.NO_WRAP)
                    }
                } finally {
                    bitmap.recycle()
                }
            } finally {
                latch.countDown()
            }
        }
        latch.await(3, TimeUnit.SECONDS)
        return encoded
    }

    override fun triggerTrimMemory(level: Int) {
        val activity = activityRef.get() ?: return
        mainHandler.post {
            @Suppress("DEPRECATION")
            activity.onTrimMemory(level)
        }
    }

    override fun getChatViewModelSnapshot(): Map<String, String> {
        val am = appContext.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager
        val memInfo = ActivityManager.MemoryInfo().also { am?.getMemoryInfo(it) }
        val activeEngine = viewModel.gemmaInference.getActiveEngineType().name
        val loadedPath = viewModel.gemmaInference.getLoadedModelPath().orEmpty()
        return linkedMapOf(
            "currentRoute" to currentRouteProvider(),
            "currentSessionId" to (viewModel.currentSessionId ?: ""),
            "modelStatus" to viewModel.modelStatus.value.toString(),
            "loadedModelPath" to loadedPath,
            "activeEngineType" to activeEngine,
            "runtimeBridgeSummary" to viewModel.gemmaInference.getRuntimeBridgeSummary(),
            "currentMaxTokens" to viewModel.gemmaInference.currentMaxTokens.toString(),
            "isGenerating" to viewModel.isGenerating.value.toString(),
            "isSendingMessage" to viewModel.isSendingMessage.value.toString(),
            "isCompressingContext" to viewModel.isCompressingContext.value.toString(),
            "ttftMs" to viewModel.ttftMs.value.toString(),
            "generationSpeed" to String.format(Locale.US, "%.2f", viewModel.generationSpeed.value),
            "dbMessageCount" to viewModel.dbMessages.value.size.toString(),
            "streamingActive" to (viewModel.streamingMessage.value != null).toString(),
            "cachedSystemPromptLen" to (viewModel.cachedSystemPrompt?.length ?: 0).toString(),
            "warmTokens" to (viewModel.currentSessionId?.let { viewModel.sessionWarmTokens[it] } ?: 0).toString(),
            "availableRamMb" to (memInfo.availMem / (1024L * 1024L)).toString(),
            "totalRamMb" to (memInfo.totalMem / (1024L * 1024L)).toString(),
            "lowMemory" to memInfo.lowMemory.toString(),
            "isNpuSupported" to viewModel.isNpuSupported.toString(),
            "embeddingSemanticVerified" to viewModel.embeddingInference.isSemanticVerified.toString(),
            "embeddingTensorVerified" to viewModel.embeddingInference.isTensorSignatureVerified.toString(),
            "embeddingMode" to viewModel.embeddingInference.getRetrievalModeDescription(),
            "fts5Available" to (ChatDatabase.isFts5Available && !DebugFaultHooks.shouldForceFts5Unavailable()).toString()
        )
    }

    override fun listSessionsSummary(): List<Map<String, String>> = runBlocking(Dispatchers.IO) {
        viewModel.sessions.value.take(100).map { s ->
            mapOf(
                "id" to s.id,
                "title" to s.title,
                "timestamp" to s.timestamp.toString(),
                "isIncognito" to s.isIncognito.toString(),
                "isFavorite" to s.isFavorite.toString(),
                "isReasoningMode" to s.isReasoningMode.toString(),
                "ltmLength" to (s.longTermMemory?.length ?: 0).toString(),
                "digestLength" to (s.conversationDigest?.length ?: 0).toString(),
                "digestThroughTimestamp" to s.conversationDigestThroughTimestamp.toString()
            )
        }
    }

    override fun selectOrCreateSession(sessionId: String?, incognito: Boolean, title: String?): String? {
        if (!sessionId.isNullOrBlank()) {
            viewModel.selectSession(sessionId)
            return sessionId
        }
        return runBlocking(Dispatchers.Main.immediate) {
            val latch = CountDownLatch(1)
            var created: String? = null
            viewModel.createNewSession(isIncognito = incognito) { id ->
                created = id
                latch.countDown()
            }
            latch.await(3, TimeUnit.SECONDS)
            val targetCreated = created
            if (!title.isNullOrBlank() && !targetCreated.isNullOrBlank()) {
                viewModel.repository.updateSessionTitle(targetCreated, title)
            }
            created ?: viewModel.currentSessionId
        }
    }

    override fun sendChatMessage(text: String): Boolean {
        var sent = false
        val latch = CountDownLatch(1)
        mainHandler.post {
            try {
                sent = viewModel.sendMessage(text)
            } finally {
                latch.countDown()
            }
        }
        latch.await(3, TimeUnit.SECONDS)
        return sent
    }

    override fun stopChatGeneration(): Boolean {
        mainHandler.post { viewModel.stopGeneration() }
        return true
    }

    override fun getSessionMessages(sessionId: String, limit: Int): List<Map<String, String>> =
        runBlocking(Dispatchers.IO) {
            viewModel.repository.getRecentMessages(sessionId, limit.coerceIn(1, 200)).map { m ->
                mapOf(
                    "id" to m.id,
                    "role" to m.role.name,
                    "text" to m.text.take(2000),
                    "isThinking" to m.isThinking.toString(),
                    "hasImage" to (m.imageUri != null).toString(),
                    "hasAudio" to (m.audioUri != null).toString(),
                    "documentName" to m.documentName.orEmpty(),
                    "timestamp" to m.timestamp.toString()
                )
            }
        }

    override fun branchSession(sessionId: String, messageId: String): String? {
        if (viewModel.currentSessionId != sessionId) {
            viewModel.selectSession(sessionId)
        }
        val latch = CountDownLatch(1)
        var newId: String? = null
        mainHandler.post {
            viewModel.branchConversationAt(sessionId, messageId) { createdId, _ ->
                newId = createdId
                latch.countDown()
            }
        }
        latch.await(5, TimeUnit.SECONDS)
        return newId
    }

    override fun triggerContextCompaction(sessionId: String): Boolean {
        viewModel.compactConversationContext(sessionId)
        return true
    }

    override fun runLocalModelAssessment(): Boolean {
        mainHandler.post { viewModel.runLocalModelAssessment() }
        return true
    }

    override fun runStatelessPrompt(
        prompt: String,
        temperature: Double?,
        topK: Int?,
        topP: Double?,
        minP: Double?,
        repeatPenalty: Double?,
        maxOutputTokens: Int?
    ): Map<String, String> = runBlocking(Dispatchers.IO) {
        if (viewModel.isGenerating.value || viewModel.isSendingMessage.value) {
            return@runBlocking mapOf("ok" to "false", "error" to "Chat inference is currently active")
        }
        viewModel.modelOperationMutex.withDebugLock("modelOperationMutex", "debug_stateless_prompt") {
            viewModel.gemmaInference.loadMutex.withDebugLock("loadMutex", "debug_stateless_prompt") {
                viewModel.engineMutex.withDebugLock("engineMutex", "debug_stateless_prompt") {
                    viewModel.gemmaInference.runStatelessPromptForDebug(
                        prompt = prompt,
                        temperature = temperature ?: 0.2,
                        topK = topK ?: 20,
                        topP = topP ?: 0.9,
                        maxOutputTokens = maxOutputTokens ?: 256
                    )
                }
            }
        }
    }

    override fun unloadModel(): Boolean {
        mainHandler.post { viewModel.unloadModel() }
        return true
    }

    override fun getActiveLtmFacts(sessionId: String, includeInvalidated: Boolean): List<Map<String, String>> =
        runBlocking(Dispatchers.IO) {
            val db = ChatDatabase.getDatabase(appContext)
            val allFacts = db.chatDao().getAllLtmFactsForSession(sessionId)
            val filtered = if (includeInvalidated) allFacts else allFacts.filter { it.isActive() }
            filtered.map { f ->
                mapOf(
                    "id" to f.id,
                    "tag" to f.tag,
                    "content" to f.content,
                    "active" to f.isActive().toString(),
                    "accessCount" to f.accessCount.toString(),
                    "validAt" to f.validAt.toString(),
                    "invalidAt" to (f.invalidAt?.toString() ?: ""),
                    "supersededById" to f.supersededById.orEmpty(),
                    "hasEmbedding" to (f.embeddingBlob != null).toString()
                )
            }
        }

    override fun triggerLtmConsolidation(sessionId: String): Boolean {
        viewModel.generateLongTermMemory(sessionId, allowAfterTurn = false)
        return true
    }

    override fun explainLtmAndEpisodicRag(sessionId: String, query: String): DebugRagBreakdown? =
        runBlocking(Dispatchers.Default) {
            val facts = ChatDatabase.getDatabase(appContext).chatDao().getAllLtmFactsForSession(sessionId)
            if (facts.isNotEmpty()) {
                viewModel.embeddingInference.explainRankLtmFacts(query = query, facts = facts, topK = 6)
            } else {
                val session = viewModel.repository.getSessionById(sessionId)
                val lines = session?.longTermMemory.orEmpty().lineSequence().map { it.trim() }.filter { it.isNotBlank() }.toList()
                val ranked = viewModel.embeddingInference.rankFragments(query = query, fragments = lines, topK = 6).toSet()
                val lexical = EmbeddingInference.scoreFragmentsLexicalBm25(query, lines).toMap()
                val semanticActive = viewModel.embeddingInference.isSemanticVerified && !DebugFaultHooks.shouldForceSemanticUnverified()
                DebugRagBreakdown(
                    source = "ltm_legacy_text",
                    query = query,
                    timestampMs = System.currentTimeMillis(),
                    retrievalMode = viewModel.embeddingInference.getRetrievalModeDescription(),
                    semanticVerified = semanticActive,
                    fts5Available = false,
                    durationMs = 0L,
                    candidates = lines.mapIndexed { idx, line ->
                        val lexScore = (lexical[line] ?: 0.0).toFloat()
                        DebugRagCandidateScore(
                            id = "legacy-$idx",
                            label = line.take(140),
                            lexicalBm25 = lexScore,
                            mmrScore = lexScore,
                            selected = line in ranked,
                            rejectionReason = if (line in ranked) null else "Below top-6 legacy rank"
                        )
                    }
                )
            }
        }

    override fun getWorkspaceSnapshot(): Map<String, String> {
        val project = viewModel.activeProject.value
        return mapOf(
            "projectCount" to viewModel.workspaceProjects.value.size.toString(),
            "activeProjectId" to (project?.id ?: ""),
            "activeProjectName" to (project?.name ?: ""),
            "fileCount" to viewModel.activeProjectFiles.value.size.toString(),
            "activeFileId" to (viewModel.activeWorkspaceFileId.value ?: ""),
            "isAgentGenerating" to viewModel.isWorkspaceAgentGenerating.value.toString(),
            "pendingDiffCount" to viewModel.workspacePendingAgentDiffs.value.size.toString(),
            "pendingNewFileCount" to viewModel.workspacePendingNewFileIds.value.size.toString(),
            "persistenceError" to viewModel.workspacePersistenceError.value.orEmpty(),
            "agentOutputPreview" to viewModel.workspaceAgentOutputText.value.take(1200)
        )
    }

    override fun listWorkspaceFiles(): List<Map<String, String>> {
        val diffs = viewModel.workspacePendingAgentDiffs.value
        val newIds = viewModel.workspacePendingNewFileIds.value
        return viewModel.activeProjectFiles.value.map { file ->
            val pending = diffs[file.id]
            mapOf(
                "id" to file.id,
                "path" to file.path,
                "language" to file.language,
                "lines" to file.content.lines().size.toString(),
                "bytes" to file.content.length.toString(),
                "hasPendingDiff" to (pending != null).toString(),
                "isPendingNew" to (file.id in newIds).toString(),
                "isPendingDelete" to (pending == AGENT_PROPOSED_DELETE_SENTINEL).toString()
            )
        }
    }

    override fun explainWorkspaceRag(query: String): DebugRagBreakdown? = runBlocking(Dispatchers.Default) {
        val files = viewModel.activeProjectFiles.value
        val pipeline = GemmaContainer.getWorkspaceRagPipeline(appContext)
        pipeline.explainRetrieve(query = query, files = files, topK = 5)
    }

    override fun runWorkspaceAgent(prompt: String): Boolean {
        if (viewModel.activeProject.value == null) return false
        mainHandler.post { viewModel.runWorkspaceAgentPrompt(prompt) }
        return true
    }

    override fun acceptAllWorkspaceDiffs(): Int {
        val diffs = viewModel.workspacePendingAgentDiffs.value.toMap()
        if (diffs.isEmpty()) return 0
        mainHandler.post {
            diffs.forEach { (fileId, proposedContent) ->
                viewModel.acceptAgentDiff(fileId, proposedContent)
            }
        }
        return diffs.size
    }

    override fun discardAllWorkspaceDiffs(): Int {
        val ids = viewModel.workspacePendingAgentDiffs.value.keys.toList()
        if (ids.isEmpty()) return 0
        mainHandler.post {
            ids.forEach { fileId -> viewModel.discardAgentDiff(fileId) }
        }
        return ids.size
    }

    override fun getVoiceSnapshot(): Map<String, String> = mapOf(
        "isVoiceCallActive" to viewModel.isVoiceCallActive.value.toString(),
        "voiceCallState" to viewModel.voiceCallState.value.name,
        "voiceCallSeconds" to viewModel.voiceCallSeconds.value.toString(),
        "isMuted" to viewModel.isVoiceCallMuted.value.toString(),
        "userSubtitle" to viewModel.voiceCallUserSubtitle.value,
        "aiSubtitle" to viewModel.voiceCallAiSubtitle.value,
        "ttsEngineLabel" to viewModel.ttsEngineLabel.value,
        "ttsModelStatus" to viewModel.ttsModelStatus.value.toString(),
        "isSpeaking" to viewModel.isSpeaking.value.toString(),
        "isTtsSynthesizing" to viewModel.isTtsSynthesizing.value.toString()
    )

    override fun startVoiceCall(sessionId: String): Boolean {
        mainHandler.post { viewModel.startVoiceCall(sessionId) }
        return true
    }

    override fun endVoiceCall(): Boolean {
        mainHandler.post { viewModel.endVoiceCall() }
        return true
    }

    override fun injectSyntheticAudio(wavPath: String, mode: String): Map<String, String> =
        runBlocking(Dispatchers.IO) {
            val target = File(wavPath)
            if (!target.exists() || !target.isFile) {
                return@runBlocking mapOf("ok" to "false", "error" to "WAV file not found at $wavPath")
            }
            val started = System.currentTimeMillis()
            val transcript = viewModel.recordedAudioTranscriber.transcribe(target.absolutePath)
            mapOf(
                "ok" to "true",
                "mode" to mode,
                "wavPath" to target.absolutePath,
                "sizeBytes" to target.length().toString(),
                "durationMs" to (System.currentTimeMillis() - started).toString(),
                "transcript" to (transcript ?: "<on-device recognizer unavailable or no speech>")
            )
        }

    override fun testTtsSynthesis(text: String): Map<String, String> {
        val g2p = viewModel.ttsManager.misakiG2P
        val cleaned = g2p.cleanMarkdownForSpeech(text)
        val clauses = g2p.splitIntoSynthesisClauses(cleaned)
        val phonemes = clauses.firstOrNull()?.let { g2p.phonemize(it) }.orEmpty()
        mainHandler.post { viewModel.ttsManager.speak(text) }
        return mapOf(
            "ok" to "true",
            "engineLabel" to viewModel.ttsEngineLabel.value,
            "cleanedText" to cleaned,
            "clauseCount" to clauses.size.toString(),
            "firstClause" to clauses.firstOrNull().orEmpty(),
            "firstClausePhonemes" to phonemes
        )
    }

    override fun getAssistantSnapshot(): Map<String, String> {
        val mgr = GemmaContainer.getAssistantInferenceManager(appContext)
        val s = mgr.uiState.value
        return mapOf(
            "isOverlayVisible" to mgr.isInAppOverlayVisible.value.toString(),
            "sessionId" to s.sessionId,
            "isGenerating" to s.isGenerating.toString(),
            "statusLabel" to s.statusLabel,
            "screenAppPackage" to s.screenAppPackage.orEmpty(),
            "screenWebUrl" to s.screenWebUrl.orEmpty(),
            "hasScreenshot" to (!s.capturedScreenshotPath.isNullOrBlank()).toString(),
            "messageCount" to s.messages.size.toString()
        )
    }

    override fun triggerAssistantOverlay(): Boolean {
        GemmaContainer.getAssistantInferenceManager(appContext).showInAppOverlay()
        return true
    }

    override fun submitAssistantTestPrompt(prompt: String, includeScreenContext: Boolean): Boolean {
        GemmaContainer.getAssistantInferenceManager(appContext).submitPrompt(
            promptText = prompt,
            forceIncludeScreenContext = includeScreenContext
        )
        return true
    }

    override fun testAssistantPrivacyRedaction(sampleText: String, sampleUrl: String): Map<String, String> {
        val passwordSensitive = AssistantScreenPrivacy.isSensitiveInput(
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD,
            autofillHints = arrayOf("password")
        )
        val normalSensitive = AssistantScreenPrivacy.isSensitiveInput(
            inputType = InputType.TYPE_CLASS_TEXT,
            autofillHints = arrayOf("username")
        )
        val strippedUrl = AssistantScreenPrivacy.stripUrlQueryAndFragment(sampleUrl).orEmpty()
        return mapOf(
            "passwordFieldBlocked" to passwordSensitive.toString(),
            "normalFieldBlocked" to normalSensitive.toString(),
            "inputUrl" to sampleUrl,
            "strippedUrl" to strippedUrl,
            "sampleTextLength" to sampleText.length.toString()
        )
    }

    override fun getImageGenerationSnapshot(): Map<String, String> {
        val s = viewModel.localImageGenerationState.value
        return mapOf(
            "modelInstalled" to s.modelInstalled.toString(),
            "isGenerating" to s.isGenerating.toString(),
            "isDownloading" to s.isDownloading.toString(),
            "isInstalling" to s.isInstalling.toString(),
            "generationProgress" to s.generationProgress.toString(),
            "generatedCount" to s.generatedImages.size.toString(),
            "error" to s.error.orEmpty()
        )
    }

    override fun triggerTestImageGeneration(prompt: String, seed: Int?): Boolean {
        viewModel.generateLocalImage(prompt = prompt, seed = seed)
        return true
    }

    override fun getWebBrowsingSnapshot(): Map<String, String> {
        val webMgr = GemmaContainer.getWebBrowsingManager()
        return webMgr.getDebugCacheStats().mapValues { it.value.toString() }
    }

    override fun probeWebPolicy(url: String): Map<String, String> {
        val parsed = WebAddressPolicy.parseHttpUrl(url)
            ?: return mapOf("allowed" to "false", "reason" to "Invalid or non-HTTP(S) URL or embedded credentials")
        val host = parsed.host
        return try {
            WebAddressPolicy.requirePublicLiteralAddress(host)
            val resolved = runBlocking(Dispatchers.IO) { WebAddressPolicy.resolvePublicHost(host) }
            mapOf(
                "allowed" to "true",
                "normalizedUrl" to parsed.toString(),
                "host" to host,
                "resolvedCount" to resolved.size.toString()
            )
        } catch (t: Throwable) {
            mapOf(
                "allowed" to "false",
                "host" to host,
                "reason" to (t.message ?: t::class.java.simpleName)
            )
        }
    }

    override fun clearWebCaches(): Boolean {
        GemmaContainer.getWebBrowsingManager().clearCachesForDebug()
        return true
    }

    override fun executeReadOnlySql(sql: String): DebugSqlResult {
        val trimmed = sql.trim()
        val lower = trimmed.lowercase(Locale.ROOT)
        val forbidden = listOf("insert ", "update ", "delete ", "drop ", "alter ", "create ", "replace ", "attach ", "detach ", "pragma writable_schema", "vacuum")
        val allowedStart = lower.startsWith("select") || lower.startsWith("pragma") || lower.startsWith("with") || lower.startsWith("explain")
        if (!allowedStart || forbidden.any { lower.contains(it) } || trimmed.contains(';')) {
            return DebugSqlResult(error = "Only single-statement read-only SELECT / PRAGMA / WITH / EXPLAIN queries are permitted.")
        }
        val db = ChatDatabase.getDatabase(appContext).openHelper.readableDatabase
        return try {
            db.query(trimmed).use { cursor ->
                val cols = cursor.columnNames.toList()
                val rows = ArrayList<List<String>>(min(250, cursor.count.coerceAtLeast(0)))
                while (cursor.moveToNext()) {
                    if (rows.size >= 250) break
                    val row = ArrayList<String>(cols.size)
                    for (i in cols.indices) {
                        val value = when (cursor.getType(i)) {
                            android.database.Cursor.FIELD_TYPE_NULL -> "NULL"
                            android.database.Cursor.FIELD_TYPE_INTEGER -> cursor.getLong(i).toString()
                            android.database.Cursor.FIELD_TYPE_FLOAT -> cursor.getDouble(i).toString()
                            android.database.Cursor.FIELD_TYPE_BLOB -> "<BLOB ${cursor.getBlob(i)?.size ?: 0}B>"
                            else -> cursor.getString(i)?.take(300) ?: ""
                        }
                        row.add(value)
                    }
                    rows.add(row)
                }
                DebugSqlResult(columns = cols, rows = rows, rowCount = rows.size)
            }
        } catch (t: Throwable) {
            DebugSqlResult(error = t.message ?: t::class.java.simpleName)
        }
    }

    override fun listDatabaseTables(): List<String> {
        val res = executeReadOnlySql("SELECT name FROM sqlite_master WHERE type IN ('table','view') ORDER BY name")
        return res.rows.mapNotNull { it.firstOrNull() }
    }

    override fun auditMediaOrphans(): DebugMediaAuditResult = runBlocking(Dispatchers.IO) {
        val db = ChatDatabase.getDatabase(appContext)
        val referenced = db.chatDao().getReferencedMediaPaths().toSet()
        val mediaDir = File(appContext.filesDir, "media")
        val diskFiles = if (mediaDir.exists()) {
            mediaDir.walkTopDown().filter { it.isFile }.toList()
        } else emptyList()
        var totalBytes = 0L
        val orphans = ArrayList<String>()
        val diskNamesAndPaths = HashSet<String>(diskFiles.size * 2)
        for (f in diskFiles) {
            totalBytes += f.length()
            val abs = f.absolutePath
            diskNamesAndPaths.add(abs)
            diskNamesAndPaths.add(f.name)
            if (abs !in referenced && f.name !in referenced) {
                orphans.add(abs)
            }
        }
        val missing = referenced.filterNot { it in diskNamesAndPaths }.take(200)
        DebugMediaAuditResult(
            referencedMediaCount = referenced.size,
            storedMediaCount = diskFiles.size,
            orphanFiles = orphans.take(200),
            missingFiles = missing,
            totalBytes = totalBytes
        )
    }

    override fun getIncognitoRamSnapshot(): Map<String, String> =
        viewModel.repository.getVolatileDebugSnapshot().mapValues { it.value.toString() }

    override fun getAllSettings(): Map<String, String> = runBlocking(Dispatchers.IO) {
        val sm = viewModel.settingsManager
        linkedMapOf(
            "modelPath" to sm.modelPath.first().orEmpty(),
            "temperature" to sm.temperature.first().toString(),
            "maxTokens" to sm.maxTokens.first().toString(),
            "topK" to sm.topK.first().toString(),
            "topP" to sm.topP.first().toString(),
            "minP" to sm.minP.first().toString(),
            "repeatPenalty" to sm.repeatPenalty.first().toString(),
            "ggufContextLength" to sm.ggufContextLength.first().toString(),
            "cpuThreadCount" to sm.cpuThreadCount.first().toString(),
            "computeAccelerator" to sm.computeAccelerator.first(),
            "ggufAccelerator" to sm.ggufAccelerator.first(),
            "inferenceEngineType" to sm.inferenceEngineType.first(),
            "workspaceEnabled" to sm.workspaceEnabled.first().toString(),
            "webBrowsingEnabled" to sm.webBrowsingEnabled.first().toString(),
            "maxWebTokens" to sm.maxWebTokens.first().toString(),
            "hfAccessEnabled" to sm.hfAccessEnabled.first().toString(),
            "appLockEnabled" to sm.appLockEnabled.first().toString(),
            "livePromptLogging" to sm.livePromptLogging.first().toString(),
            "verboseLogging" to sm.verboseLogging.first().toString(),
            "ttsEngineTier" to sm.ttsEngineTier.first(),
            "ttsAutoSpeak" to sm.ttsAutoSpeak.first().toString()
        )
    }

    override fun updateSetting(key: String, value: String): Boolean = runBlocking(Dispatchers.IO) {
        val sm = viewModel.settingsManager
        when (key) {
            "temperature" -> sm.setTemperature(value.toDouble())
            "maxTokens" -> sm.setMaxTokens(value.toInt())
            "topK" -> sm.setTopK(value.toInt())
            "topP" -> sm.setTopP(value.toDouble())
            "minP" -> sm.setMinP(value.toDouble())
            "repeatPenalty" -> sm.setRepeatPenalty(value.toDouble())
            "ggufContextLength" -> sm.setGgufContextLength(value.toInt())
            "cpuThreadCount" -> sm.setCpuThreadCount(value.toInt())
            "computeAccelerator" -> sm.setComputeAccelerator(value)
            "ggufAccelerator" -> sm.setGgufAccelerator(value)
            "inferenceEngineType" -> sm.setInferenceEngineType(value)
            "workspaceEnabled" -> sm.setWorkspaceEnabled(value.toBooleanStrict())
            "webBrowsingEnabled" -> sm.setWebBrowsingEnabled(value.toBooleanStrict())
            "maxWebTokens" -> sm.setMaxWebTokens(value.toInt())
            "hfAccessEnabled" -> sm.setHfAccessEnabled(value.toBooleanStrict())
            "livePromptLogging" -> sm.setLivePromptLogging(value.toBooleanStrict())
            "verboseLogging" -> sm.setVerboseLogging(value.toBooleanStrict())
            "ttsAutoSpeak" -> sm.setTtsAutoSpeak(value.toBooleanStrict())
            else -> return@runBlocking false
        }
        true
    }

    override fun getLockStatus(): Map<String, String> = runBlocking(Dispatchers.IO) {
        val throttle = viewModel.settingsManager.getAppLockThrottleState()
        val retryMs = viewModel.getAppLockRetryRemainingMillis()
        val effectiveGrace = DebugFaultHooks.appLockGracePeriodOverrideMs()
            ?: AppLockLifecyclePolicy.BACKGROUND_GRACE_PERIOD_MILLIS
        mapOf(
            "appLockEnabled" to viewModel.settingsManager.appLockEnabled.first().toString(),
            "isUnlocked" to viewModel.isUnlocked.value.toString(),
            "isTransientUnlock" to viewModel.isTransientUnlock.value.toString(),
            "consecutiveFailures" to throttle.consecutiveFailures.toString(),
            "lockedUntilEpochMs" to throttle.lockedUntilEpochMillis.toString(),
            "retryRemainingMs" to retryMs.toString(),
            "effectiveGracePeriodMs" to effectiveGrace.toString()
        )
    }

    override fun setUnlockedForDebug(unlocked: Boolean): Boolean {
        mainHandler.post { setUnlockedProvider(unlocked) }
        return true
    }

    override fun resetAppLockThrottle(): Boolean = runBlocking(Dispatchers.IO) {
        viewModel.settingsManager.resetAppLockThrottle()
        true
    }
}
