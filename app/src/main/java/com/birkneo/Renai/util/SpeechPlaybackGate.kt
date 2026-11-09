package com.birkneo.Renai.util

/** Prevents cancelled speech jobs and callbacks from publishing state over a newer turn. */
internal class SpeechPlaybackGate {
    private var generation = 0L

    @Synchronized
    fun begin(): Long = ++generation

    @Synchronized
    fun invalidate(): Long = ++generation

    @Synchronized
    fun isCurrent(ticket: Long): Boolean = generation == ticket

    @Synchronized
    fun publishIfCurrent(ticket: Long, publish: () -> Unit): Boolean {
        if (generation != ticket) return false
        publish()
        return true
    }
}
