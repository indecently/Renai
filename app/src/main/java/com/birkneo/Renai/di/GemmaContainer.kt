package com.birkneo.Renai.di

import android.content.Context
import java.io.File
import com.birkneo.Renai.ai.EmbeddingInference
import com.birkneo.Renai.ai.GemmaInference
import com.birkneo.Renai.ai.images.LocalImageGenerator
import com.birkneo.Renai.ai.assistant.AssistantInferenceManager
import com.birkneo.Renai.data.database.ChatDatabase
import com.birkneo.Renai.data.repository.ChatRepository
import com.birkneo.Renai.settings.SettingsManager
import com.birkneo.Renai.util.AudioRecorder
import com.birkneo.Renai.util.TtsManager
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

object GemmaContainer {
    private val applicationScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var gemmaInference: GemmaInference? = null
    private var embeddingInference: EmbeddingInference? = null
    private var settingsManager: SettingsManager? = null
    private var audioRecorder: AudioRecorder? = null
    private var ttsManager: TtsManager? = null
    private var chatRepository: ChatRepository? = null
    private var assistantInferenceManager: AssistantInferenceManager? = null
    private var localImageGenerator: LocalImageGenerator? = null

    fun getLocalImageGenerator(context: Context): LocalImageGenerator {
        return localImageGenerator ?: synchronized(this) {
            localImageGenerator ?: LocalImageGenerator(context.applicationContext).also { localImageGenerator = it }
        }
    }

    fun getEmbeddingInference(context: Context): EmbeddingInference {
        return embeddingInference ?: synchronized(this) {
            embeddingInference ?: EmbeddingInference(context.applicationContext).also { embeddingInference = it }
        }
    }

    fun getChatRepository(context: Context): ChatRepository {
        return chatRepository ?: synchronized(this) {
            chatRepository ?: ChatRepository(ChatDatabase.getDatabase(context.applicationContext).chatDao()).also { chatRepository = it }
        }
    }

    fun cleanupChatViewModelResources(context: Context, unfinishedRecordingFile: File?) {
        applicationScope.launch {
            unfinishedRecordingFile?.let { stopAndDeleteTemporaryRecording(context.applicationContext, it) }
            runCatching { getChatRepository(context.applicationContext).deleteIncognitoSessions() }
                .onFailure { error ->
                    android.util.Log.w("GemmaContainer", "Unable to remove temporary chat sessions", error)
                }
        }
    }

    fun discardTemporaryRecording(context: Context, recordingFile: File) {
        applicationScope.launch {
            stopAndDeleteTemporaryRecording(context.applicationContext, recordingFile)
        }
    }

    private suspend fun stopAndDeleteTemporaryRecording(context: Context, recordingFile: File) {
        runCatching { getAudioRecorder(context).stopAndFinalize(recordingFile) }
            .onFailure { error ->
                android.util.Log.w("GemmaContainer", "Unable to stop temporary audio capture", error)
            }
        recordingFile.delete()
    }

    fun getGemmaInference(context: Context): GemmaInference {
        return gemmaInference ?: synchronized(this) {
            gemmaInference ?: GemmaInference(context.applicationContext).also { gemmaInference = it }
        }
    }

    fun getSettingsManager(context: Context): SettingsManager {
        return settingsManager ?: synchronized(this) {
            settingsManager ?: SettingsManager(context.applicationContext).also { settingsManager = it }
        }
    }

    fun getAudioRecorder(context: Context): AudioRecorder {
        return audioRecorder ?: synchronized(this) {
            audioRecorder ?: AudioRecorder(context.applicationContext).also { audioRecorder = it }
        }
    }

    fun getTtsManager(context: Context): TtsManager {
        return ttsManager ?: synchronized(this) {
            ttsManager ?: TtsManager(
                context = context.applicationContext,
                settingsManager = getSettingsManager(context)
            ).also { ttsManager = it }
        }
    }

    private var workspaceStorageManager: com.birkneo.Renai.data.workspace.WorkspaceStorageManager? = null

    fun getWorkspaceStorageManager(context: Context): com.birkneo.Renai.data.workspace.WorkspaceStorageManager {
        return workspaceStorageManager ?: synchronized(this) {
            workspaceStorageManager ?: com.birkneo.Renai.data.workspace.WorkspaceStorageManager(context.applicationContext).also { workspaceStorageManager = it }
        }
    }

    private var workspaceRagPipeline: com.birkneo.Renai.data.workspace.WorkspaceRagPipeline? = null

    fun getWorkspaceRagPipeline(context: Context): com.birkneo.Renai.data.workspace.WorkspaceRagPipeline {
        return workspaceRagPipeline ?: synchronized(this) {
            workspaceRagPipeline ?: com.birkneo.Renai.data.workspace.WorkspaceRagPipeline(
                embeddingInference = getEmbeddingInference(context),
                workspaceRagDao = ChatDatabase.getDatabase(context.applicationContext).workspaceRagDao()
            ).also { workspaceRagPipeline = it }
        }
    }

    private var webBrowsingManager: com.birkneo.Renai.data.web.WebBrowsingManager? = null

    fun getWebBrowsingManager(): com.birkneo.Renai.data.web.WebBrowsingManager {
        return webBrowsingManager ?: synchronized(this) {
            webBrowsingManager ?: com.birkneo.Renai.data.web.WebBrowsingManager().also { webBrowsingManager = it }
        }
    }

    private var voiceSttEngine: com.birkneo.Renai.ai.voice.VoiceSttEngine? = null

    fun getVoiceSttEngine(context: Context): com.birkneo.Renai.ai.voice.VoiceSttEngine {
        return voiceSttEngine ?: synchronized(this) {
            voiceSttEngine ?: com.birkneo.Renai.ai.voice.VoiceSttEngine(
                context = context.applicationContext,
                audioRecorder = getAudioRecorder(context)
            ).also { voiceSttEngine = it }
        }
    }

    private var engineManager: com.birkneo.Renai.ai.engine.EngineManager? = null

    fun getEngineManager(context: Context): com.birkneo.Renai.ai.engine.EngineManager {
        return engineManager ?: synchronized(this) {
            val gemma = getGemmaInference(context)
            engineManager ?: com.birkneo.Renai.ai.engine.EngineManager(
                gemmaInference = gemma,
                liteRtEngine = com.birkneo.Renai.ai.engine.LiteRtLmInference(gemma),
                ggufEngine = gemma.ggufInference
            ).also { engineManager = it }
        }
    }

    fun getAssistantInferenceManager(context: Context): AssistantInferenceManager {
        return assistantInferenceManager ?: synchronized(this) {
            val appCtx = context.applicationContext
            assistantInferenceManager ?: AssistantInferenceManager(
                context = appCtx,
                gemmaInference = getGemmaInference(appCtx),
                embeddingInference = getEmbeddingInference(appCtx),
                repository = getChatRepository(appCtx),
                settingsManager = getSettingsManager(appCtx),
                voiceSttEngine = getVoiceSttEngine(appCtx),
                ttsManager = getTtsManager(appCtx),
                webBrowsingManager = getWebBrowsingManager()
            ).also { assistantInferenceManager = it }
        }
    }
}
