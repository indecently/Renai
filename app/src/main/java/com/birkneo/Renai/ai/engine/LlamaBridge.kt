package com.birkneo.Renai.ai.engine

import android.util.Log

/**
 * JNI bridge for llama.cpp (`librenai_gguf.so`).
 * All native calls are resilient if the shared library isn't loaded in JVM unit tests.
 */
object LlamaBridge {

    interface StreamCallback {
        /**
         * Invoked on each decoded UTF-8 token piece.
         * @return true to continue generation, false to abort immediately.
         */
        fun onToken(tokenPiece: String): Boolean
    }

    private val libraryLoaded: Boolean by lazy {
        try {
            System.loadLibrary("renai_gguf")
            true
        } catch (e: UnsatisfiedLinkError) {
            Log.w("LlamaBridge", "librenai_gguf.so not loaded (JVM unit test or unsupported ABI): ${e.message}")
            false
        } catch (e: Throwable) {
            Log.e("LlamaBridge", "Failed to load librenai_gguf.so: ${e.message}", e)
            false
        }
    }

    fun isAvailable(): Boolean {
        if (!libraryLoaded) return false
        return try {
            nativeIsAvailable()
        } catch (e: Throwable) {
            false
        }
    }

    fun initModel(
        modelPath: String,
        nGpuLayers: Int,
        nCtx: Int,
        nThreads: Int,
        useMmap: Boolean = true
    ): Long {
        if (!isAvailable()) return 0L
        return nativeInitModel(modelPath, nGpuLayers, nCtx, nThreads, useMmap)
    }

    fun configureSampling(
        handle: Long,
        temperature: Float,
        topK: Int,
        topP: Float,
        minP: Float,
        repeatPenalty: Float
    ) {
        if (!isAvailable() || handle == 0L) return
        nativeConfigureSampling(handle, temperature, topK, topP, minP, repeatPenalty)
    }

    fun resetConversation(handle: Long, systemPrompt: String?) {
        if (!isAvailable() || handle == 0L) return
        nativeResetConversation(handle, systemPrompt)
    }

    fun generateStream(
        handle: Long,
        prompt: String,
        maxTokens: Int,
        stateless: Boolean,
        callback: StreamCallback
    ): Int {
        if (!isAvailable() || handle == 0L) return -1
        return nativeGenerateStream(handle, prompt, maxTokens, stateless, callback)
    }

    fun countTokens(handle: Long, text: String): Int {
        if (!isAvailable() || handle == 0L) {
            return ((text.length / 3) + 1)
        }
        val nativeCount = nativeCountTokens(handle, text)
        return if (nativeCount > 0) nativeCount else ((text.length / 3) + 1)
    }

    fun getModelDescription(handle: Long): String {
        if (!isAvailable() || handle == 0L) return "GGUF Model"
        return nativeGetModelDescription(handle)
    }

    fun freeModel(handle: Long) {
        if (!isAvailable() || handle == 0L) return
        nativeFreeModel(handle)
    }

    private external fun nativeIsAvailable(): Boolean

    private external fun nativeInitModel(
        modelPath: String,
        nGpuLayers: Int,
        nCtx: Int,
        nThreads: Int,
        useMmap: Boolean
    ): Long

    private external fun nativeConfigureSampling(
        handle: Long,
        temperature: Float,
        topK: Int,
        topP: Float,
        minP: Float,
        repeatPenalty: Float
    )

    private external fun nativeResetConversation(
        handle: Long,
        systemPrompt: String?
    )

    private external fun nativeGenerateStream(
        handle: Long,
        prompt: String,
        maxTokens: Int,
        stateless: Boolean,
        callback: StreamCallback
    ): Int

    private external fun nativeCountTokens(
        handle: Long,
        text: String
    ): Int

    private external fun nativeGetModelDescription(
        handle: Long
    ): String

    private external fun nativeFreeModel(
        handle: Long
    )
}
