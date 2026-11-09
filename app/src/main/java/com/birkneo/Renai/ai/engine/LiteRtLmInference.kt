package com.birkneo.Renai.ai.engine

import com.birkneo.Renai.ai.GemmaInference
import com.birkneo.Renai.ai.ModelStatus
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Adapter exposing [GemmaInference]'s LiteRT-LM core as a unified [LlmInferenceEngine].
 * Zero internal LiteRT logic is altered.
 */
class LiteRtLmInference(
    private val gemmaInference: GemmaInference
) : LlmInferenceEngine {

    override val engineType: EngineType = EngineType.LITERT

    private val _modelStatus = MutableStateFlow<ModelStatus>(ModelStatus.NotLoaded)
    override val modelStatus: StateFlow<ModelStatus> = _modelStatus.asStateFlow()

    override val loadedModelPath: String?
        get() = gemmaInference.getLoadedModelPath()

    override val currentMaxTokens: Int
        get() = gemmaInference.currentMaxTokens

    override val isConversationActive: Boolean
        get() = gemmaInference.isConversationActive()

    override suspend fun loadModel(
        config: ModelLoadConfig,
        onProgress: (Float) -> Unit
    ): ModelStatus {
        _modelStatus.value = ModelStatus.Loading(0f)
        val status = gemmaInference.loadModel(
            modelPathOrUri = config.modelPath,
            temperature = config.samplingParams.temperature,
            maxTokens = config.samplingParams.maxTokens,
            topK = config.samplingParams.topK,
            topP = config.samplingParams.topP,
            minP = config.samplingParams.minP,
            repeatPenalty = config.samplingParams.repeatPenalty,
            contextLength = config.contextLength,
            cpuThreads = config.cpuThreads,
            accelerator = config.accelerator.name,
            systemInstruction = config.systemInstruction,
            onProgress = { p ->
                _modelStatus.value = ModelStatus.Loading(p)
                onProgress(p)
            }
        )
        _modelStatus.value = status
        return status
    }

    override fun sendMessage(turn: UserTurnInput): Flow<String>? {
        return gemmaInference.sendMessage(
            text = turn.formattedPrompt,
            imageUri = turn.imageUri,
            audioUri = turn.audioUri
        )
    }

    override fun statelessGenerate(request: StatelessGenerationRequest): Flow<String>? {
        return gemmaInference.sendAgenticMessage(
            fullPrompt = request.prompt,
            systemPrompt = request.systemPrompt,
            temperature = request.samplingParams.temperature,
            topK = request.samplingParams.topK,
            topP = request.samplingParams.topP
        )
    }

    override suspend fun resetConversation(
        params: SamplingParams,
        systemInstruction: String?
    ) {
        gemmaInference.resetConversation(
            temperature = params.temperature,
            maxTokens = params.maxTokens,
            topK = params.topK,
            topP = params.topP,
            minP = params.minP,
            repeatPenalty = params.repeatPenalty,
            systemInstruction = systemInstruction
        )
    }

    override fun estimateTokens(text: String): Int {
        return gemmaInference.estimateTokens(text)
    }

    override suspend fun close() {
        gemmaInference.close()
        _modelStatus.value = ModelStatus.NotLoaded
    }
}
