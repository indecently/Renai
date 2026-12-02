package com.birkneo.Renai.debug

import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.ArrayDeque
import java.util.concurrent.atomic.AtomicLong

/**
 * Thread-safe bounded ring buffer and lock-order watchdog for in-app debug telemetry.
 */
class DebugEventStore {
    companion object {
        const val MAX_EVENTS = 2000
        const val MAX_LOCK_SPANS = 300

        private val LOCK_HIERARCHY = mapOf(
            "modelOperationMutex" to 1,
            "loadMutex" to 2,
            "engineMutex" to 3
        )
    }

    private val eventIdSeq = AtomicLong(0L)
    private val lock = Any()
    private val eventRing = ArrayDeque<DebugEvent>(MAX_EVENTS)
    private val lockSpanRing = ArrayDeque<DebugLockSpan>(MAX_LOCK_SPANS)
    private val activeLockMap = LinkedHashMap<String, DebugLockSpan>()
    private val threadLockStacks = HashMap<Long, MutableList<String>>()
    private var lockViolationsCount = 0

    private val _liveEvents = MutableSharedFlow<DebugEvent>(
        replay = 0,
        extraBufferCapacity = 256,
        onBufferOverflow = BufferOverflow.DROP_OLDEST
    )
    val liveEvents: SharedFlow<DebugEvent> = _liveEvents.asSharedFlow()

    private val _events = MutableStateFlow<List<DebugEvent>>(emptyList())
    val events: StateFlow<List<DebugEvent>> = _events.asStateFlow()

    private val _lockSpans = MutableStateFlow<List<DebugLockSpan>>(emptyList())
    val lockSpans: StateFlow<List<DebugLockSpan>> = _lockSpans.asStateFlow()

    private val _activeLocks = MutableStateFlow<Map<String, String>>(emptyMap())
    val activeLocks: StateFlow<Map<String, String>> = _activeLocks.asStateFlow()

    private val _lastPromptWaterfall = MutableStateFlow<DebugPromptWaterfall?>(null)
    val lastPromptWaterfall: StateFlow<DebugPromptWaterfall?> = _lastPromptWaterfall.asStateFlow()

    private val _lastRagBreakdown = MutableStateFlow<DebugRagBreakdown?>(null)
    val lastRagBreakdown: StateFlow<DebugRagBreakdown?> = _lastRagBreakdown.asStateFlow()

    fun totalEventsRecorded(): Long = eventIdSeq.get()

    fun lockViolations(): Int = synchronized(lock) { lockViolationsCount }

    fun emit(
        subsystem: String,
        name: String,
        message: String,
        level: String = "INFO",
        attributes: Map<String, String> = emptyMap()
    ): DebugEvent {
        val event = DebugEvent(
            id = eventIdSeq.incrementAndGet(),
            timestampMs = System.currentTimeMillis(),
            subsystem = subsystem,
            level = level,
            name = name,
            message = message,
            attributes = attributes
        )
        synchronized(lock) {
            if (eventRing.size >= MAX_EVENTS) {
                eventRing.removeFirst()
            }
            eventRing.addLast(event)
            _events.value = eventRing.toList()
        }
        _liveEvents.tryEmit(event)
        return event
    }

    fun recordPromptWaterfall(waterfall: DebugPromptWaterfall) {
        _lastPromptWaterfall.value = waterfall
        emit(
            subsystem = "prompt",
            name = "waterfall",
            message = "KV=${if (waterfall.kvWarm) "WARM" else "COLD"} input=${waterfall.totalEstimatedInputTokens}/${waterfall.maxTokens} (${waterfall.engineType})",
            attributes = mapOf(
                "sessionId" to waterfall.sessionId,
                "kvWarm" to waterfall.kvWarm.toString(),
                "ragDurationMs" to waterfall.ragDurationMs.toString(),
                "ltmCount" to waterfall.ltmCount.toString(),
                "episodicCount" to waterfall.episodicCount.toString(),
                "workspaceChunkCount" to waterfall.workspaceChunkCount.toString()
            )
        )
    }

