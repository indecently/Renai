package com.birkneo.Renai.ai.engine

import com.birkneo.Renai.ai.ModelStatus
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.StateFlow
import java.io.File
import java.io.RandomAccessFile

enum class EngineType(val displayName: String) {
    LITERT("LiteRT (.litertlm)"),
    GGUF("llama.cpp (GGUF)");

    companion object {
        fun fromString(value: String?): EngineType {
            return entries.find { it.name.equals(value, ignoreCase = true) } ?: LITERT
        }

        fun fromName(value: String?): EngineType = fromString(value)

        fun detectFromPath(path: String?): EngineType {
            if (path.isNullOrBlank()) return LITERT
            val lower = path.lowercase()
            return when {
                lower.endsWith(".gguf") || lower.contains(".gguf") -> GGUF
                lower.endsWith(".litertlm") || lower.endsWith(".bin") || lower.endsWith(".tflite") -> LITERT
                else -> {
                    // Inspect magic header if local file exists
                    val file = File(path)
                    if (file.exists() && file.isFile && file.length() >= 4) {
                        runCatching {
                            RandomAccessFile(file, "r").use { raf ->
                                val magic = ByteArray(4)
                                raf.readFully(magic)
                                if (magic[0] == 'G'.code.toByte() &&
                                    magic[1] == 'G'.code.toByte() &&
                                    magic[2] == 'U'.code.toByte() &&
                                    magic[3] == 'F'.code.toByte()
                                ) {
                                    GGUF
                                } else {
                                    LITERT
                                }
                            }
                        }.getOrDefault(LITERT)
                    } else LITERT
                }
            }
        }
    }
}

enum class HardwareBackend(val displayName: String) {
    CPU("CPU"),
    GPU("GPU"),
    NPU("NPU");

    companion object {
        fun fromString(value: String?): HardwareBackend {
            return entries.find { it.name.equals(value, ignoreCase = true) } ?: GPU
        }

        fun fromName(value: String?): HardwareBackend = fromString(value)
    }
}

data class SamplingParams(
    val temperature: Double = 0.7,
    val topK: Int = 40,
    val topP: Double = 0.95,
    val minP: Double = 0.05,            // Tail clipping for SLMs
    val repeatPenalty: Double = 1.10,   // Repetition control
    val maxTokens: Int = 2048,
    val stopSequences: List<String> = emptyList()
)

data class ModelLoadConfig(
    val modelPath: String,
    val accelerator: HardwareBackend = HardwareBackend.GPU,
    val contextLength: Int = 4096,
    val cpuThreads: Int = 4,
    val samplingParams: SamplingParams = SamplingParams(),
    val systemInstruction: String? = null
)

data class UserTurnInput(
    val formattedPrompt: String,
    val imageUri: String? = null,
    val audioUri: String? = null
)

data class StatelessGenerationRequest(
    val prompt: String,
    val systemPrompt: String? = null,
    val samplingParams: SamplingParams = SamplingParams(temperature = 0.1, topK = 1, topP = 1.0)
)

interface LlmInferenceEngine {
    val engineType: EngineType
    val modelStatus: StateFlow<ModelStatus>
    val loadedModelPath: String?
    val currentMaxTokens: Int
    val isConversationActive: Boolean

    suspend fun loadModel(
        config: ModelLoadConfig,
        onProgress: (Float) -> Unit = {}
    ): ModelStatus

    fun sendMessage(turn: UserTurnInput): Flow<String>?

    fun statelessGenerate(request: StatelessGenerationRequest): Flow<String>?

    suspend fun resetConversation(
        params: SamplingParams,
        systemInstruction: String? = null
    )

    fun estimateTokens(text: String): Int

    suspend fun close()
}
