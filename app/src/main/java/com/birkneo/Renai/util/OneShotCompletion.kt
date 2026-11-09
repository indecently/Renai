package com.birkneo.Renai.util

/** Holds a completion callback that can be consumed at most once across competing finish paths. */
internal class OneShotCompletion {
    private val lock = Any()
    private var callback: (() -> Unit)? = null

    fun set(callback: () -> Unit) {
        synchronized(lock) { this.callback = callback }
    }

    fun clear() {
        synchronized(lock) { callback = null }
    }

    fun take(): (() -> Unit)? = synchronized(lock) {
        callback.also { callback = null }
    }
}