    fun recordRagBreakdown(breakdown: DebugRagBreakdown) {
        _lastRagBreakdown.value = breakdown
        emit(
            subsystem = "rag",
            name = "retrieval_breakdown",
            message = "${breakdown.source}: ${breakdown.candidates.count { it.selected }}/${breakdown.candidates.size} selected in ${breakdown.durationMs}ms",
            attributes = mapOf(
                "source" to breakdown.source,
                "mode" to breakdown.retrievalMode,
                "semanticVerified" to breakdown.semanticVerified.toString(),
                "fts5Available" to breakdown.fts5Available.toString()
            )
        )
    }

    fun onLockAcquired(lockName: String, ownerTag: String) {
        val now = System.currentTimeMillis()
        val thread = Thread.currentThread()
        var violationDetail: String? = null
        synchronized(lock) {
            val stack = threadLockStacks.getOrPut(thread.id) { mutableListOf() }
            val incomingRank = LOCK_HIERARCHY[lockName]
            if (incomingRank != null) {
                val higherHeld = stack.lastOrNull { held ->
                    val heldRank = LOCK_HIERARCHY[held] ?: Int.MIN_VALUE
                    heldRank > incomingRank
                }
                if (higherHeld != null) {
                    lockViolationsCount++
                    violationDetail = "Acquired $lockName while holding $higherHeld on ${thread.name} (expected modelOperationMutex -> loadMutex -> engineMutex)"
                }
            }
            stack.add(lockName)

            val span = DebugLockSpan(
                lockName = lockName,
                ownerTag = ownerTag,
                threadName = thread.name,
                acquiredAtMs = now,
                orderViolation = violationDetail != null,
                violationDetail = violationDetail
            )
            activeLockMap[lockName] = span
            _activeLocks.value = activeLockMap.mapValues { it.value.ownerTag }
        }

        if (violationDetail != null) {
            emit(
                subsystem = "locks",
                name = "lock_order_violation",
                message = violationDetail!!,
                level = "ERROR",
                attributes = mapOf("lockName" to lockName, "ownerTag" to ownerTag)
            )
        } else {
            emit(
                subsystem = "locks",
                name = "lock_acquired",
                message = "$lockName acquired by $ownerTag",
                level = "DEBUG",
                attributes = mapOf("lockName" to lockName, "ownerTag" to ownerTag)
            )
        }
    }

    fun onLockReleased(lockName: String, ownerTag: String) {
        val now = System.currentTimeMillis()
        val threadId = Thread.currentThread().id
        val completedSpan: DebugLockSpan?
        synchronized(lock) {
            threadLockStacks[threadId]?.let { stack ->
                val idx = stack.lastIndexOf(lockName)
                if (idx >= 0) stack.removeAt(idx)
                if (stack.isEmpty()) threadLockStacks.remove(threadId)
            }
            val open = activeLockMap.remove(lockName)
            _activeLocks.value = activeLockMap.mapValues { it.value.ownerTag }
            completedSpan = open?.copy(
                releasedAtMs = now,
                durationMs = (now - open.acquiredAtMs).coerceAtLeast(0L)
            ) ?: DebugLockSpan(
                lockName = lockName,
                ownerTag = ownerTag,
                threadName = Thread.currentThread().name,
                acquiredAtMs = now,
                releasedAtMs = now,
                durationMs = 0L
            )
            if (lockSpanRing.size >= MAX_LOCK_SPANS) {
                lockSpanRing.removeFirst()
            }
            lockSpanRing.addLast(completedSpan)
            _lockSpans.value = lockSpanRing.toList()
        }
        emit(
            subsystem = "locks",
            name = "lock_released",
            message = "$lockName released by $ownerTag (${completedSpan?.durationMs ?: 0}ms)",
            level = "DEBUG",
            attributes = mapOf(
                "lockName" to lockName,
                "ownerTag" to ownerTag,
                "durationMs" to (completedSpan?.durationMs ?: 0L).toString()
            )
        )
    }

    fun clearEvents() {
        synchronized(lock) {
            eventRing.clear()
            _events.value = emptyList()
        }
    }
}
