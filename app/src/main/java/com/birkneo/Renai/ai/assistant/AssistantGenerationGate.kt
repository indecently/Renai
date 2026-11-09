package com.birkneo.Renai.ai.assistant

import java.util.concurrent.atomic.AtomicLong

/** Prevents cancelled assistant jobs from publishing completion over a newer request. */
internal class AssistantGenerationGate {
    private val generation = AtomicLong(0)

    fun begin(): Long = generation.incrementAndGet()

    fun invalidate(): Long = generation.incrementAndGet()

    fun isCurrent(ticket: Long): Boolean = generation.get() == ticket
}
