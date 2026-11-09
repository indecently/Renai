package com.birkneo.Renai.util

/** Delays voice-call completion until both model output and speech playback have ended. */
internal class StreamingPlaybackCompletionGate {
    private var activeGeneration: Long? = null
    private var inputFinished = false
    private var playbackFailed = false

    @Synchronized
    fun begin(generation: Long) {
        activeGeneration = generation
        inputFinished = false
        playbackFailed = false
    }

    @Synchronized
    fun markInputFinished(generation: Long): Boolean {
        if (activeGeneration != generation) return false
        inputFinished = true
        return playbackFailed
    }

    @Synchronized
    fun markPlaybackFailed(generation: Long): Boolean {
        if (activeGeneration != generation) return false
        playbackFailed = true
        return inputFinished
    }

    @Synchronized
    fun complete(generation: Long) {
        if (activeGeneration != generation) return
        activeGeneration = null
        inputFinished = false
        playbackFailed = false
    }

    @Synchronized
    fun invalidate() {
        activeGeneration = null
        inputFinished = false
        playbackFailed = false
    }
}
