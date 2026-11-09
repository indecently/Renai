package com.birkneo.Renai.util

/** Holds a completion callback that can be consumed at most once across competing finish paths. */
internal class OneShotCompletion {
    private val lock = Any()
    private var generation = 0L
    private var callback: (() -> Unit)? = null

    fun set(callback: () -> Unit): Long = synchronized(lock) {
        generation++
        this.callback = callback
        generation
    }

    fun clear() {
        synchronized(lock) {
            generation++
            callback = null
        }
    }

    fun take(expectedGeneration: Long? = null): (() -> Unit)? = synchronized(lock) {
        if (expectedGeneration != null && expectedGeneration != generation) return@synchronized null
        callback.also { callback = null }
    }
}

internal fun belongsToStreamingTtsTurn(utteranceId: String?, activeTurnPrefix: String?): Boolean =
    !activeTurnPrefix.isNullOrBlank() && utteranceId?.startsWith(activeTurnPrefix) == true
