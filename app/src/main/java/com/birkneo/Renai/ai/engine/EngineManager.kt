package com.birkneo.Renai.ai.engine

import com.birkneo.Renai.ai.GemmaInference
import com.birkneo.Renai.ai.ModelStatus
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.StateFlow

/**
 * Coordinates routing between [LiteRtLmInference] (`.litertlm` / `.bin`) and
 * [GgufInference] (`.gguf` via `llama.cpp`).
 */
class EngineManager(
    val gemmaInference: GemmaInference,
    val liteRtEngine: LiteRtLmInference,
    val ggufEngine: GgufInference
) {
    val activeEngineType: EngineType
        get() = gemmaInference.getActiveEngineType()

    val activeEngine: LlmInferenceEngine
        get() = when (activeEngineType) {
            EngineType.LITERT -> liteRtEngine
            EngineType.GGUF -> ggufEngine
        }

    val modelStatus: StateFlow<ModelStatus>
        get() = activeEngine.modelStatus

    suspend fun loadModel(
        config: ModelLoadConfig,
        onProgress: (Float) -> Unit = {}
    ): ModelStatus {
        val detectedType = EngineType.detectFromPath(config.modelPath)
        return when (detectedType) {
            EngineType.LITERT -> liteRtEngine.loadModel(config, onProgress)
            EngineType.GGUF -> liteRtEngine.loadModel(config, onProgress) // Routed cleanly through GemmaInference
        }
    }

    fun sendMessage(turn: UserTurnInput): Flow<String>? = activeEngine.sendMessage(turn)

    fun statelessGenerate(request: StatelessGenerationRequest): Flow<String>? =
        activeEngine.statelessGenerate(request)

    suspend fun close() {
        gemmaInference.close()
    }
}
