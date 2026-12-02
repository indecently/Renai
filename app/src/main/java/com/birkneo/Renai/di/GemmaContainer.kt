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
    private val gemmaInference = SingletonSlot<GemmaInference>()
    private val embeddingInference = SingletonSlot<EmbeddingInference>()
    private val settingsManager = SingletonSlot<SettingsManager>()
    private val audioRecorder = SingletonSlot<AudioRecorder>()
    private val ttsManager = SingletonSlot<TtsManager>()
    private val chatRepository = SingletonSlot<ChatRepository>()
    private val assistantInferenceManager = SingletonSlot<AssistantInferenceManager>()
    private val localImageGenerator = SingletonSlot<LocalImageGenerator>()
    private val debugBridge = SingletonSlot<com.birkneo.Renai.debug.DebugRuntimeBridge>()
    @Volatile
    private var debugBridgeInstance: com.birkneo.Renai.debug.DebugRuntimeBridge? = null

    fun getDebugBridge(context: Context): com.birkneo.Renai.debug.DebugRuntimeBridge {
        return debugBridge.getOrCreate {
            com.birkneo.Renai.debug.DebugBridgeFactory.create(context.applicationContext).also {
                debugBridgeInstance = it
            }
        }
    }

    fun getDebugBridgeOrNull(): com.birkneo.Renai.debug.DebugRuntimeBridge? = debugBridgeInstance

    fun getLocalImageGenerator(context: Context): LocalImageGenerator {
        return localImageGenerator.getOrCreate { LocalImageGenerator(context.applicationContext) }
    }

    fun getEmbeddingInference(context: Context): EmbeddingInference {
        return embeddingInference.getOrCreate { EmbeddingInference(context.applicationContext) }
    }

    fun getChatRepository(context: Context): ChatRepository {
        return chatRepository.getOrCreate {
            ChatRepository(ChatDatabase.getDatabase(context.applicationContext).chatDao())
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
        return gemmaInference.getOrCreate { GemmaInference(context.applicationContext) }
    }

    fun getSettingsManager(context: Context): SettingsManager {
        return settingsManager.getOrCreate { SettingsManager(context.applicationContext) }
    }

    fun getAudioRecorder(context: Context): AudioRecorder {
        return audioRecorder.getOrCreate { AudioRecorder(context.applicationContext) }
    }

    fun getTtsManager(context: Context): TtsManager {
        return ttsManager.getOrCreate {
            TtsManager(
                context = context.applicationContext,
                settingsManager = getSettingsManager(context)
            )
        }
    }

    private val workspaceStorageManager = SingletonSlot<com.birkneo.Renai.data.workspace.WorkspaceStorageManager>()

    fun getWorkspaceStorageManager(context: Context): com.birkneo.Renai.data.workspace.WorkspaceStorageManager {
        return workspaceStorageManager.getOrCreate {
            com.birkneo.Renai.data.workspace.WorkspaceStorageManager(context.applicationContext)
        }
    }

    private val workspaceRagPipeline = SingletonSlot<com.birkneo.Renai.data.workspace.WorkspaceRagPipeline>()

    fun getWorkspaceRagPipeline(context: Context): com.birkneo.Renai.data.workspace.WorkspaceRagPipeline {
        return workspaceRagPipeline.getOrCreate {
            com.birkneo.Renai.data.workspace.WorkspaceRagPipeline(
                embeddingInference = getEmbeddingInference(context),
                workspaceRagDao = ChatDatabase.getDatabase(context.applicationContext).workspaceRagDao()
            )
        }
    }

    private val webBrowsingManager = SingletonSlot<com.birkneo.Renai.data.web.WebBrowsingManager>()

    fun getWebBrowsingManager(): com.birkneo.Renai.data.web.WebBrowsingManager {
        return webBrowsingManager.getOrCreate { com.birkneo.Renai.data.web.WebBrowsingManager() }
    }

    private val voiceSttEngine = SingletonSlot<com.birkneo.Renai.ai.voice.VoiceSttEngine>()

    fun getVoiceSttEngine(context: Context): com.birkneo.Renai.ai.voice.VoiceSttEngine {
        return voiceSttEngine.getOrCreate {
            com.birkneo.Renai.ai.voice.VoiceSttEngine(
                context = context.applicationContext,
                audioRecorder = getAudioRecorder(context)
            )
        }
    }

    private val engineManager = SingletonSlot<com.birkneo.Renai.ai.engine.EngineManager>()

    fun getEngineManager(context: Context): com.birkneo.Renai.ai.engine.EngineManager {
        return engineManager.getOrCreate {
            val gemma = getGemmaInference(context)
            com.birkneo.Renai.ai.engine.EngineManager(
                gemmaInference = gemma,
                liteRtEngine = com.birkneo.Renai.ai.engine.LiteRtLmInference(gemma),
                ggufEngine = gemma.ggufInference
            )
        }
    }

    fun getAssistantInferenceManager(context: Context): AssistantInferenceManager {
        return assistantInferenceManager.getOrCreate {
            val appCtx = context.applicationContext
            AssistantInferenceManager(
                context = appCtx,
                gemmaInference = getGemmaInference(appCtx),
                embeddingInference = getEmbeddingInference(appCtx),
                repository = getChatRepository(appCtx),
                settingsManager = getSettingsManager(appCtx),
                voiceSttEngine = getVoiceSttEngine(appCtx),
                ttsManager = getTtsManager(appCtx),
                webBrowsingManager = getWebBrowsingManager()
            )
        }
    }
}
